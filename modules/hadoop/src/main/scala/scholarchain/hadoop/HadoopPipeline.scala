package scholarchain.hadoop

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{FileSystem, Path}
import org.apache.hadoop.mapreduce.{InputFormat, Job, Mapper, Reducer}
import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, MultipleInputs, TextInputFormat}
import org.apache.hadoop.util.ReflectionUtils
import scala.jdk.CollectionConverters.*
import scholarchain.core.*
import scholarchain.core.config.{ConfigLoader, HadoopConfig}
import scholarchain.entityresolution.OversizeBlocks
import scholarchain.hadoop.dblp.DblpInputFormat
import scholarchain.hadoop.jobs.*

/** Input files of one pipeline run. Every path is a file, not a directory. */
final case class PipelineInputs(
    dblpXml: Vector[Path],
    dblpDtd: Path,
    openAlexWorks: Vector[Path],
    openAlexAuthors: Vector[Path],
    crossrefWorks: Vector[Path],
    orcidSummaries: Vector[Path]
):
  def all: Vector[Path] =
    dblpXml ++ Vector(
      dblpDtd
    ) ++ openAlexWorks ++ openAlexAuthors ++ crossrefWorks ++ orcidSummaries

/** How the run ID of a run was obtained. */
enum RunIdSource(val wire: String):
  /** `RunId.derive` of the run manifest (the label was not a run ID). */
  case Derived extends RunIdSource("derived")

  /** The label was already a valid `run-<32 hex>` ID and is used unchanged. */
  case Given extends RunIdSource("given")

/**
 * The resolved identity of one run: its run ID, how that ID was obtained, and the full run manifest
 * (built on both paths; see [[HadoopPipeline.resolve]]). The manifest's nonce is the label.
 */
final case class RunResolution(
    runId: String,
    source: RunIdSource,
    manifest: RunManifest,
    identity: RunIdentity
):
  def label: String = manifest.nonce

  /** `RunId.derive(manifest)`: equal to `runId` exactly when the ID was derived. */
  def manifestRunId: String = RunId.derive(manifest)

/**
 * One pipeline run. Build it with [[PipelineRun.resolve]]; the constructor refuses a resolution
 * whose manifest does not describe these snapshots and this configuration, or a derived ID that is
 * not the manifest's derivation.
 *
 * @param resolution
 *   run ID, run-ID source, and run manifest; see [[HadoopPipeline.resolve]]
 * @param snapshots
 *   dataset snapshot (or retrieval date) per source dataset
 * @param outputRoot
 *   the run writes below `<outputRoot>/run_id=<runId>/dataset_snapshot=<tag>/`, plus one write-once
 *   index entry (see [[RunIndex]])
 * @param inputRoot
 *   input paths below this root are recorded relative to it
 */
final case class PipelineRun(
    resolution: RunResolution,
    snapshots: Map[SourceType, String],
    outputRoot: Path,
    inputRoot: Option[String],
    hadoop: HadoopConfig
):
  require(RunId.validate(resolution.runId).isRight, s"malformed run ID '${resolution.runId}'")
  require(
    HadoopPipeline.runManifest(
      resolution.label,
      resolution.manifest.inputs,
      snapshots,
      hadoop,
      resolution.identity
    ) == resolution.manifest,
    "the run manifest does not describe this run's snapshots and configuration"
  )
  require(
    resolution.source == RunIdSource.Given || resolution.manifestRunId == resolution.runId,
    "a derived run ID must equal RunId.derive of the run manifest"
  )

  def runId: String       = resolution.runId
  def runLabel: String    = resolution.label
  def snapshotTag: String = HadoopPipeline.snapshotTag(snapshots)
  def runRoot: Path       =
    new Path(new Path(outputRoot, s"run_id=$runId"), s"dataset_snapshot=$snapshotTag")
  def jobOutput(spec: JobSpec): Path         = new Path(runRoot, spec.name)
  def dir(spec: JobSpec, name: String): Path = new Path(jobOutput(spec), name)
  def settings: TaskSettings = TaskSettings(hadoop, runId, snapshots, snapshotTag, inputRoot)

object PipelineRun:
  /** Resolve the run ID of `label` ([[HadoopPipeline.resolve]]) and build the run. */
  def resolve(
      label: String,
      recordedInputs: Seq[String],
      snapshots: Map[SourceType, String],
      outputRoot: Path,
      inputRoot: Option[String],
      hadoop: HadoopConfig,
      identity: RunIdentity
  ): PipelineRun =
    PipelineRun(
      HadoopPipeline.resolve(label, recordedInputs, snapshots, hadoop, identity),
      snapshots,
      outputRoot,
      inputRoot,
      hadoop
    )

/** One counter value of a finished job. */
final case class CounterValue(group: String, name: String, value: Long)

/** What one finished job reports. */
final case class JobReport(
    spec: JobSpec,
    mapTasks: Int,
    reduceTasks: Int,
    inputs: Vector[String],
    output: String,
    counters: Vector[CounterValue],
    stats: Vector[StatRecord]
):
  def counter(group: String, name: String): Long =
    counters.find(c => c.group == group && c.name == name).fold(0L)(_.value)

  def pipeline(name: String): Long = counter(Counters.Pipeline, name)
  def detail(name: String): Long   = counter(Counters.Detail, name)
  def outcome(name: String): Long  = counter(Counters.Outcomes, name)

  /** Sum of the exclusive outcome counters; equals `INPUT_RECORDS` in every job. */
  def outcomeTotal: Long = Counters.Outcome.All.map(outcome).sum

  def outputDirs: Vector[(String, Long)] =
    counters.filter(_.group == RecordOutput.CounterGroup).map(c => (c.name, c.value)).sortBy(_._1)

final case class PipelineReport(run: PipelineRun, jobs: Vector[JobReport]):
  def stat(name: String): Option[StatRecord] =
    jobs.flatMap(_.stats).filter(_.stat == name).reduceOption(StatRecord.better)

  def job(spec: JobSpec): JobReport =
    jobs.find(_.spec == spec).getOrElse(throw new NoSuchElementException(spec.name))

/** A pipeline that cannot start or did not finish. */
final class PipelineFailure(message: String) extends RuntimeException(message)

/**
 * The ScholarChain Hadoop job graph (seven MapReduce jobs, run in order):
 *
 * {{{
 *   J01 dblp-extract        DBLP XML                      -> works, mentions, identifier and venue observations
 *   J02 source-normalize    OpenAlex, Crossref, ORCID     -> works, mentions, identifier, venue, institution, topic observations
 *   J03 identifier-extract  J01 + J02 observations        -> identifier links, exact-identifier join keys, conflicts
 *   J04 blocking            J01 + J02 works               -> candidate blocks (candidate identity groups)
 *   J05 candidate-features  J04 candidate blocks          -> match candidates
 *   J06 team-expansion      J01 + J02 works               -> mention teams, author-paper records, mention pair candidates
 *   J07 export              J01 to J06 records            -> partitioned core-contract files for Spark
 * }}}
 *
 * Output paths are `<outputRoot>/run_id=<runId>/dataset_snapshot=<tag>/<job>/...`. A job refuses to
 * write into an existing output directory, so a run never overwrites earlier output; deterministic
 * inputs and configuration give the same records at the same paths.
 */
object HadoopPipeline:
  /** Version of the job graph and its record formats, part of the run manifest. */
  val CodeVersion: String = PipelineVersions.CodeVersion
  val JobName: String     = "scholarchain-hadoop-pipeline"

  def snapshotTag(snapshots: Map[SourceType, String]): String =
    snapshots.toSeq
      .map((s, d) => s"${s.wire.toLowerCase(java.util.Locale.ROOT)}-$d")
      .sorted
      .mkString("_")

  /**
   * The run manifest of a run requested with `label`: job name, code version
   * (`identity.codeVersion`), configuration version, the recorded inputs, and parameters that cover
   * everything else the outputs depend on:
   *
   *   - `build.git-commit`, `build.git-dirty`: the build the job code came from
   *     ([[BuildIdentity]]);
   *   - `er.*`: the entity-resolution blocking key-set and feature-set versions;
   *   - `hadoop.record-policy-version`: the composed policy version written to every record;
   *   - `hadoop.*`: every loaded `hadoop` configuration value;
   *   - `snapshot.<SOURCE>`: the dataset snapshots.
   *
   * The nonce is the label.
   */
  def runManifest(
      label: String,
      recordedInputs: Seq[String],
      snapshots: Map[SourceType, String],
      hadoop: HadoopConfig,
      identity: RunIdentity
  ): RunManifest =
    val params = Map(
      "build.git-commit"                      -> identity.build.gitCommit,
      "build.git-dirty"                       -> identity.build.gitDirty.toString,
      "hadoop.record-policy-version"          -> identity.recordPolicyVersion(hadoop.policyVersion),
      "hadoop.policy-version"                 -> hadoop.policyVersion,
      "hadoop.dblp.record-types"              -> hadoop.dblpRecordTypes.mkString(","),
      "hadoop.blocking.max-block-size"        -> hadoop.blocking.maxBlockSize.toString,
      "hadoop.blocking.oversize-policy"       -> hadoop.blocking.oversizePolicy.wire,
      "hadoop.teams.oversize-team-threshold"  -> hadoop.teams.oversizeTeamThreshold.toString,
      "hadoop.intermediate-compression-codec" -> hadoop.intermediateCompressionCodec,
      "hadoop.rejects.max-excerpt-chars"      -> hadoop.rejects.maxExcerptChars.toString
    ) ++ identity.components ++
      hadoop.reducers.map((k, v) => s"hadoop.reducers.$k" -> v.toString) ++
      snapshots.map((s, d) => s"snapshot.${s.wire}" -> d)
    RunManifest(
      RecordKind.RunManifest.current,
      JobName,
      identity.codeVersion,
      ConfigLoader.SupportedConfigVersions.max,
      recordedInputs.toVector.sorted,
      params,
      label
    )

  /**
   * The run ID and the run manifest. The full manifest ([[runManifest]]) is built on both paths. A
   * label that is already a valid `run-<32 hex>` ID is used as given, unchanged
   * ([[RunIdSource.Given]]): the caller then asserts that this ID names the run (for example a
   * retry of an earlier run). Any other label gives `RunId.derive` of the manifest
   * ([[RunIdSource.Derived]]), so one label gives one ID exactly when the inputs, snapshots,
   * configuration, entity-resolution versions, code version, and build commit are all the same, and
   * a change to any of them gives a new ID. Either way the manifest is written beside the output
   * ([[RunManifestFile]]).
   */
  def resolve(
      label: String,
      recordedInputs: Seq[String],
      snapshots: Map[SourceType, String],
      hadoop: HadoopConfig,
      identity: RunIdentity
  ): RunResolution =
    val manifest = runManifest(label, recordedInputs, snapshots, hadoop, identity)
    if RunId.validate(label).isRight then
      RunResolution(label, RunIdSource.Given, manifest, identity)
    else RunResolution(RunId.derive(manifest), RunIdSource.Derived, manifest, identity)

  /** The run ID of [[resolve]]. */
  def resolveRunId(
      label: String,
      recordedInputs: Seq[String],
      snapshots: Map[SourceType, String],
      hadoop: HadoopConfig,
      identity: RunIdentity
  ): String = resolve(label, recordedInputs, snapshots, hadoop, identity).runId

  /**
   * Run the whole graph, J01 to J07. Before any job output it writes, once, the run manifest (`<run
   * root>/_run-manifest.json`) and the label index entry ([[RunIndex]]); it refuses to start when
   * either already exists or when any job output exists. After J07 it writes `_run-summary.json`.
   */
  def run(base: Configuration, run: PipelineRun, inputs: PipelineInputs): PipelineReport =
    val steps = PipelineSteps(base, run, Some(inputs.dblpDtd))
    steps.checkFresh(JobSpecs.All)
    RunManifestFile.checkAbsent(steps.conf, run)
    RunIndex.checkAbsent(steps.conf, run)
    RunManifestFile.write(steps.conf, run)
    RunIndex.write(steps.conf, run)
    val normalized = Seq(JobSpecs.DblpExtract, JobSpecs.SourceNormalize)
    val reports    = Vector(
      steps.dblpExtract(inputs.dblpXml),
      steps.sourceNormalize(inputs),
      steps.identifierExtract(normalized.map(run.dir(_, Dirs.LinkObservations))),
      steps.blocking(normalized.map(run.dir(_, Dirs.Works))),
      steps.candidateFeatures(Seq(run.dir(JobSpecs.Blocking, Dirs.CandidateBlocks))),
      steps.teamExpansion(normalized.map(run.dir(_, Dirs.Works))),
      steps.exportRecords(exportInputs(run))
    )
    val report = PipelineReport(run, reports)
    RunSummary.write(steps.conf, report)
    report

  def exportInputs(run: PipelineRun): Seq[Path] =
    Seq(JobSpecs.DblpExtract, JobSpecs.SourceNormalize).flatMap(s =>
      Seq(
        Dirs.Works,
        Dirs.Mentions,
        Dirs.VenueObs,
        Dirs.InstitutionObs,
        Dirs.TopicObs,
        Dirs.WorkTopicLinks
      ).map(run.dir(s, _))
    ) ++ Seq(
      run.dir(JobSpecs.IdentifierExtract, Dirs.IdentifierLinks),
      run.dir(JobSpecs.CandidateFeatures, Dirs.MatchCandidates),
      run.dir(JobSpecs.TeamExpansion, Dirs.MentionTeams),
      run.dir(JobSpecs.TeamExpansion, Dirs.AuthorPapers),
      run.dir(JobSpecs.TeamExpansion, Dirs.MentionPairs)
    )

/**
 * The jobs of one run, each runnable on its own with explicit inputs. The pipeline runs them in
 * order; integration tests also run single jobs through LocalJobRunner.
 *
 * Fails at construction when the oversize-block policy is not supported by entity resolution
 * (`OversizeBlocks.validate`; `TRUNCATE` gives `UNSUPPORTED_OVERSIZE_POLICY`), with no fallback.
 */
final class PipelineSteps(base: Configuration, run: PipelineRun, dtd: Option[Path]):
  OversizeBlocks.validate(
    run.hadoop.blocking.maxBlockSize,
    run.hadoop.blocking.oversizePolicy
  ) match
    case Left(err) => throw new PipelineFailure(s"${err.code}: ${err.message}")
    case Right(_)  => ()
  scholarchain.core.PolicyVersion
    .compose(run.hadoop.policyVersion, PipelineVersions.Components.values.toVector)
    .left
    .foreach(msg => throw new PipelineFailure(s"hadoop.policy-version: $msg"))

  val conf: Configuration = new Configuration(base)
  dtd.foreach(d => conf.set(ConfKeys.DblpDtd, d.toString))
  private val settings       = run.settings
  private val fs: FileSystem = run.runRoot.getFileSystem(conf)

  def checkFresh(specs: Seq[JobSpec]): Unit =
    specs.foreach { s =>
      if fs.exists(run.jobOutput(s)) then
        throw new PipelineFailure(
          s"output ${run.jobOutput(s)} already exists; a run never overwrites output (choose a new run ID)"
        )
    }

  private def mapTaskCount(job: Job): Int =
    val format = ReflectionUtils
      .newInstance(job.getInputFormatClass, job.getConfiguration)
      .asInstanceOf[InputFormat[?, ?]]
    format.getSplits(job).size

  private def readStats(out: Path): Vector[StatRecord] =
    OutputFiles.readLines(conf, new Path(out, Dirs.Stats)).map(Codec.decode[StatRecord](_, "stat"))

  private def emptyInput(spec: JobSpec): Path =
    val p = new Path(run.runRoot, s"empty-input-${spec.name}")
    fs.mkdirs(p)
    p

  private def submit(spec: JobSpec, inputs: Vector[Path], job: Job): JobReport =
    val out  = run.jobOutput(spec)
    val maps = mapTaskCount(job)
    if !job.waitForCompletion(false) then
      val events =
        scala.util.Try(job.getTaskCompletionEvents(0, 100).toVector).getOrElse(Vector.empty)
      val diagnostics = events
        .filter(_.getStatus != org.apache.hadoop.mapreduce.TaskCompletionEvent.Status.SUCCEEDED)
        .flatMap(e =>
          scala.util
            .Try(job.getTaskDiagnostics(e.getTaskAttemptId).toVector)
            .getOrElse(Vector.empty)
        )
        .map(_.linesIterator.take(12).mkString("\n    "))
        .distinct
        .take(3)
      throw new PipelineFailure(
        s"${spec.name} failed: ${Option(job.getStatus.getFailureInfo).getOrElse("no failure info")}" +
          diagnostics.map(d => s"\n  task diagnostics: $d").mkString
      )
    val counters = job.getCounters.asScala.toVector
      .flatMap(g => g.asScala.toVector.map(c => CounterValue(g.getName, c.getName, c.getValue)))
      .sortBy(c => (c.group, c.name))
    JobReport(
      spec,
      maps,
      job.getNumReduceTasks,
      inputs.map(_.toString),
      out.toString,
      counters,
      readStats(out)
    )

  private def job(spec: JobSpec): Job =
    checkFresh(Seq(spec))
    JobSupport.newJob(conf, spec, settings, run.jobOutput(spec))

  private def textJob(
      spec: JobSpec,
      inputDirs: Seq[Path],
      mapper: Class[? <: Mapper[?, ?, ?, ?]],
      reducer: Class[? <: Reducer[?, ?, ?, ?]],
      configure: Job => Unit = _ => ()
  ): JobReport =
    val j = job(spec)
    configure(j)
    j.setInputFormatClass(classOf[TextInputFormat])
    j.setMapperClass(mapper)
    j.setReducerClass(reducer)
    val found = inputDirs.filter(fs.exists).toVector
    val in    = if found.nonEmpty then found else Vector(emptyInput(spec))
    in.foreach(FileInputFormat.addInputPath(j, _))
    submit(spec, in, j)

  /** J01: DBLP XML files. */
  def dblpExtract(files: Seq[Path]): JobReport =
    val spec = JobSpecs.DblpExtract
    if dtd.isEmpty then throw new PipelineFailure("J01 needs the DBLP DTD")
    val j = job(spec)
    j.setInputFormatClass(classOf[DblpInputFormat])
    j.setMapperClass(classOf[DblpRecordMapper])
    j.setReducerClass(classOf[NormalizedRecordReducer])
    val in = if files.nonEmpty then files.toVector else Vector(emptyInput(spec))
    in.foreach(FileInputFormat.addInputPath(j, _))
    submit(spec, in, j)

  /** J02: OpenAlex works and authors, Crossref works, ORCID summaries. */
  def sourceNormalize(inputs: PipelineInputs): JobReport =
    val spec = JobSpecs.SourceNormalize
    val j    = job(spec)
    j.setReducerClass(classOf[NormalizedRecordReducer])
    val sources = Vector(
      (inputs.openAlexWorks, classOf[TextInputFormat], classOf[OpenAlexWorkMapper]),
      (inputs.openAlexAuthors, classOf[TextInputFormat], classOf[OpenAlexAuthorMapper]),
      (inputs.crossrefWorks, classOf[TextInputFormat], classOf[CrossrefWorkMapper]),
      (inputs.orcidSummaries, classOf[WholeFileInputFormat], classOf[OrcidSummaryMapper])
    )
    val added = sources.flatMap { (paths, format, mapper) =>
      paths.map { p =>
        MultipleInputs.addInputPath(j, p, format, mapper)
        p
      }
    }
    val in =
      if added.nonEmpty then added
      else
        val e = emptyInput(spec)
        MultipleInputs.addInputPath(j, e, classOf[TextInputFormat], classOf[OpenAlexWorkMapper])
        Vector(e)
    submit(spec, in, j)

  def identifierExtract(observationDirs: Seq[Path]): JobReport =
    textJob(
      JobSpecs.IdentifierExtract,
      observationDirs,
      classOf[IdentifierMapper],
      classOf[IdentifierReducer]
    )

  /**
   * J04 with a secondary sort (see [[BlockingMapper]]): partitioned and grouped by block, sorted by
   * member ID within the block, with count markers summed by [[BlockCountCombiner]].
   */
  def blocking(workDirs: Seq[Path]): JobReport =
    textJob(
      JobSpecs.Blocking,
      workDirs,
      classOf[BlockingMapper],
      classOf[BlockingReducer],
      j =>
        j.setPartitionerClass(classOf[BlockGroupPartitioner])
        j.setSortComparatorClass(classOf[BlockSortComparator])
        j.setGroupingComparatorClass(classOf[BlockGroupingComparator])
        j.setCombinerClass(classOf[BlockCountCombiner])
    )

  def candidateFeatures(blockDirs: Seq[Path]): JobReport =
    textJob(
      JobSpecs.CandidateFeatures,
      blockDirs,
      classOf[CandidatePairMapper],
      classOf[CandidateFeatureReducer]
    )

  def teamExpansion(workDirs: Seq[Path]): JobReport =
    textJob(
      JobSpecs.TeamExpansion,
      workDirs,
      classOf[TeamExpansionMapper],
      classOf[TeamExpansionReducer]
    )

  def exportRecords(recordDirs: Seq[Path]): JobReport =
    textJob(JobSpecs.Export, recordDirs, classOf[ExportMapper], classOf[ExportReducer])

/** Write-once files of a run: refuse an existing file, never overwrite. */
private[hadoop] object WriteOnce:
  def checkAbsent(conf: Configuration, p: Path, what: String): Unit =
    if p.getFileSystem(conf).exists(p) then
      throw new PipelineFailure(
        s"$what $p already exists; a run never overwrites output (choose a new run ID or label)"
      )

  def write(conf: Configuration, p: Path, what: String, json: ujson.Value): Unit =
    checkAbsent(conf, p, what)
    val out = p.getFileSystem(conf).create(p, false)
    try out.write(ujson.write(json, indent = 2).getBytes(java.nio.charset.StandardCharsets.UTF_8))
    finally out.close()

  def read(conf: Configuration, p: Path): ujson.Value =
    val in = p.getFileSystem(conf).open(p)
    try ujson.read(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
    finally in.close()

/**
 * The run manifest file `<run root>/_run-manifest.json`, schema [[SchemaVersion]]. Written once by
 * [[HadoopPipeline.run]] before any job output, on both run-ID paths, and never overwritten.
 *
 * Fields: `schemaVersion`; `runId`; `runIdSource` (`derived` or `given`); `runLabel`;
 * `manifestRunId` (`RunId.derive(manifest)`, equal to `runId` exactly when derived);
 * `datasetSnapshot`; `runRoot`; `build.git-commit`; `build.git-dirty`;
 * `hadoop.record-policy-version`; and `manifest`, the core `RunManifest` record in its wire form
 * (job name, code version, configuration version, recorded inputs, nonce = label, and parameters:
 * build commit and dirty flag, entity-resolution key-set and feature-set versions, record policy
 * version, every `hadoop.*` configuration value, and `snapshot.<SOURCE>`).
 */
object RunManifestFile:
  val FileName: String      = "_run-manifest.json"
  val SchemaVersion: String = "hadoop-run-manifest-v1"

  def path(run: PipelineRun): Path = new Path(run.runRoot, FileName)

  def json(run: PipelineRun): ujson.Value =
    val r = run.resolution
    ujson.Obj(
      "schemaVersion"                -> SchemaVersion,
      "runId"                        -> r.runId,
      "runIdSource"                  -> r.source.wire,
      "runLabel"                     -> r.label,
      "manifestRunId"                -> r.manifestRunId,
      "datasetSnapshot"              -> run.snapshotTag,
      "runRoot"                      -> run.runRoot.toString,
      "build.git-commit"             -> r.identity.build.gitCommit,
      "build.git-dirty"              -> r.identity.build.gitDirty,
      "hadoop.record-policy-version" -> r.identity.recordPolicyVersion(run.hadoop.policyVersion),
      "manifest"                     -> upickle.default.writeJs(r.manifest)
    )

  def checkAbsent(conf: Configuration, run: PipelineRun): Unit =
    WriteOnce.checkAbsent(conf, path(run), "run manifest")

  def write(conf: Configuration, run: PipelineRun): Unit =
    WriteOnce.write(conf, path(run), "run manifest", json(run))

/**
 * Label index: how a caller that passed a label finds the run ID the pipeline used, without a
 * random ID and without reading logs. Before any job output, [[HadoopPipeline.run]] writes one
 * write-once entry
 *
 * {{{
 *   <outputRoot>/_run-index/label=<escaped label>/run_id=<runId>/dataset_snapshot=<tag>.json
 * }}}
 *
 * holding `schemaVersion` ([[SchemaVersion]]), `runId`, `runIdSource`, `runLabel`,
 * `datasetSnapshot`, `runRoot`, `runManifest` (the manifest file's path), `build.git-commit`, and
 * `build.git-dirty`. The run ID can be read from the entry's key (`run_id=<runId>`) or its content.
 * A label used once has exactly one entry; the same label run again with other code, inputs, or
 * configuration adds an entry with another run ID and never changes an existing one.
 *
 * The label is escaped injectively ([[escapeLabel]]): `A-Z a-z 0-9 . _ -` stay as they are, every
 * other UTF-8 byte becomes `~` plus two upper-case hex digits (so `~` itself becomes `~7E`).
 */
object RunIndex:
  val DirName: String       = "_run-index"
  val SchemaVersion: String = "hadoop-run-index-v1"

  private def plain(b: Int): Boolean =
    (b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z') || (b >= '0' && b <= '9') ||
      b == '.' || b == '_' || b == '-'

  def escapeLabel(label: String): String =
    label
      .getBytes(java.nio.charset.StandardCharsets.UTF_8)
      .map(_ & 0xff)
      .map(b => if plain(b) then b.toChar.toString else f"~$b%02X")
      .mkString

  def labelDir(outputRoot: Path, label: String): Path =
    new Path(new Path(outputRoot, DirName), s"label=${escapeLabel(label)}")

  def path(run: PipelineRun): Path =
    new Path(
      new Path(labelDir(run.outputRoot, run.runLabel), s"run_id=${run.runId}"),
      s"dataset_snapshot=${run.snapshotTag}.json"
    )

  def json(run: PipelineRun): ujson.Value =
    val r = run.resolution
    ujson.Obj(
      "schemaVersion"    -> SchemaVersion,
      "runId"            -> r.runId,
      "runIdSource"      -> r.source.wire,
      "runLabel"         -> r.label,
      "datasetSnapshot"  -> run.snapshotTag,
      "runRoot"          -> run.runRoot.toString,
      "runManifest"      -> RunManifestFile.path(run).toString,
      "build.git-commit" -> r.identity.build.gitCommit,
      "build.git-dirty"  -> r.identity.build.gitDirty
    )

  def checkAbsent(conf: Configuration, run: PipelineRun): Unit =
    WriteOnce.checkAbsent(conf, path(run), "run index entry")

  def write(conf: Configuration, run: PipelineRun): Unit =
    WriteOnce.write(conf, path(run), "run index entry", json(run))

  /** The run IDs recorded for `label` below `outputRoot`, sorted; empty when there is none. */
  def runIds(conf: Configuration, outputRoot: Path, label: String): Vector[String] =
    val dir = labelDir(outputRoot, label)
    val fs  = dir.getFileSystem(conf)
    if !fs.exists(dir) then Vector.empty
    else
      fs.listStatus(dir)
        .toVector
        .map(_.getPath.getName)
        .filter(_.startsWith("run_id="))
        .map(_.stripPrefix("run_id="))
        .sorted

/**
 * Run discovery on standard output. [[HadoopPipelineMain]] prints these lines, each at the start of
 * a line, before the first job starts (so a failed run still names its ID):
 *
 * {{{
 *   RUN_ID=<run-<32 hex>>
 *   RUN_ID_SOURCE=<derived|given>
 *   RUN_ROOT=<outputRoot>/run_id=<runId>/dataset_snapshot=<tag>
 *   RUN_MANIFEST=<run root>/_run-manifest.json
 *   RUN_INDEX=<the label index entry>
 * }}}
 */
object RunDiscovery:
  def lines(run: PipelineRun): Vector[String] =
    Vector(
      s"RUN_ID=${run.runId}",
      s"RUN_ID_SOURCE=${run.resolution.source.wire}",
      s"RUN_ROOT=${run.runRoot}",
      s"RUN_MANIFEST=${RunManifestFile.path(run)}",
      s"RUN_INDEX=${RunIndex.path(run)}"
    )

/**
 * Writes `_run-summary.json` below the run root (schema `hadoop-run-summary-v2`): run ID, run-ID
 * source, label, snapshot, the manifest file name, the build commit and dirty flag, code and record
 * policy versions, then the job graph, counters, and maxima.
 */
object RunSummary:
  val SchemaVersion: String = "hadoop-run-summary-v2"

  def json(report: PipelineReport): ujson.Value =
    val r = report.run.resolution
    ujson.Obj(
      "schemaVersion"                -> SchemaVersion,
      "runId"                        -> report.run.runId,
      "runIdSource"                  -> r.source.wire,
      "runLabel"                     -> report.run.runLabel,
      "datasetSnapshot"              -> report.run.snapshotTag,
      "runManifest"                  -> RunManifestFile.FileName,
      "build.git-commit"             -> r.identity.build.gitCommit,
      "build.git-dirty"              -> r.identity.build.gitDirty,
      "codeVersion"                  -> r.identity.codeVersion,
      "hadoop.record-policy-version" -> r.identity.recordPolicyVersion(
        report.run.hadoop.policyVersion
      ),
      "jobs" -> ujson.Arr.from(report.jobs.map { j =>
        ujson.Obj(
          "order"       -> j.spec.order,
          "name"        -> j.spec.name,
          "mapTasks"    -> j.mapTasks,
          "reduceTasks" -> j.reduceTasks,
          "output"      -> j.output,
          "counters"    -> ujson.Arr.from(
            j.counters
              .filter(_.group.startsWith("scholarchain."))
              .map(c =>
                ujson.Obj("group" -> c.group, "name" -> c.name, "value" -> c.value.toDouble)
              )
          ),
          "stats" -> ujson.Arr.from(
            j.stats.map(s =>
              ujson.Obj("stat" -> s.stat, "value" -> s.value.toDouble, "ref" -> s.ref)
            )
          )
        )
      })
    )

  def path(run: PipelineRun): Path = new Path(run.runRoot, "_run-summary.json")

  def write(conf: Configuration, report: PipelineReport): Unit =
    WriteOnce.write(conf, path(report.run), "run summary", json(report))
