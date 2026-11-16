package scholarchain.hadoop

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.compress.{
  BZip2Codec,
  CompressionCodec,
  DefaultCodec,
  GzipCodec,
  Lz4Codec,
  SnappyCodec,
  ZStandardCodec
}
import scholarchain.core.*
import scholarchain.core.config.*

/**
 * Job-configuration keys under which the driver hands the loaded `HadoopConfig` and the run
 * identity to every task. Tasks never read the process environment or load configuration
 * themselves: every map and reduce task of one run sees exactly the values the driver loaded with
 * `ConfigLoader.loadHadoop`, so a task on another host cannot drift from the driver.
 */
object ConfKeys:
  val RunId: String           = "scholarchain.run.id"
  val SnapshotTag: String     = "scholarchain.snapshot.tag"
  def snapshot(s: SourceType) =
    s"scholarchain.snapshot.${s.wire.toLowerCase(java.util.Locale.ROOT)}"
  val InputRoot: String             = "scholarchain.input.root"
  val DblpDtd: String               = "scholarchain.dblp.dtd"
  val PolicyVersion: String         = "scholarchain.hadoop.policy-version"
  val DblpRecordTypes: String       = "scholarchain.hadoop.dblp.record-types"
  val MaxBlockSize: String          = "scholarchain.hadoop.blocking.max-block-size"
  val OversizePolicy: String        = "scholarchain.hadoop.blocking.oversize-policy"
  val OversizeTeamThreshold: String = "scholarchain.hadoop.teams.oversize-team-threshold"
  val ReducerKeys: String           = "scholarchain.hadoop.reducers.keys"
  def reducers(job: String): String = s"scholarchain.hadoop.reducers.$job"
  val Codec: String                 = "scholarchain.hadoop.intermediate-compression-codec"
  val MaxExcerptChars: String       = "scholarchain.hadoop.rejects.max-excerpt-chars"

/** Writes a loaded [[HadoopConfig]] into a job `Configuration` and reads it back in a task. */
object HadoopConfCodec:

  def write(conf: Configuration, h: HadoopConfig): Unit =
    conf.set(ConfKeys.PolicyVersion, h.policyVersion)
    conf.set(ConfKeys.DblpRecordTypes, h.dblpRecordTypes.mkString(","))
    conf.setInt(ConfKeys.MaxBlockSize, h.blocking.maxBlockSize)
    conf.set(ConfKeys.OversizePolicy, h.blocking.oversizePolicy.wire)
    conf.setInt(ConfKeys.OversizeTeamThreshold, h.teams.oversizeTeamThreshold)
    val keys = h.reducers.keys.toVector.sorted
    conf.set(ConfKeys.ReducerKeys, keys.mkString(","))
    keys.foreach(k => conf.setInt(ConfKeys.reducers(k), h.reducers(k)))
    conf.set(ConfKeys.Codec, h.intermediateCompressionCodec)
    conf.setInt(ConfKeys.MaxExcerptChars, h.rejects.maxExcerptChars)

  private def required(conf: Configuration, key: String): String =
    Option(conf.get(key)).map(_.trim).filter(_.nonEmpty).getOrElse {
      throw new IllegalStateException(
        s"job configuration key '$key' is missing; the driver must set it from ConfigLoader.loadHadoop"
      )
    }

  private def requiredInt(conf: Configuration, key: String): Int =
    val v = required(conf, key)
    v.toIntOption.getOrElse(
      throw new IllegalStateException(s"job configuration key '$key' is not an integer: '$v'")
    )

  /** Rebuild the driver's `HadoopConfig` and re-check it with the core range rules. */
  def read(conf: Configuration): HadoopConfig =
    val policy = OversizeBlockPolicy
      .fromWire(required(conf, ConfKeys.OversizePolicy))
      .fold(msg => throw new IllegalStateException(s"${ConfKeys.OversizePolicy} $msg"), identity)
    val keys =
      required(conf, ConfKeys.ReducerKeys).split(',').toVector.map(_.trim).filter(_.nonEmpty)
    val h = HadoopConfig(
      policyVersion = required(conf, ConfKeys.PolicyVersion),
      dblpRecordTypes =
        required(conf, ConfKeys.DblpRecordTypes).split(',').toVector.map(_.trim).filter(_.nonEmpty),
      blocking = BlockingConfig(requiredInt(conf, ConfKeys.MaxBlockSize), policy),
      teams = TeamConfig(requiredInt(conf, ConfKeys.OversizeTeamThreshold)),
      reducers = keys.map(k => k -> requiredInt(conf, ConfKeys.reducers(k))).toMap,
      intermediateCompressionCodec = required(conf, ConfKeys.Codec),
      rejects = RejectConfig(requiredInt(conf, ConfKeys.MaxExcerptChars))
    )
    val errors = ConfigValidation.hadoopErrors(h)
    if errors.nonEmpty then
      throw new IllegalStateException(
        "job configuration holds an invalid hadoop section: " +
          errors.map(e => s"${e.path}: ${e.message}").mkString("; ")
      )
    h

/** Maps the symbolic codec names of `hadoop.intermediate-compression-codec` to codec classes. */
object Codecs:
  def codecClass(name: String): Class[? <: CompressionCodec] =
    name match
      case "deflate" => classOf[DefaultCodec]
      case "gzip"    => classOf[GzipCodec]
      case "bzip2"   => classOf[BZip2Codec]
      case "snappy"  => classOf[SnappyCodec]
      case "lz4"     => classOf[Lz4Codec]
      case "zstd"    => classOf[ZStandardCodec]
      case other     =>
        throw new IllegalArgumentException(
          s"unknown intermediate compression codec '$other'; expected one of " +
            HadoopConfig.CompressionCodecs.toSeq.sorted.mkString(", ")
        )

/**
 * Everything a map or reduce task needs, rebuilt from its job `Configuration` in `setup`.
 * Immutable; each task builds its own instance, so no state is shared between tasks.
 *
 * @param hadoop
 *   the driver's `HadoopConfig`
 * @param runId
 *   validated `run-<32 hex>` run ID
 * @param snapshots
 *   dataset snapshot (or retrieval date) per source dataset
 * @param snapshotTag
 *   the combined dataset snapshot that appears in every output path
 * @param inputRoot
 *   when set, input paths under this root are recorded relative to it in rejects, so outputs do not
 *   depend on where the repository or bucket is mounted
 */
final case class TaskSettings(
    hadoop: HadoopConfig,
    runId: String,
    snapshots: Map[SourceType, String],
    snapshotTag: String,
    inputRoot: Option[String]
):
  def snapshot(source: SourceType): String =
    if source == SourceType.ScholarChain then snapshotTag
    else
      snapshots.getOrElse(
        source,
        throw new IllegalStateException(s"no dataset snapshot configured for ${source.wire}")
      )

  /**
   * The record policy version written to every record: the configured base token
   * `hadoop.policy-version` composed with the entity-resolution versions and the job-graph code
   * version ([[PipelineVersions.recordPolicyVersion]]).
   */
  lazy val policyVersion: String = PipelineVersions.recordPolicyVersion(hadoop.policyVersion)

  /** The input path as recorded in reject records: relative to `inputRoot` when below it. */
  def recordedPath(path: Path): String =
    val full = path.toUri.getPath
    inputRoot.map(r => if r.endsWith("/") then r else r + "/") match
      case Some(root) if full.startsWith(root) => full.drop(root.length)
      case _                                   => path.toString

object TaskSettings:
  def write(conf: Configuration, s: TaskSettings): Unit =
    HadoopConfCodec.write(conf, s.hadoop)
    conf.set(ConfKeys.RunId, s.runId)
    conf.set(ConfKeys.SnapshotTag, s.snapshotTag)
    s.snapshots.toSeq
      .sortBy(_._1.wire)
      .foreach((src, snap) => conf.set(ConfKeys.snapshot(src), snap))
    s.inputRoot.foreach(r => conf.set(ConfKeys.InputRoot, r))

  def read(conf: Configuration): TaskSettings =
    val runId = Option(conf.get(ConfKeys.RunId)).getOrElse(
      throw new IllegalStateException(s"job configuration key '${ConfKeys.RunId}' is missing")
    )
    RunId.validate(runId).fold(msg => throw new IllegalStateException(msg), identity)
    val snapshots = SourceType.all
      .filter(_ != SourceType.ScholarChain)
      .flatMap(s => Option(conf.get(ConfKeys.snapshot(s))).map(s -> _))
      .toMap
    val tag = Option(conf.get(ConfKeys.SnapshotTag)).getOrElse(
      throw new IllegalStateException(s"job configuration key '${ConfKeys.SnapshotTag}' is missing")
    )
    TaskSettings(
      HadoopConfCodec.read(conf),
      runId,
      snapshots,
      tag,
      Option(conf.get(ConfKeys.InputRoot))
    )
