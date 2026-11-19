package scholarchain.storage.local

import java.nio.charset.StandardCharsets
import java.nio.file.{
  AtomicMoveNotSupportedException,
  FileAlreadyExistsException,
  Files,
  Path,
  StandardCopyOption
}
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal
import scholarchain.core.{StableHash, SummaryKind}
import scholarchain.storage.*
import scholarchain.storage.fake.{InMemoryKeyValueStore, InMemoryVectorStore}

// ---------------------------------------------------------------------------------------------
// LOCAL STAND-IN, NOT AN AWS ADAPTER (Phase 8, work order 03, item 7).
//
// No AWS account exists in Phase 8, and the human runs the real embedding generation in their own
// terminal. These classes implement the storage ports on a local directory the human names, so the
// run leaves durable output there, a second run skips everything unchanged, and the retrieval
// smoke tests can load the real vectors into the in-memory index. Semantics are those of the
// in-memory fakes (they delegate to them) plus write-through files. Single process, one writer at
// a time; nothing is ever written outside the root directory.
//
// Layout under <root>:
//   STANDIN.txt                                 marker naming the format
//   objects/<bucket>/<key>.obj                  one object: {"format","metadata","body" (base64)}
//   kv/<table>/<sha256 of key JSON>.json         one item: {"format","item" (typed attributes)}
//   vectors/<bucket>/<index>/index.json          the index description
//   vectors/<bucket>/<index>/v/<sha256 of key>.json  one vector: {"key","data" (base64 float32),
//                                                 "metadata"}
// ---------------------------------------------------------------------------------------------

/** Path checks shared by the stand-in stores: every path stays inside the root. */
private[local] final class LocalRoot(root: Path):
  val base: Path =
    Files.createDirectories(root.toAbsolutePath.normalize)
    root.toAbsolutePath.normalize.toRealPath()

  private val Segment = "^[A-Za-z0-9._=@+,-]+$".r

  /** `base/<parts>`, refusing empty, `.`, `..`, or unusual segments and anything outside `base`. */
  def resolve(parts: Seq[String]): Either[StorageError, Path] =
    val bad = parts.find(p => p == null || p == "." || p == ".." || !Segment.matches(p))
    bad match
      case Some(p) =>
        Left(StorageError.Invalid(s"path segment '$p' is not allowed in the stand-in"))
      case None =>
        val p = parts.foldLeft(base)((acc, s) => acc.resolve(s)).normalize
        if p.startsWith(base) && p != base then Right(p)
        else Left(StorageError.Invalid(s"path '${parts.mkString("/")}' leaves ${base}"))

  /**
   * Atomic replace of `p` with `bytes` (write a temporary file in the same directory, then move).
   */
  def writeReplace(p: Path, bytes: Array[Byte]): Either[StorageError, Unit] =
    io(s"write $p") {
      Files.createDirectories(p.getParent)
      val tmp = Files.createTempFile(p.getParent, ".tmp-", ".part")
      Files.write(tmp, bytes)
      try Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
      catch
        case _: AtomicMoveNotSupportedException =>
          Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING)
    }

  /** Create `p` with `bytes` only when absent; `Right(false)` when it already exists. */
  def writeNew(p: Path, bytes: Array[Byte]): Either[StorageError, Boolean] =
    io(s"write $p") {
      Files.createDirectories(p.getParent)
      if Files.exists(p) then false
      else
        val tmp = Files.createTempFile(p.getParent, ".tmp-", ".part")
        Files.write(tmp, bytes)
        try
          Files.move(tmp, p)
          true
        catch
          case _: FileAlreadyExistsException =>
            Files.deleteIfExists(tmp)
            false
    }

  def read(p: Path): Either[StorageError, Option[Array[Byte]]] =
    io(s"read $p")(if Files.isRegularFile(p) then Some(Files.readAllBytes(p)) else None)

  /** Regular files below `dir` (not following links), skipping temporary files. */
  def files(dir: Path): Either[StorageError, Vector[Path]] =
    io(s"list $dir") {
      if !Files.isDirectory(dir) then Vector.empty
      else
        val s = Files.walk(dir)
        try
          s.iterator.asScala
            .filter(p => Files.isRegularFile(p) && !p.getFileName.toString.startsWith(".tmp-"))
            .toVector
            .sorted
        finally s.close()
    }

  def io[A](what: String)(f: => A): Either[StorageError, A] =
    try Right(f)
    catch case NonFatal(e) => Left(StorageError.Invalid(s"local stand-in cannot $what: $e"))

/**
 * Local stand-in for ordinary S3 ([[ObjectStore]]): `If-None-Match: *` semantics (an existing key
 * is `PreconditionFailed`), user metadata in lower case, listing in key order. Keys are split on
 * `/`; every segment must be non-empty, not `.` or `..`, and of `A-Z a-z 0-9 . _ = @ + , -`.
 */
final class LocalObjectStore private[local] (root: LocalRoot) extends ObjectStore:
  val Format: String = "local-object-v1"
  private val Suffix = ".obj"

  private def path(bucket: String, key: String): Either[StorageError, Path] =
    val segments = Option(key).fold(Vector.empty[String])(_.split("/", -1).toVector)
    if segments.isEmpty || segments.exists(s => s.isEmpty || s == "." || s == "..") then
      Left(StorageError.Invalid(s"object key '$key' has an empty, '.', or '..' segment"))
    else root.resolve(Seq("objects", bucket) ++ segments.dropRight(1) :+ (segments.last + Suffix))

  def putIfAbsent(
      bucket: String,
      key: String,
      bytes: Array[Byte],
      metadata: Map[String, String]
  ): Either[StorageError, Unit] =
    val body = ujson.write(
      ujson.Obj(
        "format"   -> Format,
        "metadata" -> ujson.Obj.from(
          metadata.toSeq
            .sortBy(_._1)
            .map((k, v) => k.toLowerCase(java.util.Locale.ROOT) -> ujson.Str(v))
        ),
        "body" -> java.util.Base64.getEncoder.encodeToString(bytes)
      )
    )
    for
      p  <- path(bucket, key)
      ok <- root.writeNew(p, body.getBytes(StandardCharsets.UTF_8))
      _  <- Either.cond(ok, (), StorageError.PreconditionFailed(bucket, key))
    yield ()

  def get(bucket: String, key: String): Either[StorageError, Option[StoredObject]] =
    for
      p   <- path(bucket, key)
      raw <- root.read(p)
      out <- raw.fold[Either[StorageError, Option[StoredObject]]](Right(None))(b =>
        root.io(s"decode $p") {
          val o = ujson.read(b).obj
          require(o("format").str == Format, "unknown object format")
          Some(
            StoredObject(
              java.util.Base64.getDecoder.decode(o("body").str),
              o("metadata").obj.map((k, v) => k -> v.str).toMap
            )
          )
        }
      )
    yield out

  def list(
      bucket: String,
      prefix: String,
      continuation: Option[String],
      maxKeys: Int
  ): Either[StorageError, ListPage] =
    for
      dir   <- root.resolve(Seq("objects", bucket))
      files <- root.files(dir)
    yield
      val keys = files
        .map(f => dir.relativize(f).iterator.asScala.map(_.toString).mkString("/"))
        .filter(_.endsWith(Suffix))
        .map(_.dropRight(Suffix.length))
        .filter(k => k.startsWith(prefix) && continuation.forall(k > _))
        .sorted
      val page = keys.take(maxKeys)
      ListPage(page, Option.when(keys.size > maxKeys)(page.last))

/** Typed JSON of DynamoDB-like items (`S`, `N`, `BOOL`, `NULL`, `L`, `M`). */
private[local] object ItemJson:
  def value(v: AttrValue): ujson.Value = v match
    case AttrValue.S(s)    => ujson.Obj("S" -> s)
    case AttrValue.N(n)    => ujson.Obj("N" -> n)
    case AttrValue.Bool(b) => ujson.Obj("BOOL" -> b)
    case AttrValue.Null    => ujson.Obj("NULL" -> true)
    case AttrValue.L(xs)   => ujson.Obj("L" -> ujson.Arr.from(xs.map(value)))
    case AttrValue.M(m)    =>
      ujson.Obj("M" -> ujson.Obj.from(m.toSeq.sortBy(_._1).map((k, x) => k -> value(x))))

  def item(i: Item): ujson.Value = ujson.Obj.from(i.toSeq.sortBy(_._1).map((k, v) => k -> value(v)))

  def readValue(js: ujson.Value): AttrValue =
    val (t, x) = js.obj.head
    t match
      case "S"    => AttrValue.S(x.str)
      case "N"    => AttrValue.N(x.str)
      case "BOOL" => AttrValue.Bool(x.bool)
      case "NULL" => AttrValue.Null
      case "L"    => AttrValue.L(x.arr.toVector.map(readValue))
      case "M"    => AttrValue.M(x.obj.map((k, v) => k -> readValue(v)).toMap)
      case other  => throw IllegalArgumentException(s"unknown attribute type $other")

  def readItem(js: ujson.Value): Item = js.obj.map((k, v) => k -> readValue(v)).toMap

/**
 * Local stand-in for DynamoDB ([[KeyValueStore]]): the [[InMemoryKeyValueStore]] semantics
 * (conditions, key checks, the 400 KB bound, batch limits, query pages), with every successful
 * write also written to `kv/<table>/<sha256 of the key>.json`. Items are loaded back at
 * construction.
 */
final class LocalKeyValueStore private[local] (
    root: LocalRoot,
    schemas: Map[String, KeySchema],
    indexes: Map[String, Vector[SecondaryIndex]] = Map.empty
) extends KeyValueStore:
  val Format: String    = "local-item-v1"
  private val TableName = ServiceLimits.DynamoDbTableNamePattern.r

  private val delegate =
    InMemoryKeyValueStore(schemas, ServiceLimits.DynamoDbQueryPageBytes, indexes)

  private def path(table: String, item: Item): Either[StorageError, Path] =
    for
      s <- schemas
        .get(table)
        .toRight(StorageError.NotFound(Service.DynamoDb, "ResourceNotFound", s"table $table"))
      _ <- Either.cond(TableName.matches(table), (), StorageError.Invalid(s"bad table '$table'"))
      key = ujson.write(ItemJson.item(s.keyOf(item)))
      p <- root.resolve(
        Seq("kv", table, StableHash.sha256Hex(key.getBytes(StandardCharsets.UTF_8)) + ".json")
      )
    yield p

  private def persist(table: String, item: Item): Either[StorageError, Unit] =
    path(table, item).flatMap(p =>
      root.writeReplace(
        p,
        ujson
          .write(ujson.Obj("format" -> Format, "item" -> ItemJson.item(item)))
          .getBytes(StandardCharsets.UTF_8)
      )
    )

  private[local] def restoreAll(): Either[StorageError, Unit] =
    schemas.keys.toVector.sorted.foldLeft[Either[StorageError, Unit]](Right(())) { (acc, table) =>
      acc.flatMap { _ =>
        for
          dir   <- root.resolve(Seq("kv", table))
          files <- root.files(dir)
          _     <- files.foldLeft[Either[StorageError, Unit]](Right(())) { (a, f) =>
            a.flatMap(_ =>
              root
                .io(s"decode $f") {
                  val o = ujson.read(Files.readAllBytes(f)).obj
                  require(o("format").str == Format, "unknown item format")
                  ItemJson.readItem(o("item"))
                }
                .flatMap(item => delegate.put(table, item, None))
            )
          }
        yield ()
      }
    }

  def put(table: String, item: Item, condition: Option[Condition]): Either[StorageError, Unit] =
    delegate.put(table, item, condition).flatMap(_ => persist(table, item))

  def get(table: String, key: Item, consistent: Boolean): Either[StorageError, Option[Item]] =
    delegate.get(table, key, consistent)

  def batchWrite(table: String, items: Vector[Item]): Either[StorageError, Vector[Item]] =
    delegate.batchWrite(table, items).flatMap { left =>
      val done = items.filterNot(left.contains)
      done
        .foldLeft[Either[StorageError, Unit]](Right(()))((acc, i) =>
          acc.flatMap(_ => persist(table, i))
        )
        .map(_ => left)
    }

  def batchGet(
      table: String,
      keys: Vector[Item],
      projection: Vector[String]
  ): Either[StorageError, BatchGetResult] = delegate.batchGet(table, keys, projection)

  def query(
      table: String,
      partition: (String, AttrValue),
      exclusiveStartKey: Option[Item],
      limit: Int,
      consistent: Boolean
  ): Either[StorageError, QueryPage] =
    delegate.query(table, partition, exclusiveStartKey, limit, consistent)

  def queryIndex(table: String, q: IndexQuery): Either[StorageError, QueryPage] =
    delegate.queryIndex(table, q)

/**
 * Local stand-in for S3 Vectors ([[VectorReader]] and [[VectorWriter]]): the
 * [[InMemoryVectorStore]] semantics (S1 to S4 checks, S2 filters, cosine or Euclidean distance),
 * with every accepted vector also written to its own file. [[createIndex]] stands in for Terraform
 * (it is idempotent and refuses a different specification under an existing name).
 */
final class LocalVectorStore private[local] (root: LocalRoot)
    extends VectorReader
    with VectorWriter:
  val Format: String   = "local-vector-v1"
  private val delegate = InMemoryVectorStore()

  /** The in-memory index behind the stand-in (for retrieval smoke tests). */
  def inMemory: InMemoryVectorStore = delegate

  private def indexDir(bucket: String, index: String) = root.resolve(Seq("vectors", bucket, index))

  private def describe(d: IndexDescription): String =
    ujson.write(
      ujson.Obj(
        "format"            -> "local-index-v1",
        "indexName"         -> d.indexName,
        "dataType"          -> d.dataType,
        "dimension"         -> d.dimension.toDouble,
        "distanceMetric"    -> d.distanceMetric,
        "nonFilterableKeys" -> ujson.Arr.from(d.nonFilterableKeys.map(ujson.Str(_)))
      )
    )

  def createIndex(bucket: String, spec: VectorIndexSpec): Either[StorageError, Unit] =
    val d = IndexDescription(
      spec.indexName,
      spec.dataType,
      spec.dimension,
      spec.distanceMetric.wire,
      spec.nonFilterableKeys
    )
    delegate.description(bucket, spec.indexName) match
      case Some(existing) if existing == d => Right(())
      case Some(existing)                  =>
        Left(StorageError.Conflict(s"index ${spec.indexName}", s"exists as $existing"))
      case None =>
        for
          dir <- indexDir(bucket, spec.indexName)
          _   <- root.writeReplace(
            dir.resolve("index.json"),
            describe(d).getBytes(StandardCharsets.UTF_8)
          )
        yield delegate.createIndex(bucket, spec)

  private[local] def restoreAll(): Either[StorageError, Unit] =
    for
      top     <- root.resolve(Seq("vectors"))
      indexes <- root.files(top).map(_.filter(_.getFileName.toString == "index.json"))
      _       <- indexes.foldLeft[Either[StorageError, Unit]](Right(())) { (acc, f) =>
        acc.flatMap { _ =>
          root
            .io(s"decode $f") {
              val o      = ujson.read(Files.readAllBytes(f)).obj
              val bucket = f.getParent.getParent.getFileName.toString
              val spec   = VectorIndexSpec(
                o("indexName").str,
                SummaryKind.ResearcherProfile, // the kind is not part of a live index
                o("dataType").str,
                o("dimension").num.toInt,
                DistanceMetric
                  .fromWire(o("distanceMetric").str)
                  .fold(m => throw IllegalArgumentException(m), identity),
                o("nonFilterableKeys").arr.toVector.map(_.str)
              )
              delegate.createIndex(bucket, spec)
              (bucket, spec.indexName, f.getParent.resolve("v"))
            }
            .flatMap { (bucket, index, vdir) =>
              root.files(vdir).flatMap { vs =>
                vs.foldLeft[Either[StorageError, Unit]](Right(())) { (a, v) =>
                  a.flatMap(_ =>
                    root
                      .io(s"decode $v") {
                        val o = ujson.read(Files.readAllBytes(v)).obj
                        require(o("format").str == Format, "unknown vector format")
                        val data = FloatCodec
                          .decode(o("data").str)
                          .fold(m => throw IllegalArgumentException(m), identity)
                        val md = o("metadata").obj.toSeq
                          .map((k, x) =>
                            k -> MetaValue
                              .fromJson(x)
                              .fold(m => throw IllegalArgumentException(m), identity)
                          )
                          .toMap
                        (o("key").str, data, md)
                      }
                      .flatMap((k, d, md) => delegate.restore(bucket, index, k, d, md))
                  )
                }
              }
            }
        }
      }
    yield ()

  def getIndex(bucket: String, index: String): Either[StorageError, Option[IndexDescription]] =
    delegate.getIndex(bucket, index)

  def getVectors(
      bucket: String,
      index: String,
      keys: Vector[String],
      returnData: Boolean,
      returnMetadata: Boolean
  ): Either[StorageError, Vector[StoredVector]] =
    delegate.getVectors(bucket, index, keys, returnData, returnMetadata)

  def queryVectors(
      bucket: String,
      index: String,
      vector: Vector[Float],
      topK: Int,
      filter: Option[ujson.Value],
      returnMetadata: Boolean
  ): Either[StorageError, Vector[VectorMatch]] =
    delegate.queryVectors(bucket, index, vector, topK, filter, returnMetadata)

  def putVectors(
      bucket: String,
      index: String,
      vectors: Vector[PutVector]
  ): Either[StorageError, Unit] =
    for
      dir <- indexDir(bucket, index)
      _   <- delegate.putVectors(bucket, index, vectors)
      _   <- vectors.foldLeft[Either[StorageError, Unit]](Right(())) { (acc, v) =>
        acc.flatMap { _ =>
          val name = StableHash.sha256Hex(v.key.getBytes(StandardCharsets.UTF_8)) + ".json"
          val body = ujson.write(
            ujson.Obj(
              "format"   -> Format,
              "key"      -> v.key,
              "data"     -> FloatCodec.encode(v.data),
              "metadata" -> ujson.Obj.from(
                v.metadata.toSeq.sortBy(_._1).map((k, x) => k -> MetaValue.toJson(x))
              )
            )
          )
          root.writeReplace(dir.resolve("v").resolve(name), body.getBytes(StandardCharsets.UTF_8))
        }
      }
    yield ()

/**
 * The local stand-in bundle over one directory: objects (also the embedding cache and work
 * manifests), the key-value tables (RunLedger, ArtifactRegistry, active-run pointers), and the
 * vector indexes. Opening a directory again restores everything written before.
 */
final class LocalStandIn private (
    val root: Path,
    val objects: LocalObjectStore,
    val keyValues: LocalKeyValueStore,
    val vectors: LocalVectorStore
):
  /** Create the indexes of `settings` (the stand-in for Terraform; idempotent). */
  def ensureIndexes(settings: S3VectorsSettings): Either[StorageError, Unit] =
    VectorIndexSpecs
      .all(settings)
      .foldLeft[Either[StorageError, Unit]](Right(()))((acc, s) =>
        acc.flatMap(_ => vectors.createIndex(settings.vectorBucket, s))
      )

object LocalStandIn:
  val Marker: String = "scholarchain-local-standin-v1"

  /** The key schemas of the runtime tables under `names` (RunLedger, ArtifactRegistry, ...). */
  def runtimeSchemas(names: TableNames): Either[StorageError, Map[String, KeySchema]] =
    RuntimeTableSpecs.all.foldLeft[Either[StorageError, Map[String, KeySchema]]](Right(Map.empty)) {
      (acc, t) =>
        acc.flatMap(m =>
          names
            .physical(t.logical)
            .left
            .map(StorageError.Invalid(_))
            .map(p => m + (p -> t.keySchema))
        )
    }

  /** Open (or create) the stand-in under `dir`, restoring every stored object, item, and vector. */
  def open(dir: Path, schemas: Map[String, KeySchema]): Either[StorageError, LocalStandIn] =
    for
      root <- scala.util
        .Try(LocalRoot(dir))
        .toEither
        .left
        .map(e => StorageError.Invalid(s"local stand-in cannot open $dir: $e"))
      marker   <- root.resolve(Seq("STANDIN.txt"))
      existing <- root.read(marker)
      _        <- existing match
        case Some(b) if new String(b, StandardCharsets.UTF_8).trim == Marker => Right(())
        case Some(_) => Left(StorageError.Invalid(s"$marker is not a $Marker directory"))
        case None    => root.writeReplace(marker, (Marker + "\n").getBytes(StandardCharsets.UTF_8))
      kv = new LocalKeyValueStore(root, schemas)
      _ <- kv.restoreAll()
      vs = new LocalVectorStore(root)
      _ <- vs.restoreAll()
    yield new LocalStandIn(root.base, new LocalObjectStore(root), kv, vs)
