package scholarchain.spark

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Properties
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{FileSystem, Path}
import scholarchain.core.{PolicyVersion, RecordKind, RunId, RunManifest}

/** Code-owned versions of the Spark graph job. */
object SparkGraphVersions:

  /**
   * Version token of this module's job graph and output layout (`<family>-v<n>`). Bumped whenever
   * graph-building logic or an output table changes meaning. It is a component of the record policy
   * version and of the run ID.
   */
  val CodeVersion: String = "scholarchain-spark-graph-v3"

  /** Schema version of the run manifest file the job writes. */
  val ManifestVersion: String = "spark-run-manifest-v1"

  /** Schema version of the run summary file the job writes. */
  val SummaryVersion: String = "spark-run-summary-v1"

  /** `PolicyVersion.compose(graph, Seq(er, CodeVersion))`; fails on a malformed token. */
  def recordPolicyVersion(graphPolicy: String, erPolicy: String): String =
    PolicyVersion
      .compose(graphPolicy, Seq(erPolicy, CodeVersion))
      .fold(m => throw new IllegalArgumentException(s"record policy version: $m"), identity)

/**
 * The build the job code came from (`build.sbt`, "Build identity"): the classpath resource
 * `scholarchain-build.properties` when present, else the `ScholarChain-Git-Commit` and
 * `ScholarChain-Git-Dirty` attributes of the jar holding this class (the Spark assembly carries
 * them). When neither exists (for example a `Test/runMain` local run from class directories), the
 * identity is `unknown` and dirty, and `source` says so; it is never silently presented as clean.
 */
final case class BuildIdentity(gitCommit: String, gitDirty: Boolean, source: String)

object BuildIdentity:
  val ResourceName: String    = "scholarchain-build.properties"
  val CommitAttribute: String = "ScholarChain-Git-Commit"
  val DirtyAttribute: String  = "ScholarChain-Git-Dirty"
  val Unknown: BuildIdentity  = BuildIdentity("unknown", true, "unavailable")

  private val Commit = "^([0-9a-f]{40}|unknown)$".r

  private def of(commit: String, dirty: String, source: String): Option[BuildIdentity] =
    val c = Option(commit).map(_.trim).getOrElse("")
    val d = Option(dirty).map(_.trim).getOrElse("")
    if Commit.matches(c) && (d == "true" || d == "false") then
      Some(BuildIdentity(c, d == "true", source))
    else None

  def current(): BuildIdentity =
    val loader       = classOf[BuildIdentity].getClassLoader
    val fromResource = Option(loader.getResourceAsStream(ResourceName)).flatMap { in =>
      try
        val p = new Properties()
        p.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8))
        of(p.getProperty("git.commit"), p.getProperty("git.dirty"), "resource")
      finally in.close()
    }
    def fromManifest = Option(classOf[BuildIdentity].getProtectionDomain.getCodeSource)
      .flatMap(cs => Option(cs.getLocation))
      .map(u => new java.io.File(u.toURI))
      .filter(f => f.isFile && f.getName.endsWith(".jar"))
      .flatMap { f =>
        val jar = new java.util.jar.JarFile(f)
        try
          Option(jar.getManifest).map(_.getMainAttributes).flatMap { a =>
            of(a.getValue(CommitAttribute), a.getValue(DirtyAttribute), "jar-manifest")
          }
        finally jar.close()
      }
    fromResource.orElse(fromManifest).getOrElse(Unknown)

/** One hashed input file, relative to its input root. */
final case class InputFile(root: String, path: String, bytes: Long, sha256: String):
  def recorded: String = s"$root:$path#sha256=$sha256"

/**
 * Everything the run ID covers besides the spec: upstream identities, input content, and build.
 *
 * @param hadoopRunId
 *   the run ID in the Hadoop `_run-manifest.json`
 * @param datasetSnapshot
 *   the dataset snapshot tag of the Hadoop run
 * @param erPolicyVersion
 *   `policyVersion` of the decision manifest
 * @param decisionInputRunId
 *   `input.runId` of the decision manifest; must equal `hadoopRunId`
 * @param decisionManifestSha256
 *   SHA-256 of `_decision-manifest.json`
 * @param hadoopManifestSha256
 *   SHA-256 of the Hadoop `_run-manifest.json`
 * @param files
 *   every input file read, hashed
 */
final case class ResolvedInputs(
    hadoopRunId: String,
    datasetSnapshot: String,
    erPolicyVersion: String,
    decisionInputRunId: String,
    decisionManifestSha256: String,
    hadoopManifestSha256: String,
    files: Vector[InputFile]
)

object RunResolution:
  val HadoopManifest: String   = "_run-manifest.json"
  val DecisionManifest: String = "_decision-manifest.json"

  private def fs(path: String, conf: Configuration): FileSystem = new Path(path).getFileSystem(conf)

  def readText(path: String, conf: Configuration): String =
    val p  = new Path(path)
    val in = fs(path, conf).open(p)
    try new String(in.readAllBytes(), StandardCharsets.UTF_8)
    finally in.close()

  /** SHA-256 hex of a file, streamed (the file is never held in memory). */
  def sha256(path: Path, conf: Configuration): (Long, String) =
    val digest = MessageDigest.getInstance("SHA-256")
    val in     = path.getFileSystem(conf).open(path)
    val buffer = new Array[Byte](1 << 16)
    var total  = 0L
    try
      // Driver-local streaming loop; no shared state.
      var n = in.read(buffer)
      while n >= 0 do
        if n > 0 then
          digest.update(buffer, 0, n)
          total += n
        n = in.read(buffer)
    finally in.close()
    (total, digest.digest().map(b => f"${b & 0xff}%02x").mkString)

  /**
   * Data files below `dir` (recursive), relative to `root`, in sorted order. Names starting with
   * `_` or `.` (markers and checksum files) are skipped, as Spark skips them when reading.
   */
  def dataFiles(root: String, dir: String, conf: Configuration): Vector[(String, Path)] =
    val rootPath = new Path(root)
    val base     = fs(root, conf).makeQualified(rootPath).toUri.getPath.stripSuffix("/")
    val it       = fs(dir, conf).listFiles(new Path(dir), true)
    val b        = Vector.newBuilder[(String, Path)]
    while it.hasNext do
      val st   = it.next()
      val p    = st.getPath
      val name = p.getName
      val skip = Iterator
        .iterate(p)(_.getParent)
        .takeWhile(x => x != null && x.toUri.getPath.length > base.length)
        .exists(x => x.getName.startsWith("_") || x.getName.startsWith("."))
      if !skip then b += (p.toUri.getPath.stripPrefix(base).stripPrefix("/") -> p)
    b.result().sortBy(_._1)

  private def str(js: ujson.Value, keys: String*): String =
    keys
      .foldLeft(js)((j, k) =>
        j.obj.getOrElse(k, throw new IllegalArgumentException(s"missing key '$k'"))
      )
      .str

  /** Resolve upstream manifests and hash every input file the job reads. */
  def resolve(spec: RunSpec, conf: Configuration): ResolvedInputs =
    val hadoopManifestPath           = s"${spec.hadoopRunRoot}/$HadoopManifest"
    val decisionManifestPath         = s"${spec.decisionRoot}/$DecisionManifest"
    val hadoopJs                     = ujson.read(readText(hadoopManifestPath, conf))
    val decisionJs                   = ujson.read(readText(decisionManifestPath, conf))
    val (hadoopBytes, hadoopSha)     = sha256(new Path(hadoopManifestPath), conf)
    val (decisionBytes, decisionSha) = sha256(new Path(decisionManifestPath), conf)

    val hadoopFiles = InputTables.HadoopTables.flatMap { t =>
      dataFiles(spec.hadoopRunRoot, s"${spec.hadoopRunRoot}/${InputTables.ExportDir}/$t", conf)
    }
    val decisionFiles = InputTables.DecisionTables.flatMap { t =>
      dataFiles(spec.decisionRoot, s"${spec.decisionRoot}/$t", conf)
    }
    def hashed(root: String, files: Vector[(String, Path)]): Vector[InputFile] =
      files.map { (rel, p) =>
        val (bytes, hex) = sha256(p, conf)
        InputFile(root, rel, bytes, hex)
      }
    val files =
      Vector(
        InputFile("hadoop", HadoopManifest, hadoopBytes, hadoopSha),
        InputFile("decisions", DecisionManifest, decisionBytes, decisionSha)
      ) ++ hashed("hadoop", hadoopFiles) ++ hashed("decisions", decisionFiles)

    ResolvedInputs(
      hadoopRunId = str(hadoopJs, "runId"),
      datasetSnapshot = str(hadoopJs, "datasetSnapshot"),
      erPolicyVersion = str(decisionJs, "policyVersion"),
      decisionInputRunId = str(decisionJs, "input", "runId"),
      decisionManifestSha256 = s"sha256:$decisionSha",
      hadoopManifestSha256 = s"sha256:$hadoopSha",
      files = files
    )

  /** The core run manifest of a run: the input of `RunId.derive`. */
  def coreManifest(spec: RunSpec, resolved: ResolvedInputs, build: BuildIdentity): RunManifest =
    val parameters = spec.parameters ++ Map(
      "upstream.hadoop-run-id"            -> resolved.hadoopRunId,
      "upstream.dataset-snapshot"         -> resolved.datasetSnapshot,
      "upstream.er-policy-version"        -> resolved.erPolicyVersion,
      "upstream.decision-manifest-sha256" -> resolved.decisionManifestSha256,
      "upstream.hadoop-manifest-sha256"   -> resolved.hadoopManifestSha256,
      "build.git-commit"                  -> build.gitCommit,
      "build.git-dirty"                   -> build.gitDirty.toString
    )
    RunManifest(
      schemaVersion = RecordKind.RunManifest.current,
      jobName = spec.jobName,
      codeVersion = SparkGraphVersions.CodeVersion,
      configVersion = 1,
      inputs = resolved.files.map(_.recorded).sorted,
      parameters = parameters,
      nonce = spec.nonce
    )

  def runId(manifest: RunManifest): String = RunId.derive(manifest)
