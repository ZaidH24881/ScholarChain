package scholarchain.storage.local

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.security.MessageDigest
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal
import scholarchain.core.{Json, MatchDecision, RunId, RunManifest}
import scholarchain.storage.*

// ---------------------------------------------------------------------------------------------
// LOCAL STAND-IN (Phase 9, work order 03, gap G1): the entity-resolution decision output of a
// Spark run, loaded into the EntityLinkCache of the local runtime. Read only: nothing is written to
// the ER directory or the Spark run.
// ---------------------------------------------------------------------------------------------

/** One researcher-decision file the run consumed: its path under the ER directory and SHA-256. */
final case class ErDecisionFile(relativePath: String, sha256Hex: String)

/**
 * What one ER load did: the files (each verified against the Spark run manifest), the policy
 * version of the decisions, lines read, cache items written or already present, decisions per
 * outcome, and the distinct source and target identifiers.
 */
final case class ErDecisionReport(
    decisionManifestSha256Hex: String,
    files: Vector[ErDecisionFile],
    policyVersion: String,
    linesRead: Long,
    written: Long,
    unchanged: Long,
    byOutcome: Map[String, Long],
    distinctSources: Int,
    distinctTargets: Int
)

object LocalErDecisions:
  /** The Spark run manifest at the run root, and its core `RunManifest` field. */
  val RunManifestFile: String  = "_run-manifest.json"
  val RunManifestField: String = "manifest"

  /** The ER output's own manifest, and the directory of researcher decisions (`MatchDecision`). */
  val DecisionManifestFile: String = "_decision-manifest.json"
  val ResearcherDecisions: String  = "researcher-decisions"

  /** The input root name under which the Spark run manifest lists the ER output's files. */
  val InputRoot: String = "decisions"

  private def mismatch(msg: String) = StorageError.ErOutputMismatch(msg)

  private def io[A](what: String)(f: => A): Either[StorageError, A] =
    try Right(f)
    catch case NonFatal(e) => Left(StorageError.Invalid(s"local runtime cannot $what: $e"))

  /** Lower-case hex SHA-256 of a file, streamed (the decision files are large). */
  def sha256Hex(p: Path): Either[StorageError, String] =
    io(s"hash $p") {
      val md  = MessageDigest.getInstance("SHA-256")
      val in  = Files.newInputStream(p)
      val buf = new Array[Byte](1 << 20)
      try
        var n = in.read(buf)
        while n >= 0 do
          md.update(buf, 0, n)
          n = in.read(buf)
      finally in.close()
      java.util.HexFormat.of().formatHex(md.digest())
    }

  /** The core run manifest of the Spark run at `runRoot` (its `_run-manifest.json`). */
  def runManifest(runRoot: Path): Either[StorageError, RunManifest] =
    val p = runRoot.resolve(RunManifestFile)
    for
      _ <- Either.cond(
        Files.isRegularFile(p),
        (),
        mismatch(s"the Spark run has no $RunManifestFile, so its ER input cannot be verified")
      )
      raw <- io(s"read $p")(ujson.read(Files.readAllBytes(p)))
      js  <- raw.objOpt
        .flatMap(_.get(RunManifestField))
        .toRight(mismatch(s"$RunManifestFile has no '$RunManifestField' run manifest"))
      rm <- Json
        .decode[RunManifest](ujson.write(js))
        .left
        .map(m => mismatch(s"$RunManifestFile '$RunManifestField' is not a run manifest: $m"))
    yield rm

  /** `decisions:<path>#sha256=<hex>` inputs of a run manifest, as path to hex. */
  private def consumedInputs(rm: RunManifest): Map[String, String] =
    val prefix = s"$InputRoot:"
    rm.inputs
      .filter(_.startsWith(prefix))
      .map(_.drop(prefix.length).split("#sha256=", 2))
      .collect { case Array(path, hex) => path -> hex }
      .toMap

  /**
   * Check that the Spark run `runId` (root `runRoot`) consumed the ER output in `erDir`, and return
   * its researcher-decision files. The run's core run manifest must derive `runId` (so it is this
   * run's manifest), and its `inputs` must list `decisions:_decision-manifest.json#sha256=<h>` with
   * the hash of the directory's decision manifest, and exactly the directory's researcher-decision
   * files, each with its current hash. Any difference is [[StorageError.ErOutputMismatch]].
   */
  def verify(
      runRoot: Path,
      erDir: Path,
      runId: String
  ): Either[StorageError, (String, Vector[(ErDecisionFile, Path)])] =
    for
      rm <- runManifest(runRoot)
      _  <- Either.cond(
        RunId.derive(rm) == runId,
        (),
        mismatch(s"$RunManifestFile derives run ${RunId.derive(rm)}, not $runId")
      )
      consumed = consumedInputs(rm)
      mPath    = erDir.resolve(DecisionManifestFile)
      _ <- Either.cond(
        Files.isRegularFile(mPath),
        (),
        mismatch(s"$erDir has no $DecisionManifestFile")
      )
      mHash <- sha256Hex(mPath)
      _     <- Either.cond(
        consumed.get(DecisionManifestFile).contains(mHash),
        (),
        mismatch(
          s"$DecisionManifestFile has sha256 $mHash; run $runId consumed " +
            consumed.get(DecisionManifestFile).fold("none")(identity)
        )
      )
      dir = erDir.resolve(ResearcherDecisions)
      names <- io(s"list $dir") {
        if !Files.isDirectory(dir) then Vector.empty
        else
          val s = Files.list(dir)
          try
            s.iterator.asScala
              .filter(Files.isRegularFile(_))
              .map(_.getFileName.toString)
              .filterNot(n => n.startsWith(".") || n.startsWith("_"))
              .toVector
              .sorted
          finally s.close()
      }
      files <- names.foldLeft[Either[StorageError, Vector[(ErDecisionFile, Path)]]](
        Right(Vector.empty)
      ) { (acc, n) =>
        acc.flatMap(v =>
          sha256Hex(dir.resolve(n)).map(h =>
            v :+ (ErDecisionFile(s"$ResearcherDecisions/$n", h) -> dir.resolve(n))
          )
        )
      }
      expected = consumed.filter(_._1.startsWith(ResearcherDecisions + "/"))
      found    = files.map((f, _) => f.relativePath -> f.sha256Hex).toMap
      _ <- Either.cond(
        expected.nonEmpty && expected == found,
        (),
        mismatch(
          s"run $runId consumed researcher decisions ${expected.toVector.sorted.mkString(", ")}; " +
            s"$erDir holds ${found.toVector.sorted.mkString(", ")}"
        )
      )
    yield (mHash, files)

  /**
   * Verify (see [[verify]]), then put every researcher decision into `cache` (strict core decoding
   * and validation, one write per decision; a replay of the same decision is unchanged, a different
   * decision under the same key is a conflict). Every decision must carry one policy version.
   */
  def load(
      runRoot: Path,
      erDir: Path,
      runId: String,
      cache: EntityLinkCache
  ): Either[StorageError, ErDecisionReport] =
    verify(runRoot, erDir, runId).flatMap((mHash, files) => loadVerified(mHash, files, cache))

  /** The load step of [[load]], on files [[verify]] returned. */
  def loadVerified(
      mHash: String,
      files: Vector[(ErDecisionFile, Path)],
      cache: EntityLinkCache
  ): Either[StorageError, ErDecisionReport] =
    locally {
      var lines     = 0L
      var written   = 0L
      var unchanged = 0L
      val outcomes  = scala.collection.mutable.TreeMap.empty[String, Long]
      val policies  = scala.collection.mutable.TreeSet.empty[String]
      val sources   = scala.collection.mutable.HashSet.empty[String]
      val targets   = scala.collection.mutable.HashSet.empty[String]

      def one(rel: String, n: Long, line: String): Either[StorageError, Unit] =
        for
          d <- Json
            .decode[MatchDecision](line)
            .left
            .map(m => StorageError.Invalid(s"$rel line $n: $m"))
          r <- cache.put(d).left.map {
            case StorageError.Conflict(w, x) => StorageError.Conflict(w, s"$rel line $n: $x")
            case e                           => e
          }
        yield
          r match
            case PutOnce.Written   => written += 1
            case PutOnce.Unchanged => unchanged += 1
          outcomes(d.decision.wire) = outcomes.getOrElse(d.decision.wire, 0L) + 1L
          policies += d.provenance.policyVersion.getOrElse("")
          sources += d.sourceId
          targets += d.targetId

      val result = files.foldLeft[Either[StorageError, Unit]](Right(())) { case (acc, (f, p)) =>
        acc.flatMap { _ =>
          io(s"open $p")(Files.newBufferedReader(p, StandardCharsets.UTF_8)).flatMap { in =>
            try
              var out: Either[StorageError, Unit] = Right(())
              var n                               = 0L
              var line                            = in.readLine()
              while out.isRight && line != null do
                n += 1
                lines += 1
                if line.trim.nonEmpty then out = one(f.relativePath, n, line)
                line = in.readLine()
              out
            catch case NonFatal(e) => Left(StorageError.Invalid(s"cannot read $p: $e"))
            finally in.close()
          }
        }
      }
      for
        _ <- result
        _ <- Either.cond(
          policies.size == 1 && policies.head.nonEmpty,
          (),
          StorageError.Invalid(s"one policy version expected; found ${policies.mkString(", ")}")
        )
      yield ErDecisionReport(
        mHash,
        files.map(_._1),
        policies.head,
        lines,
        written,
        unchanged,
        outcomes.toMap,
        sources.size,
        targets.size
      )
    }
