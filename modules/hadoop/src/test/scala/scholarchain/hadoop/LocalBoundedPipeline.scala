package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path as JPath}
import java.security.MessageDigest
import scala.jdk.CollectionConverters.*
import scala.util.Try
import scholarchain.core.config.{ConfigLoader, HadoopConfig}

/**
 * Local bounded pipeline: the whole job graph through LocalJobRunner over the committed samples.
 *
 * {{{
 *   sbt "hadoop/Test/runMain scholarchain.hadoop.LocalBoundedPipeline --run-id local-p4-001"
 * }}}
 *
 * Reads only files below `datasets/samples/`. Writes only below the repository-root build-scratch
 * directory `target/local-pipeline/`: records under `run_id=<run ID>/dataset_snapshot=<tag>/` and
 * Hadoop scratch under `_scratch/<run ID>/`, plus the run's label index entry under `_run-index/`
 * (`RunIndex`). The run ID is derived from the label (see `HadoopPipeline.resolve`). Idempotent for
 * one run ID: this local entry point first deletes that run's own directories (run root, index
 * entry, scratch) below `target/local-pipeline/`, then recomputes them, so a repeat gives the same
 * records at the same paths. (The cluster entry point never deletes; it refuses an existing
 * output.) Configuration comes from `ConfigLoader.loadHadoop` over the process environment.
 *
 * Usage: `--run-id <label> [--dblp-input <file>] [--config-file <file>]`.
 *
 * `--dblp-input <file>`: that one file replaces the DBLP XML samples as the DBLP input.
 *
 * The OpenAlex, Crossref, and ORCID samples and the committed DBLP DTD stay the same.
 *
 * The file must exist, be a regular file, and lie outside the repository after resolving links.
 *
 * It must be at most [[MaxExternalInputBytes]] bytes and its DOCTYPE must name the committed DTD.
 *
 * DBLP entities are resolved from the committed DTD only: no network, no external entity.
 *
 * Recorded input: `external:dblp/<name>#sha256=<hex>`, so the run ID follows the file content.
 *
 * `--config-file <file>`: used as `SCHOLARCHAIN_CONFIG_FILE` for this run (the flag wins).
 *
 * Its effect reaches the run ID via the manifest parameters, which hold every `hadoop.*` value.
 *
 * Without options, recorded inputs, run ID, and outputs are exactly those of earlier versions.
 *
 * Local runs only: with `--dblp-input`, reject records carry the input file's absolute path.
 *
 * This is the `TaskSettings.recordedPath` fallback; output stays under the gitignored `target/`.
 */
object LocalBoundedPipeline:

  val Usage: String =
    "usage: LocalBoundedPipeline --run-id <label> [--dblp-input <path>] [--config-file <path>]"

  /** Upper bound on the bytes read from an external DBLP input. */
  val MaxExternalInputBytes: Long = 1L << 30

  /** Bytes at the head of an external DBLP input searched for the DOCTYPE declaration. */
  val DoctypeHeadBytes: Int = 4096

  private val Flags = Set("--run-id", "--dblp-input", "--config-file")

  /** Parsed command-line options. */
  final case class Options(label: String, dblpInput: Option[String], configFile: Option[String])

  /** An external input file: its real path and the sha256 of its content. */
  final case class ExternalFile(path: JPath, sha256: String):
    def recorded(kind: String): String = s"external:$kind/${path.getFileName}#sha256=$sha256"

  /** Everything a local run needs, resolved before any output is touched. */
  final case class Plan(
      run: PipelineRun,
      inputs: PipelineInputs,
      dblpInput: Option[ExternalFile],
      configFile: Option[JPath]
  )

  /** Parse `--run-id <label> [--dblp-input <path>] [--config-file <path>]`, in any order. */
  def parseArgs(args: List[String]): Either[String, Options] =
    @annotation.tailrec
    def loop(rest: List[String], acc: Map[String, String]): Either[String, Map[String, String]] =
      rest match
        case Nil          => Right(acc)
        case flag :: tail =>
          if !Flags.contains(flag) then Left(s"unknown argument '$flag'")
          else if acc.contains(flag) then Left(s"$flag is given more than once")
          else
            tail match
              case v :: more if v.trim.nonEmpty && !Flags.contains(v) =>
                loop(more, acc.updated(flag, v.trim))
              case _ => Left(s"$flag needs a value")
    loop(args, Map.empty).flatMap { m =>
      m.get("--run-id")
        .toRight("--run-id <label> is required")
        .map(Options(_, m.get("--dblp-input"), m.get("--config-file")))
    }

  /** An existing regular file outside the repository `root`, by real path (links resolved). */
  def externalFile(raw: String, root: JPath, what: String): Either[String, JPath] =
    val p = Try(JPath.of(raw).toAbsolutePath.normalize()).toOption
    if p.isEmpty then Left(s"$what '$raw' is not a valid path")
    else if !Files.exists(p.get) then Left(s"$what '$raw' does not exist")
    else if !Files.isRegularFile(p.get) then Left(s"$what '$raw' is not a regular file")
    else if p.get.toRealPath().startsWith(root.toRealPath()) then
      Left(
        s"$what '$raw' lies inside the repository (${root.toRealPath()}); repository inputs " +
          "come from datasets/samples, so give a file outside the repository"
      )
    else Right(p.get.toRealPath())

  /** Streamed sha256 of `p`, refusing a file larger than `maxBytes`. */
  def sha256(p: JPath, maxBytes: Long = MaxExternalInputBytes): Either[String, String] =
    val tooLarge = s"'$p' is larger than the local bound of $maxBytes bytes"
    if Files.size(p) > maxBytes then Left(tooLarge)
    else
      val md = MessageDigest.getInstance("SHA-256")
      val in = Files.newInputStream(p)
      try
        val buf   = new Array[Byte](1 << 16)
        var total = 0L
        var n     = in.read(buf)
        while n >= 0 && total <= maxBytes do
          md.update(buf, 0, n)
          total += n
          n = in.read(buf)
        if total > maxBytes then Left(tooLarge)
        else Right(java.util.HexFormat.of().formatHex(md.digest()))
      finally in.close()

  private val DoctypeSystem = "<!DOCTYPE\\s+dblp\\s+SYSTEM\\s+\"([^\"]+)\"".r

  private def headBytes(p: JPath, n: Int): Array[Byte] =
    val in = Files.newInputStream(p)
    try in.readNBytes(n)
    finally in.close()

  /** The DOCTYPE must name the committed DTD `dtdName`, the only source of DBLP entities. */
  def checkDoctype(p: JPath, dtdName: String): Either[String, Unit] =
    val text  = new String(headBytes(p, DoctypeHeadBytes), StandardCharsets.ISO_8859_1)
    val named = DoctypeSystem.findFirstMatchIn(text).map(_.group(1))
    if named.isEmpty then
      Left(s"'$p' has no <!DOCTYPE dblp SYSTEM ...> in its first $DoctypeHeadBytes bytes")
    else if named.get.split('/').last != dtdName then
      Left(s"'$p' names DTD '${named.get}', not the committed '$dtdName'")
    else Right(())

  private def configFileOf(opts: Options, root: JPath): Either[String, Option[JPath]] =
    opts.configFile match
      case None    => Right(None)
      case Some(c) => externalFile(c, root, "--config-file").map(Some(_))

  private def dblpInputOf(
      opts: Options,
      root: JPath,
      dtdName: String
  ): Either[String, Option[ExternalFile]] =
    opts.dblpInput match
      case None    => Right(None)
      case Some(d) =>
        for
          p <- externalFile(d, root, "--dblp-input")
          _ <- checkDoctype(p, dtdName)
          h <- sha256(p)
        yield Some(ExternalFile(p, h))

  private def loadHadoop(
      env: Map[String, String],
      config: Option[JPath]
  ): Either[String, HadoopConfig] =
    val effective = config.fold(env)(c => env.updated(ConfigLoader.ConfigFileEnv, c.toString))
    ConfigLoader.loadHadoop(effective).left.map { errs =>
      errs.map(e => s"${e.path}: ${e.message}").mkString("configuration errors:\n  ", "\n  ", "")
    }

  /** Check the options, load the configuration, and resolve the run. Touches no output. */
  def plan(
      opts: Options,
      env: Map[String, String],
      root: JPath,
      outRoot: JPath,
      identity: RunIdentity
  ): Either[String, Plan] =
    val samples = LocalRepo.sampleInputs(root)
    val dtdName = samples.dblpDtd.getName
    for
      config <- configFileOf(opts, root)
      dblp   <- dblpInputOf(opts, root, dtdName)
      hadoop <- loadHadoop(env, config)
    yield
      val rootStr  = root.toAbsolutePath.normalize().toString
      val external = dblp.map(e => Vector(LocalRepo.hpath(e.path)))
      val inputs   = samples.copy(dblpXml = external.getOrElse(samples.dblpXml))
      val inRepo   = if dblp.isEmpty then samples else samples.copy(dblpXml = Vector.empty)
      val recorded = inRepo.all.map(repoRecorded(rootStr)) ++ dblp.map(_.recorded("dblp"))
      val run      = PipelineRun.resolve(
        opts.label,
        recorded,
        LocalRepo.manifestSnapshots(root),
        LocalRepo.hpath(outRoot),
        Some(rootStr),
        hadoop,
        identity
      )
      Plan(run, inputs, dblp, config)

  /** A repository input as recorded: its path relative to the repository root. */
  private def repoRecorded(rootStr: String)(p: org.apache.hadoop.fs.Path): String =
    p.toUri.getPath.stripPrefix(rootStr + "/")

  private def deleteTree(p: JPath, within: JPath): Unit =
    val target = p.toAbsolutePath.normalize()
    if !target.startsWith(within) || target == within then
      throw new IllegalStateException(s"refusing to delete $target: not below $within")
    if Files.exists(target) then
      val s = Files.walk(target)
      try s.iterator().asScala.toVector.sortBy(-_.getNameCount).foreach(Files.delete)
      finally s.close()

  /** Delete the run's own directories below `outRoot`, print discovery lines, run the jobs. */
  def execute(p: Plan, outRoot: JPath): PipelineReport =
    val out     = outRoot.toAbsolutePath.normalize()
    val runId   = p.run.runId
    val runDir  = out.resolve(s"run_id=$runId")
    val scratch = out.resolve("_scratch").resolve(runId)
    val index   = out
      .resolve(RunIndex.DirName)
      .resolve(s"label=${RunIndex.escapeLabel(p.run.runLabel)}")
      .resolve(s"run_id=$runId")
    deleteTree(runDir, out)
    deleteTree(index, out)
    deleteTree(scratch, out)
    RunDiscovery.lines(p.run).foreach(println)
    Files.createDirectories(scratch)
    val report = HadoopPipeline.run(LocalRepo.localConf(scratch), p.run, p.inputs)
    deleteTree(scratch, out)
    report

  def main(args: Array[String]): Unit =
    val opts = parseArgs(args.toList) match
      case Right(o)  => o
      case Left(msg) =>
        System.err.println(s"$msg\n$Usage")
        sys.exit(2)
    val root    = LocalRepo.root()
    val outRoot = root.resolve("target/local-pipeline").toAbsolutePath.normalize()
    val p       = plan(opts, sys.env, root, outRoot, RunIdentity.current()) match
      case Right(p)  => p
      case Left(msg) =>
        System.err.println(msg)
        sys.exit(2)
    p.dblpInput.foreach(e => println(s"DBLP_INPUT=${e.recorded("dblp")}"))
    p.configFile.foreach(c => println(s"CONFIG_FILE=${c.getFileName}"))
    val report = execute(p, outRoot)
    println(PipelineSummary.render(report))
