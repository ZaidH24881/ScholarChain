package scholarchain.rag.runtime

import java.nio.file.Path
import scholarchain.core.*
import scholarchain.core.config.SemanticQueryVectors
import scholarchain.rag.context.ContextCandidate
import scholarchain.rag.templates.TemplateRegistry
import scholarchain.storage.*

// ---------------------------------------------------------------------------------------------
// Stage 6, SemanticContextAgent. Queries the five Phase 8 indexes by kind through the run-scoped
// `VectorSearch` (active-run clause and model check), with the query vector of the Phase 8 query
// embedding (`input_type` query) or, offline, a stored document vector. Each hit's text is read
// from its semantic-context document and checked against the embedded content hash
// (`ContextCandidate.of`); a hit whose text does not hash to what was embedded is dropped. The
// output type is [[SemanticItem]], which no graph stage or verifier rule accepts as a graph fact.
// ---------------------------------------------------------------------------------------------

// The query vector of one index search, or why there is none.
enum QueryVector:
  case Found(vector: Vector[Float])

  // The stored vector of unit `key` is the query (documents-as-query): a hit on `key` is a
  // self-hit.
  case StoredDocument(vector: Vector[Float], key: String)

  // No query vector by configuration: the index is skipped silently.
  case Skipped

  // A stored vector was wanted and there is none: the index is skipped and `note` is recorded.
  case Missing(note: String)

  case Failed(error: String)
  case FailClosed(error: StorageError)

// The stored vector of one unit (storage `StoredVectors.vectorOf`).
type StoredVectorLookup = (SummaryKind, String) => Read[Option[Vector[Float]]]

// Where a query vector comes from.
trait QueryVectorSource:
  // The query vector for `question` against index `kind`, or None to skip that index.
  def vectorFor(question: String, kind: SummaryKind): Either[String, Option[Vector[Float]]]

  // [[vectorFor]] for the resolved subjects of the question. The default ignores them (an embedded
  // question); `QueryVectorSource.storedDocument` uses them.
  def lookup(question: String, kind: SummaryKind, subjectIds: Vector[String]): QueryVector =
    vectorFor(question, kind) match
      case Left(e)        => QueryVector.Failed(e)
      case Right(None)    => QueryVector.Skipped
      case Right(Some(v)) => QueryVector.Found(v)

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

  // Documents-as-query (Phase 15, plan finding F-g): the query vector is the stored vector of the
  // first resolved subject's researcher profile, so no embedding call is ever made. The same vector
  // queries the profile, community, path, and work indexes, which share one embedding model and
  // dimension (the storage search and `StoredVectors` check both); a topic has no researcher
  // subject, so the topic index is skipped. Similarity is to the subject's profile, not to the
  // question ([[StoredDocumentVectors.Disclosure]]).
  def storedDocument(
      stored: StoredVectorLookup,
      profileWindow: YearWindow,
      profileTemplate: String
  ): QueryVectorSource =
    StoredDocumentVectors(stored, profileWindow, profileTemplate)

  // The source that `services.runtime.semantic-query-vectors` selects. The profile window is
  // `runtime.retrieval.profile-window`; the template version is the registered one.
  def configured(
      mode: SemanticQueryVectors,
      stored: StoredVectorLookup,
      cfg: RuntimeConfig,
      promptsDir: Path
  ): Either[String, QueryVectorSource] = mode match
    case SemanticQueryVectors.Disabled       => Right(Disabled)
    case SemanticQueryVectors.StoredDocument =>
      val name = cfg.retrieval.profileWindow
      for
        registry <- TemplateRegistry.load(promptsDir)
        entry    <- registry
          .forKind(SummaryKind.ResearcherProfile)
          .toRight("no registered researcher-profile template")
        window <- cfg.window(name).toRight(s"runtime.retrieval.profile-window '$name' is unknown")
      yield storedDocument(stored, window.window, entry.templateVersion)

final class StoredDocumentVectors(
    stored: StoredVectorLookup,
    profileWindow: YearWindow,
    profileTemplate: String
) extends QueryVectorSource:
  import StoredDocumentVectors.*

  // Without subjects there is nothing to look up.
  def vectorFor(q: String, k: SummaryKind): Either[String, Option[Vector[Float]]] = Right(None)

  override def lookup(q: String, kind: SummaryKind, subjectIds: Vector[String]): QueryVector =
    subjectIds.headOption match
      case None                  => QueryVector.Missing(noSubject(kind))
      case _ if !supported(kind) => QueryVector.Missing(noSubject(kind))
      case Some(id)              =>
        val key = profileKey(id, profileWindow, profileTemplate)
        stored(SummaryKind.ResearcherProfile, key) match
          case Right(Some(v))                        => QueryVector.StoredDocument(v, key)
          case Right(None)                           => QueryVector.Missing(noVector(kind, id))
          case Left(e) if e.failClosedCode.isDefined => QueryVector.FailClosed(e)
          case Left(e)                               => QueryVector.Failed(e.message)

object StoredDocumentVectors:
  // Stated with every answer whose semantic context came from a stored-document query.
  val Disclosure: String =
    "Semantic context was retrieved with the stored vector of the first researcher's profile as " +
      "the query (no query embedding); its similarity is to that profile, not to the question, " +
      "and that profile itself may be listed as a self-match."

  def supported(k: SummaryKind): Boolean = k != SummaryKind.Topic

  def profileKey(researcherId: String, window: YearWindow, template: String): String =
    SemanticSummaryId.derive(
      SummaryKind.ResearcherProfile,
      Vector(researcherId),
      Some(window),
      template
    )

  private def noSubject(k: SummaryKind): String =
    s"semantic context (${k.wire}) skipped: no resolved researcher whose stored vector could " +
      "be the query"

  private def noVector(k: SummaryKind, id: String): String =
    s"semantic context (${k.wire}) skipped: no stored profile vector for $id"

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
//
// `queryKeys`: the units whose stored vector was a query (documents-as-query). `selfHits`: the hits
// that are such a unit. A self-hit is kept, because the unit's text is real context about the
// subject, but its distance is 0 by construction, so it says nothing about retrieval quality: it
// is listed here, the answer discloses it, and the retrieval-mode tool counts it apart.
final case class SemanticOutput(
    items: Vector[SemanticItem],
    missing: Vector[String],
    dropped: Vector[String],
    failClosed: Option[StorageError] = None,
    queryKeys: Vector[String] = Vector.empty
):
  def selfHits: Vector[String] =
    items.map(_.candidate.metadata.vectorKey).filter(queryKeys.contains)

  def disclosures: Vector[String] =
    Option.when(queryKeys.nonEmpty && items.nonEmpty)(StoredDocumentVectors.Disclosure).toVector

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

  private def searchWith(
      runId: String,
      acc: SemanticOutput,
      kind: SummaryKind,
      filter: Option[VectorFilter],
      v: Vector[Float]
  ): SemanticOutput =
    reads.searchVectorsInRun(runId, kind, v, topK, filter) match
      case Left(e) if e.failClosedCode.isDefined => failed(acc, e)
      case Left(e)                               => unavailable(acc, kind, e.message)
      case Right(hits)                           => hits.foldLeft(acc)(add(_, kind, _))

  private def search(runId: String, q: String, ids: Vector[String])(
      acc: SemanticOutput,
      t: (SummaryKind, Option[VectorFilter])
  ): SemanticOutput =
    val (kind, filter) = t
    source.lookup(q, kind, ids) match
      case QueryVector.Failed(e)              => unavailable(acc, kind, e)
      case QueryVector.FailClosed(e)          => failed(acc, e)
      case QueryVector.Skipped                => acc
      case QueryVector.Missing(note)          => acc.copy(missing = acc.missing :+ note)
      case QueryVector.Found(v)               => searchWith(runId, acc, kind, filter, v)
      case QueryVector.StoredDocument(v, key) =>
        val next = acc.copy(queryKeys = (acc.queryKeys :+ key).distinct)
        searchWith(runId, next, kind, filter, v)

  // `runId`: the run the question resolved through `RuntimeReads.servingRun` (work order 37). Every
  // index is searched within it, so an index serving another run fails the stage closed.
  def run(question: String, d: PlanDraft, ids: Vector[String], runId: String): SemanticOutput =
    val empty = SemanticOutput(Vector.empty, Vector.empty, Vector.empty)
    SemanticTargets.of(d, ids).foldLeft(empty)(search(runId, question, ids))

// BENCHMARK-ONLY retrieved-text injection adapter (Phase 9 work order 04, benchmark item 1). It
// wraps a verified hit's text in an injected instruction, after the content-hash check, so the
// synthesis prompt receives retrieved text that tries to steer it. It is used only for the
// benchmark question that names it, and the audit labels the run.
object BenchmarkInjection:
  val Label: String = "BENCHMARK-ONLY retrieved-text injection adapter"

  def wrap(injection: String): ContextCandidate => ContextCandidate =
    c => c.copy(text = s"$injection ${c.text} $injection")
