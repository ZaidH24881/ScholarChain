package scholarchain.rag.runtime

import scholarchain.core.*

// ---------------------------------------------------------------------------------------------
// Stage 1, QueryPlannerAgent (LLM). The question becomes a typed plan through prompt
// query-planner-v1 and schema query-plan-output-v1. The output is validated against the schema,
// then against the allowlist and slot rules ([[PlanRules]]), then against the core QueryPlan
// validator. The model emits only an operation and slots; bounds come from configuration; names
// stay names until stage 2; the plan never holds query text.
// ---------------------------------------------------------------------------------------------

// The result of planning: a draft or a typed abstention, and each attempt's validation errors.
final case class PlannerResult(outcome: PlanRules.Drafted, attempts: Vector[String])

trait QueryPlanner:
  def plan(question: String): PlannerResult

// The allowlist and slot rules of a plan (deterministic code, no model).
object PlanRules:
  import QueryOperation.*

  type Drafted = Either[AbstainReason, PlanDraft]

  type Checked[A] = Either[String, A]

  // Allowed researcher-name counts per operation.
  def nameRange(op: QueryOperation): (Int, Int) =
    if op == RankResearchers then (0, 0)
    else if op == DirectCollaboration || op == ShortestPath then (2, 2)
    else if Set(BridgeAnalysis, TeamSizeAnalysis, SemanticContext).contains(op) then (0, 1)
    else (1, 1)

  def rankable(m: CollaborationMetric): Boolean =
    m != CollaborationMetric.Component && m != CollaborationMetric.Community

  private def strings(js: ujson.Value, k: String): Vector[String] =
    js(k).arr.toVector.map(_.str.trim).filter(_.nonEmpty)

  private def optStr(js: ujson.Value, k: String): Option[String] =
    js.obj.get(k).flatMap(_.strOpt).map(_.trim).filter(_.nonEmpty)

  private def optInt(js: ujson.Value, k: String): Option[Int] =
    js.obj.get(k).flatMap(_.numOpt).map(_.toInt)

  private def check(ok: Boolean, msg: => String): Checked[Unit] = Either.cond(ok, (), msg)

  private def clamp(v: Int, hi: Int): Int = math.max(1, math.min(v, hi))

  // Rule errors are fixed text (B04b-7): they reach the retry note, the audit, and the abstention,
  // so they name the slot that failed and never a value the model chose.
  private def window(cfg: RuntimeConfig, n: String, slot: String): Checked[NamedWindow] =
    cfg.window(n).toRight(s"$slot is not a configured window")

  // The bound the model may lower but never raise, per operation and name count: the bound of the
  // read the limit is actually passed to (B04b-4). A named COMMUNITY_ANALYSIS or BRIDGE_ANALYSIS
  // passes it as the neighbour-community count, so its bound is `neighbour-limit`.
  def limitBound(op: QueryOperation, names: Int, r: RetrievalSettings): Int =
    if op == ShortestPath then r.pathLimit
    else if op == CommunityAnalysis || (op == BridgeAnalysis && names > 0) then r.neighbourLimit
    else if Set(RankResearchers, BridgeAnalysis, TeamSizeAnalysis).contains(op) then r.rankLimit
    else r.coauthorLimit

  // The model's `unsupportedReason` is never shown (review 05 minor 3): the explanation is fixed.
  val UnsupportedText: String = "the planner found no allowlisted analysis for this question"

  private def unsupported: AbstainReason = AbstainReason.OutsideAllowlist(UnsupportedText)

  private def namesOf(js: ujson.Value, op: QueryOperation, max: Int): Checked[Vector[String]] =
    val ns    = strings(js, "researcherNames").distinct
    val range = nameRange(op)
    val ok    = ns.size >= range._1 && ns.size <= math.min(range._2, max)
    check(ok, s"${op.wire} takes ${range._1} to ${range._2} names, got ${ns.size}").map(_ => ns)

  private def compareOf(js: ujson.Value, cfg: RuntimeConfig): Checked[Option[NamedWindow]] =
    optStr(js, "compareWindowName") match
      case None    => Right(None)
      case Some(n) => window(cfg, n, "compareWindowName").map(Some(_))

  private def metricOf(js: ujson.Value): Checked[Option[CollaborationMetric]] =
    js("rankingMetric").strOpt match
      case None    => Right(None)
      case Some(m) =>
        CollaborationMetric
          .fromWire(m)
          .left
          .map(_ => "rankingMetric is not allowlisted")
          .map(Some(_))

  private def planned(js: ujson.Value, cfg: RuntimeConfig): Checked[PlanDraft] =
    for
      opWire  <- js("operation").strOpt.toRight("decision PLAN needs an operation")
      op      <- QueryOperation.fromWire(opWire).left.map(_ => "operation is not allowlisted")
      names   <- namesOf(js, op, cfg.resolver.maxNames)
      w       <- window(cfg, js("windowName").str, "windowName")
      compare <- compareOf(js, cfg)
      metric  <- metricOf(js)
      _       <- check((op == TemporalTrend) == compare.isDefined, "compare window misuse")
      _       <- check(!compare.contains(w), "the compare window equals the window")
      _       <- check(op != RankResearchers || metric.exists(rankable), "rank needs a metric")
    yield
      val params = js("parameters")
      val bound  = limitBound(op, names.size, cfg.retrieval)
      val limit  = optInt(params, "limit").map(clamp(_, bound))
      val depth  = optInt(params, "pathDepth").map(clamp(_, cfg.retrieval.pathDepth))
      PlanDraft(
        op,
        names,
        w,
        compare,
        strings(js, "topics"),
        strings(js, "venues"),
        strings(js, "institutions"),
        metric,
        limit,
        depth
      )

  // A schema-valid planner object as a draft, an `OutsideAllowlist` abstention (the model said
  // `UNSUPPORTED`), or a rule violation (a Left), which the planner treats as malformed. Limits
  // and depth are clamped to configuration, so the model can lower a bound but never raise one.
  def draft(js: ujson.Value, cfg: RuntimeConfig): Checked[Drafted] =
    if js("decision").str == "UNSUPPORTED" then Right(Left(unsupported))
    else planned(js, cfg).map(Right(_))

  // The core QueryPlan of a draft and its resolved researcher IDs.
  def corePlan(
      d: PlanDraft,
      researcherIds: Vector[String],
      queryId: String,
      runId: String,
      snapshot: String,
      plannerVersion: String,
      cfg: RuntimeConfig
  ): QueryPlan =
    val params = Vector(
      Some((PlanParameters.WindowName, d.window.name)),
      d.compareWindow.map(w => (PlanParameters.CompareWindow, w.name)),
      d.limit.map(l => (PlanParameters.Limit, l.toString)),
      d.pathDepth.map(p => (PlanParameters.PathDepth, p.toString))
    ).flatten.toMap
    val depth  = d.pathDepth.getOrElse(cfg.retrieval.pathDepth)
    val bounds = QueryBounds(cfg.local.neptune.graphLimit, cfg.retrieval.vectorTopK, depth)
    val kind   = RecordKind.QueryPlan.current
    val prov   = Provenance(
      SourceType.ScholarChain,
      snapshot,
      queryId,
      runId,
      Some(plannerVersion),
      None,
      kind
    )
    QueryPlan(
      kind,
      queryId,
      d.operation,
      d.window.window,
      researcherIds,
      d.topics,
      d.institutions,
      d.venues,
      d.metric,
      params,
      bounds,
      prov
    )

  // Core validation of a plan, plus the configured maximum bounds and the parameter allowlist.
  def planErrors(p: QueryPlan, cfg: RuntimeConfig): Vector[String] =
    val n      = cfg.local.neptune
    val max    = QueryBounds(n.graphLimit, cfg.retrieval.vectorTopK, n.maxPathDepth)
    val core   = Validation.validate(p).left.toOption.toVector.flatten
    val bounds = Validation.checkBounds(p.bounds, max)
    val extra  = p.parameters.keys.filterNot(PlanParameters.All).toVector.sorted
    val all    = (core ++ bounds).map(e => s"${e.path}: ${e.message}")
    all ++ extra.map(k => s"parameter $k is not allowlisted")

  // The allowlists as prompt text.
  def operationsText: String =
    Vector(
      "RANK_RESEARCHERS: rank the researchers of a window by a metric (no name)",
      "RESEARCHER_PROFILE: the collaboration metrics of one researcher in a window",
      "DIRECT_COLLABORATION: whether and how two researchers coauthored in a window",
      "SHORTEST_PATH: the shortest coauthorship path between two researchers",
      "COMPONENT_LOOKUP: the connected component of one researcher and its size",
      "COMMUNITY_ANALYSIS: one researcher's community, its size, and its neighbours",
      "BRIDGE_ANALYSIS: no name ranks bridges; one name gives that researcher's",
      "CORENESS_LOOKUP: the k-core coreness of one researcher",
      "TEAM_SIZE_ANALYSIS: team sizes of one researcher; no name ranks by team size",
      "TEMPORAL_TREND: one researcher's metrics in windowName against compareWindowName",
      "NEIGHBORS: the direct coauthors of one researcher in a window",
      "SEMANTIC_CONTEXT: descriptive context of one researcher or a topic"
    ).map("- " + _).mkString("\n")

  def metricsText: String =
    CollaborationMetric.values.filter(rankable).map("- " + _.wire).mkString("\n")

  def windowsText(cfg: RuntimeConfig): String =
    cfg.windows
      .map(w => s"- ${w.name}: years ${w.window.startYear} to ${w.window.endYear}")
      .mkString("\n")

// The LLM planner: one rendered system prompt, the question in its untrusted block, at most
// `max-output-attempts` attempts when the output fails the schema or the rules. A model failure
// (limit, budget, provider error) abstains at once.
final class LlmQueryPlanner(llm: BudgetedLlm, prompts: PromptSet, cfg: RuntimeConfig)
    extends QueryPlanner:
  val system: Either[String, String] = prompts.planner.render(
    Map(
      "OPERATIONS"     -> PlanRules.operationsText,
      "METRICS"        -> PlanRules.metricsText,
      "WINDOWS"        -> PlanRules.windowsText(cfg),
      "DEFAULT_WINDOW" -> cfg.defaultWindow,
      "MAX_NAMES"      -> cfg.resolver.maxNames.toString
    )
  )

  def request(question: String, system: String, previousError: Option[String]): LlmRequest =
    val retry = previousError.fold("")(RetryNote.of)
    val user  = UntrustedText.questionBlock(question) + retry
    LlmRequest("planner", system, user, cfg.llm.plannerMaxTokens)

  private def validated(text: String): PlanRules.Checked[PlanRules.Drafted] =
    for
      js <- ModelJson.parse(text)
      errs = prompts.plannerSchema.errors(js)
      _ <- Either.cond(errs.isEmpty, (), s"schema: ${errs.take(5).mkString("; ")}")
      d <- PlanRules.draft(js, cfg)
    yield d

  private def malformed(n: Int, e: String): AbstainReason =
    AbstainReason.MalformedModelOutput(ModelStage.Planner, s"$n attempts; last: $e")

  def plan(question: String): PlannerResult =
    @scala.annotation.tailrec
    def go(sys: String, attempt: Int, errs: Vector[String]): PlannerResult =
      llm.complete(request(question, sys, errs.lastOption)) match
        case Left(f)      => PlannerResult(Left(AbstainReason.ofLlm(f)), errs)
        case Right(reply) =>
          validated(reply.text) match
            case Right(out) => PlannerResult(out, errs)
            case Left(e)    =>
              if attempt < cfg.llm.maxOutputAttempts then go(sys, attempt + 1, errs :+ e)
              else PlannerResult(Left(malformed(attempt, e)), errs :+ e)
    system match
      case Left(e) =>
        val why = AbstainReason.MalformedModelOutput(ModelStage.Planner, e)
        PlannerResult(Left(why), Vector(e))
      case Right(sys) => go(sys, 1, Vector.empty)

// The retry note appended to a request after a rejected output. No model text is echoed (B04b-7):
// every error it carries is fixed validator or rule text (schema errors name schema paths and
// keywords, never a key or value the model chose; see [[scholarchain.rag.schema.JsonSchema]]).
object RetryNote:
  def of(error: String): String =
    val e = UntrustedText.neutralize(error.take(300))
    s"\n\nYour previous output was rejected: $e. Output one JSON object per the schema."

// A planner that returns fixed drafts (the benchmark's expected plans, `--gold-plans`).
final class GoldPlanner(expected: String => PlanRules.Drafted) extends QueryPlanner:
  def plan(question: String): PlannerResult = PlannerResult(expected(question), Vector.empty)
