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
 * Metadata of one vector, format `vector-metadata-v2` (Phase 8, work order 03).
 *
 * '''Filterable''' (S1: at most 2 KB per vector, checked against the configured bound; every list
 * holds at most `s3-vectors.max-metadata-list-values` values):
 *   - `summaryKind` (S): the document type;
 *   - `subjectIds` (list of S): as in the summary;
 *   - `windowKey` (S), `windowStartYear`, `windowEndYear` (N): from the summary window; absent for
 *     `WORK` and `TOPIC` summaries, which carry no window;
 *   - `templateVersion` (S);
 *   - `researcherIds` (list of S, absent when empty): the profile's researcher or the path's two
 *     endpoints; for `WORK` and `COMMUNITY` summaries the evidence IDs that are researcher IDs (the
 *     work's listed authors, the community's listed members); empty for `TOPIC`;
 *   - `communityId` (S): the community of a `COMMUNITY` summary, or the community evidence ID of a
 *     researcher profile; absent otherwise;
 *   - `workId` (S, `WORK` summaries), `topicId` (S, `TOPIC` summaries): absent for other kinds;
 *   - `topicIds` (list of S, absent when empty): the `TOPIC` summary's subject, or the evidence IDs
 *     that are topic IDs ([[VectorMetadata.TopicIdPattern]]);
 *   - `institutionIds` (list of S, '''always empty, so always absent'''): `SemanticSummary` carries
 *     no institution field (Phase 7 carry-over; domain-engineer, then spark-engineer), so no
 *     institution ID is invented. The key is reserved so a later run can fill it without a schema
 *     change;
 *   - `sourceDataset` (S): the summary's `provenance.sourceDataset` (`SCHOLARCHAIN` for every
 *     derived summary; the underlying datasets are reached through the evidence IDs);
 *   - `embeddingProvider`, `embeddingModelId`, `embeddingModelVersion` (S), `embeddingDimension`
 *     (N), `embeddingInputType` (S): the model identity, filterable so a query can require the
 *     model its query vector came from (vectors of different models are never comparable);
 *   - `runId` (S, Phase 8): the run stamp, the `provenance.runId` of the load manifest whose load
 *     last wrote or re-stamped the vector. [[VectorSearch]] always adds `runId = <active run>` to
 *     the query filter, so vectors of other runs are never returned. Always present.
 *
 * '''Non-filterable''' (S1: at most 10 keys per index, fixed at index creation, S6; 6 used, 4
 * spare): `metadataVersion`, `vectorKey` (the vector's key, the summary ID), `contentHash` (of the
 * embedded text), `textRef` (`s3://` URI of the semantic-context document holding the text),
 * `evidenceRef` (the same document's `#evidenceIds`), `sidecarHash` (SHA-256 of that document).
 *
 * '''Empty lists are never written''' (P15-R18; that `PutVectors` refuses them is inferred from
 * load attempt 01, not documented). An absent list key and a stored `[]` (written before that
 * ruling, in the baked data) both decode to an empty list, so the two forms compare as equal and
 * need no rewrite and no new version.
 *
 * Total keys per vector: at most 25 (S1: 50). Long text and evidence lists never enter vector
 * metadata; they stay in ordinary S3.
 */
final case class VectorMetadata(
    vectorKey: String,
    summaryKind: SummaryKind,
    subjectIds: Vector[String],
    window: Option[YearWindow],
    templateVersion: String,
    researcherIds: Vector[String],
    communityId: Option[String],
    workId: Option[String],
    topicId: Option[String],
    topicIds: Vector[String],
    institutionIds: Vector[String],
    sourceDataset: String,
    contentHash: String,
    textRef: String,
    evidenceRef: String,
    sidecarHash: String,
    embeddingProvider: String,
    embeddingModelId: String,
    embeddingModelVersion: String,
    embeddingDimension: Int,
    embeddingInputType: EmbeddingInputType,
    runId: String
):
  /** The model identity and input type, compared to decide whether stored data can be reused. */
  def embeddingModel: String =
    s"$embeddingProvider/$embeddingModelId@$embeddingModelVersion/$embeddingDimension/${embeddingInputType.wire}"

  /** The cache key of the embedded text (same content hash, model, and input type). */
  def cacheKey: EmbeddingCacheKey =
    EmbeddingCacheKey(
      contentHash,
      EmbeddingModel(
        embeddingProvider,
        embeddingModelId,
        embeddingModelVersion,
        embeddingDimension
      ),
      embeddingInputType
    )

object VectorMetadata:
  val Version: String = "vector-metadata-v2"

  /** The filterable run-stamp key. */
  val RunIdKey: String = "runId"

  /**
   * Topic IDs among evidence IDs. Topics come only from OpenAlex (`openalex:T<digits>`, the
   * `OpenAlexNormalizer` of hadoop-engineer and the `WorkTopicLink` contract); researcher, work,
   * and venue IDs never match this shape.
   */
  val TopicIdPattern: scala.util.matching.Regex = "^openalex:T[0-9]+$".r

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

  val DerivedFields: Vector[String] = Vector(
    "researcherIds",
    "communityId",
    "workId",
    "topicId",
    "topicIds",
    "institutionIds",
    "sourceDataset"
  )
  val ModelFields: Vector[String] = Vector(
    "embeddingProvider",
    "embeddingModelId",
    "embeddingModelVersion",
    "embeddingDimension",
    "embeddingInputType"
  )
  val LoadFields: Vector[String]     = Vector(RunIdKey)
  val FilterableKeys: Vector[String] = ManifestFields ++ DerivedFields ++ ModelFields ++ LoadFields
  val NonFilterableKeys: Vector[String] = Vector(
    "metadataVersion",
    "vectorKey",
    "contentHash",
    "textRef",
    "evidenceRef",
    "sidecarHash"
  )

  /** List keys that are written only when the list holds a value. */
  val OptionalListKeys: Vector[String] = Vector("researcherIds", "topicIds", "institutionIds")

  /** Keys every vector carries, of every kind (the optional ones are listed in the class doc). */
  val AlwaysPresentKeys: Vector[String] =
    (FilterableKeys ++ NonFilterableKeys).filterNot(
      Set("windowKey", "windowStartYear", "windowEndYear", "communityId", "workId", "topicId") ++
        OptionalListKeys
    )

  /** The researcher IDs among `ids`, distinct, in order. */
  private def researchersIn(ids: Vector[String]): Vector[String] =
    ids.filter(i => ResearcherId.validate(i).isRight).distinct

  /**
   * The metadata of a validated summary whose document is at `sidecar`, embedded by `model` as
   * `inputType`, loaded by run `runId`.
   */
  def of(
      s: SemanticSummary,
      sidecar: SidecarRef,
      model: EmbeddingModel,
      inputType: EmbeddingInputType,
      runId: String
  ): VectorMetadata =
    val only = s.subjectIds.headOption
    val ev   = s.evidenceIds
    VectorMetadata(
      s.summaryId,
      s.summaryKind,
      s.subjectIds,
      s.window,
      s.templateVersion,
      researcherIds = s.summaryKind match
        case SummaryKind.ResearcherProfile | SummaryKind.CollaborationPath => s.subjectIds
        case SummaryKind.Work | SummaryKind.Community                      => researchersIn(ev)
        case SummaryKind.Topic                                             => Vector.empty
      ,
      communityId = s.summaryKind match
        case SummaryKind.Community         => only
        case SummaryKind.ResearcherProfile => ev.find(i => CommunityId.validate(i).isRight)
        case _                             => None
      ,
      workId = only.filter(_ => s.summaryKind == SummaryKind.Work),
      topicId = only.filter(_ => s.summaryKind == SummaryKind.Topic),
      topicIds =
        if s.summaryKind == SummaryKind.Topic then s.subjectIds
        else ev.filter(TopicIdPattern.matches).distinct,
      institutionIds = Vector.empty,
      sourceDataset = s.provenance.sourceDataset.wire,
      contentHash = s.contentHash,
      textRef = sidecar.uri,
      evidenceRef = sidecar.uri + "#evidenceIds",
      sidecarHash = sidecar.bodyHash,
      embeddingProvider = model.provider,
      embeddingModelId = model.modelId,
      embeddingModelVersion = model.modelVersion,
      embeddingDimension = model.outputDimension,
      embeddingInputType = inputType,
      runId = runId
    )

  /** The longest list of the filterable metadata. */
  def longestList(m: VectorMetadata): Int =
    Vector(m.subjectIds, m.researcherIds, m.topicIds, m.institutionIds).map(_.size).max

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
    // an empty list is never written (P15-R18)
    val lists = OptionalListKeys
      .zip(Vector(m.researcherIds, m.topicIds, m.institutionIds))
      .collect { case (k, ids) if ids.nonEmpty => k -> StrList(ids) }
    (Vector(
      "summaryKind"           -> Str(m.summaryKind.wire),
      "subjectIds"            -> StrList(m.subjectIds),
      "templateVersion"       -> Str(m.templateVersion),
      "sourceDataset"         -> Str(m.sourceDataset),
      "embeddingProvider"     -> Str(m.embeddingProvider),
      "embeddingModelId"      -> Str(m.embeddingModelId),
      "embeddingModelVersion" -> Str(m.embeddingModelVersion),
      "embeddingDimension"    -> Integer(m.embeddingDimension.toLong),
      "embeddingInputType"    -> Str(m.embeddingInputType.wire),
      RunIdKey                -> Str(m.runId)
    ) ++ win ++ lists ++
      m.communityId.map("communityId" -> Str(_)) ++
      m.workId.map("workId" -> Str(_)) ++
      m.topicId.map("topicId" -> Str(_))).toMap

  def nonFilterable(m: VectorMetadata): Map[String, MetaValue] =
    import MetaValue.Str
    Map(
      "metadataVersion" -> Str(Version),
      "vectorKey"       -> Str(m.vectorKey),
      "contentHash"     -> Str(m.contentHash),
      "textRef"         -> Str(m.textRef),
      "evidenceRef"     -> Str(m.evidenceRef),
      "sidecarHash"     -> Str(m.sidecarHash)
    )

  def toMap(m: VectorMetadata): Map[String, MetaValue] = filterable(m) ++ nonFilterable(m)

  /**
   * Encoded size of the filterable metadata: the UTF-8 bytes of its compact JSON. S1 gives the 2 KB
   * bound but not the service's byte accounting, so this estimate counts key names, quotes, and
   * separators too, which can only over-count.
   */
  def filterableBytes(m: VectorMetadata): Int =
    MetaValue.json(filterable(m)).getBytes(StandardCharsets.UTF_8).length

  /**
   * Strict decoding: every required key, no unknown key, the right types, consistent window. An
   * absent [[OptionalListKeys]] key is an empty list, as is a stored `[]`. An empty `researcherIds`
   * of a profile or path, or an empty `topicIds` of a topic, is refused: [[of]] never builds one.
   */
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
      vkey     <- str("vectorKey")
      rids     <- list("researcherIds", required = false)
      cid      <- optStr("communityId")
      wid      <- optStr("workId")
      tid      <- optStr("topicId")
      tids     <- list("topicIds", required = false)
      iids     <- list("institutionIds", required = false)
      ds       <- str("sourceDataset")
      hash     <- str("contentHash")
      _        <- Either.cond(StableHash.isContentHash(hash), (), s"malformed contentHash '$hash'")
      text     <- str("textRef")
      ev       <- str("evidenceRef")
      side     <- str("sidecarHash")
      _        <- Either.cond(StableHash.isContentHash(side), (), s"malformed sidecarHash '$side'")
      prov     <- str("embeddingProvider")
      mid      <- str("embeddingModelId")
      mv       <- str("embeddingModelVersion")
      dim      <- optInt("embeddingDimension").flatMap(
        _.filter(d => d >= 1 && d <= ServiceLimits.VectorMaxDimension)
          .map(_.toInt)
          .toRight("metadata 'embeddingDimension' is missing or out of range")
      )
      it  <- str("embeddingInputType").flatMap(EmbeddingInputType.fromWire)
      run <- str(RunIdKey).flatMap(RunId.validate)
      // what `of` guarantees: these lists are the subjects of the kind, never empty (P15-5-1)
      _ <- kind match
        case SummaryKind.ResearcherProfile | SummaryKind.CollaborationPath if rids.isEmpty =>
          Left(s"metadata 'researcherIds' of a ${kind.wire} vector must not be empty")
        case SummaryKind.Topic if tids.isEmpty =>
          Left(s"metadata 'topicIds' of a ${kind.wire} vector must not be empty")
        case _ => Right(())
    yield VectorMetadata(
      vkey,
      kind,
      subjects,
      window,
      template,
      rids,
      cid,
      wid,
      tid,
      tids,
      iids,
      ds,
      hash,
      text,
      ev,
      side,
      prov,
      mid,
      mv,
      dim,
      it,
      run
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
 * Upper-bound estimate of the JSON `PutVectors` request (Phase 7 review minor 6: the request is
 * JSON, not 4 bytes per float). The SDK renders each `float32` value as a JSON number; the longest
 * decimal form of a float widened to a double (`Double.toString`, for example
 * `-1.1754943508222875E-38`) has 23 characters, so each value counts 24 bytes with its separator.
 * Strings count their JSON-escaped UTF-8 length. Over-counting can only split a batch earlier,
 * never send one over the 20 MiB bound (S1). At 1,024 dimensions a vector counts about 24.6 KB, so
 * 500 vectors (S1) count about 12.3 MB.
 */
object PutVectorsRequestSize:
  val BytesPerValue: Long = 24L

  private def jsonString(s: String): Long =
    ujson.write(ujson.Str(s)).getBytes(StandardCharsets.UTF_8).length.toLong

  /** `{"vectorBucketName":"<b>","indexName":"<i>","vectors":[]}` */
  def envelope(bucket: String, index: String): Long =
    jsonString(bucket) + jsonString(index) + 48L

  /** `{"key":"<k>","data":{"float32":[...]},"metadata":{...}},` */
  def vector(v: PutVector): Long =
    jsonString(v.key) + BytesPerValue * v.data.size +
      MetaValue.json(v.metadata).getBytes(StandardCharsets.UTF_8).length.toLong + 48L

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
 * community (`communityId`), work, topic (`topicIds`: the topic summary's subject, or topic
 * evidence IDs), document type (`summaryKind`), window (`windowKey` exact, or
 * `windowStartYear`/`windowEndYear` with `$gte`/`$lte`), template version, source dataset
 * (`sourceDataset`), and embedding model (`embeddingModelId`). Unsupported: institution, because
 * [[SemanticSummary]] carries no institution field and `institutionIds` is always empty (owner who
 * could add it: domain-engineer for the record field, then spark-engineer for the export).
 *
 * There is deliberately no run filter: the run is never the caller's choice. [[VectorSearch]] adds
 * the active run ([[VectorFilterCompiler.scoped]]).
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
  case EmbeddingModelIs(modelId: String)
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
    case Topic(id)            => token("topic", id).map(i => eq("topicIds", ujson.Str(i)))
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
        "institution filters are not supported: SemanticSummary carries no institution field, " +
          "so institutionIds is always empty (domain-engineer, then spark-engineer)"
      )
    case SourceDataset(d) => token("source dataset", d).map(x => eq("sourceDataset", ujson.Str(x)))
    case EmbeddingModelIs(m) =>
      token("embedding model", m).map(x => eq("embeddingModelId", ujson.Str(x)))
    case All(fs)   => group("$and", fs)
    case AnyOf(fs) => group("$or", fs)

  def compile(f: VectorFilter): Either[String, CompiledFilter] =
    one(f).filterOrElse(
      _.constraints <= maxConstraints,
      s"filter exceeds s3-vectors.max-filter-constraints $maxConstraints (S1, S2)"
    )

  /**
   * The filter a query actually sends: `{"$and": [{"runId": {"$eq": <run>}}, <caller>]}`, or only
   * the run clause without a caller filter. The run clause is a top-level conjunct, so nothing the
   * caller writes (a clause naming another `runId`, a `$or` around anything) can widen the result
   * beyond the active run or remove the run clause: a conjunction only narrows. The run clause
   * counts as one constraint against `maxConstraints`.
   */
  def scoped(runId: String, caller: Option[CompiledFilter]): Either[String, CompiledFilter] =
    val runClause = eq(VectorMetadata.RunIdKey, ujson.Str(runId))
    for
      run <- RunId.validate(runId)
      out <- caller match
        case None    => Right(runClause)
        case Some(c) =>
          Right(
            CompiledFilter(
              ujson.Obj("$and" -> ujson.Arr(runClause.json, c.json)),
              c.constraints + runClause.constraints
            )
          )
      _ <- Either.cond(
        out.constraints <= maxConstraints,
        (),
        s"filter with the run clause exceeds s3-vectors.max-filter-constraints $maxConstraints (S1, S2)"
      )
    yield out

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
