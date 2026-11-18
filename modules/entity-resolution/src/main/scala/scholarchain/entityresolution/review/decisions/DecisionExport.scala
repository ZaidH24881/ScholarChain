package scholarchain.entityresolution.review.decisions

import java.io.{BufferedOutputStream, InputStream}
import java.nio.file.{Files, Path}
import java.security.MessageDigest
import java.util.Locale
import scala.jdk.CollectionConverters.*
import scholarchain.core.*
import scholarchain.core.config.EntityResolutionConfig
import scholarchain.entityresolution.adjudication.{Adjudication, AdjudicationPrompt, PromptTemplate}
import scholarchain.entityresolution.evaluation.{
  AdjudicationExpectation,
  AdjudicationOverlay,
  AdjudicationReuse,
  LlmVerdict,
  ReuseCounts,
  ReuseTarget,
  ReusedVerdict
}
import scholarchain.entityresolution.policy.{
  DecisionContext,
  MatchPath,
  MatchPolicy,
  PolicyDecision,
  ScoringPolicy,
  SupplementaryFeatures
}
import scholarchain.entityresolution.review.{AdjudicationMain, ExportReader, ReviewQueueMain}

/**
 * Slice-wide export of the configured match policy's decisions (Phase 6 work order 01).
 *
 * It decides every researcher and work match candidate of one local run root under the configured
 * policy (`er-v3`) and writes one core `MatchDecision` per candidate, so that later stages read
 * identity decisions as versioned files described by `core`, never through a compile-time
 * dependency on this module.
 *
 * Adjudication is reuse only. Earlier adjudication decisions are applied through
 * [[AdjudicationReuse.reusable]], with the same rules as the reuse overlay of the evaluation: the
 * candidate must be LLM-eligible under the configured policy, and the decision must have the
 * expected model, prompt version, and (earlier) policy version, and the reuse hash of the current
 * request as its content hash. No adjudicator or transport is built here, so no model call is
 * possible. An eligible candidate without a reusable decision stays UNRESOLVED on the probabilistic
 * path.
 *
 * Inputs read: the run root's `_run-manifest.json`, its J07 `works` and `match-candidates`, and,
 * when given, one adjudication decisions file and its summary. Nothing else is read; in particular
 * no human review file. Nothing under the run root is written.
 *
 * Output, under the output root:
 *
 *   - `researcher-decisions/part-00000.jsonl` and `work-decisions/part-00000.jsonl`: one decision
 *     per line, sorted by candidate ID (`provenance.sourceRecordId`);
 *   - `_decision-manifest.json`: inputs and their hashes, policy, thresholds, adjudication source,
 *     outputs and their hashes, counts;
 *   - `_decision-summary.json`: counts by entity type, outcome, and match path, and reuse counts.
 *
 * The same inputs, flags, and output root give byte-identical files; no clock is read.
 */
object DecisionExport:
  val Version: String = "er-decision-export-v1"

  /** Default `decidedAt` of every decision: a constant, so the output is reproducible. */
  val DefaultDecidedAt: String = "2026-11-17T00:00:00Z"

  val ResearcherDir: String = "researcher-decisions"
  val WorkDir: String       = "work-decisions"
  val PartFile: String      = "part-00000.jsonl"
  val ManifestFile: String  = "_decision-manifest.json"
  val SummaryFile: String   = "_decision-summary.json"

  /** Output directory of an entity type's decisions. */
  def dirOf(t: MatchEntityType): String = t match
    case MatchEntityType.AuthorMention => ResearcherDir
    case MatchEntityType.Work          => WorkDir

  /** Reason codes added by the export; the policy's own codes are unchanged. */
  object Reasons:
    /** Prefix of `LLM_REUSED_FROM_POLICY:<policy the reused decision was made under>`. */
    val ReusedFromPolicy: String = "LLM_REUSED_FROM_POLICY"

    /** Prefix of `ADJUDICATION_SOURCE:<sha256 of the adjudication decisions file>`. */
    val Source: String = "ADJUDICATION_SOURCE"

    /** An eligible candidate for which the given source holds no reusable decision. */
    val NoReusableDecision: String = "LLM_NO_REUSABLE_DECISION"

  /** An adjudication decisions file, its summary, and the values its decisions must carry. */
  final case class AdjudicationSource(
      decisions: Path,
      summary: Path,
      expected: AdjudicationExpectation
  )

  /** A read and checked adjudication source. */
  final case class LoadedSource(
      source: AdjudicationSource,
      template: PromptTemplate,
      decisions: Vector[MatchDecision],
      decisionsSha256: String,
      summarySha256: String
  )

  /** The reuse that applies to the decisions: source policy and hash, and verdicts by candidate. */
  final case class Reuse(
      policy: String,
      sourceSha256: String,
      reused: Map[String, ReusedVerdict],
      counts: ReuseCounts
  )

  /** One output decision, reduced to what the files and the counts need. */
  final case class Row(
      candidateId: String,
      entityType: MatchEntityType,
      outcome: MatchOutcome,
      path: MatchPath,
      eligible: Boolean,
      json: Array[Byte]
  )

  /** A hashed file: its path as recorded, its size, and its `sha256:` content hash. */
  final case class FileHash(path: String, bytes: Long, sha256: String)

  /** Everything the export writes, built before any file is written. */
  final case class Built(
      identity: ReviewQueueMain.RunIdentity,
      inputFiles: Vector[FileHash],
      rows: Vector[Row],
      reuse: Option[Reuse],
      source: Option[LoadedSource]
  ):
    def of(t: MatchEntityType): Vector[Row] = rows.filter(_.entityType == t)

  // Streaming SHA-256 of a file, rendered as a core content hash.
  def sha256File(p: Path): String =
    val md               = MessageDigest.getInstance("SHA-256")
    val in: InputStream  = Files.newInputStream(p)
    val buf: Array[Byte] = new Array[Byte](1 << 16)
    try
      var n = in.read(buf)
      while n >= 0 do
        if n > 0 then md.update(buf, 0, n)
        n = in.read(buf)
    finally in.close()
    StableHash.ContentHashPrefix + md.digest().map(b => f"${b & 0xff}%02x").mkString

  /** Read the source and check its summary against the expected values. */
  def loadSource(s: AdjudicationSource): Either[String, LoadedSource] =
    for
      template  <- AdjudicationPrompt.byVersion(s.expected.promptVersion)
      summary   <- AdjudicationOverlay.readSummary(s.summary)
      _         <- AdjudicationOverlay.checkSummary(summary, s.expected)
      decisions <- AdjudicationOverlay.readDecisions(s.decisions)
    yield LoadedSource(s, template, decisions, sha256File(s.decisions), sha256File(s.summary))

  private def parts(dir: Path): Vector[Path] =
    val s = Files.list(dir)
    try
      s.iterator()
        .asScala
        .filter(p => p.getFileName.toString.startsWith("part-") && Files.isRegularFile(p))
        .toVector
        .sortBy(_.getFileName.toString)
    finally s.close()

  /** The run manifest and every part file the export reads, relative to the run root, hashed. */
  def inputFiles(runRoot: Path, reader: ExportReader): Vector[FileHash] =
    val files = runRoot.resolve("_run-manifest.json") +:
      (reader.candidateDirs ++ reader.workDirs).flatMap(parts)
    files.map { p =>
      FileHash(runRoot.relativize(p).toString, Files.size(p), sha256File(p))
    }

  private def decideOne(
      c: MatchCandidate,
      inputs: ReviewQueueMain.Inputs,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext
  ): Either[String, PolicyDecision] =
    MatchPolicy.decide(c, ReviewQueueMain.supplementary(c, inputs), cfg, ctx)

  /**
   * One reuse target per candidate of the run: LLM eligibility under the configured policy and the
   * reuse hash of the candidate's adjudication request (as in the evaluation's reuse targets). The
   * target's pair ID is the candidate ID; no pair or split is derived.
   */
  def targets(
      reader: ExportReader,
      inputs: ReviewQueueMain.Inputs,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext,
      src: LoadedSource
  ): Either[String, Vector[ReuseTarget]] =
    // Local, single-threaded accumulators of one pass; never shared.
    val out                 = Vector.newBuilder[ReuseTarget]
    var err: Option[String] = None
    val from                = src.source.expected.policyVersion
    val visited             = reader.foreach[MatchCandidate](reader.candidateDirs) { c =>
      if err.isEmpty then
        val built = for
          d   <- decideOne(c, inputs, cfg, ctx)
          req <- AdjudicationMain.requestOf(d, c, inputs, cfg)
        yield ReuseTarget(
          c.candidateId,
          c.candidateId,
          c.leftId,
          c.rightId,
          false,
          Adjudication.eligible(d),
          req.map(AdjudicationReuse.reuseHash(src.template, _, from))
        )
        built match
          case Left(e)  => err = Some(e)
          case Right(t) => out += t
    }
    for
      _ <- visited
      _ <- err.toLeft(())
    yield out.result()

  private def addReason(d: MatchDecision, code: String): MatchDecision =
    d.copy(reasonCodes = (d.reasonCodes :+ code).distinct)

  /**
   * The reused verdict applied to eligible decision `d`, with the adjudicator's mapping: accept is
   * ACCEPTED (confidence = score), reject is REJECTED (confidence = 1 - score), and an abstain or
   * an invalid reply is UNRESOLVED (confidence 0), all on `LLM_ADJUDICATED`. The IDs, features,
   * run, snapshot, and policy version stay the configured policy's; model, prompt, and content hash
   * (the adjudication input hash) come from the reused decision.
   */
  def adjudicated(d: PolicyDecision, r: ReusedVerdict, reuse: Reuse): MatchDecision =
    import Adjudication.Reasons as A
    val score                         = d.score.value
    val (outcome, reason, confidence) = r.verdict match
      case LlmVerdict.Accept => (MatchOutcome.Accepted, A.Accepted, score)
      case LlmVerdict.Reject => (MatchOutcome.Rejected, A.Rejected, 1.0 - score)
      case _                 =>
        (MatchOutcome.Unresolved, if r.invalid then A.InvalidResponse else A.Abstained, 0.0)
    val base  = d.decision
    val codes = (MatchPath.LlmAdjudicated.reasonCode +:
      base.reasonCodes.filterNot(_.startsWith(MatchPath.ReasonPrefix))) ++ Vector(
      reason,
      s"${Reasons.ReusedFromPolicy}:${reuse.policy}",
      s"${Reasons.Source}:${reuse.sourceSha256}"
    )
    val rule = s"LLM_${r.verdict.wire.toUpperCase(Locale.ROOT)}"
    base.copy(
      sourceId = d.candidate.leftId,
      targetId = d.candidate.rightId,
      decision = outcome,
      confidence = confidence,
      modelVersion = r.decision.modelVersion,
      promptVersion = r.decision.promptVersion,
      rulesFired = (base.rulesFired :+ rule).distinct,
      reasonCodes = codes.distinct,
      provenance = base.provenance.copy(contentHash = r.decision.provenance.contentHash)
    )

  /**
   * The exported decision of `d`. A decision that is not LLM-eligible is the policy's, unchanged.
   * An eligible one takes its reused verdict, or stays UNRESOLVED with `LLM_DISABLED` (no source
   * given) or `LLM_NO_REUSABLE_DECISION` (no reusable decision in the source).
   */
  def exported(d: PolicyDecision, reuse: Option[Reuse]): MatchDecision =
    if !Adjudication.eligible(d) then d.decision
    else
      reuse match
        case None    => addReason(d.decision, Adjudication.Reasons.Disabled)
        case Some(r) =>
          r.reused.get(d.candidate.candidateId) match
            case None    => addReason(d.decision, Reasons.NoReusableDecision)
            case Some(v) => adjudicated(d, v, r)

  private def validated(d: MatchDecision): Either[String, MatchDecision] =
    Validation
      .validate(d)
      .left
      .map(es => s"decision ${d.provenance.sourceRecordId}: ${es.mkString("; ")}")

  private def rowOf(c: MatchCandidate, d: PolicyDecision, out: MatchDecision): Either[String, Row] =
    MatchPath
      .fromReasonCodes(out.reasonCodes)
      .toRight(s"decision ${c.candidateId} has no single match path")
      .map { path =>
        val json = Json.encode(out).getBytes(java.nio.charset.StandardCharsets.UTF_8)
        Row(c.candidateId, c.entityType, out.decision, path, Adjudication.eligible(d), json)
      }

  private def decideAll(
      reader: ExportReader,
      inputs: ReviewQueueMain.Inputs,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext,
      reuse: Option[Reuse]
  ): Either[String, Vector[Row]] =
    // Local, single-threaded accumulators of one pass; never shared.
    val out                 = Vector.newBuilder[Row]
    var err: Option[String] = None
    val visited             = reader.foreach[MatchCandidate](reader.candidateDirs) { c =>
      if err.isEmpty then
        val built = for
          d   <- decideOne(c, inputs, cfg, ctx)
          dec <- validated(exported(d, reuse))
          row <- rowOf(c, d, dec)
        yield row
        built match
          case Left(e)  => err = Some(e)
          case Right(r) => out += r
    }
    for
      _ <- visited
      _ <- err.toLeft(())
      rows = out.result()
      _ <- unique(rows)
    yield rows.sortBy(r => (r.entityType.ordinal, r.candidateId))

  private def unique(rows: Vector[Row]): Either[String, Unit] =
    val ids = rows.map(_.candidateId)
    if ids.distinct.size == ids.size then Right(())
    else Left(s"the run root repeats candidate IDs: ${ids.diff(ids.distinct).distinct.sorted.head}")

  private def reuseOf(
      src: LoadedSource,
      reader: ExportReader,
      inputs: ReviewQueueMain.Inputs,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext
  ): Either[String, Reuse] =
    for
      ts <- targets(reader, inputs, cfg, ctx, src)
      v  <- AdjudicationReuse.reusable(ts, src.decisions, src.source.expected)
    yield Reuse(src.source.expected.policyVersion, src.decisionsSha256, v.reused, v.counts)

  /**
   * Decide every candidate of `runRoot` under `cfg`, applying reusable decisions of `source`. Reads
   * only; `Left` on any refusal, with nothing built.
   */
  def build(
      runRoot: Path,
      cfg: EntityResolutionConfig,
      decidedAt: String,
      source: Option[AdjudicationSource]
  ): Either[String, Built] =
    val reader = ExportReader(runRoot)
    for
      _        <- MatchPolicy.checkConfig(cfg)
      identity <- ReviewQueueMain.runIdentity(runRoot)
      _        <-
        if reader.candidateDirs.nonEmpty then Right(())
        else Left("the run root has no j07-export/match-candidates")
      loaded <- source.fold(Right(None): Either[String, Option[LoadedSource]])(s =>
        loadSource(s).map(Some(_))
      )
      in <- ReviewQueueMain.loadInputs(reader)
      ctx = DecisionContext(identity.runId, decidedAt)
      reuse <- loaded.fold(Right(None): Either[String, Option[Reuse]])(l =>
        reuseOf(l, reader, in, cfg, ctx).map(Some(_))
      )
      rows <- decideAll(reader, in, cfg, ctx, reuse)
    yield Built(identity, inputFiles(runRoot, reader), rows, reuse, loaded)

  // ---- Rendering -------------------------------------------------------------------------------

  private def num(n: Long): ujson.Value = ujson.Num(n.toDouble)

  private val EntityTypes: Vector[MatchEntityType] = MatchEntityType.values.toVector

  /** Count of rows per entity type, outcome, and path: every combination, zeros included. */
  def grid(rows: Vector[Row]): Vector[(MatchEntityType, MatchOutcome, MatchPath, Int)] =
    val n = rows.groupBy(r => (r.entityType, r.outcome, r.path)).view.mapValues(_.size).toMap
    for
      t <- EntityTypes
      o <- MatchOutcome.values.toVector
      p <- MatchPath.values.toVector
    yield (t, o, p, n.getOrElse((t, o, p), 0))

  def reuseJson(c: ReuseCounts): ujson.Value = ujson.Obj(
    "reused"             -> num(c.reused),
    "accept"             -> num(c.accept),
    "reject"             -> num(c.reject),
    "abstain"            -> num(c.abstain),
    "abstainInvalid"     -> num(c.invalid),
    "evidenceMismatch"   -> num(c.evidenceMismatch),
    "keyMismatch"        -> num(c.keyMismatch),
    "failed"             -> num(c.failed),
    "noDecision"         -> num(c.noDecision),
    "noMatchingDecision" -> num(c.noMatchingDecision),
    "ineligibleIgnored"  -> num(c.ineligibleIgnored)
  )

  private def perEntity(rows: Vector[Row])(f: Row => Boolean): ujson.Value =
    ujson.Obj.from(EntityTypes.map(t => t.wire -> num(rows.count(r => r.entityType == t && f(r)))))

  /** The summary file's text. */
  def summaryText(b: Built, cfg: EntityResolutionConfig): String =
    val rows      = b.rows
    val byOutcome = for
      t <- EntityTypes
      o <- MatchOutcome.values.toVector
    yield ujson.Obj(
      "entityType" -> t.wire,
      "outcome"    -> o.wire,
      "count"      -> num(rows.count(r => r.entityType == t && r.outcome == o))
    )
    val llm = MatchPath.LlmAdjudicated
    val obj = ujson.Obj(
      "exportVersion"       -> Version,
      "policyVersion"       -> cfg.policyVersion,
      "inputRunId"          -> b.identity.runId,
      "decisions"           -> perEntity(rows)(_ => true),
      "unresolved"          -> perEntity(rows)(_.outcome == MatchOutcome.Unresolved),
      "byEntityOutcome"     -> ujson.Arr.from(byOutcome),
      "byEntityOutcomePath" -> ujson.Arr.from(grid(rows).map { (t, o, p, n) =>
        ujson.Obj(
          "entityType" -> t.wire,
          "outcome"    -> o.wire,
          "matchPath"  -> p.wire,
          "count"      -> num(n)
        )
      }),
      "llmBand" -> ujson.Obj(
        "eligible"          -> perEntity(rows)(_.eligible),
        "adjudicated"       -> perEntity(rows)(_.path == llm),
        "unresolvedPending" -> perEntity(rows)(r => r.eligible && r.path != llm)
      ),
      "reuse" -> b.reuse.fold(ujson.Null: ujson.Value)(r => reuseJson(r.counts))
    )
    ujson.write(obj, indent = 2) + "\n"

  private def fileJson(f: FileHash): ujson.Value =
    ujson.Obj("path" -> f.path, "bytes" -> num(f.bytes), "sha256" -> f.sha256)

  private def sourceJson(s: LoadedSource): ujson.Value =
    val e = s.source.expected
    ujson.Obj(
      "decisionsPath"          -> s.source.decisions.toString,
      "decisionsSha256"        -> s.decisionsSha256,
      "decisionsRecords"       -> num(s.decisions.size),
      "summaryPath"            -> s.source.summary.toString,
      "summarySha256"          -> s.summarySha256,
      "scope"                  -> e.scope,
      "modelId"                -> e.modelId,
      "promptVersion"          -> e.promptVersion,
      "decisionsPolicyVersion" -> e.policyVersion,
      "match" -> ("eligible-under-policy+model+prompt+decisions-policy+input-hash; " +
        "input hash = request with policyVersion set to the decisions' policy"),
      "mapping" -> ("accept:ACCEPTED/LLM_ADJUDICATED,reject:REJECTED/LLM_ADJUDICATED," +
        "abstain-or-invalid:UNRESOLVED/LLM_ADJUDICATED,no-reusable-decision:UNRESOLVED/PROBABILISTIC"),
      "modelCalls" -> num(0)
    )

  /** The manifest's text; `outputs` are the decision files as written. */
  def manifestText(
      b: Built,
      cfg: EntityResolutionConfig,
      runRoot: String,
      decidedAt: String,
      outputs: Vector[(FileHash, Int)]
  ): String =
    val id  = b.identity
    val obj = ujson.Obj(
      "exportVersion"        -> Version,
      "generator"            -> "scholarchain.entityresolution.review.decisions.DecisionExportMain",
      "recordKind"           -> RecordKind.MatchDecision.current,
      "policyVersion"        -> cfg.policyVersion,
      "scoringPolicyVersion" -> ScoringPolicy.Version,
      "featureSets"          -> ujson.Obj(
        "AUTHOR_MENTION" -> MatchPolicy.featureSetVersion(MatchEntityType.AuthorMention),
        "WORK"           -> MatchPolicy.featureSetVersion(MatchEntityType.Work),
        "supplementary"  -> SupplementaryFeatures.Version
      ),
      "thresholds" -> ujson.Obj(
        "source"              -> "ConfigLoader.loadEntityResolution",
        "acceptThreshold"     -> cfg.acceptThreshold,
        "rejectThreshold"     -> cfg.rejectThreshold,
        "llmBandMin"          -> cfg.llmBandMin,
        "llmBandMax"          -> cfg.llmBandMax,
        "effectiveLlmBandMax" -> cfg.effectiveLlmBandMax
      ),
      "decidedAt" -> decidedAt,
      "ordering"  -> "per entity type, ascending candidate ID (provenance.sourceRecordId)",
      "input"     -> ujson.Obj(
        "runRoot"             -> runRoot,
        "runId"               -> id.runId,
        "manifestRunId"       -> id.manifestRunId,
        "runLabel"            -> id.runLabel,
        "datasetSnapshot"     -> id.datasetSnapshot,
        "recordPolicyVersion" -> id.recordPolicyVersion,
        "runManifestSha256"   -> id.manifestSha256,
        "files"               -> ujson.Arr.from(b.inputFiles.map(fileJson))
      ),
      "adjudication" -> b.source.fold(ujson.Null: ujson.Value)(sourceJson),
      "outputs"      -> ujson.Arr.from(outputs.map { (f, n) =>
        ujson
          .Obj("path" -> f.path, "records" -> num(n), "bytes" -> num(f.bytes), "sha256" -> f.sha256)
      }),
      "summaryFile" -> SummaryFile,
      "counts"      -> ujson.Obj(
        "decisions"  -> perEntity(b.rows)(_ => true),
        "accepted"   -> perEntity(b.rows)(_.outcome == MatchOutcome.Accepted),
        "rejected"   -> perEntity(b.rows)(_.outcome == MatchOutcome.Rejected),
        "unresolved" -> perEntity(b.rows)(_.outcome == MatchOutcome.Unresolved),
        "conflict"   -> perEntity(b.rows)(_.outcome == MatchOutcome.Conflict)
      )
    )
    ujson.write(obj, indent = 2) + "\n"

  // ---- Writing ---------------------------------------------------------------------------------

  /** Refuses an output root inside the run root: the run root is never written. */
  def checkOutRoot(runRoot: Path, outRoot: Path): Either[String, Unit] =
    val in  = runRoot.toAbsolutePath.normalize
    val out = outRoot.toAbsolutePath.normalize
    if out.startsWith(in) then Left("the output root lies inside the run root; refusing to write")
    else if in.startsWith(out) then Left("the output root contains the run root; refusing to write")
    else Right(())

  private def writeRows(file: Path, rows: Vector[Row]): Unit =
    Files.createDirectories(file.getParent)
    val out = new BufferedOutputStream(Files.newOutputStream(file), 1 << 16)
    try rows.foreach { r => out.write(r.json); out.write('\n') }
    finally out.close()

  /** Write the built export under `outRoot`; returns the written decision files and counts. */
  def write(
      outRoot: Path,
      b: Built,
      cfg: EntityResolutionConfig,
      runRoot: String,
      decidedAt: String
  ): Vector[(FileHash, Int)] =
    val outputs = EntityTypes.map { t =>
      val rel  = s"${dirOf(t)}/$PartFile"
      val file = outRoot.resolve(dirOf(t)).resolve(PartFile)
      val rows = b.of(t)
      writeRows(file, rows)
      (FileHash(rel, Files.size(file), sha256File(file)), rows.size)
    }
    val utf8 = java.nio.charset.StandardCharsets.UTF_8
    Files.write(outRoot.resolve(SummaryFile), summaryText(b, cfg).getBytes(utf8))
    Files.write(
      outRoot.resolve(ManifestFile),
      manifestText(b, cfg, runRoot, decidedAt, outputs).getBytes(utf8)
    )
    outputs
