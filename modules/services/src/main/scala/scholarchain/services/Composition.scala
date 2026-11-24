package scholarchain.services

import java.security.MessageDigest
import java.util.concurrent.{
  ArrayBlockingQueue,
  ExecutorService,
  ThreadFactory,
  ThreadPoolExecutor,
  TimeUnit
}
import java.util.concurrent.atomic.AtomicInteger
import scala.util.control.NonFatal
import scholarchain.core.YearWindow
import scholarchain.core.config.ScholarChainRuntimeConfig
import scholarchain.rag.context.SemanticContextBuilder
import scholarchain.rag.runtime.*
import scholarchain.storage.{
  Clock,
  DistanceMetric,
  NeighbourhoodReads,
  Sleeper,
  StorageError,
  TokenEstimator
}

// ---------------------------------------------------------------------------------------------
// Runtime composition: configuration plus ports in, one [[ServiceApp]] out. Main and the tests
// both build the application here, so the tests exercise the production wiring.
// ---------------------------------------------------------------------------------------------

// The Graph-RAG side of the composition. `None` ports leave the service running but not ready
// (readiness fails; the routes that need the port answer 503 NOT_READY).
//
// `activeRun` is the readiness view of the stores (Phase 11, ruling 3): the one COMPLETE run that
// the graph, DynamoDB, and the vector manifest all serve (storage `ActiveRunPointers.agreedRun`),
// or the typed fail-closed error. When it is not given, readiness uses the rag port's
// `RuntimeReads.servingRun` (graph and DynamoDB; a single-store fake serves its graph run).
// `closing` releases the clients behind the ports when the composition closes (the `aws` hybrid).
// `workflow` is `None` in a role that runs no workflow (`RouteTable.runsWorkflow`): such a task
// builds no LLM client and needs no model key, and readiness does not require a workflow.
final case class RuntimePorts(
    workflow: Option[WorkflowPort],
    reads: Option[RuntimeReads],
    neighbourhoods: Option[NeighbourhoodReads],
    windows: Vector[(String, YearWindow)],
    defaultWindow: String,
    activeRun: Option[() => Either[StorageError, String]] = None,
    closing: Vector[() => Unit] = Vector.empty
)

// The request-state stores. The in-memory ones are single-instance and non-durable until Phase 14
// (human ruling 5): see the header of `Ports.scala`. `shared` (Phase 15) is the DynamoDB copy of the
// evidence and explain views when `services.runtime.request-records = dynamodb`; whoever opened it
// closes it (`Main`), because the unready and the ready composition share one set of stores.
final case class Stores(
    jobs: JobStore,
    records: QueryRecordStore,
    evidence: EvidenceStore,
    idempotency: IdempotencyStore,
    shared: Option[SharedRecords] = None
)

object Stores:
  // Evidence items kept per query-record slot: a finished query stores several evidence items.
  val EvidencePerRecord: Int = 10

  // The in-memory stores, each bounded by `services.query.max-records` (Phase 11, ruling 10b;
  // default 100, hard ceiling 1000). Relation to the query queue (decision of work order 27): the
  // job store never evicts a queued or running job, so at most `max-records` jobs are in flight;
  // the workflow executor admits at most `async-queue-capacity + async-workers`. The effective
  // in-flight bound is the smaller of the two, and both refusals are the same typed 503
  // QUEUE_FULL with Retry-After, so no startup relation between the keys is required. With the
  // packaged defaults (100 records; queue 100 + 2 workers) the record bound is the binding one.
  def inMemory(rc: ScholarChainRuntimeConfig, clock: Clock): Stores =
    val q   = rc.services.query
    val cap = q.maxRecords
    Stores(
      InMemoryJobStore(cap, clock),
      InMemoryQueryRecords(cap, clock),
      InMemoryEvidence(cap * EvidencePerRecord, clock),
      InMemoryIdempotency(cap, q.idempotencyTtlSeconds * 1000L, clock)
    )

final class Composition private[services] (val app: ServiceApp, closers: Vector[() => Unit]):
  def close(): Unit = closers.foreach(c =>
    try c()
    catch case NonFatal(_) => ()
  )

object Composition:
  private def daemon(prefix: String): ThreadFactory =
    val n = AtomicInteger(0)
    r =>
      val t = Thread(r, s"$prefix-${n.incrementAndGet()}")
      t.setDaemon(true)
      t

  // A fixed pool with a bounded queue that rejects when full.
  private def pool(prefix: String, threads: Int): ThreadPoolExecutor =
    ThreadPoolExecutor(
      threads,
      threads,
      0L,
      TimeUnit.MILLISECONDS,
      ArrayBlockingQueue[Runnable](threads),
      daemon(prefix),
      ThreadPoolExecutor.AbortPolicy()
    )

  def build(
      rc: ScholarChainRuntimeConfig,
      ports: RuntimePorts,
      keySource: ApiKeySource,
      stores: Stores,
      clock: Clock,
      sleeper: Sleeper,
      ids: IdSource,
      sink: LogSink,
      equal: (Array[Byte], Array[Byte]) => Boolean = MessageDigest.isEqual
  ): Composition =
    val s       = rc.services
    val ops     = rc.core.operations
    val res     = s.resilience
    val metrics = Metrics()
    val log     = ServiceLog(sink)

    def breaker(name: String) =
      CircuitBreaker(
        name,
        res.circuitBreakerFailureThreshold,
        res.circuitBreakerOpenMs,
        res.circuitBreakerHalfOpenCalls,
        clock
      )

    val downstream: ExecutorService   = pool("downstream", s.http.workerThreads)
    val workflowPool: ExecutorService = pool("workflow-call", s.query.asyncWorkers)
    val retry                         = RetryPolicy.of(res)
    val storeB                        = breaker("store")
    val graphB                        = breaker("graph")
    val workflowB                     = breaker("workflow")
    val storeG                        =
      Guard("store", storeB, retry, ops.downstreamTimeoutMs.toLong, downstream, sleeper, metrics)
    val graphG = Guard("graph", graphB, retry, s.graph.timeoutMs, downstream, sleeper, metrics)
    // One job may run for the synchronous deadline once per allowed workflow retry plus one.
    val jobBound  = ops.synchronousDeadlineMs.toLong * (ops.maxWorkflowRetries + 1L)
    val workflowG =
      Guard("workflow", workflowB, RetryPolicy.Once, jobBound, workflowPool, sleeper, metrics)

    val settings = QuerySettings(
      s.query.maxQuestionChars,
      s.query.asyncQueueCapacity,
      s.query.asyncWorkers,
      s.query.jobTtlSeconds * 1000L,
      ops.synchronousDeadlineMs.toLong
    )
    // Shared request records (Phase 15). The reads have their own breaker, so a DynamoDB failure
    // never trips the job and idempotency stores; it is not a readiness check either, because an
    // unready task could not repair it and the route already answers a typed 503. Storage retries
    // each call, so the guard does not.
    val recordsB = breaker(SharedRecords.Port)
    val recordsG = Guard(
      SharedRecords.Port,
      recordsB,
      RetryPolicy.Once,
      ops.downstreamTimeoutMs.toLong,
      downstream,
      sleeper,
      metrics
    )
    val recordPool: Option[ExecutorService] =
      Option.when(stores.shared.isDefined && ports.workflow.isDefined)(
        pool("record-write", s.query.asyncWorkers)
      )
    val publisher =
      for
        shared <- stores.shared
        p      <- recordPool
      yield RecordPublisher(shared, p, ops.downstreamTimeoutMs.toLong, clock, log, metrics)
    val query = ports.workflow.map { w =>
      QueryService(
        settings,
        w,
        workflowG,
        storeG,
        stores.jobs,
        stores.records,
        stores.evidence,
        stores.idempotency,
        clock,
        ids,
        log,
        metrics,
        publisher
      )
    }
    // fanout uses storage's formula, `maxFanout = min(graphLimit, maxLookupsPerCall)`
    // (`CollaborationReads.neighbourhoodLimits`): each link's evidence is one point read.
    val bounds = GraphBounds(
      s.graph,
      math.min(rc.core.retrieval.graphLimit, rc.reads.maxLookupsPerCall),
      rc.core.retrieval.graphLimit,
      rc.reads.maxLookupsPerCall
    )
    val graph =
      for
        r <- ports.reads
        n <- ports.neighbourhoods
      yield GraphService(r, n, graphG, bounds, ports.windows, ports.defaultWindow)
    val auth = Authenticator(s.auth.headerName, keySource, equal)
    val all  = Vector(workflowB, graphB, storeB)

    // Ruling 3: ready only while the stores agree on one COMPLETE run. The check is named, never
    // detailed: the body shows no run ID, store name, or configuration.
    val activeRun = ports.activeRun.orElse(ports.reads.map(r => () => r.servingRun))
    val checks    = Vector[(String, () => Boolean)](
      "auth"    -> (() => auth.ready),
      "runtime" -> (() =>
        ports.reads.isDefined && (ports.workflow.isDefined || !RouteTable.runsWorkflow(s.role))
      ),
      "run"      -> (() => activeRun.exists(_().isRight)),
      "circuits" -> (() => all.forall(_.state != BreakerState.Open))
    )
    // one thread per check and a queue of the same size; a full pool refuses (the check fails)
    val readinessPool: ExecutorService = pool("readiness", checks.size)
    val readiness = Readiness(checks, ops.downstreamTimeoutMs.toLong, readinessPool)
    val handlers  = Handlers(
      s.role,
      s.metrics.enabled,
      s.http.maxBodyBytes,
      auth,
      query,
      graph,
      storeG,
      stores.jobs,
      stores.records,
      stores.evidence,
      stores.shared,
      recordsG,
      readiness,
      if stores.shared.isDefined then all :+ recordsB else all,
      metrics,
      log,
      ids,
      clock
    )
    val closers = Vector[() => Unit](
      () => query.foreach(_.close()),
      () => { val _ = downstream.shutdownNow() },
      () => { val _ = workflowPool.shutdownNow() },
      () => { val _ = readinessPool.shutdownNow() },
      () =>
        recordPool.foreach { p =>
          val _ = p.shutdownNow()
        }
    ) ++ ports.closing
    new Composition(ServiceApp(handlers), closers)

// The production [[WorkflowPort]]: rag `collab-workflow-v1` with a fresh run-level LLM client per
// query, so the per-run call limit and USD budget (`runtime.llm.max-calls-per-run`,
// `budget-usd-per-run`) bound each query. The transport (Anthropic Messages or Bedrock) is shared;
// the LLM is reached only through rag's `MessagesTransport` and `BudgetedLlm`.
//
// Process-wide spend cap (Phase 11, ruling 6): every per-query `BudgetedLlm` draws on `processCap`,
// the one `ProcessSpendCap` of the process. `Main` creates it once at startup with
// `ProcessSpendCap.processWide` before any client exists and passes it here; every query of the
// process therefore shares one cumulative cap (`max-total-usd-per-process`). The default is rag's
// `ProcessSpendCap.processDefault`, the same process-wide instance.
//
// Outcomes (the query path uses `CollaborationWorkflow.run`, rulings 3 and 4):
//   - `WorkflowFailure.NotServed`: the stores do not serve one agreed COMPLETE run, or stopped
//     serving it while the question ran. 503 with the fail-closed code (`NO_ACTIVE_RUN`,
//     `RUN_NOT_COMPLETE`, `RUN_MISMATCH`); no partial answer is returned or stored.
//   - an `LLM_BUDGET_EXHAUSTED` abstention: answered as 503 `LLM_BUDGET_EXHAUSTED`, not as a 200
//     typed abstention (decision of work order 27). The cap has no time window, so the condition
//     lasts until the process restarts: it is a state of the service, not an answer about the
//     question. A 200 would be stored as the query's result, replayed under its Idempotency-Key,
//     and shown by the explain route as if the question had been considered; a 503 is not stored,
//     releases the Idempotency-Key, and tells the caller and the operator that the service cannot
//     answer. No Retry-After is sent, because waiting does not help. Readiness does not fail on it:
//     an unready task would be replaced, and the replacement would start with a fresh cap, which
//     would defeat the cap.
final class RagWorkflow(
    cfg: RuntimeConfig,
    prompts: PromptSet,
    reads: RuntimeReads,
    transport: MessagesTransport,
    vectors: QueryVectorSource,
    indexName: scholarchain.core.SummaryKind => String,
    metric: DistanceMetric,
    estimator: TokenEstimator,
    sink: AuditSink,
    blocks: SemanticContextBuilder,
    clock: Clock,
    sleeper: Sleeper,
    mode: String,
    configVersion: String,
    processCap: ProcessSpendCap = ProcessSpendCap.processDefault
) extends WorkflowPort:
  def workflowVersion: String = cfg.workflowVersion

  def windows: Vector[(String, YearWindow)] = cfg.windows.map(w => (w.name, w.window))

  // The query ID is the workflow's own derivation (rag `CollaborationWorkflow.queryIdOf`).
  private lazy val idSource: CollaborationWorkflow = workflow(llm())

  def queryIdOf(sessionId: String, question: String): String =
    idSource.queryIdOf(sessionId, question)

  private def llm(): BudgetedLlm =
    val l = cfg.llm
    BudgetedLlm(
      transport,
      LlmPrices(l.inputUsdPerMtok, l.outputUsdPerMtok),
      l.maxCallsPerRun,
      l.budgetUsdPerRun,
      estimator,
      l.maxTransportAttempts,
      l.backoffBaseMillis,
      l.backoffMaxMillis,
      clock,
      sleeper,
      processCap
    )

  private def workflow(client: BudgetedLlm): CollaborationWorkflow =
    CollaborationWorkflow(
      cfg,
      prompts,
      reads,
      LlmQueryPlanner(client, prompts, cfg),
      LlmAnswerSynthesizer(client, prompts, cfg, blocks, cfg.evidence.maxClaims),
      vectors,
      indexName,
      metric,
      estimator,
      sink,
      clock,
      mode,
      Some(client.modelId),
      () => client.records,
      configVersion
    )

  def run(
      question: String,
      sessionId: String,
      createdAt: String
  ): Either[DownstreamError, WorkflowResult] =
    val wf = workflow(llm())
    try RagWorkflow.outcome(wf.run(question, sessionId, createdAt))
    catch case NonFatal(e) => Left(DownstreamError.Final("workflow", e.getClass.getSimpleName))

object RagWorkflow:
  private val Port = "workflow"

  // The services outcome of one `CollaborationWorkflow.run` (see the class comment).
  def outcome(
      r: Either[WorkflowFailure, WorkflowResult]
  ): Either[DownstreamError, WorkflowResult] =
    r match
      case Left(f @ WorkflowFailure.NotServed(_)) =>
        Left(DownstreamError.NotServed(Port, f.failClosedCode.getOrElse("")))
      case Left(WorkflowFailure.Failed(e)) => Left(DownstreamError.Final(Port, e.message))
      case Right(w) if w.abstention.exists(_.isInstanceOf[AbstainReason.LlmBudgetExhausted]) =>
        Left(DownstreamError.BudgetExhausted(Port))
      case Right(w) => Right(w)
