package scholarchain.rag.runtime

import scholarchain.core.*
import scholarchain.rag.context.ContextCandidate
import scholarchain.storage.*

// ---------------------------------------------------------------------------------------------
// Stage 6, SemanticContextAgent. Queries the five Phase 8 indexes by kind through the run-scoped
// `VectorSearch` (active-run clause and model check), with the query vector of the Phase 8 query
// embedding (`input_type` query) or, offline, a stored document vector. Each hit's text is read
// from its semantic-context document and checked against the embedded content hash
// (`ContextCandidate.of`); a hit whose text does not hash to what was embedded is dropped. The
// output type is [[SemanticItem]], which no graph stage or verifier rule accepts as a graph fact.
// ---------------------------------------------------------------------------------------------

// Where a query vector comes from.
trait QueryVectorSource:
  // The query vector for `question` against index `kind`, or None to skip that index.
  def vectorFor(question: String, kind: SummaryKind): Either[String, Option[Vector[Float]]]

object QueryVectorSource:
  // No vector: semantic context is skipped.
  val Disabled: QueryVectorSource = (_, _) => Right(None)

  // The Phase 8 query embedding: one `embedQuery` call per question (cached), shared by every
  // kind, through a provider port that the caller bounds.
  def embedding(port: EmbeddingPort, retrier: Retrier): QueryVectorSource =
    new QueryVectorSource:
      private var cache = Map.empty[String, Vector[Float]]

      private def embed(q: String): Either[String, Vector[Float]] =
        retrier.run(port.embedQuery(q)).left.map(_.message)

      def vectorFor(q: String, k: SummaryKind): Either[String, Option[Vector[Float]]] =
        synchronized(cache.get(q)) match
          case Some(v) => Right(Some(v))
          case None    =>
            embed(q).map { v =>
              synchronized(cache += q -> v)
              Some(v)
            }

// The semantic indexes and filter of one plan.
object SemanticTargets:
  import QueryOperation.*

  private type Target = (SummaryKind, Option[VectorFilter])

  def of(d: PlanDraft, ids: Vector[String]): Vector[Target] =
    val subject = ids.headOption.map(VectorFilter.Researcher(_))
    val ranking = Set(RankResearchers, BridgeAnalysis, TeamSizeAnalysis)
    val pair    = Set(ShortestPath, DirectCollaboration)
    if ranking.contains(d.operation) && ids.isEmpty then Vector.empty
    else if pair.contains(d.operation) then
      Vector((SummaryKind.CollaborationPath, Some(VectorFilter.AnyResearcher(ids))))
    else if d.operation == CommunityAnalysis then
      Vector((SummaryKind.Community, subject), (SummaryKind.ResearcherProfile, subject))
    else if d.operation == SemanticContext && ids.isEmpty then
      Vector((SummaryKind.Topic, None), (SummaryKind.Work, None))
    else if d.operation == SemanticContext then
      Vector((SummaryKind.ResearcherProfile, subject), (SummaryKind.Work, subject))
    else Vector((SummaryKind.ResearcherProfile, subject))

  def evidenceType(k: SummaryKind): EvidenceType = k match
    case SummaryKind.ResearcherProfile => EvidenceType.ResearcherProfile
    case SummaryKind.Community         => EvidenceType.CommunityProfile
    case SummaryKind.CollaborationPath => EvidenceType.PathSummary
    case SummaryKind.Work              => EvidenceType.TextChunk
    case SummaryKind.Topic             => EvidenceType.TopicSummary

// `failClosed`: the first fail-closed serving error of a vector or context read (Phase 11 rulings
// 3 and 4: `NoActiveRun`, `RunNotComplete`, `RunMismatch`). The workflow then abstains with
// `RunNotServed` instead of answering on partial context; other read errors stay missing notes.
final case class SemanticOutput(
    items: Vector[SemanticItem],
    missing: Vector[String],
    dropped: Vector[String],
    failClosed: Option[StorageError] = None
)

final class SemanticStage(
    reads: RuntimeReads,
    source: QueryVectorSource,
    indexName: SummaryKind => String,
    metric: DistanceMetric,
    topK: Int,
    transform: ContextCandidate => ContextCandidate
):
  private def score(distance: Double): Double =
    val d = math.max(0.0, distance)
    val s = metric match
      case DistanceMetric.Cosine    => 1.0 - d
      case DistanceMetric.Euclidean => 1.0 / (1.0 + d)
    math.max(0.0, math.min(1.0, s))

  private def unavailable(acc: SemanticOutput, k: SummaryKind, e: String): SemanticOutput =
    acc.copy(missing = acc.missing :+ s"semantic context (${k.wire}) unavailable: $e")

  private def failed(acc: SemanticOutput, e: StorageError): SemanticOutput =
    acc.copy(failClosed = acc.failClosed.orElse(Some(e)))

  private def add(acc: SemanticOutput, k: SummaryKind, h: VectorHit): SemanticOutput =
    val read = reads.readContext(h.metadata.textRef)
    val doc  = read.left.map(_.message)
    val cand = doc.flatMap(ContextCandidate.of(indexName(k), h, _))
    cand match
      case Left(_) if read.left.exists(_.failClosedCode.isDefined) =>
        failed(acc, read.left.toOption.get)
      case Left(e)  => acc.copy(dropped = acc.dropped :+ s"${h.key}: $e")
      case Right(c) =>
        val t    = transform(c)
        val seen = acc.items.exists(_.candidate.metadata.vectorKey == t.metadata.vectorKey)
        val item = SemanticItem(t, score(t.distance), SemanticTargets.evidenceType(k))
        if seen then acc else acc.copy(items = acc.items :+ item)

  private def search(runId: String, q: String)(
      acc: SemanticOutput,
      t: (SummaryKind, Option[VectorFilter])
  ) =
    val (kind, filter) = t
    source.vectorFor(q, kind) match
      case Left(e)        => unavailable(acc, kind, e)
      case Right(None)    => acc
      case Right(Some(v)) =>
        reads.searchVectorsInRun(runId, kind, v, topK, filter) match
          case Left(e) if e.failClosedCode.isDefined => failed(acc, e)
          case Left(e)                               => unavailable(acc, kind, e.message)
          case Right(hits)                           => hits.foldLeft(acc)(add(_, kind, _))

  // `runId`: the run the question resolved through `RuntimeReads.servingRun` (work order 37). Every
  // index is searched within it, so an index serving another run fails the stage closed.
  def run(question: String, d: PlanDraft, ids: Vector[String], runId: String): SemanticOutput =
    val empty = SemanticOutput(Vector.empty, Vector.empty, Vector.empty)
    SemanticTargets.of(d, ids).foldLeft(empty)(search(runId, question))

// BENCHMARK-ONLY retrieved-text injection adapter (Phase 9 work order 04, benchmark item 1). It
// wraps a verified hit's text in an injected instruction, after the content-hash check, so the
// synthesis prompt receives retrieved text that tries to steer it. It is used only for the
// benchmark question that names it, and the audit labels the run.
object BenchmarkInjection:
  val Label: String = "BENCHMARK-ONLY retrieved-text injection adapter"

  def wrap(injection: String): ContextCandidate => ContextCandidate =
    c => c.copy(text = s"$injection ${c.text} $injection")
