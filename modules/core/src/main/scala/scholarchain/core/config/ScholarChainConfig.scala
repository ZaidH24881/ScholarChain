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
 * section.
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
 * Match-score bands: `score >= acceptThreshold` accepts, `score < rejectThreshold` rejects, and
 * `[llmBandMin, llmBandMax]` may go to bounded LLM adjudication. Ordering is validated:
 * `0 <= reject <= llmBandMin <= llmBandMax <= accept <= 1` and `reject < accept`.
 */
final case class EntityResolutionConfig(
    policyVersion: String,
    acceptThreshold: Double,
    rejectThreshold: Double,
    llmBandMin: Double,
    llmBandMax: Double
)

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
