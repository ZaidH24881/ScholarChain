package scholarchain.storage

import java.nio.charset.StandardCharsets
import scholarchain.core.*
import scholarchain.core.config.VectorIndexes
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

// ---------------------------------------------------------------------------------------------
// S3 Vectors (work order 05, prompt item 4): index specifications, vector metadata, the filter
// compiler, the ports, and the semantic-context sidecar in ordinary S3. Limits cite the S rows of
// `docs/agent-runs/phase-07/service-limits.md`.
// ---------------------------------------------------------------------------------------------

/**
 * One vector index. Terraform (infra-engineer) creates it from this specification; storage only
 * verifies a live index against it ([[VectorIndexSpecs.verify]]), never creates or deletes one.
 * Name, dimension, distance metric, and non-filterable keys are immutable after creation (S6).
 */
final case class VectorIndexSpec(
    indexName: String,
    summaryKind: SummaryKind,
    dataType: String,
    dimension: Int,
    distanceMetric: DistanceMetric,
    nonFilterableKeys: Vector[String]
)

/** What `GetIndex` reports about a live index. */
final case class IndexDescription(
    indexName: String,
    dataType: String,
    dimension: Int,
    distanceMetric: String,
    nonFilterableKeys: Vector[String]
)

object VectorIndexSpecs:
  /** S1/S5: `float32` is the only data type. */
  val DataType: String = "float32"

  private val IndexName  = ServiceLimits.VectorIndexNamePattern.r
  private val BucketName = ServiceLimits.VectorBucketNamePattern.r

  /** Configured index name per summary kind (core `s3-vectors.indexes`). */
  def names(ix: VectorIndexes): Vector[(SummaryKind, String)] =
    Vector(
      SummaryKind.ResearcherProfile -> ix.researchers,
      SummaryKind.Community         -> ix.communities,
      SummaryKind.Work              -> ix.abstracts,
      SummaryKind.CollaborationPath -> ix.paths,
      SummaryKind.Topic             -> ix.topicInstitutions
    )

  def all(s: S3VectorsSettings): Vector[VectorIndexSpec] =
    names(s.indexes).map((k, n) =>
      VectorIndexSpec(
        n,
        k,
        DataType,
        s.dimension,
        s.distanceMetric,
        VectorMetadata.NonFilterableKeys
      )
    )

  def forKind(s: S3VectorsSettings, kind: SummaryKind): VectorIndexSpec =
    all(s).find(_.summaryKind == kind).get // every kind has an index

  /** S5/S6: 3 to 63 lower-case letters, digits, `-`, `.`; distinct per bucket. */
  def indexNameErrors(ix: VectorIndexes): Vector[String] =
    val ns = names(ix)
    ns.flatMap((k, n) =>
      Option.when(n == null || !IndexName.matches(n))(
        s"s3-vectors index '$n' (${k.wire}) must be 3 to 63 of a-z 0-9 - . (S5)"
      )
    ) ++ Option.when(ns.map(_._2).distinct.size != ns.size)("s3-vectors index names must differ")

  /** S6: 3 to 63 lower-case letters, digits, `-`. */
  def bucketNameErrors(b: String): Vector[String] =
    Option
      .when(b == null || !BucketName.matches(b))(
        s"s3-vectors.vector-bucket '$b' must be 3 to 63 of a-z 0-9 - (S6)"
      )
      .toVector

  def specErrors(s: VectorIndexSpec): Vector[String] =
    Vector(
      Option.when(!IndexName.matches(Option(s.indexName).getOrElse("")))(
        s"index name '${s.indexName}' violates S5"
      ),
      Option.when(s.dataType != DataType)(s"dataType must be $DataType (S1)"),
      Option.when(s.dimension < 1 || s.dimension > ServiceLimits.VectorMaxDimension)(
        s"dimension must be in [1, ${ServiceLimits.VectorMaxDimension}] (S1)"
      ),
      Option.when(s.nonFilterableKeys.size > ServiceLimits.VectorMaxNonFilterableKeys)(
        s"${s.nonFilterableKeys.size} non-filterable keys exceed ${ServiceLimits.VectorMaxNonFilterableKeys} (S1)"
      ),
      Option.when(
        s.nonFilterableKeys.exists(k =>
          k == null || k.isEmpty || k.length > ServiceLimits.VectorMetadataKeyMaxChars
        )
      )(
        s"non-filterable key names must be 1 to ${ServiceLimits.VectorMetadataKeyMaxChars} characters (S1)"
      ),
      Option.when(s.nonFilterableKeys.distinct.size != s.nonFilterableKeys.size)(
        "non-filterable keys repeat"
      )
    ).flatten

  /** Differences between a live index and its specification (empty when they agree). */
  def verify(spec: VectorIndexSpec, live: Option[IndexDescription]): Vector[String] =
    live match
      case None =>
        Vector(
          s"index '${spec.indexName}' does not exist (Terraform creates it; storage never does)"
        )
      case Some(d) =>
        Vector(
          Option.when(d.indexName != spec.indexName)(s"name is ${d.indexName}"),
          Option.when(d.dataType != spec.dataType)(
            s"dataType is ${d.dataType}, expected ${spec.dataType}"
          ),
          Option.when(d.dimension != spec.dimension)(
            s"dimension is ${d.dimension}, expected ${spec.dimension}"
          ),
          Option.when(d.distanceMetric != spec.distanceMetric.wire)(
            s"distance metric is ${d.distanceMetric}, expected ${spec.distanceMetric.wire}"
          ),
          Option.when(d.nonFilterableKeys.toSet != spec.nonFilterableKeys.toSet)(
            s"non-filterable keys are ${d.nonFilterableKeys.sorted.mkString(",")}, expected " +
              spec.nonFilterableKeys.sorted.mkString(",")
          )
        ).flatten.map(m => s"index '${spec.indexName}': $m")

/** A metadata value (S2: string, number, boolean, list). */
enum MetaValue:
  case Str(value: String)
  case Integer(value: Long)
  case Flag(value: Boolean)
  case StrList(values: Vector[String])

object MetaValue:
  def toJson(v: MetaValue): ujson.Value = v match
    case Str(s)      => ujson.Str(s)
    case Integer(n)  => ujson.Num(n.toDouble)
    case Flag(b)     => ujson.Bool(b)
    case StrList(xs) => ujson.Arr.from(xs.map(ujson.Str(_)))

  def fromJson(js: ujson.Value): Either[String, MetaValue] = js match
    case ujson.Str(s)                                  => Right(Str(s))
    case ujson.Num(d) if d.isWhole                     => Right(Integer(d.toLong))
    case ujson.Bool(b)                                 => Right(Flag(b))
    case ujson.Arr(xs) if xs.forall(_.strOpt.nonEmpty) => Right(StrList(xs.map(_.str).toVector))
    case other                                         => Left(s"unsupported metadata value $other")

  /** Compact JSON of a metadata object, keys in sorted order. */
  def json(m: Map[String, MetaValue]): String =
    ujson.write(ujson.Obj.from(m.toSeq.sortBy(_._1).map((k, v) => k -> toJson(v))))

/**
 * Metadata of one vector, format `vector-metadata-v1`.
 *
 * '''Filterable''' (S1: at most 2 KB per vector, checked against the configured bound):
 *   - `summaryKind` (S): the document type;
 *   - `subjectIds` (list of S): as in the summary;
 *   - `windowKey` (S), `windowStartYear`, `windowEndYear` (N): from the summary window, absent when
 *     the summary has none;
 *   - `templateVersion` (S);
 *   - derived compact fields: `researcherIds` (list of S; the profile's researcher, or the path's
 *     two endpoints), `communityId` (S, community summaries), `workId` (S, work summaries),
 *     `topicId` (S, topic summaries). Each is absent when the kind has none.
 *
 * '''Non-filterable''' (S1: at most 10 keys per index, fixed at index creation, S6):
 * `metadataVersion`, `contentHash` (of the embedded text), `textRef` (`s3://` URI of the
 * semantic-context document holding the text), `evidenceRef` (the same document's `#evidenceIds`),
 * `sidecarHash` (SHA-256 of that document), `embeddingModelId`, `embeddingModelVersion`.
 *
 * Long text and evidence lists never enter vector metadata; they stay in ordinary S3.
 */
final case class VectorMetadata(
    summaryKind: SummaryKind,
    subjectIds: Vector[String],
    window: Option[YearWindow],
    templateVersion: String,
    researcherIds: Vector[String],
    communityId: Option[String],
    workId: Option[String],
    topicId: Option[String],
    contentHash: String,
    textRef: String,
    evidenceRef: String,
    sidecarHash: String,
    embeddingModelId: String,
    embeddingModelVersion: String
):
  def embeddingModel: String = s"$embeddingModelId@$embeddingModelVersion"

object VectorMetadata:
  val Version: String = "vector-metadata-v1"

  /** The metadata fields the `S3_VECTORS` manifest names (`Export.VectorMetadataFields`). */
  val ManifestFields: Vector[String] =
    Vector(
      "summaryKind",
      "subjectIds",
      "windowKey",
      "windowStartYear",
      "windowEndYear",
      "templateVersion"
    )

  val DerivedFields: Vector[String]  = Vector("researcherIds", "communityId", "workId", "topicId")
  val FilterableKeys: Vector[String] = ManifestFields ++ DerivedFields
  val NonFilterableKeys: Vector[String] = Vector(
    "metadataVersion",
    "contentHash",
    "textRef",
    "evidenceRef",
    "sidecarHash",
    "embeddingModelId",
    "embeddingModelVersion"
  )

  /** The metadata of a validated summary whose document is at `sidecar`. */
  def of(
      s: SemanticSummary,
      sidecar: SidecarRef,
      modelId: String,
      modelVersion: String
  ): VectorMetadata =
    val only = s.subjectIds.headOption
    VectorMetadata(
      s.summaryKind,
      s.subjectIds,
      s.window,
      s.templateVersion,
      researcherIds = s.summaryKind match
        case SummaryKind.ResearcherProfile | SummaryKind.CollaborationPath => s.subjectIds
        case _                                                             => Vector.empty
      ,
      communityId = only.filter(_ => s.summaryKind == SummaryKind.Community),
      workId = only.filter(_ => s.summaryKind == SummaryKind.Work),
      topicId = only.filter(_ => s.summaryKind == SummaryKind.Topic),
      contentHash = s.contentHash,
      textRef = sidecar.uri,
      evidenceRef = sidecar.uri + "#evidenceIds",
      sidecarHash = sidecar.bodyHash,
      embeddingModelId = modelId,
      embeddingModelVersion = modelVersion
    )

  def filterable(m: VectorMetadata): Map[String, MetaValue] =
    import MetaValue.*
    val win = m.window.toVector.flatMap(w =>
      WindowKey
        .of(w)
        .toOption
        .toVector
        .flatMap(k =>
          Vector(
            "windowKey"       -> Str(k),
            "windowStartYear" -> Integer(w.startYear.toLong),
            "windowEndYear"   -> Integer(w.endYear.toLong)
          )
        )
    )
    (Vector(
      "summaryKind"     -> Str(m.summaryKind.wire),
      "subjectIds"      -> StrList(m.subjectIds),
      "templateVersion" -> Str(m.templateVersion)
    ) ++ win ++
      Option.when(m.researcherIds.nonEmpty)("researcherIds" -> StrList(m.researcherIds)) ++
      m.communityId.map("communityId" -> Str(_)) ++
      m.workId.map("workId" -> Str(_)) ++
      m.topicId.map("topicId" -> Str(_))).toMap

  def nonFilterable(m: VectorMetadata): Map[String, MetaValue] =
    import MetaValue.Str
    Map(
      "metadataVersion"       -> Str(Version),
      "contentHash"           -> Str(m.contentHash),
      "textRef"               -> Str(m.textRef),
      "evidenceRef"           -> Str(m.evidenceRef),
      "sidecarHash"           -> Str(m.sidecarHash),
      "embeddingModelId"      -> Str(m.embeddingModelId),
      "embeddingModelVersion" -> Str(m.embeddingModelVersion)
    )

  def toMap(m: VectorMetadata): Map[String, MetaValue] = filterable(m) ++ nonFilterable(m)

  /**
   * Encoded size of the filterable metadata: the UTF-8 bytes of its compact JSON. S1 gives the 2 KB
   * bound but not the service's byte accounting, so this estimate counts key names, quotes, and
   * separators too, which can only over-count.
   */
  def filterableBytes(m: VectorMetadata): Int =
    MetaValue.json(filterable(m)).getBytes(StandardCharsets.UTF_8).length

  /** Strict decoding: every required key, no unknown key, the right types, consistent window. */
  def fromMap(map: Map[String, MetaValue]): Either[String, VectorMetadata] =
    import MetaValue.*
    val known                                  = (FilterableKeys ++ NonFilterableKeys).toSet
    val unknown                                = map.keySet -- known
    def str(k: String): Either[String, String] = map.get(k) match
      case Some(Str(s)) => Right(s)
      case Some(v)      => Left(s"metadata '$k' must be a string, was $v")
      case None         => Left(s"metadata '$k' is missing")
    def optStr(k: String): Either[String, Option[String]] =
      if map.contains(k) then str(k).map(Some(_)) else Right(None)
    def list(k: String, required: Boolean): Either[String, Vector[String]] = map.get(k) match
      case Some(StrList(xs)) => Right(xs)
      case Some(v)           => Left(s"metadata '$k' must be a list of strings, was $v")
      case None => if required then Left(s"metadata '$k' is missing") else Right(Vector.empty)
    def optInt(k: String): Either[String, Option[Long]] = map.get(k) match
      case Some(Integer(n)) => Right(Some(n))
      case Some(v)          => Left(s"metadata '$k' must be an integer, was $v")
      case None             => Right(None)
    for
      _ <- Either.cond(
        unknown.isEmpty,
        (),
        s"unknown metadata ${unknown.toSeq.sorted.mkString(", ")}"
      )
      version <- str("metadataVersion")
      _       <- Either.cond(version == Version, (), s"unsupported metadata version '$version'")
      kind    <- str("summaryKind").flatMap(k =>
        SummaryKind.values.find(_.wire == k).toRight(s"unknown summaryKind '$k'")
      )
      subjects <- list("subjectIds", required = true)
      key      <- optStr("windowKey")
      start    <- optInt("windowStartYear")
      end      <- optInt("windowEndYear")
      window   <- (key, start, end) match
        case (None, None, None)          => Right(None)
        case (Some(k), Some(s), Some(e)) =>
          WindowKey
            .parse(k)
            .filterOrElse(
              w => w.startYear == s && w.endYear == e,
              s"windowKey $k disagrees with $s-$e"
            )
            .map(Some(_))
        case _ => Left("windowKey, windowStartYear, and windowEndYear are present together")
      template <- str("templateVersion")
      rids     <- list("researcherIds", required = false)
      cid      <- optStr("communityId")
      wid      <- optStr("workId")
      tid      <- optStr("topicId")
      hash     <- str("contentHash")
      _        <- Either.cond(StableHash.isContentHash(hash), (), s"malformed contentHash '$hash'")
      text     <- str("textRef")
      ev       <- str("evidenceRef")
      side     <- str("sidecarHash")
      _        <- Either.cond(StableHash.isContentHash(side), (), s"malformed sidecarHash '$side'")
      mid      <- str("embeddingModelId")
      mv       <- str("embeddingModelVersion")
    yield VectorMetadata(
      kind,
      subjects,
      window,
      template,
      rids,
      cid,
      wid,
      tid,
      hash,
      text,
      ev,
      side,
      mid,
      mv
    )

/** A vector to write. */
final case class PutVector(key: String, data: Vector[Float], metadata: Map[String, MetaValue])

/** A stored vector as `GetVectors` returns it (data and metadata only when asked for). */
final case class StoredVector(
    key: String,
    data: Option[Vector[Float]],
    metadata: Option[Map[String, MetaValue]]
)

/** One `QueryVectors` result. */
final case class VectorMatch(
    key: String,
    distance: Option[Double],
    metadata: Option[Map[String, MetaValue]]
)

/**
 * Read side of S3 Vectors: `s3vectors:GetIndex`, `GetVectors`, `QueryVectors` (S7). The runtime
 * gets this port only. Single attempt per call; never throws.
 */
trait VectorReader:
  def getIndex(bucket: String, index: String): Either[StorageError, Option[IndexDescription]]

  /** At most 100 keys (S1); unknown keys are absent from the result. */
  def getVectors(
      bucket: String,
      index: String,
      keys: Vector[String],
      returnData: Boolean,
      returnMetadata: Boolean
  ): Either[StorageError, Vector[StoredVector]]

  /**
   * `filter` is the S2 filter JSON. With a filter or `returnMetadata`, IAM needs `GetVectors` too
   * (S7).
   */
  def queryVectors(
      bucket: String,
      index: String,
      vector: Vector[Float],
      topK: Int,
      filter: Option[ujson.Value],
      returnMetadata: Boolean
  ): Either[StorageError, Vector[VectorMatch]]

/** Write side (loader only): `s3vectors:PutVectors` of 1 to 500 vectors (S1, S3). */
trait VectorWriter:
  def putVectors(
      bucket: String,
      index: String,
      vectors: Vector[PutVector]
  ): Either[StorageError, Unit]

/**
 * Deletion of exactly the vectors an `AwsLive` test wrote (at most 500 keys, S1). Never used by
 * runtime.
 */
trait VectorCleanup:
  def deleteVectors(bucket: String, index: String, keys: Vector[String]): Either[StorageError, Unit]

/**
 * The embedding port: text in, a `float32` vector of `dimension` values out, from the model
 * `modelId` at `modelVersion` (configuration). The real adapter (a model call) is a rag-engineer
 * concern in a later work order; tests use [[fake.DeterministicEmbedder]]. Single attempt per call.
 */
trait EmbeddingPort:
  def modelId: String
  def modelVersion: String
  def embed(text: String): Either[StorageError, Vector[Float]]

/** Vector checks of S4: dimension, finite values, and (cosine) not all zeros. */
object VectorChecks:
  def errors(v: Vector[Float], dimension: Int, metric: DistanceMetric): Option[String] =
    if v.size != dimension then
      Some(s"vector has ${v.size} values; the index dimension is $dimension")
    else if v.exists(f => f.isNaN || f.isInfinite) then Some("vector holds NaN or Infinity (S4)")
    else if metric == DistanceMetric.Cosine && v.forall(_ == 0f) then
      Some("an all-zero vector is invalid for the cosine metric (S4)")
    else None

// ---------------------------------------------------------------------------------------------
// Filters
// ---------------------------------------------------------------------------------------------

/**
 * A typed vector filter, compiled to the S2 filter JSON by [[VectorFilterCompiler]].
 *
 * Supported: researcher (`researcherIds`, `$eq` matches any element of a list, S2), subject,
 * community (`communityId`, community summaries), work, topic (`topicId`, topic summaries),
 * document type (`summaryKind`), window (`windowKey` exact, or `windowStartYear`/`windowEndYear`
 * with `$gte`/`$lte`), and template version. Unsupported today, because [[SemanticSummary]] does
 * not carry the field (owner who could add it: domain-engineer for the record field, then
 * spark-engineer for the export): topic on non-topic summaries, institution, and source dataset.
 */
enum VectorFilter:
  case Researcher(id: String)
  case AnyResearcher(ids: Vector[String])
  case Subject(id: String)
  case Community(id: String)
  case Work(id: String)
  case Topic(id: String)
  case DocumentTypes(kinds: Vector[SummaryKind])
  case WindowIs(window: YearWindow)

  /** Summaries whose window lies inside `window`. */
  case WindowWithin(window: YearWindow)

  /** Summaries whose window overlaps `window`. */
  case WindowOverlaps(window: YearWindow)
  case TemplateVersion(version: String)
  case Institution(id: String)
  case SourceDataset(dataset: String)
  case All(filters: Vector[VectorFilter])
  case AnyOf(filters: Vector[VectorFilter])

/** A compiled filter and its constraint count (S2: each evaluated value counts once). */
final case class CompiledFilter(json: ujson.Value, constraints: Int)

final class VectorFilterCompiler(maxInValues: Int, maxConstraints: Int):
  import VectorFilter.*

  private def eq(k: String, v: ujson.Value) =
    CompiledFilter(ujson.Obj(k -> ujson.Obj("$eq" -> v)), 1)
  private def op(k: String, o: String, n: Int) =
    CompiledFilter(ujson.Obj(k -> ujson.Obj(o -> ujson.Num(n.toDouble))), 1)

  private def token(what: String, s: String): Either[String, String] =
    Either.cond(s != null && s.trim.nonEmpty && s.length <= 1024, s, s"$what must be non-blank")

  private def group(o: String, fs: Vector[VectorFilter]): Either[String, CompiledFilter] =
    if fs.isEmpty then Left(s"$o needs at least one filter")
    else if fs.size > maxInValues then
      Left(s"$o of ${fs.size} filters exceeds s3-vectors.max-in-values $maxInValues")
    else
      fs.foldLeft[Either[String, Vector[CompiledFilter]]](Right(Vector.empty))((acc, f) =>
        acc.flatMap(v => one(f).map(v :+ _))
      ).map(cs =>
        CompiledFilter(ujson.Obj(o -> ujson.Arr.from(cs.map(_.json))), cs.map(_.constraints).sum)
      )

  private def window(w: YearWindow): Either[String, YearWindow] = WindowKey.windowError(w).toLeft(w)

  private def one(f: VectorFilter): Either[String, CompiledFilter] = f match
    case Researcher(id)     => token("researcher", id).map(i => eq("researcherIds", ujson.Str(i)))
    case AnyResearcher(ids) =>
      if ids.isEmpty then Left("AnyResearcher needs at least one researcher")
      else if ids.size > maxInValues then
        Left(s"${ids.size} researchers exceed s3-vectors.max-in-values $maxInValues")
      else group("$or", ids.map(Researcher(_)))
    case Subject(id)          => token("subject", id).map(i => eq("subjectIds", ujson.Str(i)))
    case Community(id)        => token("community", id).map(i => eq("communityId", ujson.Str(i)))
    case Work(id)             => token("work", id).map(i => eq("workId", ujson.Str(i)))
    case Topic(id)            => token("topic", id).map(i => eq("topicId", ujson.Str(i)))
    case DocumentTypes(kinds) =>
      if kinds.isEmpty then Left("DocumentTypes needs at least one kind")
      else if kinds.size > maxInValues then
        Left(s"${kinds.size} document types exceed s3-vectors.max-in-values $maxInValues")
      else
        Right(
          CompiledFilter(
            ujson.Obj(
              "summaryKind" -> ujson.Obj(
                "$in" -> ujson.Arr.from(kinds.distinct.map(k => ujson.Str(k.wire)))
              )
            ),
            kinds.distinct.size
          )
        )
    case WindowIs(w)     => window(w).flatMap(WindowKey.of).map(k => eq("windowKey", ujson.Str(k)))
    case WindowWithin(w) =>
      window(w).map(x =>
        CompiledFilter(
          ujson.Obj(
            "$and" -> ujson.Arr(
              op("windowStartYear", "$gte", x.startYear).json,
              op("windowEndYear", "$lte", x.endYear).json
            )
          ),
          2
        )
      )
    case WindowOverlaps(w) =>
      window(w).map(x =>
        CompiledFilter(
          ujson.Obj(
            "$and" -> ujson.Arr(
              op("windowStartYear", "$lte", x.endYear).json,
              op("windowEndYear", "$gte", x.startYear).json
            )
          ),
          2
        )
      )
    case TemplateVersion(v) =>
      token("template version", v).map(x => eq("templateVersion", ujson.Str(x)))
    case Institution(_) =>
      Left(
        "institution filters are not supported: SemanticSummary carries no institution field " +
          "(domain-engineer, then spark-engineer)"
      )
    case SourceDataset(_) =>
      Left(
        "source dataset filters are not supported: SemanticSummary carries no source dataset field " +
          "(domain-engineer, then spark-engineer)"
      )
    case All(fs)   => group("$and", fs)
    case AnyOf(fs) => group("$or", fs)

  def compile(f: VectorFilter): Either[String, CompiledFilter] =
    one(f).filterOrElse(
      _.constraints <= maxConstraints,
      s"filter exceeds s3-vectors.max-filter-constraints $maxConstraints (S1, S2)"
    )

// ---------------------------------------------------------------------------------------------
// Semantic-context sidecar in ordinary S3
// ---------------------------------------------------------------------------------------------

/**
 * The document behind a vector, format `semantic-context-v1`: the summary's text and evidence IDs.
 * It holds no run-specific field, so the same text and evidence give the same bytes in every run;
 * its SHA-256 is the object's file name, so a stored pointer always resolves to the exact text the
 * vector was embedded from.
 */
@allowUnknownKeys(false)
final case class SemanticContextDocument(
    format: String,
    summaryId: String,
    summaryKind: SummaryKind,
    subjectIds: Vector[String],
    contentHash: String,
    text: String,
    evidenceIds: Vector[String]
)

object SemanticContextDocument:
  val Format: String                        = "semantic-context-v1"
  given ReadWriter[SemanticContextDocument] = macroRW

/** The `s3://` URI and body hash of one stored document. */
final case class SidecarRef(uri: String, bodyHash: String)

/**
 * Semantic-context documents, written once through [[WriteOnceObjects]] (`If-None-Match: *`, G1).
 * Key: `<semantic-context prefix>semantic-summaries/<kind>/snapshot=<s>/run_id=<r>/sha256-<body
 * hash>.json`, with the summary's provenance snapshot and run. Source reference: `SCHOLARCHAIN`,
 * snapshot, source record ID = the summary ID, run ID.
 */
final class SemanticContextStore(objects: WriteOnceObjects, s3: S3Settings):
  val Product: String = "semantic-summaries"

  def kindSegment(k: SummaryKind): String =
    k.wire.toLowerCase(java.util.Locale.ROOT).replace('_', '-')

  def document(s: SemanticSummary): SemanticContextDocument =
    SemanticContextDocument(
      SemanticContextDocument.Format,
      s.summaryId,
      s.summaryKind,
      s.subjectIds,
      s.contentHash,
      s.text,
      s.evidenceIds
    )

  def body(s: SemanticSummary): Array[Byte] =
    Json.encode(document(s)).getBytes(StandardCharsets.UTF_8)

  private def key(s: SemanticSummary, bodyHash: String): Either[String, ObjectKey] =
    ObjectKey
      .contentFileName(bodyHash, "json")
      .map(f =>
        ObjectKey(
          S3Area.SemanticContext,
          s"$Product/${kindSegment(s.summaryKind)}",
          s.provenance.snapshot,
          s.provenance.runId,
          f
        )
      )

  /** The reference the document of `s` has (pure; nothing is written). */
  def refFor(s: SemanticSummary): Either[String, SidecarRef] =
    val hash = StableHash.contentHash(body(s))
    for
      k   <- key(s, hash)
      loc <- ObjectKey.resolve(s3, k)
    yield SidecarRef(s"s3://${loc._1}/${loc._2}", hash)

  def put(s: SemanticSummary): Either[StorageError, SidecarRef] =
    val bytes = body(s)
    val hash  = StableHash.contentHash(bytes)
    for
      k <- key(s, hash).left.map(StorageError.Invalid(_))
      _ <- objects.put(
        k,
        bytes,
        SourceRef(SourceType.ScholarChain, s.provenance.snapshot, s.summaryId, s.provenance.runId)
      )
      ref <- refFor(s).left.map(StorageError.Invalid(_))
    yield ref

  /**
   * One bounded read: parse the URI, read and verify the object, check its name and text hashes.
   */
  def read(uri: String): Either[StorageError, SemanticContextDocument] =
    val loc    = s3.location(S3Area.SemanticContext)
    val prefix = s"s3://${loc.bucket}/"
    for
      full <- Option(uri)
        .map(_.takeWhile(_ != '#'))
        .filter(_.startsWith(prefix))
        .map(_.drop(prefix.length))
        .toRight(StorageError.Invalid(s"'$uri' is not in the semantic-context bucket"))
      k   <- ObjectKey.parse(s3, S3Area.SemanticContext, full).left.map(StorageError.Invalid(_))
      got <- objects.read(k).flatMap(_.toRight(StorageError.NotFound(Service.S3, "NoSuchKey", uri)))
      _   <- Either.cond(
        ObjectKey.contentFileName(got.contentHash, "json").contains(k.fileName),
        (),
        StorageError.Invalid(s"'$uri' is not named by its body hash ${got.contentHash}")
      )
      doc <- Json
        .decode[SemanticContextDocument](new String(got.bytes, StandardCharsets.UTF_8))
        .left
        .map(m => StorageError.Invalid(s"'$uri' does not decode: $m"))
      _ <- Either.cond(
        doc.format == SemanticContextDocument.Format && StableHash.contentHash(
          doc.text
        ) == doc.contentHash,
        (),
        StorageError.Invalid(s"'$uri' has an unknown format or a text hash mismatch")
      )
    yield doc
