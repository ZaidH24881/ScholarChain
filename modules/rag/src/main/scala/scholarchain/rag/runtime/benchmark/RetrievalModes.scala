package scholarchain.rag.runtime.benchmark

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths, StandardOpenOption}
import scala.util.control.NonFatal
import scholarchain.core.*
import scholarchain.core.config.SemanticQueryVectors
import scholarchain.rag.ingest.{Cli, IngestionMain}
import scholarchain.rag.runtime.*
import scholarchain.storage.{DistanceMetric, TokenEstimator, VectorIndexSpecs}

// ---------------------------------------------------------------------------------------------
// Experiment E (Phase 15, work order 08 item 3): graph-only, S3-Vectors-only, and fused retrieval
// over at most ten benchmark questions, with the gold query plans. No LLM and no embedding call can
// happen: nothing here holds an LLM client or an embedding port, and the query vectors are stored
// document vectors. The same code runs over whichever reads are live ([[LiveRetrieval.backend]]):
// the image stand-in locally ([[RetrievalModesMain]]), or the hybrid in the VPC (the services build
// the [[LiveRetrieval]] and call [[RetrievalModes.command]]).
//
// Modes. Each mode is run once per question, in this order, and is timed by itself:
//   - graph-only: the identity facts and the deterministic stages (GraphStages);
//   - s3-vectors-only: the semantic stage; the stored vector lookup is inside its time;
//   - fused: both again, then the evidence builder with its production bounds and drop order.
// Name resolution is a graph read that every mode needs; it runs once per question, is timed apart
// (`resolutionMicros`), and is in no mode's time.
//
// Gold fields used: `plan` (the query plan), `resolution`, `values` (exact field, researcher,
// window, and value, as the benchmark scorer compares them), and `units` (vector keys). A mode
// without graph facts matches no value by construction: semantic context is never a graph fact.
// `selfHits` are hits that are the query unit itself; `unitsBeyondSelf` is the unit overlap without
// them. For most questions the gold unit IS the query unit, so only `unitsBeyondSelf` says
// anything about vector retrieval.
// ---------------------------------------------------------------------------------------------

enum RetrievalMode(val wire: String):
  case GraphOnly   extends RetrievalMode("graph-only")
  case VectorsOnly extends RetrievalMode("s3-vectors-only")
  case Fused       extends RetrievalMode("fused")

// The reads that are live. `backend`: `image-standin` or `aws-hybrid` (printed with every result).
final case class LiveRetrieval(
    backend: String,
    reads: RuntimeReads,
    stored: StoredVectorLookup,
    indexName: SummaryKind => String,
    metric: DistanceMetric,
    estimator: TokenEstimator
)

// One retrieval: question by mode.
final case class RetrievalRow(
    questionId: String,
    mode: RetrievalMode,
    status: String,
    graphIds: Vector[String],
    vectorKeys: Vector[String],
    resolutionMatched: Int,
    resolutionExpected: Int,
    valuesMatched: Int,
    valuesExpected: Int,
    unitsFound: Int,
    unitsBeyondSelf: Int,
    unitsExpected: Int,
    selfHits: Vector[String],
    notes: Vector[String],
    resolutionMicros: Long,
    latencyMicros: Long
):
  def json(backend: String, runId: String): ujson.Obj =
    def strs(v: Vector[String]) = ujson.Arr.from(v.map(ujson.Str(_)))
    ujson.Obj(
      "backend"            -> backend,
      "runId"              -> runId,
      "questionId"         -> questionId,
      "mode"               -> mode.wire,
      "status"             -> status,
      "graphIds"           -> strs(graphIds),
      "vectorKeys"         -> strs(vectorKeys),
      "resolutionMatched"  -> resolutionMatched.toDouble,
      "resolutionExpected" -> resolutionExpected.toDouble,
      "valuesMatched"      -> valuesMatched.toDouble,
      "valuesExpected"     -> valuesExpected.toDouble,
      "unitsFound"         -> unitsFound.toDouble,
      "unitsBeyondSelf"    -> unitsBeyondSelf.toDouble,
      "unitsExpected"      -> unitsExpected.toDouble,
      "selfHits"           -> strs(selfHits),
      "notes"              -> strs(notes),
      "resolutionMicros"   -> resolutionMicros.toDouble,
      "latencyMicros"      -> latencyMicros.toDouble
    )

final case class RetrievalReport(
    backend: String,
    runId: String,
    questionSetHash: String,
    rows: Vector[RetrievalRow]
):
  def ok: Boolean = rows.forall(_.status == RetrievalModes.Ok)

  def lines: Vector[String] =
    val head = Vector(
      "RETRIEVAL_MODES",
      s"backend=$backend",
      s"run=$runId",
      s"question_set=$questionSetHash",
      s"retrievals=${rows.size}",
      "llm_calls=0",
      "embedding_calls=0"
    ).mkString(" ")
    val body   = rows.map(r => "RETRIEVAL " + ujson.write(r.json(backend, runId)))
    val counts = rows.groupBy(_.status).toVector.sortBy(_._1).map((s, v) => s"$s=${v.size}")
    (head +: body) :+ s"RETRIEVAL_RESULT ${counts.mkString(" ")}"

final class RetrievalModes(
    live: LiveRetrieval,
    cfg: RuntimeConfig,
    vectors: QueryVectorSource,
    nanos: () => Long
):
  import RetrievalModes.*

  // What one mode retrieved, or the error that stopped it.
  private final case class Got(
      facts: Vector[GraphFact] = Vector.empty,
      items: Vector[SemanticItem] = Vector.empty,
      selfHits: Vector[String] = Vector.empty,
      notes: Vector[String] = Vector.empty
  )

  private type Step = Either[String, Got]

  private val reads    = live.reads
  private val resolver = ResearcherResolver(reads, cfg.resolver)
  private val evidence = EvidenceBuilder(cfg.evidence, live.estimator)

  private val semantic = SemanticStage(
    reads,
    vectors,
    live.indexName,
    live.metric,
    cfg.retrieval.vectorTopK,
    identity
  )

  private def timed[A](f: => A): (A, Long) =
    val t0 = nanos()
    val a  = f
    (a, (nanos() - t0) / 1000L)

  // A gold plan that retrieval cannot run as it stands (the workflow abstains on it).
  private def unsupported(q: BenchmarkQuestion): Option[String] = q.plan match
    case None                                            => Some("no gold plan")
    case Some(p) if p.institutions.nonEmpty              => Some("institution filter")
    case Some(p) if cfg.window(p.windowName).isEmpty     => Some("unknown window")
    case Some(p) if p.names.size > cfg.resolver.maxNames => Some("too many names")
    case Some(_)                                         => None

  private def draftOf(q: BenchmarkQuestion): Either[String, PlanDraft] =
    BenchmarkScorer.goldDraft(q, cfg).left.map(_.explanation)

  private def resolveAll(d: PlanDraft): Read[Vector[Resolution]] =
    val start: Read[Vector[Resolution]] = Right(Vector.empty)
    d.names.foldLeft(start)((acc, n) =>
      acc.flatMap(v => resolver.resolve(n, d.window.window).map(v :+ _))
    )

  private def graph(
      runId: String,
      d: PlanDraft,
      subjects: Vector[(Candidate, String)]
  ): Step =
    val facts = FactBuilder(reads.snapshot, runId, cfg.workflowVersion)
    val ids   = subjects.map((c, rule) => facts.identity(c, rule))
    GraphStages(reads, cfg, facts)
      .run(d, subjects.map(_._1))
      .left
      .map(_.message)
      .map(os => Got(facts = ids ++ os.flatMap(_.facts), notes = os.flatMap(_.missing)))

  private def vectorSearch(runId: String, q: String, d: PlanDraft, ids: Vector[String]): Step =
    val out = semantic.run(q, d, ids, runId)
    out.failClosed match
      case Some(e) => Left(e.message)
      case None    =>
        val dropped = out.dropped.map(x => s"dropped hit $x")
        Right(Got(items = out.items, selfHits = out.selfHits, notes = out.missing ++ dropped))

  private def fused(
      runId: String,
      q: String,
      d: PlanDraft,
      subjects: Vector[(Candidate, String)]
  ): Step =
    for
      g <- graph(runId, d, subjects)
      v <- vectorSearch(runId, q, d, subjects.map(_._1.researcherId))
      queryId = "q:" + StableHash.idHash("scholarchain/retrieval-modes/v1", runId, q)
      b <- evidence
        .build(queryId, reads.snapshot, runId, cfg.workflowVersion, g.facts, v.items)
        .left
        .map(e => s"evidence bundle: $e")
    yield
      val items      = b.semantic.map(_._2)
      val keys       = items.map(_.candidate.metadata.vectorKey)
      val semDropped = Option.when(b.droppedSemantic > 0)(
        s"${b.droppedSemantic} semantic item(s) left out by the evidence bounds"
      )
      Got(
        b.graph.map(_._2),
        items,
        v.selfHits.filter(keys.contains),
        g.notes ++ v.notes ++ b.droppedGraphNote ++ semDropped
      )

  private def row(
      q: BenchmarkQuestion,
      mode: RetrievalMode,
      status: String,
      got: Got,
      rs: Vector[Resolution],
      resolutionMicros: Long,
      latencyMicros: Long
  ): RetrievalRow =
    val keys  = got.items.map(_.candidate.metadata.vectorKey)
    val qs    = got.facts.flatMap(_.quantities)
    val found = q.units.filter(u => keys.contains(u.key))
    RetrievalRow(
      q.id,
      mode,
      status,
      got.facts.map(_.sourceUri).distinct,
      keys,
      q.resolution.count(e => rs.exists(BenchmarkScorer.resolutionMatches(e, _))),
      q.resolution.size,
      q.values.count(BenchmarkScorer.valueFound(_, qs, cfg)),
      q.values.size,
      found.size,
      found.count(u => !got.selfHits.contains(u.key)),
      q.units.size,
      got.selfHits,
      got.notes,
      resolutionMicros,
      latencyMicros
    )

  private def failed(
      q: BenchmarkQuestion,
      status: String,
      why: String,
      rs: Vector[Resolution],
      micros: Long
  ): Vector[RetrievalRow] =
    RetrievalMode.values.toVector.map(row(q, _, status, Got(notes = Vector(why)), rs, micros, 0L))

  private def retrieved(
      runId: String,
      q: BenchmarkQuestion,
      d: PlanDraft,
      rs: Vector[Resolution],
      subjects: Vector[(Candidate, String)],
      micros: Long
  ): Vector[RetrievalRow] =
    val ids = subjects.map(_._1.researcherId)
    RetrievalMode.values.toVector.map { m =>
      val (out, t) = timed(m match
        case RetrievalMode.GraphOnly   => graph(runId, d, subjects)
        case RetrievalMode.VectorsOnly => vectorSearch(runId, q.question, d, ids)
        case RetrievalMode.Fused       => fused(runId, q.question, d, subjects))
      out match
        case Right(g) => row(q, m, Ok, g, rs, micros, t)
        case Left(e)  => row(q, m, Failed, Got(notes = Vector(e)), rs, micros, t)
    }

  def question(runId: String, q: BenchmarkQuestion): Vector[RetrievalRow] =
    // `goldDraft` is evaluated only for a supported plan (its window is known to exist)
    unsupported(q).toLeft(()).flatMap(_ => draftOf(q)) match
      case Left(why) => failed(q, Unsupported, why, Vector.empty, 0L)
      case Right(d)  =>
        val (resolved, micros) = timed(resolveAll(d))
        resolved match
          case Left(e)   => failed(q, Failed, e.message, Vector.empty, micros)
          case Right(rs) =>
            val subjects = rs.collect { case Resolution.Resolved(_, c, rule) => (c, rule) }
            if subjects.size < rs.size then
              failed(q, Unsupported, "a name is ambiguous or not found", rs, micros)
            else retrieved(runId, q, d, rs, subjects, micros)

  // Every question in order, within the one run the stores serve before and after.
  def run(set: QuestionSet, hash: String, ids: Vector[String]): Either[String, RetrievalReport] =
    val byId    = set.questions.map(q => q.id -> q).toMap
    val unknown = ids.filterNot(byId.contains)
    for
      _ <- Either.cond(
        ids.nonEmpty && ids.size <= MaxQuestions && ids.distinct == ids,
        (),
        s"give 1 to $MaxQuestions distinct question IDs, got ${ids.size}"
      )
      _     <- Either.cond(unknown.isEmpty, (), s"unknown questions: ${unknown.mkString(", ")}")
      runId <- reads.servingRun.left.map(_.message)
      _     <- Either.cond(
        set.runId == runId,
        (),
        s"the question set is for ${set.runId}, the stores serve $runId"
      )
      rows = ids.flatMap(id => question(runId, byId(id)))
      after <- reads.servingRun.left.map(_.message)
      _     <- Either.cond(after == runId, (), s"the served run changed from $runId to $after")
    yield RetrievalReport(live.backend, runId, hash, rows)

object RetrievalModes:
  val MaxQuestions: Int   = 10
  val QuestionsPath       = "benchmark/collab-benchmark-v2.json"
  val Ok: String          = "OK"
  val Failed: String      = "FAILED"
  val Unsupported: String = "UNSUPPORTED"
  val ExitOk: Int         = 0
  val ExitFailure: Int    = 1
  val ExitUsage: Int      = 2
  val SubcommandOptions   = Set("manifest", "question-ids")
  val Usage: String       = "(--manifest <experiment manifest> | --question-ids <q01,q02,...>)"

  // The frozen question IDs of an experiment manifest; a question whose text differs from the
  // question set's is refused, so the list cannot drift from what was fixed.
  def manifestIds(text: String, set: QuestionSet): Either[String, Vector[String]] =
    try
      val p     = ujson.read(text)("parameters")
      val ids   = p("question_ids").arr.toVector.map(_.str)
      val texts = p("questions").arr.toVector.map(_.str)
      val own   = set.questions.map(q => q.id -> q.question).toMap
      val drift = ids.zip(texts).filterNot((i, t) => own.get(i).contains(t)).map(_._1)
      if ids.size != texts.size then Left("question_ids and questions differ in size")
      else if drift.nonEmpty then Left(s"question text differs: ${drift.mkString(", ")}")
      else Right(ids)
    catch case NonFatal(e) => Left(s"malformed manifest: ${e.getClass.getSimpleName}")

  private def idsOf(cli: Cli, set: QuestionSet): Either[String, Vector[String]] =
    (cli.optPath("manifest"), cli.str("question-ids")) match
      case (Some(p), None) =>
        try manifestIds(new String(Files.readAllBytes(p), StandardCharsets.UTF_8), set)
        catch case NonFatal(e) => Left(s"cannot read $p: ${e.getClass.getSimpleName}")
      case (None, Some(s)) => Right(s.split(',').toVector.map(_.trim).filter(_.nonEmpty))
      case _               => Left(s"usage: $Usage")

  def report(
      cli: Cli,
      live: LiveRetrieval,
      cfg: RuntimeConfig,
      promptsDir: Path,
      nanos: () => Long
  ): Either[String, RetrievalReport] =
    for
      loaded <- BenchmarkMain.readQuestions(promptsDir.resolve(QuestionsPath))
      ids    <- idsOf(cli, loaded._1)
      mode = SemanticQueryVectors.StoredDocument
      vectors <- QueryVectorSource.configured(mode, live.stored, cfg, promptsDir)
      out     <- RetrievalModes(live, cfg, vectors, nanos).run(loaded._1, loaded._2, ids)
    yield out

  // The subcommand over reads that the caller opened (the services, in the VPC): prints every line
  // and returns the exit code (0 every retrieval ran, 1 a failure or an unsupported question, 2
  // usage). `args` excludes the subcommand name.
  def command(
      args: Seq[String],
      live: LiveRetrieval,
      cfg: RuntimeConfig,
      promptsDir: Path,
      out: String => Unit
  ): Int =
    Cli.parse(args, SubcommandOptions, Set.empty) match
      case Left(e) =>
        out(s"RETRIEVAL_RESULT usage error: $e; usage: $Usage")
        ExitUsage
      case Right(cli) if cli.options.size != 1 =>
        out(s"RETRIEVAL_RESULT usage error; usage: $Usage")
        ExitUsage
      case Right(cli) =>
        report(cli, live, cfg, promptsDir, () => System.nanoTime()) match
          case Left(e) =>
            out(s"RETRIEVAL_RESULT error: $e")
            ExitFailure
          case Right(r) =>
            r.lines.foreach(out)
            if r.ok then ExitOk else ExitFailure

// Experiment E over the image stand-in's data, from a terminal (human-run, no key, no network):
//
//   sbt -J-Xmx3g -batch "rag/runMain scholarchain.rag.runtime.benchmark.RetrievalModesMain
//        --run-root <spark run root> --store <phase 8 store> --er-decisions <ER decision dir>
//        --audit <audit dir> --out <new file>
//        (--manifest <experiment manifest> | --question-ids <ids>)
//        [--config <hocon file>] [--prompts-dir <dir>]"
//
// `--out` receives the printed lines and is never overwritten.
object RetrievalModesMain:
  val Backend: String = "image-standin"

  private val Options = RetrievalModes.SubcommandOptions ++
    Set("run-root", "store", "er-decisions", "audit", "out", "config", "prompts-dir")

  def main(args: Array[String]): Unit =
    run(args.toVector, IngestionMain.systemDeps) match
      case Left(e) =>
        System.err.println(s"retrieval modes refused or failed: $e")
        sys.exit(RetrievalModes.ExitFailure)
      case Right(r) =>
        r.lines.foreach(println)
        if !r.ok then sys.exit(RetrievalModes.ExitFailure)

  private def write(p: Path, r: RetrievalReport): Either[String, Unit] =
    try
      Option(p.getParent).foreach(Files.createDirectories(_))
      val bytes = (r.lines.mkString("\n") + "\n").getBytes(StandardCharsets.UTF_8)
      Files.write(p, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
      Right(())
    catch case NonFatal(e) => Left(s"cannot write $p: ${e.getClass.getSimpleName}")

  def run(args: Vector[String], deps: IngestionMain.Deps): Either[String, RetrievalReport] =
    for
      cli   <- Cli.parse(args, Options, Set.empty)
      out   <- cli.path("out")
      _     <- Either.cond(!Files.exists(out), (), s"$out exists; it is never overwritten")
      audit <- cli.path("audit")
      s     <- BenchmarkMain.setup(cli)
      rr    <- BenchmarkMain.openRuntime(cli, s, audit, deps)
      live = LiveRetrieval(
        Backend,
        rr._2,
        rr._1.storedVectors.vectorOf,
        k => VectorIndexSpecs.forKind(s.vset, k).indexName,
        s.vset.distanceMetric,
        s.estimator
      )
      r <- RetrievalModes.report(cli, live, s.cfg, s.promptsDir, () => System.nanoTime())
      _ <- write(out, r)
    yield r
