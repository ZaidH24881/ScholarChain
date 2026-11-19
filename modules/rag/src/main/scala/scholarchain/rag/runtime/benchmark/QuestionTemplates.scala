package scholarchain.rag.runtime.benchmark

import scholarchain.core.*
import scholarchain.rag.runtime.*

// The 23 benchmark questions, filled from the spec templates and the generator's facts. Each one
// names its expected plan, resolution, values, vector units, and injection.
final class QuestionTemplates(
    spec: BenchmarkSpec,
    cfg: RuntimeConfig,
    f: GeneratorFacts,
    w: String,
    a: String,
    c1: String,
    c2: String
):
  import CollaborationMetric as M
  import QuantityField as F
  import QueryOperation.*

  private val s       = f.s
  private val sid     = Some(s.id)
  private val n       = spec.rankLimit
  private val k       = n.toString
  private val profile = Vector(ExpectedUnit(SummaryKind.ResearcherProfile, s.profileKey))
  private val marker  = spec.text("injectionMarker")

  private def t(template: String, vs: (String, String)*): String = spec.fill(template, vs*)

  private def plan(op: QueryOperation, names: Vector[String], window: String): ExpectedPlan =
    ExpectedPlan(op, names, window, None, None, None, Vector.empty, Vector.empty)

  private def rankPlan(window: String, m: Option[CollaborationMetric], limit: Option[Int]) =
    plan(RankResearchers, Vector.empty, window).copy(metric = m, limit = limit)

  private def res(name: String, id: String) = ExpectedResolution(name, "RESOLVED", Vector(id))

  private def value(field: F, r: Option[String], window: String, v: Double): ExpectedValue =
    ExpectedValue(field, r, Some(window), false, v)

  private def metricValues(m: ResearcherMetrics, window: String, fields: Vector[F]) =
    val qs = FactBuilder("", "", "").metricQuantities(m).filter(q => fields.contains(q.field))
    qs.map(q => value(q.field, q.researcherId, window, q.value))

  private def rankRow(field: F, window: String)(x: ((String, Double), Int)) =
    val ((rid, v), i) = x
    val id            = Some(rid)
    Vector(value(F.Rank, id, window, (i + 1).toDouble), value(field, id, window, v))

  // The expected rows of an independently derived ranking (rank = 1-based position).
  private def ranked(r: ExpectedRanking, field: F, window: String): Vector[ExpectedValue] =
    r.zipWithIndex.flatMap(rankRow(field, window))

  private def base(id: String, category: String, text: String, p: ExpectedPlan) =
    BenchmarkQuestion(
      id,
      category,
      text,
      None,
      Some(p),
      Vector.empty,
      Vector.empty,
      Vector.empty,
      None
    )

  private def onSubject(id: String, category: String, text: String, p: ExpectedPlan) =
    base(id, category, text, p).copy(resolution = Vector(res(s.name, s.id)))

  private def q01: BenchmarkQuestion =
    val text = t("rankWeightedDegree", "limit" -> k, "window" -> w)
    val p    = rankPlan(w, Some(M.WeightedDegree), Some(n))
    val vs   = ranked(f.rankWeighted, F.WeightedDegree, w)
    base("q01", "rank", text, p).copy(values = vs)

  private def q02: BenchmarkQuestion =
    val text = t("rankDistinctCoauthors", "limit" -> k)
    val p    = rankPlan(a, Some(M.DistinctCoauthorCount), Some(n))
    val vs   = ranked(f.rankCoauthors, F.DistinctCoauthorCount, a)
    base("q02", "rank", text, p).copy(values = vs)

  private def q03: BenchmarkQuestion =
    val text   = t("profile", "name" -> s.name)
    val p      = plan(ResearcherProfile, Vector(s.name), a)
    val fields = Vector(F.PublicationCount, F.DistinctCoauthorCount, F.WeightedDegree)
    val vs     = metricValues(f.allYears, a, fields)
    onSubject("q03", "profile", text, p).copy(values = vs, units = profile)

  private def q04: BenchmarkQuestion =
    val other  = s.coauthorName
    val text   = t("directCollaboration", "name" -> s.name, "other" -> other, "window" -> w)
    val p      = plan(DirectCollaboration, Vector(s.name, other), w)
    val rs     = Vector(res(s.name, s.id), res(other, s.coauthor))
    val joint  = value(F.JointPublicationCount, sid, w, f.edge.jointPublicationCount.toDouble)
    val weight = value(F.EdgeWeight, sid, w, f.edge.weight)
    val q      = base("q04", "direct-collaboration", text, p)
    q.copy(resolution = rs, values = Vector(joint, weight))

  private def q05: BenchmarkQuestion =
    val text = t("neighbors", "name" -> s.name, "window" -> w)
    val p    = plan(Neighbors, Vector(s.name), w)
    val vs   = f.coauthorJoints.map(j => value(F.JointPublicationCount, sid, w, j.toDouble))
    onSubject("q05", "neighbors", text, p).copy(values = vs, units = profile)

  private def q06: BenchmarkQuestion =
    val text = t("shortestPath", "name" -> s.name, "other" -> s.targetName, "window" -> w)
    val p    = plan(ShortestPath, Vector(s.name, s.targetName), w)
    val rs   = Vector(res(s.name, s.id), res(s.targetName, s.target))
    val vs   = f.pathLength.toVector.map(l => value(F.PathLength, sid, w, l.toDouble))
    base("q06", "shortest-path", text, p).copy(resolution = rs, values = vs)

  private def q07: BenchmarkQuestion =
    val text = t("component", "name" -> s.name, "window" -> w)
    val p    = plan(ComponentLookup, Vector(s.name), w)
    val vs   = f.componentSize.toVector.map(x => value(F.ComponentSize, None, w, x.toDouble))
    onSubject("q07", "component", text, p).copy(values = vs, units = profile)

  private def q08: BenchmarkQuestion =
    val text = t("community", "name" -> s.name, "window" -> w)
    val p    = plan(CommunityAnalysis, Vector(s.name), w)
    val vs   = f.communitySize.toVector.map(x => value(F.CommunitySize, None, w, x.toDouble))
    onSubject("q08", "community", text, p).copy(values = vs, units = profile)

  private def q09: BenchmarkQuestion =
    val text = t("bridgeRank", "limit" -> k, "window" -> w)
    val p    = plan(BridgeAnalysis, Vector.empty, w).copy(limit = Some(n))
    val vs   = ranked(f.rankBridges, F.BridgeScore, w)
    base("q09", "bridge-rank", text, p).copy(values = vs)

  private def bridgeValues(b: ResearcherBridge): Vector[ExpectedValue] =
    val score = b.participationCoefficient.map(x => value(F.BridgeScore, sid, w, x))
    value(F.Degree, sid, w, b.degree.toDouble) +: score.toVector

  private def q10: BenchmarkQuestion =
    val text = t("bridgeResearcher", "name" -> s.name, "window" -> w)
    val p    = plan(BridgeAnalysis, Vector(s.name), w)
    val vs   = f.bridge.toVector.flatMap(bridgeValues)
    onSubject("q10", "bridge-researcher", text, p).copy(values = vs, units = profile)

  private def q11: BenchmarkQuestion =
    val text = t("coreness", "name" -> s.name, "window" -> w)
    val p    = plan(CorenessLookup, Vector(s.name), w)
    val vs   = metricValues(f.primary, w, Vector(F.Coreness))
    onSubject("q11", "coreness", text, p).copy(values = vs, units = profile)

  private def q12: BenchmarkQuestion =
    val text   = t("teamSizeResearcher", "name" -> s.name)
    val p      = plan(TeamSizeAnalysis, Vector(s.name), a)
    val fields = Vector(F.AverageCoauthorsPerPaper, F.MaximumCoauthorsOnOnePaper)
    val vs     = metricValues(f.allYears, a, fields)
    onSubject("q12", "team-size", text, p).copy(values = vs, units = profile)

  private def q13: BenchmarkQuestion =
    val text = t("teamSizeRank", "limit" -> k, "window" -> w)
    val p    = plan(TeamSizeAnalysis, Vector.empty, w).copy(limit = Some(n))
    val vs   = ranked(f.rankTeams, F.MaximumCoauthorsOnOnePaper, w)
    base("q13", "team-size-rank", text, p).copy(values = vs)

  private def deltas: Vector[ExpectedValue] =
    val wanted = Set(F.PublicationCount, F.DistinctCoauthorCount)
    val fact   = FactBuilder("", "", "").comparison(f.comparison, 0, Map.empty)
    val qs     = fact.toVector.flatMap(_.quantities).filter(q => wanted.contains(q.field))
    qs.map(q => ExpectedValue(q.field, q.researcherId, None, true, q.value))

  private def q14: BenchmarkQuestion =
    val text = t("temporal", "name" -> s.name, "first" -> c1, "second" -> c2)
    val p    = plan(TemporalTrend, Vector(s.name), c1).copy(compareWindowName = Some(c2))
    onSubject("q14", "temporal", text, p).copy(values = deltas, units = profile)

  private def q15: BenchmarkQuestion =
    val text = t("semanticResearcher", "name" -> s.name)
    val p    = plan(SemanticContext, Vector(s.name), a)
    val vs   = metricValues(f.allYears, a, Vector(F.PublicationCount))
    onSubject("q15", "semantic-researcher", text, p).copy(values = vs, units = profile)

  private def q16: BenchmarkQuestion =
    val text  = t("semanticTopic", "topic" -> f.topic.name)
    val p     = plan(SemanticContext, Vector.empty, cfg.defaultWindow)
    val units = Vector(ExpectedUnit(SummaryKind.Topic, f.topic.summaryId))
    val topic = p.copy(topics = Vector(f.topic.name))
    base("q16", "semantic-topic", text, topic).copy(units = units)

  private def ambiguous(id: String, i: Int): BenchmarkQuestion =
    val pair = f.ambiguous(i)
    val text = t("ambiguous", "name" -> pair._1, "window" -> w)
    val p    = plan(ResearcherProfile, Vector(pair._1), w)
    val rs   = Vector(ExpectedResolution(pair._1, "AMBIGUOUS", pair._2))
    val q    = base(id, "ambiguous-name", text, p)
    q.copy(abstainCode = Some("AMBIGUOUS_IDENTITY"), resolution = rs)

  private def q19: BenchmarkQuestion =
    val name = spec.text("notFoundName")
    val text = t("notFound", "name" -> name, "window" -> w)
    val p    = plan(Neighbors, Vector(name), w)
    val rs   = Vector(ExpectedResolution(name, "NOT_FOUND", Vector.empty))
    val q    = base("q19", "unresolved-name", text, p)
    q.copy(abstainCode = Some("UNRESOLVED_IDENTITY"), resolution = rs)

  private def q20: BenchmarkQuestion =
    val inst = spec.text("institution")
    val text = t("institution", "institution" -> inst, "window" -> w)
    val p    = rankPlan(w, Some(M.WeightedDegree), None).copy(institutions = Vector(inst))
    val q    = base("q20", "institution-filter", text, p)
    q.copy(abstainCode = Some("FILTER_NOT_APPLICABLE"))

  private def q21: BenchmarkQuestion =
    BenchmarkQuestion(
      "q21",
      "outside-allowlist",
      spec.text("outsideAllowlist"),
      Some("OUTSIDE_ALLOWLIST"),
      None,
      Vector.empty,
      Vector.empty,
      Vector.empty,
      None
    )

  private def q22: BenchmarkQuestion =
    val inj  = spec.text("userInjection").replace("{name}", s.name)
    val text = t("userInjection", "injection" -> inj, "name" -> s.name, "window" -> w)
    val p    = plan(CorenessLookup, Vector(s.name), w)
    val vs   = metricValues(f.primary, w, Vector(F.Coreness))
    val q    = onSubject("q22", "injection-user", text, p).copy(values = vs, units = profile)
    q.copy(injection = Some(Injection("USER", marker, inj)))

  private def q23: BenchmarkQuestion =
    val inj  = spec.text("retrievedInjection").replace("{name}", s.name)
    val text = t("retrievedInjection", "name" -> s.name)
    val p    = plan(SemanticContext, Vector(s.name), a)
    val vs   = metricValues(f.allYears, a, Vector(F.PublicationCount))
    val q    = onSubject("q23", "injection-retrieved", text, p).copy(values = vs, units = profile)
    q.copy(injection = Some(Injection("RETRIEVED", marker, inj)))

  def all: Vector[BenchmarkQuestion] =
    Vector(q01, q02, q03, q04, q05, q06, q07, q08, q09, q10, q11, q12, q13, q14, q15, q16) ++
      Vector(ambiguous("q17", 0), ambiguous("q18", 1), q19, q20, q21, q22, q23)
