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
import scholarchain.storage.{Clock, DistanceMetric, NeighbourhoodReads, Sleeper, TokenEstimator}

// ---------------------------------------------------------------------------------------------
// Runtime composition: configuration plus ports in, one [[ServiceApp]] out. Main and the tests
// both build the application here, so the tests exercise the production wiring.
// ---------------------------------------------------------------------------------------------

// The Graph-RAG side of the composition. `None` ports leave the service running but not ready
// (readiness fails; the routes that need the port answer 503 NOT_READY).
final case class RuntimePorts(
    workflow: Option[WorkflowPort],
    reads: Option[RuntimeReads],
    neighbourhoods: Option[NeighbourhoodReads],
    windows: Vector[(String, YearWindow)],
    defaultWindow: String
)

final case class Stores(
    jobs: JobStore,
    records: QueryRecordStore,
    evidence: EvidenceStore,
    idempotency: IdempotencyStore
)

object Stores:
  def inMemory(rc: ScholarChainRuntimeConfig, clock: Clock): Stores =
    val q   = rc.services.query
    val cap = InMemoryLimits.MaxRecords
    Stores(
      InMemoryJobStore(cap, clock),
      InMemoryQueryRecords(cap, clock),
      InMemoryEvidence(cap * 10, clock),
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
        metrics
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

    val readiness = Readiness(
      Vector(
        "auth"     -> (() => auth.ready),
        "runtime"  -> (() => ports.workflow.isDefined && ports.reads.exists(_.graphRunId.isRight)),
        "circuits" -> (() => all.forall(_.state != BreakerState.Open))
      )
    )
    val handlers = Handlers(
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
      readiness,
      all,
      metrics,
      log,
      ids,
      clock
    )
    val closers = Vector[() => Unit](
      () => query.foreach(_.close()),
      () => { val _ = downstream.shutdownNow() },
      () => { val _ = workflowPool.shutdownNow() }
    )
    new Composition(ServiceApp(handlers), closers)

// The production [[WorkflowPort]]: rag `collab-workflow-v1` with a fresh run-level LLM client per
// query, so the per-run call limit and USD budget (`runtime.llm.max-calls-per-run`,
// `budget-usd-per-run`) bound each query. The transport (Anthropic Messages or Bedrock) is shared;
// the LLM is reached only through rag's `MessagesTransport` and `BudgetedLlm`.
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
    configVersion: String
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
      sleeper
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
    try wf.answer(question, sessionId, createdAt).left.map(DownstreamError.Final("workflow", _))
    catch case NonFatal(e) => Left(DownstreamError.Final("workflow", e.getClass.getSimpleName))
