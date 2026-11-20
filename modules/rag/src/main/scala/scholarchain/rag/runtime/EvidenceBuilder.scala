package scholarchain.rag.runtime

import scholarchain.core.*
import scholarchain.storage.TokenEstimator

// ---------------------------------------------------------------------------------------------
// Stage 7, EvidenceBuilderAgent. A core EvidenceBundle: graph facts (graph-fact evidence types)
// and semantic context (the other types) in separate lists, each item with a core `EvidenceId`, a
// SHA-256 content hash of its text, and provenance (source dataset, snapshot, source record ID,
// run ID, policy version). Identity resolution is carried as MATCH_DECISION items.
//
// Bounds (configuration): at most `max-graph-facts` graph facts, `max-semantic-items` semantic
// items, and `token-budget` estimated tokens over all item texts. Over a bound, items are dropped
// in a fixed order and whole: first semantic items from the lowest score (ties by vector key),
// then graph facts by `(kind.dropRank, order)` from the end (coauthor context, works, neighbouring
// communities, extra edges and ranked rows first; identity last). A fact's numbers are never cut.
// ---------------------------------------------------------------------------------------------

final case class BuiltBundle(
    bundle: EvidenceBundle,
    graph: Vector[(EvidenceItem, GraphFact)],
    semantic: Vector[(EvidenceItem, SemanticItem)],
    droppedGraph: Int,
    droppedSemantic: Int,
    estimatedTokens: Int
):
  lazy val factOf: Map[String, GraphFact] = graph.map((i, f) => (i.evidenceId, f)).toMap

  lazy val semanticOf: Map[String, SemanticItem] = semantic.map((i, s) => (i.evidenceId, s)).toMap

  def ids: Vector[String] = bundle.allItems.map(_.evidenceId)

  // The deterministic missing-evidence entry for graph facts dropped by the evidence bounds
  // (Phase 11 B04b-3), so a shortened list is never presented as complete. None when none dropped.
  def droppedGraphNote: Option[String] =
    Option.when(droppedGraph > 0) {
      val total = graph.size + droppedGraph
      s"$droppedGraph of $total graph facts were left out by the evidence bounds, so the facts " +
        "shown may be incomplete"
    }

object FactJson:
  private def win(y: YearWindow): ujson.Value =
    ujson.Obj("startYear" -> y.startYear.toDouble, "endYear" -> y.endYear.toDouble)

  private def opt(s: Option[String]): ujson.Value = s.fold[ujson.Value](ujson.Null)(ujson.Str(_))

  private def optWin(w: Option[YearWindow]): ujson.Value = w.fold[ujson.Value](ujson.Null)(win)

  private def strs(v: Vector[String]): ujson.Value = ujson.Arr.from(v.map(ujson.Str(_)))

  private def quantity(q: FactQuantity): ujson.Obj =
    ujson.Obj(
      "field"             -> q.field.wire,
      "researcherId"      -> opt(q.researcherId),
      "otherResearcherId" -> opt(q.otherResearcherId),
      "window"            -> optWin(q.window),
      "value"             -> q.value,
      "derived"           -> q.derived,
      "inputs"            -> strs(q.inputs)
    )

  private def researcher(f: GraphFact, id: String): ujson.Obj =
    ujson.Obj("researcherId" -> id, "name" -> f.names.getOrElse(id, id))

  private def ref(w: WorkRef): ujson.Obj = ujson.Obj("workId" -> w.workId, "title" -> opt(w.title))

  private def provenance(p: Provenance): ujson.Obj =
    ujson.Obj(
      "sourceDataset"  -> p.sourceDataset.wire,
      "snapshot"       -> p.snapshot,
      "sourceRecordId" -> p.sourceRecordId,
      "runId"          -> p.runId,
      "policyVersion"  -> opt(p.policyVersion),
      "schemaVersion"  -> p.schemaVersion
    )

  // The canonical text of a fact: deterministic key order, exact stored values.
  def of(f: GraphFact): ujson.Obj =
    ujson.Obj(
      "kind"        -> f.kind.wire,
      "entityId"    -> f.entityId,
      "sourceUri"   -> f.sourceUri,
      "template"    -> f.template,
      "researchers" -> ujson.Arr.from(f.researcherIds.map(researcher(f, _))),
      "window"      -> optWin(f.window),
      "quantities"  -> ujson.Arr.from(f.quantities.map(quantity)),
      "works"       -> ujson.Arr.from(f.works.map(ref)),
      "path"        -> f.path.fold[ujson.Value](ujson.Null)(strs),
      "communityId" -> opt(f.communityId),
      "componentId" -> opt(f.componentId),
      "detail"      -> ujson.Obj.from(f.detail),
      "provenance"  -> provenance(f.source)
    )

// The fields of one evidence item, before its ID and hash are derived.
final case class ItemDraft(
    tpe: EvidenceType,
    entityId: String,
    workId: Option[String],
    sourceUri: String,
    graphPath: Option[Vector[String]],
    score: Double,
    text: String,
    dataset: SourceType,
    snapshot: String,
    sourceRecordId: String,
    runId: String,
    policy: Option[String]
)

final class EvidenceBuilder(settings: EvidenceSettings, estimator: TokenEstimator):
  private val Version = RecordKind.EvidenceItem.current

  private def item(ordinal: Int, d: ItemDraft): EvidenceItem =
    val hash = StableHash.contentHash(d.text)
    val id   = EvidenceId.derive(d.entityId, d.snapshot, d.tpe.wire, ordinal, hash)
    val prov =
      Provenance(d.dataset, d.snapshot, d.sourceRecordId, d.runId, d.policy, Some(hash), Version)
    val work = d.workId.filter(WorkId.validate(_).isRight)
    EvidenceItem(
      Version,
      id,
      d.tpe,
      d.entityId,
      work,
      ordinal,
      d.sourceUri,
      None,
      d.graphPath,
      d.score,
      Some(d.text),
      prov
    )

  private def graphDraft(f: GraphFact): ItemDraft =
    val isWork = f.kind == FactKind.Work
    ItemDraft(
      f.kind.evidenceType,
      f.entityId,
      if isWork then f.works.headOption.map(_.workId) else None,
      f.sourceUri,
      if f.kind == FactKind.Path then f.path else None,
      1.0,
      ujson.write(FactJson.of(f)),
      f.source.sourceDataset,
      f.source.snapshot,
      f.source.sourceRecordId,
      f.source.runId,
      f.source.policyVersion
    )

  private def semDraft(s: SemanticItem, snapshot: String): ItemDraft =
    val m = s.candidate.metadata
    ItemDraft(
      s.evidenceType,
      m.vectorKey,
      m.workId,
      m.textRef,
      None,
      s.score,
      s.candidate.text,
      SourceType.ScholarChain,
      snapshot,
      m.vectorKey,
      m.runId,
      Some(s"${m.templateVersion}+${m.embeddingModelVersion}")
    )

  private def tokens(d: ItemDraft): Int = estimator.estimateTokens(d.text)

  def build(
      queryId: String,
      snapshot: String,
      graphRunId: String,
      policyVersion: String,
      facts: Vector[GraphFact],
      semantic: Vector[SemanticItem]
  ): Either[String, BuiltBundle] =
    val graphOrder = facts.zipWithIndex.sortBy((f, i) => (f.kind.dropRank, f.order, i)).map(_._1)
    val semOrder   = semantic.sortBy(s => (-s.score, s.candidate.metadata.vectorKey))
    val gd         = graphOrder.take(settings.maxGraphFacts).map(f => (f, graphDraft(f)))
    val sd         = semOrder.take(settings.maxSemanticItems).map(x => (x, semDraft(x, snapshot)))
    var g          = gd
    var s          = sd
    def total      = g.map(x => tokens(x._2)).sum + s.map(x => tokens(x._2)).sum
    while total > settings.tokenBudget && (g.nonEmpty || s.nonEmpty) do
      if s.nonEmpty then s = s.dropRight(1) else g = g.dropRight(1)
    val graphItems = g.zipWithIndex.map((x, i) => (item(i, x._2), x._1))
    val semItems   = s.zipWithIndex.map((x, i) => (item(g.size + i, x._2), x._1))
    val all        = graphItems.map(_._1) ++ semItems.map(_._1)
    val kind       = RecordKind.EvidenceBundle.current
    val prov       = Provenance(
      SourceType.ScholarChain,
      snapshot,
      queryId,
      graphRunId,
      Some(policyVersion),
      None,
      kind
    )
    val bundle = EvidenceBundle(
      kind,
      EvidenceBundleId.derive(queryId, all.map(_.evidenceId)),
      queryId,
      graphItems.map(_._1),
      semItems.map(_._1),
      prov
    )
    Validation.validate(bundle) match
      case Left(errs) => Left(errs.take(5).map(e => s"${e.path}: ${e.message}").mkString("; "))
      case Right(b)   =>
        Right(
          BuiltBundle(
            b,
            graphItems,
            semItems,
            facts.size - g.size,
            semantic.size - s.size,
            total
          )
        )
