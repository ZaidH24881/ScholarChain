package scholarchain.core.config

import scholarchain.core.{QueryBounds, YearWindow}

/**
 * Typed ScholarChain configuration. Values come only from `ConfigLoader` (environment variables, an
 * optional external HOCON file, and the packaged `scholarchain-reference.conf`). No field has a
 * Scala default. No field holds a secret value: `SecretsConfig` carries Secrets Manager ARNs only.
 *
 * The Hadoop stage settings are deliberately not part of this record: services and rag load it
 * without a `hadoop` section (`docs/agent-runs/phase-04/rulings-04.md` item 3). A Hadoop job loads
 * its settings with `ConfigLoader.loadHadoop`, the only entry point that reads the `hadoop`
 * section. Entity-resolution tools that need only their own section use
 * `ConfigLoader.loadEntityResolution`, which needs no cloud key.
 */
final case class ScholarChainConfig(
    configVersion: Int,
    application: ApplicationConfig,
    aws: AwsConfig,
    storage: StorageConfig,
    neptune: NeptuneConfig,
    dynamoDb: DynamoDbConfig,
    s3Vectors: S3VectorsConfig,
    openSearch: OpenSearchConfig,
    models: ModelsConfig,
    secrets: SecretsConfig,
    entityResolution: EntityResolutionConfig,
    graph: GraphConfig,
    retrieval: RetrievalConfig,
    operations: OperationsConfig
)

final case class ApplicationConfig(environment: String)

final case class AwsConfig(region: String, accountId: String)

final case class StorageConfig(
    rawBucket: String,
    curatedBucket: String,
    graphBucket: String,
    ragBucket: String,
    rawPrefix: String,
    curatedPrefix: String,
    graphPrefix: String,
    ragPrefix: String
)

final case class NeptuneConfig(endpoint: String, port: Int, queryTimeoutMs: Int)

final case class DynamoDbConfig(tablePrefix: String)

final case class VectorIndexes(
    researchers: String,
    communities: String,
    abstracts: String,
    paths: String,
    topicInstitutions: String
)

final case class S3VectorsConfig(vectorBucket: String, indexes: VectorIndexes)

final case class OpenSearchConfig(enabled: Boolean, endpoint: Option[String])

final case class ModelsConfig(
    embeddingModelId: String,
    synthesisModelId: String,
    verificationModelId: String
)

/** Secrets Manager ARNs only; never secret values. */
final case class SecretsConfig(externalApiKeySecretArn: Option[String])

/**
 * Entity-resolution settings (HOCON section `entity-resolution`). Loaded with every other section
 * by `ConfigLoader.load`, or alone, without any cloud key, by `ConfigLoader.loadEntityResolution`.
 *
 * Score bands (`docs/agent-runs/phase-05/rulings-01.md` item 1), implemented by [[scoreBand]]:
 *
 *   - `score >= acceptThreshold` is [[ScoreBand.Accept]]. A score of exactly `acceptThreshold` is
 *     accepted and never sent to the LLM.
 *   - `score < rejectThreshold` is [[ScoreBand.Reject]]. A score of exactly `rejectThreshold` is
 *     not rejected; it is [[ScoreBand.Unresolved]].
 *   - the effective LLM band is the half-open interval `[llmBandMin, min(llmBandMax,
 *     acceptThreshold))`; a score in it is [[ScoreBand.LlmAdjudication]]. A score of exactly
 *     `llmBandMax` is outside the band.
 *   - every other score in `[0, 1]` is [[ScoreBand.Unresolved]].
 *
 * Enforced ordering (`ConfigValidation.entityResolutionErrors`):
 * `0 <= rejectThreshold < llmBandMin <= llmBandMax <= acceptThreshold <= 1`. The strict
 * `rejectThreshold < llmBandMin` keeps a score of exactly `rejectThreshold` out of the LLM band, so
 * it stays unresolved. `llmBandMin == llmBandMax` or `llmBandMin == acceptThreshold` is allowed and
 * makes the effective band empty (no score is adjudicated).
 *
 * @param llmMaxCalls
 *   upper bound on LLM adjudication calls in one run, in `[0, MaxLlmCallsLimit]`. `0` (the packaged
 *   default) disables LLM calls: scores in the LLM band are not adjudicated. Enforcing the bound
 *   and deciding what happens to band pairs beyond it belong to the entity-resolution module.
 * @param adjudicationModelId
 *   model ID used for LLM adjudication. It is a model identifier, never a secret, and has no
 *   packaged default. It is required when `llmMaxCalls > 0` and optional otherwise, so local queue
 *   generation and evaluation need no model value. The adjudication prompt and its schema are
 *   resources of the entity-resolution module, versioned with the scoring policy (rulings-01 item
 *   2), so their version is not a configuration key.
 */
final case class EntityResolutionConfig(
    policyVersion: String,
    acceptThreshold: Double,
    rejectThreshold: Double,
    llmBandMin: Double,
    llmBandMax: Double,
    llmMaxCalls: Int,
    adjudicationModelId: Option[String]
):
  /** Upper end (exclusive) of the effective LLM band: `min(llmBandMax, acceptThreshold)`. */
  def effectiveLlmBandMax: Double = math.min(llmBandMax, acceptThreshold)

  /**
   * The band of a match score under these thresholds. This classifies an already computed score; it
   * does not compute one. A NaN score or one outside `[0, 1]` is a `Left`.
   */
  def scoreBand(score: Double): Either[String, ScoreBand] =
    if score.isNaN || score < 0.0 || score > 1.0 then
      Left(s"match score must be in [0, 1], was $score")
    else if score >= acceptThreshold then Right(ScoreBand.Accept)
    else if score < rejectThreshold then Right(ScoreBand.Reject)
    else if score >= llmBandMin && score < effectiveLlmBandMax then Right(ScoreBand.LlmAdjudication)
    else Right(ScoreBand.Unresolved)

object EntityResolutionConfig:
  /**
   * Contract sanity limit (inclusive) on `entity-resolution.llm-max-calls`, so a typo such as an
   * extra digit fails loading instead of allowing an unbounded number of model calls. It is a
   * validation limit, not an operating value.
   */
  val MaxLlmCallsLimit: Int = 10000

/** Threshold band of a match score; see [[EntityResolutionConfig.scoreBand]]. Not a wire type. */
enum ScoreBand:
  case Accept, LlmAdjudication, Unresolved, Reject

final case class NamedWindow(name: String, window: YearWindow)

final case class BridgeConfig(algorithm: String, sampleSize: Int, randomSeed: Long)

final case class CommunityConfig(algorithm: String, maxIterations: Int)

final case class GraphConfig(
    policyVersion: String,
    windows: Vector[NamedWindow],
    defaultWindow: String,
    bridge: BridgeConfig,
    community: CommunityConfig
):
  def window(name: String): Option[YearWindow] = windows.find(_.name == name).map(_.window)

/** Maximum runtime retrieval bounds; a plan may request less, never more. */
final case class RetrievalConfig(
    graphLimit: Int,
    vectorLimit: Int,
    maxPathDepth: Int,
    contextTokenBudget: Int,
    fusionPolicyVersion: String
):
  def maxBounds: QueryBounds = QueryBounds(graphLimit, vectorLimit, maxPathDepth)

final case class OperationsConfig(
    synchronousDeadlineMs: Int,
    downstreamTimeoutMs: Int,
    maxWorkflowRetries: Int,
    maxConcurrentLlmCalls: Int
)

/**
 * Hadoop MapReduce stage settings (HOCON section `hadoop`).
 *
 * @param policyVersion
 *   the Hadoop pipeline's own policy token (`<family>-v<n>`). It is the base of the record policy
 *   version `PolicyVersion.compose(policyVersion, componentVersions)` written to
 *   `provenance.policyVersion` of pipeline records (see `scholarchain.core.PolicyVersion`)
 * @param dblpRecordTypes
 *   DBLP record elements to extract; a subset of [[HadoopConfig.KnownDblpRecordTypes]]
 * @param blocking
 *   candidate-block bounds
 * @param teams
 *   author-team bounds for pair expansion
 * @param reducers
 *   reducer count per job name; jobs without an entry use `reducers("default")`
 * @param intermediateCompressionCodec
 *   symbolic codec name for map output and intermediate files; one of
 *   [[HadoopConfig.CompressionCodecs]]. The Hadoop module maps it to a codec class.
 * @param rejects
 *   reject-output bounds
 */
final case class HadoopConfig(
    policyVersion: String,
    dblpRecordTypes: Vector[String],
    blocking: BlockingConfig,
    teams: TeamConfig,
    reducers: Map[String, Int],
    intermediateCompressionCodec: String,
    rejects: RejectConfig
):
  def reducersFor(jobName: String): Int =
    reducers.getOrElse(jobName, reducers(HadoopConfig.DefaultReducerKey))

object HadoopConfig:
  /** Record elements of the DBLP DTD 2023-06-28 (`datasets/schemas/dblp.md`). */
  val KnownDblpRecordTypes: Set[String] = Set(
    "article",
    "inproceedings",
    "proceedings",
    "book",
    "incollection",
    "phdthesis",
    "mastersthesis",
    "www",
    "person",
    "data"
  )

  /** Accepted symbolic codec names. No `none`: intermediate output is always compressed. */
  val CompressionCodecs: Set[String] = Set("deflate", "gzip", "bzip2", "snappy", "lz4", "zstd")

  val DefaultReducerKey: String = "default"

  /**
   * Contract sanity limits (inclusive upper bounds) that `ConfigLoader.loadHadoop` enforces on the
   * numeric `hadoop` keys, so a typo such as an extra digit fails loading instead of launching an
   * unbounded job. They are validation limits, not operating values: the operating values live in
   * `scholarchain-reference.conf` and must lie within these limits.
   *
   *   - `hadoop.blocking.max-block-size`: a block of `n` records yields up to `n(n-1)/2` candidate
   *     pairs, so 100000 already allows about 5e9 pairs per block.
   *   - `hadoop.teams.oversize-team-threshold`: reporting threshold; above 100000 it would never
   *     report any real author list.
   *   - `hadoop.reducers.*`: at most 10000 reducers per job.
   *   - `hadoop.rejects.max-excerpt-chars`: at most 65536 code points per reject excerpt.
   */
  val MaxBlockSizeLimit: Int          = 100000
  val OversizeTeamThresholdLimit: Int = 100000
  val ReducersLimit: Int              = 10000
  val MaxExcerptCharsLimit: Int       = 65536

/**
 * Oversize-block behavior when a block holds more than `maxBlockSize` records. Both behaviors are
 * counted by the producing job; neither drops records silently.
 */
enum OversizeBlockPolicy(val wire: String):
  /** Split the block deterministically into sub-blocks of at most `maxBlockSize` records. */
  case Split extends OversizeBlockPolicy("SPLIT")

  /** Keep the first `maxBlockSize` records in a deterministic order; count the remainder. */
  case Truncate extends OversizeBlockPolicy("TRUNCATE")

object OversizeBlockPolicy:
  def fromWire(s: String): Either[String, OversizeBlockPolicy] =
    values
      .find(_.wire == s)
      .toRight(s"must be one of ${values.map(_.wire).mkString(", ")}, was '$s'")

final case class BlockingConfig(maxBlockSize: Int, oversizePolicy: OversizeBlockPolicy)

/**
 * @param oversizeTeamThreshold
 *   reporting threshold only: teams with more mentions than this are counted and reported as
 *   unusually large. They are still expanded in full; no setting suppresses pair expansion
 *   (`docs/agent-runs/phase-04/rulings-01.md` item 4).
 */
final case class TeamConfig(oversizeTeamThreshold: Int)

object TeamConfig:
  /**
   * Keys removed by ruling 4. A configuration that still sets one is rejected, so a stale file
   * cannot appear to cap pair expansion.
   */
  val RemovedKeys: Vector[String] = Vector("hadoop.teams.max-pair-expansion-team-size")

final case class RejectConfig(maxExcerptChars: Int)

/** One configuration problem, with the key path and an actionable message. */
final case class ConfigError(path: String, message: String)
