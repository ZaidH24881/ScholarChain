package scholarchain.rag

import scholarchain.core.*
import scholarchain.rag.context.{SemanticContextBuilder, SemanticContextLimits}
import scholarchain.rag.embedding.Utf8UpperBoundEstimator
import scholarchain.rag.runtime.*
import scholarchain.storage.DistanceMetric
import RagTestSupport.*

// A Messages transport that answers from a function and records every request.
final class StubMessages(f: LlmRequest => Either[LlmFailure, LlmReply]) extends MessagesTransport:
  val modelId: String              = "claude-haiku-5-5"
  var requests: Vector[LlmRequest] = Vector.empty

  def send(r: LlmRequest): Either[LlmFailure, LlmReply] =
    requests :+= r
    f(r)

object RuntimeTestSupport:
  private def loaded: RuntimeConfig =
    RuntimeConfig.load(None).fold(e => throw AssertionError(e.mkString("; ")), identity)

  lazy val cfg: RuntimeConfig = loaded
  lazy val prompts: PromptSet = ok(PromptSet.load(promptsDir, cfg.prompts))
  val estimator               = Utf8UpperBoundEstimator(0)

  private def json(s: Option[String]): ujson.Value = s.fold[ujson.Value](ujson.Null)(ujson.Str(_))

  private def strs(xs: Vector[String]): ujson.Arr = ujson.Arr.from(xs.map(ujson.Str(_)))

  def reply(text: String): Either[LlmFailure, LlmReply] =
    Right(LlmReply(text, Some("end_turn"), Some(LlmUsage(1000, 200))))

  def llm(
      t: MessagesTransport,
      time: FakeTime,
      maxCalls: Int = 20,
      budget: BigDecimal = BigDecimal(1),
      cap: Option[ProcessSpendCap] = None
  ): BudgetedLlm =
    val prices = LlmPrices(cfg.llm.inputUsdPerMtok, cfg.llm.outputUsdPerMtok)
    val tries  = cfg.llm.maxTransportAttempts
    // each test client gets its own process cap unless the test shares one, so no test draws on
    // the JVM-wide instance
    val processCap = cap.getOrElse(ProcessSpendCap.of(cfg.llm, _ => ()))
    BudgetedLlm(t, prices, maxCalls, budget, estimator, tries, 1000, 8000, time, time, processCap)

  def planJson(
      op: String,
      names: Vector[String] = Vector.empty,
      window: String = "2015-2026",
      compare: Option[String] = None,
      metric: Option[String] = None,
      limit: Option[Int] = None,
      institutions: Vector[String] = Vector.empty,
      topics: Vector[String] = Vector.empty,
      decision: String = "PLAN"
  ): String =
    val plan   = decision == "PLAN"
    val reason = if plan then ujson.Null else ujson.Str("not a collaboration question")
    val lim    = limit.fold[ujson.Value](ujson.Null)(l => ujson.Num(l))
    ujson.write(
      ujson.Obj(
        "decision"          -> decision,
        "operation"         -> (if plan then ujson.Str(op) else ujson.Null),
        "researcherNames"   -> strs(names),
        "windowName"        -> window,
        "compareWindowName" -> json(compare),
        "topics"            -> strs(topics),
        "venues"            -> ujson.Arr(),
        "institutions"      -> strs(institutions),
        "rankingMetric"     -> json(metric),
        "parameters"        -> ujson.Obj("limit" -> lim, "pathDepth" -> ujson.Null),
        "unsupportedReason" -> reason
      )
    )

  // The MISSING_EVIDENCE entries of a synthesis request: (missingId, text).
  def missingEntries(user: String): Vector[(String, String)] =
    val start = user.indexOf("MISSING_EVIDENCE (deterministic)\n")
    val from  = user.indexOf('\n', start) + 1
    val end   = user.indexOf("\n\nGRAPH_FACTS (authoritative)")
    val arr   = ujson.read(user.substring(from, end)).arr.toVector
    arr.map(e => (e("missingId").str, e("text").str))

  // The GRAPH_FACTS array of a synthesis request (what a model would read).
  def graphFacts(user: String): Vector[ujson.Value] =
    val start = user.indexOf("GRAPH_FACTS (authoritative)\n")
    val from  = user.indexOf('\n', start) + 1
    val end   = user.indexOf("\n\n" + UntrustedText.ContextOpen)
    ujson.read(user.substring(from, end)).arr.toVector

  // The semantic block hits of a synthesis request.
  def semanticHits(user: String): Vector[ujson.Value] =
    val start = user.indexOf(UntrustedText.ContextOpen) + UntrustedText.ContextOpen.length + 1
    val end   = user.indexOf("\n" + UntrustedText.ContextClose)
    ujson.read(user.substring(start, end))("hits").arr.toVector

  def blocks: SemanticContextBuilder =
    val limits = SemanticContextLimits(20, 6000, 1200, 80)
    SemanticContextBuilder(limits, DistanceMetric.Cosine, estimator, prompts.semanticBlockSchema)

  def workflow(
      reads: RuntimeReads,
      planner: QueryPlanner,
      synth: AnswerSynthesizer,
      sink: AuditSink,
      time: FakeTime,
      vectors: QueryVectorSource = RuntimeFixture.vectors,
      calls: () => Vector[LlmCallRecord] = () => Vector.empty,
      c: RuntimeConfig = cfg
  ): CollaborationWorkflow =
    CollaborationWorkflow(
      c,
      prompts,
      reads,
      planner,
      synth,
      vectors,
      k => k.wire.toLowerCase.replace('_', '-') + "-v1",
      DistanceMetric.Cosine,
      estimator,
      sink,
      time,
      "test",
      Some("claude-haiku-5-5"),
      calls,
      "rag-config-1"
    )

  def claim(
      id: String,
      kind: String,
      text: String,
      ev: Vector[String],
      quantities: Vector[ujson.Obj] = Vector.empty,
      researchers: Vector[String] = Vector.empty,
      extra: Vector[(String, ujson.Value)] = Vector.empty,
      uncertainty: Option[String] = None
  ): ujson.Obj =
    val who  = ("researcherIds", strs(researchers))
    val qs   = ("quantities", ujson.Arr.from(quantities))
    val base = Vector[(String, ujson.Value)](who, qs)
    ujson.Obj(
      "claimId"     -> id,
      "kind"        -> kind,
      "text"        -> text,
      "evidenceIds" -> strs(ev),
      "values"      -> ujson.Obj.from(base ++ extra),
      "uncertainty" -> json(uncertainty)
    )

  def qty(
      field: String,
      value: Double,
      researcher: Option[String] = None,
      window: Option[String] = None,
      change: Boolean = false,
      other: Option[String] = None
  ): ujson.Obj =
    ujson.Obj(
      "field"             -> field,
      "researcherId"      -> json(researcher),
      "otherResearcherId" -> json(other),
      "windowName"        -> json(window),
      "isChange"          -> change,
      "value"             -> value
    )

  def synthesisJson(claims: Vector[ujson.Obj], missing: Vector[String] = Vector.empty): String =
    ujson.write(ujson.Obj("claims" -> ujson.Arr.from(claims), "missingEvidence" -> strs(missing)))
