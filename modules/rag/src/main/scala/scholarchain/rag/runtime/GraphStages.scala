package scholarchain.rag.runtime

import scholarchain.core.*
import scholarchain.storage.*

// ---------------------------------------------------------------------------------------------
// Stages 3 to 5: CollaborationMetricsAgent, PathFinderAgent, CommunityAnalystAgent. Each copies
// exact stored values from one public storage read into typed [[GraphFact]]s with the record's
// provenance (metric version, run ID, window). The only arithmetic is the temporal comparison
// delta, labelled `derived` with both inputs named. Bounds come from configuration.
// ---------------------------------------------------------------------------------------------

// The facts of one stage, the evidence it could not find, and the templates it used.
final case class StageOutput(
    stage: String,
    facts: Vector[GraphFact],
    missing: Vector[String],
    templates: Vector[String]
)

// Builds facts from storage records.
final class FactBuilder(snapshot: String, graphRunId: String, workflowVersion: String):
  import QuantityField as F

  private val pathUri = s"neptune://${GraphTemplates.BoundedPath}"

  private def wk(w: YearWindow): String = WindowKey.of(w).getOrElse(s"${w.startYear}-${w.endYear}")

  private def str(s: String): ujson.Value = ujson.Str(s)

  private def num(d: Double): ujson.Value = ujson.Num(d)

  // Provenance of a fact computed by the runtime from template rows (no stored record).
  def runtimeProvenance(sourceUri: String): Provenance =
    Provenance(
      SourceType.ScholarChain,
      snapshot,
      sourceUri,
      graphRunId,
      Some(workflowVersion),
      None,
      RecordKind.EvidenceItem.current
    )

  private def q(f: F, r: String, w: YearWindow, v: Double): FactQuantity =
    FactQuantity(f, Some(r), None, Some(w), v)

  private def pairQ(f: F, a: String, b: String, w: YearWindow, v: Double): FactQuantity =
    FactQuantity(f, Some(a), Some(b), Some(w), v)

  private def sizeQ(f: F, w: YearWindow, v: Double): FactQuantity =
    FactQuantity(f, None, None, Some(w), v)

  private def mentionQ(r: String, n: Long): FactQuantity =
    FactQuantity(F.MentionCount, Some(r), None, None, n.toDouble)

  private def delta(x: FactQuantity, before: Double, inputs: Vector[String]): FactQuantity =
    x.copy(window = None, value = x.value - before, derived = true, inputs = inputs)

  def metricQuantities(m: ResearcherMetrics): Vector[FactQuantity] =
    val r    = m.researcherId
    val w    = m.window
    val base = Vector(
      q(F.PublicationCount, r, w, m.publicationCount.toDouble),
      q(F.DistinctCoauthorCount, r, w, m.distinctCoauthorCount.toDouble),
      q(F.TotalCoauthorOccurrences, r, w, m.totalCoauthorOccurrences.toDouble),
      q(F.AverageCoauthorsPerPaper, r, w, m.averageCoauthorsPerPaper),
      q(F.MaximumCoauthorsOnOnePaper, r, w, m.maximumCoauthorsOnOnePaper.toDouble),
      q(F.WeightedDegree, r, w, m.weightedDegree)
    )
    val core   = m.coreness.map(c => q(F.Coreness, r, w, c.toDouble))
    val bridge = m.bridge.map(b => q(F.BridgeScore, r, w, b.value))
    base ++ core ++ bridge

  def metric(m: ResearcherMetrics, order: Int, rank: Option[Int], ns: Map[String, String]) =
    val kind   = if rank.isDefined then FactKind.RankedMetric else FactKind.Metric
    val ranked = rank.map(k => q(F.Rank, m.researcherId, m.window, k.toDouble))
    val bridge = m.bridge.fold[ujson.Value](ujson.Null)(b => str(b.name))
    val detail = Vector(
      "metricVersion" -> str(m.provenance.policyVersion.getOrElse("")),
      "bridgeMeasure" -> bridge
    )
    GraphFact(
      kind,
      m.researcherId,
      s"dynamodb://researcher-metrics/${wk(m.window)}/${m.researcherId}",
      m.provenance,
      "researcher-metrics",
      Vector(m.researcherId),
      Some(m.window),
      metricQuantities(m) ++ ranked,
      m.maximumTeamWorkIds.map(WorkRef(_, None)),
      None,
      m.communityId,
      Some(m.componentId),
      ns,
      order,
      detail
    )

  def bridge(b: ResearcherBridge, order: Int, rank: Option[Int], ns: Map[String, String]) =
    val r      = b.researcherId
    val w      = b.window
    val kind   = if rank.isDefined then FactKind.RankedMetric else FactKind.Bridge
    val counts = Vector(
      q(F.Degree, r, w, b.degree.toDouble),
      q(F.WeightedDegree, r, w, b.weightedDegree),
      q(F.CrossCommunityDegree, r, w, b.crossCommunityDegree.toDouble),
      q(F.DistinctNeighbourCommunities, r, w, b.distinctNeighbourCommunities.toDouble)
    )
    val score    = b.participationCoefficient.map(p => q(F.BridgeScore, r, w, p))
    val weighted = b.weightedParticipationCoefficient.map(p => q(F.WeightedBridgeScore, r, w, p))
    val ranked   = rank.map(k => q(F.Rank, r, w, k.toDouble))
    val defn     = "participation coefficient: 1 - sum over communities of (links / degree)^2"
    GraphFact(
      kind,
      r,
      s"dynamodb://researcher-bridges/${wk(w)}/$r",
      b.provenance,
      "researcher-bridges",
      Vector(r),
      Some(w),
      counts ++ score ++ weighted ++ ranked,
      Vector.empty,
      None,
      Some(b.communityId),
      None,
      ns,
      order,
      Vector("bridgeScoreDefinition" -> str(defn))
    )

  // The delta of each metric present in both rows (second window minus first), labelled derived.
  // The two compared windows are carried typed in `comparedWindows` (rulings-08 item 2); the
  // `detail` strings are for rendering only.
  def comparison(c: TemporalComparison, order: Int, ns: Map[String, String]): Option[GraphFact] =
    for
      a <- c.firstMetrics
      b <- c.secondMetrics
    yield
      val ua     = s"dynamodb://researcher-metrics/${wk(a.window)}/${a.researcherId}"
      val ub     = s"dynamodb://researcher-metrics/${wk(b.window)}/${b.researcherId}"
      val first  = metricQuantities(a).map(x => (x.field, x.value)).toMap
      val inputs = Vector(ua, ub)
      val deltas = metricQuantities(b).flatMap(x => first.get(x.field).map(delta(x, _, inputs)))
      val detail = Vector(
        "firstWindow"  -> str(wk(c.first)),
        "secondWindow" -> str(wk(c.second)),
        "derivation"   -> str("second window value minus first window value"),
        "inputs"       -> ujson.Arr(ua, ub)
      )
      GraphFact(
        FactKind.Comparison,
        c.researcherId,
        s"derived://compare-windows/${wk(c.first)}/${wk(c.second)}/${c.researcherId}",
        b.provenance,
        "compare-windows",
        Vector(c.researcherId),
        None,
        deltas,
        Vector.empty,
        None,
        None,
        None,
        ns,
        order,
        detail,
        Some((c.first, c.second))
      )

  def edge(l: EvidencedLink, from: String, order: Int, ns: Map[String, String]): GraphFact =
    val e     = l.evidence
    val pair  = Vector(e.researcherA, e.researcherB)
    val other = pair.find(_ != from).getOrElse(l.link.researcherId)
    val w     = e.window
    val span  = e.collaborationSpan
    val qs    = Vector(
      pairQ(F.JointPublicationCount, from, other, w, e.jointPublicationCount.toDouble),
      pairQ(F.EdgeWeight, from, other, w, e.weight),
      pairQ(F.FirstCollaborationYear, from, other, w, span.startYear.toDouble),
      pairQ(F.LastCollaborationYear, from, other, w, span.endYear.toDouble)
    )
    GraphFact(
      FactKind.Edge,
      e.edgeId,
      s"dynamodb://coauthor-edges/${e.edgeId}",
      e.provenance,
      GraphTemplates.CoauthorsInWindow,
      pair,
      Some(w),
      qs,
      e.representativeWorkIds.map(WorkRef(_, None)),
      Some(Vector(from, other)),
      None,
      None,
      ns,
      order,
      Vector("graphEdgeId" -> str(l.link.graphEdgeId), "exists" -> ujson.Bool(true))
    )

  def noEdge(a: String, b: String, w: YearWindow, ns: Map[String, String]): GraphFact =
    val uri = s"neptune://${GraphTemplates.CoauthorEdgeOfPair}/${wk(w)}/$a/$b"
    GraphFact(
      FactKind.NoEdge,
      a,
      uri,
      runtimeProvenance(uri),
      GraphTemplates.CoauthorEdgeOfPair,
      Vector(a, b),
      Some(w),
      Vector(pairQ(F.JointPublicationCount, a, b, w, 0.0)),
      Vector.empty,
      None,
      None,
      None,
      ns,
      0,
      Vector("exists" -> ujson.Bool(false))
    )

  private def hopQuantities(h: GraphHop, e: CoauthorEdge, w: YearWindow): Vector[FactQuantity] =
    val (a, b) = (h.fromResearcherId, h.toResearcherId)
    Vector(
      pairQ(F.JointPublicationCount, a, b, w, e.jointPublicationCount.toDouble),
      pairQ(F.EdgeWeight, a, b, w, e.weight),
      pairQ(F.FirstCollaborationYear, a, b, w, e.collaborationSpan.startYear.toDouble),
      pairQ(F.LastCollaborationYear, a, b, w, e.collaborationSpan.endYear.toDouble)
    )

  private def hopJson(h: GraphHop, e: CoauthorEdge, i: Int): ujson.Obj =
    ujson.Obj(
      "hop"                 -> num((i + 1).toDouble),
      "fromResearcherId"    -> h.fromResearcherId,
      "toResearcherId"      -> h.toResearcherId,
      "coauthorEdgeId"      -> h.coauthorEdgeId,
      "graphEdgeId"         -> h.graphEdgeId,
      "supportingWorkIds"   -> ujson.Arr.from(e.representativeWorkIds.map(str)),
      "edgeProvenanceRunId" -> e.provenance.runId,
      "edgePolicyVersion"   -> e.provenance.policyVersion.getOrElse("")
    )

  def path(p: EvidencedPath, w: YearWindow, order: Int, ns: Map[String, String]): GraphFact =
    val ids    = p.path.researcherIds
    val hops   = p.path.hops.zip(p.hopEvidence)
    val length = pairQ(F.PathLength, ids.head, ids.last, w, p.path.pathLength.toDouble)
    val hopQs  = hops.flatMap((h, e) => hopQuantities(h, e, w))
    val works  = p.hopEvidence.flatMap(_.representativeWorkIds).distinct.map(WorkRef(_, None))
    val source = p.hopEvidence.headOption.map(_.provenance)
    val uri    = s"$pathUri/${wk(w)}/${ids.head}/${ids.last}/$order"
    val json   = ujson.Arr.from(hops.zipWithIndex.map((x, i) => hopJson(x._1, x._2, i)))
    GraphFact(
      FactKind.Path,
      ids.head,
      uri,
      source.getOrElse(runtimeProvenance(uri)),
      GraphTemplates.BoundedPath,
      ids,
      Some(w),
      length +: hopQs,
      works,
      Some(ids),
      None,
      None,
      ns,
      order,
      Vector("hops" -> json)
    )

  def noPath(a: String, b: String, w: YearWindow, depth: Int, ns: Map[String, String]) =
    val uri = s"$pathUri/${wk(w)}/$a/$b/none"
    GraphFact(
      FactKind.NoPath,
      a,
      uri,
      runtimeProvenance(uri),
      GraphTemplates.BoundedPath,
      Vector(a, b),
      Some(w),
      Vector.empty,
      Vector.empty,
      None,
      None,
      None,
      ns,
      0,
      Vector("found" -> ujson.Bool(false), "maxDepthSearched" -> num(depth.toDouble))
    )

  private def communityDetail(r: CommunityRecord): Vector[(String, ujson.Value)] =
    Vector(
      "algorithm"     -> str(r.algorithm),
      "converged"     -> ujson.Bool(r.converged),
      "internalEdges" -> num(r.internalEdges.toDouble),
      "iterations"    -> num(r.iterations.toDouble)
    )

  def community(m: CommunityMembership, rec: Option[CommunityRecord], ns: Map[String, String]) =
    GraphFact(
      FactKind.Community,
      m.communityId,
      s"dynamodb://community-membership/${wk(m.window)}/${m.researcherId}",
      rec.map(_.provenance).getOrElse(m.provenance),
      "community-membership",
      Vector(m.researcherId),
      Some(m.window),
      Vector(sizeQ(F.CommunitySize, m.window, m.communitySize.toDouble)),
      Vector.empty,
      None,
      Some(m.communityId),
      None,
      ns,
      0,
      rec.toVector.flatMap(communityDetail)
    )

  def neighbour(
      subject: String,
      n: NeighbourCommunity,
      w: YearWindow,
      order: Int,
      ns: Map[String, String]
  ): GraphFact =
    val links  = q(F.LinksIntoCommunity, subject, w, n.links.size.toDouble)
    val size   = n.record.map(r => sizeQ(F.CommunitySize, w, r.communitySize.toDouble))
    val source = n.record.map(_.provenance).getOrElse(n.links.head.coauthorMembership.provenance)
    GraphFact(
      FactKind.NeighbourCommunity,
      n.communityId,
      s"dynamodb://communities/${wk(w)}/${n.communityId}",
      source,
      "community-membership",
      subject +: n.links.map(_.link.researcherId),
      Some(w),
      links +: size.toVector,
      Vector.empty,
      None,
      Some(n.communityId),
      None,
      ns,
      order,
      Vector("neighbourOf" -> str(subject))
    )

  def component(m: ResearcherMetrics, c: ComponentRecord, ns: Map[String, String]): GraphFact =
    GraphFact(
      FactKind.Component,
      c.componentId,
      s"dynamodb://components/${wk(c.window)}/${c.componentId}",
      c.provenance,
      "components",
      Vector(m.researcherId),
      Some(c.window),
      Vector(sizeQ(F.ComponentSize, c.window, c.componentSize.toDouble)),
      Vector.empty,
      None,
      None,
      Some(c.componentId),
      ns,
      0
    )

  def work(subject: String, wn: WorkNode, order: Int, ns: Map[String, String]): GraphFact =
    val uri = s"neptune://${GraphTemplates.WorksOfResearcher}/$subject/${wn.workId}"
    GraphFact(
      FactKind.Work,
      wn.workId,
      uri,
      runtimeProvenance(uri),
      GraphTemplates.WorksOfResearcher,
      Vector(subject),
      None,
      Vector.empty,
      Vector(WorkRef(wn.workId, wn.title)),
      None,
      None,
      None,
      ns,
      order,
      wn.year.toVector.map(y => "year" -> num(y.toDouble))
    )

  private def decisionsJson(ds: Option[Vector[MatchDecision]]): ujson.Value = ds match
    case None    => str("no identity reads in this runtime")
    case Some(v) =>
      val byOutcome = v.groupBy(_.decision.wire).toVector.sortBy(_._1)
      val counts    = byOutcome.map((k, x) => (k, num(x.size.toDouble)))
      val policies  = v.flatMap(_.provenance.policyVersion).distinct.sorted
      ujson.Obj(
        "count"          -> num(v.size.toDouble),
        "byOutcome"      -> ujson.Obj.from(counts),
        "policyVersions" -> ujson.Arr.from(policies.map(str))
      )

  private def contextJson(c: Candidate): ujson.Value =
    ujson.Arr.from(c.coauthorContext.map((i, n) => ujson.Obj("researcherId" -> i, "name" -> n)))

  def identity(c: Candidate, rule: String): GraphFact =
    val uri      = s"neptune://${GraphTemplates.ResearcherById}/${c.researcherId}"
    val mentions = c.mentionCount.map(mentionQ(c.researcherId, _))
    val detail   = Vector(
      "displayName"           -> str(c.displayName),
      "normalizedName"        -> c.normalizedName.fold[ujson.Value](ujson.Null)(str),
      "namespace"             -> str(c.namespace),
      "sourceIdentifiers"     -> ujson.Arr.from(c.sourceIdentifiers.map(str)),
      "matchedBy"             -> str(c.matchedBy),
      "resolutionRule"        -> str(rule),
      "coauthorContext"       -> contextJson(c),
      "erDecisions"           -> decisionsJson(c.erDecisions),
      "erConfidenceAvailable" -> ujson.Bool(false),
      "affiliations"          -> str("none in this run")
    )
    GraphFact(
      FactKind.Identity,
      c.researcherId,
      uri,
      runtimeProvenance(uri),
      c.matchedBy,
      Vector(c.researcherId),
      None,
      mentions.toVector,
      Vector.empty,
      None,
      None,
      None,
      Map(c.researcherId -> c.displayName),
      0,
      detail
    )

object CommunityNotes:
  val Partial: String =
    "neighbouring communities were examined among the strongest coauthors only; exact " +
      "cross-community counts are on the bridge record"

// The deterministic stages of one resolved plan.
final class GraphStages(reads: RuntimeReads, cfg: RuntimeConfig, facts: FactBuilder):
  import QueryOperation.*

  private type Names = Map[String, String]

  private type Outs = Read[Vector[StageOutput]]

  private val r = cfg.retrieval

  private def namesOf(cs: Vector[Candidate]): Names =
    cs.map(c => (c.researcherId, c.displayName)).toMap

  private def missingRow(ns: Names, id: String, w: NamedWindow): String =
    s"no metric row for ${ns.getOrElse(id, id)} in window ${w.name}"

  private def linkNames(ls: Vector[CoauthorLink]): Names =
    ls.map(l => (l.researcherId, l.name.getOrElse(l.researcherId))).toMap

  private def out(stage: String, fs: Vector[GraphFact], miss: Vector[String], ts: String*) =
    StageOutput(stage, fs, miss, ts.toVector)

  def run(d: PlanDraft, subjects: Vector[Candidate]): Outs =
    val ids = subjects.map(_.researcherId)
    if ids.isEmpty then unnamed(d) else named(d, ids, namesOf(subjects))

  private def unnamed(d: PlanDraft): Outs =
    val w = d.window
    d.operation match
      case RankResearchers  => rank(d.metric.get, w, d.limit).map(Vector(_))
      case TeamSizeAnalysis => rankTeams(w, d.limit).map(Vector(_))
      case BridgeAnalysis   => rankBridges(w, d.limit).map(Vector(_))
      case _                => Right(Vector.empty)

  private def named(d: PlanDraft, ids: Vector[String], ns: Names): Outs =
    val (a, w) = (ids(0), d.window)
    d.operation match
      case ResearcherProfile   => profile(a, d, ns).map(Vector(_))
      case CorenessLookup      => profile(a, d, ns).map(Vector(_))
      case TeamSizeAnalysis    => teamSize(a, w, ns).map(Vector(_))
      case TemporalTrend       => temporal(a, d, ns).map(Vector(_))
      case Neighbors           => neighbours(a, d, ns)
      case DirectCollaboration => direct(a, ids(1), w, ns)
      case ShortestPath        => paths(a, ids(1), d, ns)
      case ComponentLookup     => componentOf(a, w, ns)
      case CommunityAnalysis   => community(a, d, ns)
      case BridgeAnalysis      => bridgeOf(a, d, ns)
      case SemanticContext     => semanticMetrics(a, w, ns)
      case RankResearchers     => Right(Vector.empty)

  // A plan limit may only lower a configured bound, never raise it (B04b-4). The planner already
  // clamps; this is the stage's own guard, so a draft built elsewhere (gold plans, tests) is bound
  // the same way.
  private def lowered(limit: Option[Int], bound: Int): Int =
    limit.fold(bound)(l => math.max(1, math.min(l, bound)))

  private def rankLimit(limit: Option[Int]): Int = lowered(limit, r.rankLimit)

  private def rank(m: CollaborationMetric, w: NamedWindow, limit: Option[Int]) =
    if m == CollaborationMetric.BridgeScore then rankBridges(w, limit)
    else
      for
        rk <- reads.rankResearchers(m, w.window, rankLimit(limit))
        nm <- displayNames(rk.rows.map(_.researcherId))
      yield
        val fs   = rk.rows.map(x => facts.metric(x.record, x.rank, Some(x.rank), nm))
        val miss = Option.when(rk.rows.isEmpty)(s"no ranked researcher in window ${w.name}")
        val ix   = m.wire.toLowerCase(java.util.Locale.ROOT).replace('_', '-')
        out("metrics", fs, miss.toVector, s"researcher-metrics/rank-$ix")

  private def rankTeams(w: NamedWindow, limit: Option[Int]) =
    rank(CollaborationMetric.MaximumCoauthorsOnOnePaper, w, limit)

  private def rankBridges(w: NamedWindow, limit: Option[Int]): Read[StageOutput] =
    for
      rk <- reads.rankBridges(w.window, rankLimit(limit))
      nm <- displayNames(rk.rows.map(_.researcherId))
    yield
      val fs   = rk.rows.map(x => facts.bridge(x.record, x.rank, Some(x.rank), nm))
      val miss = Option.when(rk.rows.isEmpty)(s"no ranked researcher in window ${w.name}")
      out("community", fs, miss.toVector, "researcher-bridges/rank-bridge-score")

  private def addName(m: Names, id: String): Read[Names] =
    reads.researcher(id).map(n => m + (id -> n.flatMap(_.name).getOrElse(id)))

  // Display names of ranked researchers (one `researcher-by-id` read each, bounded by the limit).
  private def displayNames(ids: Vector[String]): Read[Names] =
    val start: Read[Names] = Right(Map.empty)
    ids.foldLeft(start)((acc, id) => acc.flatMap(addName(_, id)))

  private def profile(id: String, d: PlanDraft, ns: Names): Read[StageOutput] =
    for
      m <- reads.metrics(id, d.window.window)
      b <- reads.bridge(id, d.window.window)
    yield
      val metric  = m.toVector.map(facts.metric(_, 0, None, ns))
      val bridge  = b.toVector.map(facts.bridge(_, 1, None, ns))
      val noRow   = Option.when(m.isEmpty)(missingRow(ns, id, d.window))
      val coreAsk = d.operation == CorenessLookup && m.exists(_.coreness.isEmpty)
      val noCore  = Option.when(coreAsk)(s"no coreness value in window ${d.window.name}")
      val miss    = (noRow ++ noCore).toVector
      out("metrics", metric ++ bridge, miss, "researcher-metrics", "researcher-bridges")

  private def teamSize(id: String, w: NamedWindow, ns: Names): Read[StageOutput] =
    for
      m  <- reads.metrics(id, w.window)
      ws <- if m.isEmpty then Right(Vector.empty) else reads.works(id, w.window, r.worksLimit)
    yield
      val team   = m.toVector.flatMap(_.maximumTeamWorkIds).toSet
      val works  = ws.filter(x => team.contains(x.workId)).zipWithIndex
      val metric = m.toVector.map(facts.metric(_, 0, None, ns))
      val workFs = works.map((x, i) => facts.work(id, x, i, ns))
      val miss   = Option.when(m.isEmpty)(missingRow(ns, id, w)).toVector
      val ts     = Vector("researcher-metrics", GraphTemplates.WorksOfResearcher)
      out("metrics", metric ++ workFs, miss, ts*)

  private def temporal(id: String, d: PlanDraft, ns: Names): Read[StageOutput] =
    val cw = d.compareWindow.get
    reads.compareWindows(id, d.window.window, cw.window).map { c =>
      val first  = c.firstMetrics.toVector.map(facts.metric(_, 0, None, ns))
      val second = c.secondMetrics.toVector.map(facts.metric(_, 1, None, ns))
      val delta  = facts.comparison(c, 2, ns).toVector
      val miss1  = Option.when(c.firstMetrics.isEmpty)(s"no row in window ${d.window.name}")
      val miss2  = Option.when(c.secondMetrics.isEmpty)(s"no row in window ${cw.name}")
      val miss   = (miss1 ++ miss2).toVector
      out("metrics", first ++ second ++ delta, miss, "researcher-metrics", "compare-windows")
    }

  private def neighbours(id: String, d: PlanDraft, ns: Names): Outs =
    val w = d.window
    for
      m  <- reads.metrics(id, w.window)
      ls <- reads.directCoauthors(id, w.window, lowered(d.limit, r.coauthorLimit))
    yield
      val all     = ns ++ linkNames(ls.map(_.link)).filterNot((k, _) => ns.contains(k))
      val metrics = m.toVector.map(facts.metric(_, 0, None, all))
      val edges   = ls.zipWithIndex.map((l, i) => facts.edge(l, id, i, all))
      val noRow   = Option.when(m.isEmpty)(missingRow(ns, id, w)).toVector
      val noLink  = Option.when(ls.isEmpty)(s"no coauthor in window ${w.name}").toVector
      Vector(
        out("metrics", metrics, noRow, "researcher-metrics"),
        out("paths", edges, noLink, GraphTemplates.CoauthorsInWindow)
      )

  private def direct(a: String, b: String, w: NamedWindow, ns: Names): Outs =
    reads.pairEdge(a, b, w.window).map { e =>
      val fact = e.fold(facts.noEdge(a, b, w.window, ns))(facts.edge(_, a, 0, ns))
      Vector(out("paths", Vector(fact), Vector.empty, GraphTemplates.CoauthorEdgeOfPair))
    }

  private def paths(a: String, b: String, d: PlanDraft, ns: Names): Outs =
    val w     = d.window.window
    val depth = lowered(d.pathDepth, r.pathDepth)
    reads.shortestPaths(a, b, w, depth, lowered(d.limit, r.pathLimit)).map { ps =>
      val found = ps.zipWithIndex.map((p, i) => facts.path(p, w, i, ns))
      val fs    = if ps.isEmpty then Vector(facts.noPath(a, b, w, depth, ns)) else found
      Vector(out("paths", fs, Vector.empty, GraphTemplates.BoundedPath))
    }

  private def componentRecord(m: Option[ResearcherMetrics], w: YearWindow) =
    m.fold[Read[Option[ComponentRecord]]](Right(None))(x => reads.component(x.componentId, w))

  private def componentOf(id: String, w: NamedWindow, ns: Names): Outs =
    for
      m <- reads.metrics(id, w.window)
      c <- componentRecord(m, w.window)
    yield
      val metric = m.toVector.map(facts.metric(_, 0, None, ns))
      val comp   = m.zip(c).toVector.map((x, y) => facts.component(x, y, ns))
      val noRow  = Option.when(m.isEmpty)(missingRow(ns, id, w))
      val noComp = Option.when(m.isDefined && c.isEmpty)(s"no component record in ${w.name}")
      val miss   = (noRow ++ noComp).toVector
      Vector(out("community", metric ++ comp, miss, "researcher-metrics", "components"))

  private def semanticMetrics(id: String, w: NamedWindow, ns: Names): Outs =
    reads.metrics(id, w.window).map { m =>
      Vector(out("metrics", m.toVector.map(facts.metric(_, 0, None, ns)), Vector.empty))
    }

  private def bridgeOf(id: String, d: PlanDraft, ns: Names): Outs =
    for
      m <- reads.metrics(id, d.window.window)
      c <- community(id, d, ns)
    yield
      val metric = m.toVector.map(facts.metric(_, 0, None, ns))
      val noRow  = Option.when(m.isEmpty)(missingRow(ns, id, d.window)).toVector
      out("metrics", metric, noRow) +: c

  private def communityRecord(m: Option[CommunityMembership], w: YearWindow) =
    m.fold[Read[Option[CommunityRecord]]](Right(None))(x => reads.community(x.communityId, w))

  private def neighboursOf(m: Option[CommunityMembership], id: String, w: YearWindow, n: Int) =
    if m.isEmpty then Right(None) else reads.neighbourCommunities(id, w, n).map(Some(_))

  private def nearFacts(id: String, nb: Vector[NeighbourCommunity], w: YearWindow, ns: Names) =
    nb.zipWithIndex.map((x, i) => facts.neighbour(id, x, w, i, ns))

  private def community(id: String, d: PlanDraft, ns: Names): Outs =
    val w     = d.window
    val limit = lowered(d.limit, r.neighbourLimit)
    for
      mem <- reads.membership(id, w.window)
      rec <- communityRecord(mem, w.window)
      br  <- reads.bridge(id, w.window)
      nb  <- neighboursOf(mem, id, w.window, limit)
    yield
      val links    = nb.toVector.flatMap(_._2.flatMap(_.links.map(_.link)))
      val all      = ns ++ linkNames(links).filterNot((k, _) => ns.contains(k))
      val own      = mem.toVector.map(facts.community(_, rec, all))
      val bridge   = br.toVector.map(facts.bridge(_, 1, None, all))
      val near     = nb.toVector.flatMap(x => nearFacts(id, x._2, w.window, all))
      val noMember = Option.when(mem.isEmpty)(s"no community membership in window ${w.name}")
      val partial  = Option.when(nb.exists(!_._1.complete))(CommunityNotes.Partial)
      val ts       = Vector("community-membership", "communities", "researcher-bridges")
      val miss     = (noMember ++ partial).toVector
      Vector(out("community", own ++ bridge ++ near, miss, ts*))
