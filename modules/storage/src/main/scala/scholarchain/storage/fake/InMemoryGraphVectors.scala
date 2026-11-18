package scholarchain.storage.fake

import java.nio.charset.StandardCharsets
import scala.collection.mutable
import scholarchain.storage.*

/**
 * In-memory S3 Vectors with the semantics the loader and search rely on: 1 to 500 vectors per put
 * and no duplicate keys in one call (S1, S3), the index dimension, NaN, Infinity, and (cosine) zero
 * vectors refused (S4), keys of 1 to 1,024 characters (S4), filterable metadata of at most 2 KB
 * (S1), at most 100 keys per get (S1), and `QueryVectors` with the S2 filter operators. A refused
 * put is a `ValidationFailed` (the SDK's `ValidationException`, 400), and nothing of that call is
 * written.
 *
 * Unlike the real service, the fake may create indexes ([[createIndex]]), for tests only.
 * `overwriteExisting = false` makes puts of existing keys keep the old vector, to exercise the
 * loader against the unconfirmed overwrite behaviour (S7). `rejectKeys` makes any put containing
 * one of them fail validation, as a vector the service refuses would. Mutable state is confined and
 * `synchronized`; one test at a time.
 */
final class InMemoryVectorStore(var overwriteExisting: Boolean = true)
    extends VectorReader
    with VectorWriter
    with VectorCleanup:
  val faults = Faults()
  private final case class Index(
      spec: IndexDescription,
      metric: DistanceMetric,
      data: mutable.LinkedHashMap[String, (Vector[Float], Map[String, MetaValue])]
  )
  private val indexes         = mutable.Map.empty[(String, String), Index]
  private val putLog          = mutable.ArrayBuffer.empty[Int]
  private var getCount        = 0
  var rejectKeys: Set[String] = Set.empty

  def createIndex(bucket: String, spec: VectorIndexSpec): Unit = synchronized {
    indexes((bucket, spec.indexName)) = Index(
      IndexDescription(
        spec.indexName,
        spec.dataType,
        spec.dimension,
        spec.distanceMetric.wire,
        spec.nonFilterableKeys
      ),
      spec.distanceMetric,
      mutable.LinkedHashMap.empty
    )
  }

  /** Sizes of the put calls that were accepted. */
  def putSizes: Vector[Int]                               = synchronized(putLog.toVector)
  def gets: Int                                           = synchronized(getCount)
  def keys(bucket: String, index: String): Vector[String] =
    synchronized(indexes.get((bucket, index)).fold(Vector.empty)(_.data.keys.toVector))
  def stored(
      bucket: String,
      index: String,
      key: String
  ): Option[(Vector[Float], Map[String, MetaValue])] =
    synchronized(indexes.get((bucket, index)).flatMap(_.data.get(key)))

  private def invalid(msg: String) =
    StorageError.ValidationFailed(Service.S3Vectors, "ValidationException", msg)
  private def index(b: String, i: String): Either[StorageError, Index] =
    indexes
      .get((b, i))
      .toRight(StorageError.NotFound(Service.S3Vectors, "NotFoundException", s"$b/$i"))

  def getIndex(bucket: String, index: String): Either[StorageError, Option[IndexDescription]] =
    synchronized {
      faults.next("getIndex").toLeft(indexes.get((bucket, index)).map(_.spec))
    }

  def putVectors(
      bucket: String,
      index: String,
      vectors: Vector[PutVector]
  ): Either[StorageError, Unit] =
    synchronized {
      faults.next("put").toLeft(()).flatMap { _ =>
        for
          ix <- this.index(bucket, index)
          _  <- Either.cond(
            vectors.nonEmpty && vectors.size <= ServiceLimits.VectorPutMaxVectors,
            (),
            invalid(s"${vectors.size} vectors; 1 to 500 allowed")
          )
          _ <- Either.cond(
            vectors.map(_.key).distinct.size == vectors.size,
            (),
            invalid("duplicate keys")
          )
          _ <- vectors.foldLeft[Either[StorageError, Unit]](Right(())) { (acc, v) =>
            acc.flatMap { _ =>
              val filterable = v.metadata -- ix.spec.nonFilterableKeys
              val bytes      = MetaValue.json(filterable).getBytes(StandardCharsets.UTF_8).length
              if v.key.isEmpty || v.key.length > ServiceLimits.VectorMaxKeyChars then
                Left(invalid(s"key '${v.key}' length"))
              else if rejectKeys.contains(v.key) then Left(invalid(s"vectors[${v.key}] refused"))
              else if bytes > ServiceLimits.VectorMaxFilterableMetadataBytes then
                Left(invalid(s"filterable metadata of ${v.key} is $bytes bytes"))
              else VectorChecks.errors(v.data, ix.spec.dimension, ix.metric).map(invalid).toLeft(())
            }
          }
        yield
          putLog += vectors.size
          vectors.foreach(v =>
            if overwriteExisting || !ix.data.contains(v.key) then
              ix.data(v.key) = (v.data, v.metadata)
          )
      }
    }

  def getVectors(
      bucket: String,
      index: String,
      keys: Vector[String],
      returnData: Boolean,
      returnMetadata: Boolean
  ): Either[StorageError, Vector[StoredVector]] = synchronized {
    faults.next("get").toLeft(()).flatMap { _ =>
      getCount += 1
      for
        ix <- this.index(bucket, index)
        _  <- Either.cond(
          keys.nonEmpty && keys.size <= ServiceLimits.VectorGetMaxVectors,
          (),
          invalid(s"${keys.size} keys; 1 to 100 allowed")
        )
      yield keys.flatMap(k =>
        ix.data
          .get(k)
          .map((d, m) =>
            StoredVector(k, Option.when(returnData)(d), Option.when(returnMetadata)(m))
          )
      )
    }
  }

  def queryVectors(
      bucket: String,
      index: String,
      vector: Vector[Float],
      topK: Int,
      filter: Option[ujson.Value],
      returnMetadata: Boolean
  ): Either[StorageError, Vector[VectorMatch]] = synchronized {
    faults.next("query").toLeft(()).flatMap { _ =>
      for
        ix <- this.index(bucket, index)
        _  <- Either.cond(topK >= 1 && topK <= 10000, (), invalid("topK must be in [1, 10000]"))
        _  <- VectorChecks.errors(vector, ix.spec.dimension, ix.metric).map(invalid).toLeft(())
      yield ix.data.toVector
        .filter((_, v) => filter.forall(f => InMemoryVectorStore.matches(f, v._2)))
        .map((k, v) => (k, InMemoryVectorStore.distance(ix.metric, vector, v._1), v._2))
        .sortBy((k, d, _) => (d, k))
        .take(math.min(topK, ServiceLimits.VectorQueryResultsPerPage))
        .map((k, d, m) => VectorMatch(k, Some(d), Option.when(returnMetadata)(m)))
    }
  }

  def deleteVectors(
      bucket: String,
      index: String,
      keys: Vector[String]
  ): Either[StorageError, Unit] =
    synchronized(this.index(bucket, index).map(ix => keys.foreach(ix.data.remove)))

object InMemoryVectorStore:
  def distance(m: DistanceMetric, a: Vector[Float], b: Vector[Float]): Double =
    val dot = a.zip(b).map((x, y) => x.toDouble * y).sum
    m match
      case DistanceMetric.Euclidean =>
        math.sqrt(a.zip(b).map((x, y) => math.pow(x.toDouble - y, 2)).sum)
      case DistanceMetric.Cosine =>
        val na = math.sqrt(a.map(x => x.toDouble * x).sum)
        val nb = math.sqrt(b.map(x => x.toDouble * x).sum)
        1.0 - dot / (na * nb)

  /** Evaluate an S2 filter against one vector's metadata. */
  def matches(f: ujson.Value, md: Map[String, MetaValue]): Boolean =
    f.obj.forall {
      case ("$and", ujson.Arr(xs)) => xs.forall(matches(_, md))
      case ("$or", ujson.Arr(xs))  => xs.exists(matches(_, md))
      case (key, cond)             =>
        cond.obj.forall { (op, arg) =>
          val v                                 = md.get(key)
          def scalar(x: MetaValue): ujson.Value = MetaValue.toJson(x)
          def values: Vector[ujson.Value]       = v match
            case Some(MetaValue.StrList(xs)) => xs.map(ujson.Str(_))
            case Some(x)                     => Vector(scalar(x))
            case None                        => Vector.empty
          def num: Option[Double] = v.collect { case MetaValue.Integer(n) => n.toDouble }
          op match
            case "$eq"     => values.contains(arg) // $eq matches any element of a list (S2)
            case "$ne"     => !values.contains(arg)
            case "$in"     => arg.arr.exists(values.contains)
            case "$nin"    => !arg.arr.exists(values.contains)
            case "$exists" => v.isDefined == arg.bool
            case "$gt"     => num.exists(_ > arg.num)
            case "$gte"    => num.exists(_ >= arg.num)
            case "$lt"     => num.exists(_ < arg.num)
            case "$lte"    => num.exists(_ <= arg.num)
            case other     => throw IllegalArgumentException(s"unsupported operator $other")
        }
    }

/**
 * Deterministic embedder for tests: each value is derived from the SHA-256 of the text, so equal
 * texts give equal vectors, and no value is zero. `override` maps given texts to fixed outputs (for
 * example NaN, a wrong dimension, or zeros). Counts calls.
 */
final class DeterministicEmbedder(
    val modelId: String,
    val modelVersion: String,
    dimension: Int,
    overrides: Map[String, Vector[Float]] = Map.empty
) extends EmbeddingPort:
  val faults        = Faults()
  private var count = 0
  def calls: Int    = synchronized(count)

  def embed(text: String): Either[StorageError, Vector[Float]] = synchronized {
    faults.next("embed").toLeft(()).map { _ =>
      count += 1
      overrides.getOrElse(
        text, {
          val d = java.security.MessageDigest
            .getInstance("SHA-256")
            .digest(text.getBytes(StandardCharsets.UTF_8))
          Vector.tabulate(dimension)(i => ((d(i % d.length) & 0xff) + 1).toFloat / 257f)
        }
      )
    }
  }

/**
 * Neptune bulk-loader fake: records each request in order, gives load IDs `load-1`, `load-2`, ...,
 * and reports `LOAD_IN_PROGRESS` for `pollsUntilDone` status calls before `LOAD_COMPLETED`. A
 * request whose `source` contains a string in `failSources` ends `LOAD_FAILED`.
 */
final class InMemoryNeptuneLoader(pollsUntilDone: Int = 1, failSources: Set[String] = Set.empty)
    extends NeptuneBulkLoadPort:
  val faults        = Faults()
  private val reqs  = mutable.ArrayBuffer.empty[(String, NeptuneLoadRequest)]
  private val polls = mutable.Map.empty[String, Int]

  def requests: Vector[(String, NeptuneLoadRequest)] = synchronized(reqs.toVector)

  def startLoad(request: NeptuneLoadRequest): Either[StorageError, String] = synchronized {
    faults.next("start").toLeft {
      val id = s"load-${reqs.size + 1}"
      reqs += id -> request
      id
    }
  }

  def loadStatus(loadId: String): Either[StorageError, LoaderJobState] = synchronized {
    faults.next("status").toLeft(()).flatMap { _ =>
      reqs.find(_._1 == loadId) match
        case None =>
          Left(StorageError.NotFound(Service.Neptune, "BulkLoadIdNotFoundException", loadId))
        case Some((_, r)) =>
          val n = polls.getOrElse(loadId, 0) + 1
          polls(loadId) = n
          if failSources.exists(r.source.contains) then
            Right(LoaderJobState.Failed("LOAD_FAILED", "fake failure"))
          else if n > pollsUntilDone then Right(LoaderJobState.Completed)
          else Right(LoaderJobState.Pending("LOAD_IN_PROGRESS"))
    }
  }

/** openCypher fake: records every query and answers with `rows(template)`. */
final class RecordingCypherPort(rows: Map[CypherTemplate, Vector[ujson.Obj]])
    extends OpenCypherPort:
  val faults                       = Faults()
  private val seen                 = mutable.ArrayBuffer.empty[CypherQuery]
  def queries: Vector[CypherQuery] = synchronized(seen.toVector)

  def execute(query: CypherQuery): Either[StorageError, Vector[ujson.Obj]] = synchronized {
    seen += query
    faults.next("execute").toLeft(rows.getOrElse(query.template, Vector.empty))
  }
