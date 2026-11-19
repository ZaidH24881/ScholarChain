package scholarchain.rag.runtime

import scholarchain.core.*
import scholarchain.storage.*
import scholarchain.storage.local.LocalRuntime

// ---------------------------------------------------------------------------------------------
// Stage 10 (Audit): the sink over storage QuerySessions, EvidenceBundles, and write-once objects,
// and the composer of the final (or abstaining) AnswerResponse.
// ---------------------------------------------------------------------------------------------

// Where the audit stage writes: storage QuerySessions, EvidenceBundles, and write-once objects.
trait AuditSink:
  def recordPlan(sessionId: String, plan: QueryPlan, createdAt: String): Read[Unit]
  def recordAnswer(sessionId: String, answer: AnswerResponse): Read[Unit]
  def putBundle(bundle: EvidenceBundle): Read[Unit]

  // Write the audit record once; returns its `s3://` location.
  def writeAudit(
      snapshot: String,
      runId: String,
      queryId: String,
      bytes: Array[Byte]
  ): Read[String]

object AuditSink:
  val Product: String = "query-audit"

  def key(snapshot: String, runId: String, bytes: Array[Byte]): Read[ObjectKey] =
    ObjectKey
      .contentFileName(StableHash.contentHash(bytes), "json")
      .left
      .map(StorageError.Invalid(_))
      .map(f => ObjectKey(S3Area.Reports, Product, snapshot, runId, f))

// The audit sink over the local runtime's audit directory.
final class LocalRuntimeAudit(rt: LocalRuntime) extends AuditSink:
  def recordPlan(sessionId: String, plan: QueryPlan, createdAt: String): Read[Unit] =
    rt.querySessions.recordPlan(sessionId, plan, createdAt).map(_ => ())

  def recordAnswer(sessionId: String, answer: AnswerResponse): Read[Unit] =
    rt.querySessions.recordAnswer(sessionId, answer).map(_ => ())

  def putBundle(bundle: EvidenceBundle): Read[Unit] = rt.evidenceBundles.put(bundle).map(_ => ())

  def writeAudit(snapshot: String, runId: String, queryId: String, bytes: Array[Byte]) =
    val ref = SourceRef(SourceType.ScholarChain, snapshot, queryId, runId)
    for
      k   <- AuditSink.key(snapshot, runId, bytes)
      out <- rt.auditWriteOnce.put(k, bytes, ref)
    yield out match
      case WriteOutcome.Created(b, key, _)   => s"s3://$b/$key"
      case WriteOutcome.Unchanged(b, key, _) => s"s3://$b/$key"

// The notes appended to an answer: removed claims and missing evidence. `missing` holds only the
// deterministic stages' entries (the bundle's missing list), never model text.
object AnswerNotes:
  def of(removed: Int, missing: Vector[String]): Vector[String] =
    val dropped = Option.when(removed > 0)(s"$removed claim(s) failed verification; removed.")
    val absent  = Option.when(missing.nonEmpty)(s"Missing evidence: ${missing.mkString("; ")}.")
    (dropped ++ absent).toVector

// Builds the final AnswerResponse from verified claims, or an abstaining one.
final class AnswerComposer(snapshot: String, synthesisVersion: String):
  private val ClaimV  = RecordKind.AnswerClaim.current
  private val AnswerV = RecordKind.AnswerResponse.current

  private def prov(queryId: String, runId: String, v: String, text: String, policy: String) =
    val hash = Some(StableHash.contentHash(text))
    Provenance(SourceType.ScholarChain, snapshot, queryId, runId, Some(policy), hash, v)

  def abstaining(
      queryId: String,
      runId: String,
      window: YearWindow,
      reason: AbstainReason,
      disclosures: Vector[String],
      evidenceIds: Vector[String],
      policy: String
  ): AnswerResponse =
    val head    = s"Abstaining (${reason.code}). ${reason.explanation}"
    val summary = (head +: disclosures).mkString(" ")
    val p       = prov(queryId, runId, AnswerV, summary, policy)
    AnswerResponse(AnswerV, queryId, summary, window, Vector.empty, Vector.empty, evidenceIds, p)

  private def uncertainty(ch: ClaimCheck): Option[String] =
    if ch.status == VerificationStatus.Verified then ch.claim.uncertainty
    else Some((ch.claim.uncertainty.toVector ++ ch.reasons).mkString("; ").take(1000))

  private def isMissing(ch: ClaimCheck): Boolean = ch.claim.kind == ClaimKind.MissingEvidence

  // The text an answer claim shows: a removed claim shows a fixed marker; a kept missing-evidence
  // claim shows the deterministic entries it cites; any other kept claim shows its verified text.
  private def shown(ch: ClaimCheck, missing: Vector[String]): (String, Option[String]) =
    if !ch.kept then (RemovedClaim.Text, Some(RemovedClaim.uncertainty(ch.status)))
    else if isMissing(ch) then
      val text = MissingEntries.textOf(ch.claim.evidenceIds, missing).mkString("; ")
      (text, Some(ch.reasons.mkString("; ")))
    else (ch.claim.text, uncertainty(ch))

  private def claimOf(q: String, runId: String, ch: ClaimCheck, missing: Vector[String]) =
    val c         = ch.claim
    val ids       = ch.citedKnown.filter(EvidenceId.validate(_).isRight).distinct
    val (text, u) = shown(ch, missing)
    val p         = prov(q, runId, ClaimV, text, synthesisVersion)
    val un        = u.filter(_.trim.nonEmpty)
    val unchecked = ch.status != VerificationStatus.Verified
    val why       = un.orElse(Option.when(unchecked)("not verified"))
    AnswerClaim(ClaimV, c.claimId, text, ids, ch.status, why, p)

  // Kept missing-evidence claims add nothing to the summary: the deterministic entries they cite
  // are already stated in the missing-evidence note.
  private def keptText(ch: ClaimCheck): Option[String] =
    if isMissing(ch) then None
    else if ch.status == VerificationStatus.Verified then Some(ch.claim.text)
    else Some(s"${ch.claim.text} [partially supported: ${ch.reasons.mkString("; ")}]")

  private def num(f: GraphFact, q: QuantityField): Option[Double] =
    f.quantities.find(_.field == q).map(_.value)

  private def claimIdsOf(v: VerificationResult, id: String): Vector[String] =
    v.checks.filter(c => c.kept && c.claim.values.researcherIds.contains(id)).map(_.claim.claimId)

  private def row(s: Candidate, f: GraphFact, v: VerificationResult): Option[ResearcherSummary] =
    val measure = f.detail.toMap.get("bridgeMeasure").flatMap(_.strOpt).getOrElse("bridge")
    val bridge  = num(f, QuantityField.BridgeScore).map(BridgeMetric(measure, _))
    val works   = f.works.map(_.workId).filter(WorkId.validate(_).isRight)
    for
      pc  <- num(f, QuantityField.PublicationCount)
      dc  <- num(f, QuantityField.DistinctCoauthorCount)
      wd  <- num(f, QuantityField.WeightedDegree)
      avg <- num(f, QuantityField.AverageCoauthorsPerPaper)
      mx  <- num(f, QuantityField.MaximumCoauthorsOnOnePaper)
      cid <- f.componentId
    yield ResearcherSummary(
      s.researcherId,
      s.displayName,
      pc.toLong,
      dc.toLong,
      wd,
      avg,
      mx.toLong,
      works,
      cid,
      f.communityId,
      bridge,
      claimIdsOf(v, s.researcherId)
    )

  private def isMetricOf(f: GraphFact, id: String, w: YearWindow): Boolean =
    f.kind == FactKind.Metric && f.entityId == id && f.window.contains(w)

  private def rowOf(b: BuiltBundle, s: Candidate, w: YearWindow, v: VerificationResult) =
    b.graph.map(_._2).find(isMetricOf(_, s.researcherId, w)).flatMap(row(s, _, v))

  def answer(
      queryId: String,
      runId: String,
      window: YearWindow,
      v: VerificationResult,
      b: BuiltBundle,
      subjects: Vector[Candidate],
      missing: Vector[String],
      disclosures: Vector[String]
  ): AnswerResponse =
    val claims  = v.checks.map(claimOf(queryId, runId, _, missing))
    val kept    = v.checks.filter(_.kept).flatMap(keptText)
    val notes   = AnswerNotes.of(v.checks.count(!_.kept), missing)
    val summary = (kept ++ notes ++ disclosures).mkString(" ")
    val rows    = subjects.flatMap(rowOf(b, _, window, v))
    val p       = prov(queryId, runId, AnswerV, summary, synthesisVersion)
    AnswerResponse(AnswerV, queryId, summary, window, rows, claims, b.ids, p)
