package scholarchain.entityresolution.review.decisions

import java.nio.file.{Path, Paths}
import scholarchain.core.MatchOutcome
import scholarchain.core.config.{ConfigLoader, EntityResolutionConfig}
import scholarchain.entityresolution.evaluation.AdjudicationExpectation

/**
 * Entry point of the slice-wide decision export ([[DecisionExport]]). Usage:
 *
 * {{{
 *   entityResolution/runMain scholarchain.entityresolution.review.decisions.DecisionExportMain \
 *     --run-root <run root> --out-dir <output root> [--decided-at <ISO-8601 UTC instant>] \
 *     [--adjudication <decisions JSONL> --adjudication-summary <summary JSON> \
 *      --adjudication-model <model ID> --adjudication-scope <scope> \
 *      --adjudication-prompt-version <prompt version> \
 *      --adjudication-reuse-policy <policy of the decisions>]
 * }}}
 *
 * The six adjudication flags go together; without them every LLM-eligible candidate stays
 * UNRESOLVED with `LLM_DISABLED`. The thresholds and policy version come from
 * `ConfigLoader.loadEntityResolution`. No adjudicator is built and no model is called.
 *
 * Prints the counts by entity type, outcome, and match path, the reuse counts, and the written
 * files with their hashes.
 */
object DecisionExportMain:

  final case class Args(
      runRoot: Path,
      outDir: Path,
      decidedAt: String,
      source: Option[DecisionExport.AdjudicationSource]
  )

  val AdjudicationFlags: Vector[String] = Vector(
    "--adjudication",
    "--adjudication-summary",
    "--adjudication-model",
    "--adjudication-scope",
    "--adjudication-prompt-version",
    "--adjudication-reuse-policy"
  )

  def parseArgs(args: Seq[String]): Either[String, Args] =
    def opt(flag: String): Option[String] =
      val i = args.indexOf(flag)
      if i >= 0 && i + 1 < args.size then Some(args(i + 1)) else None
    def need(flag: String): Either[String, String] = opt(flag).toRight(s"missing $flag <value>")

    val present = AdjudicationFlags.filter(args.contains)
    val source  =
      if present.isEmpty then Right(None)
      else
        val missing = AdjudicationFlags.filter(f => opt(f).isEmpty)
        if missing.nonEmpty then
          Left(s"the adjudication source needs ${missing.mkString(", ")} with a value")
        else
          val v = AdjudicationFlags.map(f => opt(f).get)
          Right(
            Some(
              DecisionExport.AdjudicationSource(
                Paths.get(v(0)),
                Paths.get(v(1)),
                AdjudicationExpectation(v(3), v(2), v(5), v(4))
              )
            )
          )
    for
      root <- need("--run-root")
      out  <- need("--out-dir")
      src  <- source
    yield Args(
      Paths.get(root),
      Paths.get(out),
      opt("--decided-at").getOrElse(DecisionExport.DefaultDecidedAt),
      src
    )

  private def loadConfig: Either[String, EntityResolutionConfig] =
    ConfigLoader
      .loadEntityResolution(sys.env)
      .left
      .map(_.map(e => s"${e.path}: ${e.message}").mkString("; "))

  /** The printed report of a written export. */
  def report(
      b: DecisionExport.Built,
      cfg: EntityResolutionConfig,
      outDir: Path,
      outputs: Vector[(DecisionExport.FileHash, Int)]
  ): Vector[String] =
    val head = s"DECISION_EXPORT version=${DecisionExport.Version} policy=${cfg.policyVersion} " +
      s"accept=${cfg.acceptThreshold} reject=${cfg.rejectThreshold} " +
      s"llm_band=[${cfg.llmBandMin},${cfg.effectiveLlmBandMax}) input_run=${b.identity.runId} " +
      s"out=$outDir"
    val totals = b.rows.groupBy(_.entityType).toVector.sortBy(_._1.ordinal).map { (t, rs) =>
      val n = MatchOutcome.values.toVector.map(o => s"${o.wire}=${rs.count(_.outcome == o)}")
      s"DECISION_TOTAL entity=${t.wire} decisions=${rs.size} ${n.mkString(" ")} " +
        s"llm_eligible=${rs.count(_.eligible)}"
    }
    val cells = DecisionExport.grid(b.rows).collect {
      case (t, o, p, n) if n > 0 =>
        s"DECISION_COUNT entity=${t.wire} outcome=${o.wire} path=${p.wire} count=$n"
    }
    val reuse = b.reuse.toVector.map { r =>
      val c = r.counts
      s"REUSE_COUNTS from_policy=${r.policy} source=${r.sourceSha256} reused=${c.reused} " +
        s"accept=${c.accept} reject=${c.reject} abstain=${c.abstain} abstain_invalid=${c.invalid} " +
        s"evidence_mismatch=${c.evidenceMismatch} key_mismatch=${c.keyMismatch} " +
        s"failed=${c.failed} no_decision=${c.noDecision} " +
        s"no_matching_decision=${c.noMatchingDecision} ineligible_ignored=${c.ineligibleIgnored}"
    }
    val files = outputs.map { (f, n) =>
      s"OUTPUT ${f.path} records=$n bytes=${f.bytes} ${f.sha256}"
    }
    head +: (totals ++ cells ++ reuse ++ files)

  /** Build and write the export; the printed lines, or the reason for refusing. */
  def run(args: Seq[String]): Either[String, Vector[String]] =
    for
      a   <- parseArgs(args)
      _   <- DecisionExport.checkOutRoot(a.runRoot, a.outDir)
      cfg <- loadConfig
      b   <- DecisionExport.build(a.runRoot, cfg, a.decidedAt, a.source)
    yield
      val outputs = DecisionExport.write(a.outDir, b, cfg, a.runRoot.toString, a.decidedAt)
      report(b, cfg, a.outDir, outputs)

  def main(args: Array[String]): Unit =
    run(args.toSeq) match
      case Left(e) =>
        System.err.println(s"decision export failed: $e")
        sys.exit(1)
      case Right(lines) => lines.foreach(println)
