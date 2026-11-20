package scholarchain.tests.adversarial

import scala.util.Try
import scholarchain.core.*
import scholarchain.core.config.VectorIndexes
import scholarchain.storage.*
import scholarchain.storage.aws.AwsErrors
import scholarchain.storage.fake.*
import software.amazon.awssdk.core.exception.{ApiCallTimeoutException, SdkClientException}

/** Deterministic clock and sleeper for the storage fakes; `advance` models time a call takes. */
final class StoreTime(start: Long) extends Clock with Sleeper:
  private var now                 = start
  private var slept               = Vector.empty[Long]
  def sleeps: Vector[Long]        = synchronized(slept)
  def nowMillis(): Long           = synchronized(now)
  def advance(millis: Long): Unit = synchronized(now += millis)
  def sleep(millis: Long): Unit   = synchronized {
    slept :+= millis
    now += millis
  }

/**
 * A key-value store whose next `armed` successful puts lose their response: the write is applied,
 * then the call reports a retryable timeout, as a DynamoDB response lost on the network would.
 */
final class AmbiguousPutStore(under: KeyValueStore) extends KeyValueStore:
  var armed: Int                                                                               = 0
  def put(table: String, item: Item, condition: Option[Condition]): Either[StorageError, Unit] =
    val r = under.put(table, item, condition)
    if r.isRight && armed > 0 then
      armed -= 1
      Left(StorageError.Timeout(Service.DynamoDb, "the response was lost after the write applied"))
    else r
  def queryIndex(table: String, q: IndexQuery)           = under.queryIndex(table, q)
  def get(table: String, key: Item, consistent: Boolean) = under.get(table, key, consistent)
  def batchWrite(table: String, items: Vector[Item])     = under.batchWrite(table, items)
  def batchGet(table: String, keys: Vector[Item], p: Vector[String]) =
    under.batchGet(table, keys, p)
  def query(t: String, p: (String, AttrValue), s: Option[Item], l: Int, c: Boolean) =
    under.query(t, p, s, l, c)

/**
 * A vector reader whose index view lags a reload: while `lag` holds, `QueryVectors` sees every
 * stored vector still stamped with `staleRun`. `ignoreFilter` models a service that returns them
 * despite the run filter; otherwise the filter is applied to the stale view.
 */
final class LaggingVectorReader(under: InMemoryVectorStore, staleRun: String) extends VectorReader:
  var lag: Boolean                   = true
  var ignoreFilter: Boolean          = false
  def getIndex(b: String, i: String) = under.getIndex(b, i)
  def getVectors(b: String, i: String, k: Vector[String], d: Boolean, m: Boolean) =
    under.getVectors(b, i, k, d, m)
  def queryVectors(
      b: String,
      i: String,
      v: Vector[Float],
      k: Int,
      f: Option[ujson.Value],
      m: Boolean
  ): Either[StorageError, Vector[VectorMatch]] =
    if !lag then under.queryVectors(b, i, v, k, f, m)
    else
      under.queryVectors(b, i, v, k, None, true).map { ms =>
        val stale =
          ms.map(x => x.copy(metadata = x.metadata.map(_ + ("runId" -> MetaValue.Str(staleRun)))))
        if ignoreFilter then stale
        else stale.filter(x => f.forall(InMemoryVectorStore.matches(_, x.metadata.get)))
      }

/**
 * A vector writer that applies the first `okPuts` `PutVectors` calls and refuses every later one
 * with `failure`: a load that dies part-way, after some vectors of the new run were written (work
 * order 32, human rulings 3 and 4).
 */
final class FailingAfterPutsWriter(under: VectorWriter, okPuts: Int, failure: StorageError)
    extends VectorWriter:
  private var calls                                                                       = 0
  def putVectors(b: String, i: String, vs: Vector[PutVector]): Either[StorageError, Unit] =
    val n = synchronized {
      calls += 1
      calls
    }
    if n > okPuts then Left(failure) else under.putVectors(b, i, vs)

/**
 * Work order 07, storage side of categories 10, 11, 15, 16, and 17, plus review items B03-9,
 * B03-11, and B03b-8: Neptune timeouts, DynamoDB conditional-write conflicts and ambiguous retries,
 * S3 Vectors throttling and transient failures, duplicate vector keys, stale embedding models, and
 * a lagging vector index. Fakes and stubs at the existing ports only; no AWS call is made.
 */
class StorageFailureAdversarialSuite extends munit.FunSuite:
  private def right[A](e: Either[String, A]): A =
    e.fold(m => throw IllegalStateException(m), identity)
  private def ok[A](e: Either[StorageError, A]): A = e.fold(x => fail(x.message), identity)

  private val Policy   = "graph-v1"
  private val Snapshot = "2026-11-01"
  private val Window   = YearWindow(2015, 2026)
  private val WindowNm = "2015-2026"
  private val R1       = "openalex:A1"
  private val R2       = "openalex:A2"
  private val R3       = "openalex:A3"
  private val RunA     = "run-" + "a" * 32
  private val names    = TableNames("sc-test-")
  private val retry    = RetrySettings(4, 100, 1000, 60000)

  private def retrier(t: StoreTime, s: RetrySettings = retry) =
    Retrier(s, t, t, java.util.Random(7L))
  private def physical(logical: String): String     = right(names.physical(logical))
  private def runtimeStore(): InMemoryKeyValueStore =
    InMemoryKeyValueStore(RuntimeTableSpecs.all.map(t => physical(t.logical) -> t.keySchema).toMap)

  private val dynamo =
    DynamoDbSettings("sc-test-", 25, 100, ServiceLimits.DynamoDbMaxItemBytes, 10, 3600, 7200)

  private val runManifest =
    RunManifest(
      "run-manifest-v1",
      "spark-graph",
      "abc123",
      1,
      Vector("in"),
      Map.empty,
      "nonce-adv-1"
    )

  // ------------------------------------------------------------------ 15: Neptune timeout

  private def neptunePointers(store: InMemoryKeyValueStore, t: StoreTime): ActiveRunPointers =
    val p = ActiveRunPointers(store, names, retrier(t), t)
    val a = ActiveRun(
      RunTarget.Neptune,
      RunA,
      "lm:adv",
      StableHash.contentHash("adv"),
      1L,
      PointerMove.Advance,
      "2026-11-20T00:00:00Z",
      None,
      None
    )
    // the pointer item written directly, as only a test may
    assert(store.put(physical("artifact-registry"), p.toItem(a, p.Active), None).isRight)
    // Phase 11 fixture maintenance (work order 32; human rulings 3 and 4): a store is served only
    // while its load state is COMPLETE for the pointer's run, so the graph's load state is recorded
    // through the public `LoadStates` calls a loader makes (LOADING, then COMPLETE at its count).
    val _ = ok(p.states.begin(RunTarget.Neptune, RunA, a.loadManifestId, 1L))
    assertEquals(
      ok(p.states.finish(RunTarget.Neptune, RunA, a.loadManifestId, 1L, 1L, None)).status,
      LoadRunStatus.Complete
    )
    p

  private val Edge12 = right(CoauthorEdgeId.derive(R1, R2, Window, Policy))

  private val linkRow = ujson.Obj(
    "researcherId"           -> R2,
    "name"                   -> "Grace",
    "graphEdgeId"            -> "ge:1",
    "windowName"             -> WindowNm,
    "windowStartYear"        -> 2015,
    "windowEndYear"          -> 2026,
    "jointPublicationCount"  -> 2,
    "weight"                 -> 1.5,
    "firstCollaborationYear" -> 2016,
    "lastCollaborationYear"  -> 2020,
    "coauthorEdgeId"         -> Edge12
  )

  private def neptuneTimeout = StorageError.Timeout(Service.Neptune, "query timed out")

  test("15. a Neptune timeout on every attempt ends after max-attempts; no partial rows") {
    val t    = StoreTime(0)
    val port = RecordingCypherPort(Map(CypherTemplate.CoauthorsInWindow -> Vector(linkRow)))
    val read =
      GraphReader(port, CypherQueries(10, 4), neptunePointers(runtimeStore(), t), retrier(t))
    port.faults.inject("execute", Vector.fill(retry.maxAttempts)(neptuneTimeout)*)
    read.coauthors(R1, Window, 10) match
      case Left(StorageError.RetriesExhausted(last, n, why)) =>
        assertEquals((last, n, why), (neptuneTimeout, retry.maxAttempts, "max attempts"))
      case other => fail(s"expected retries exhausted, was $other")
    assertEquals(port.queries.size, retry.maxAttempts)
    assert(
      t.sleeps.size == retry.maxAttempts - 1 && t.sleeps.forall(_ <= retry.maxDelayMillis),
      t.sleeps
    )
    // the cause is gone: the same read now returns the whole row set
    assertEquals(ok(read.coauthors(R1, Window, 10)).map(_.coauthorEdgeId), Vector(Edge12))
  }

  test("15. one Neptune timeout then success returns the full row set after one retry") {
    val t    = StoreTime(0)
    val port =
      RecordingCypherPort(Map(CypherTemplate.CoauthorsInWindow -> Vector(linkRow, linkRow)))
    val read =
      GraphReader(port, CypherQueries(10, 4), neptunePointers(runtimeStore(), t), retrier(t))
    port.faults.inject("execute", neptuneTimeout)
    assertEquals(ok(read.coauthors(R1, Window, 10)).size, 2)
    assertEquals(port.queries.size, 2)
  }

  test("15. TimeLimitExceeded (the server-side query budget) is final: one query, no retry") {
    val tle = ErrorClassifier.neptune(500, "TimeLimitExceededException", "query exceeded 30000 ms")
    assert(!tle.retryable, tle.toString)
    val t    = StoreTime(0)
    val port = RecordingCypherPort(Map(CypherTemplate.CoauthorsInWindow -> Vector(linkRow)))
    val read =
      GraphReader(port, CypherQueries(10, 4), neptunePointers(runtimeStore(), t), retrier(t))
    port.faults.inject("execute", tle)
    assertEquals(read.coauthors(R1, Window, 10), Left(tle))
    assertEquals(port.queries.size, 1)
  }

  test("15. the retry deadline stops a slow Neptune before max-attempts") {
    val t        = StoreTime(0)
    val settings = RetrySettings(4, 100, 1000, 2500)
    final class SlowPort extends OpenCypherPort:
      var calls                                                            = 0
      def execute(q: CypherQuery): Either[StorageError, Vector[ujson.Obj]] =
        calls += 1
        t.advance(1000) // each attempt waits out a 1000 ms client timeout
        Left(neptuneTimeout)
    val slow = SlowPort()
    val read = GraphReader(
      slow,
      CypherQueries(10, 4),
      neptunePointers(runtimeStore(), t),
      retrier(t, settings)
    )
    read.coauthors(R1, Window, 10) match
      case Left(StorageError.RetriesExhausted(_, n, why)) =>
        assertEquals((n, why), (3, "deadline"))
      case other => fail(s"expected the deadline to end the retries, was $other")
    assertEquals(slow.calls, 3)
    assert(t.nowMillis() <= settings.totalDeadlineMillis + 1000, t.nowMillis())
  }

  test(
    "15. B03-9: a client-side API-call timeout of a Neptune query is final (one query-timeout bound)"
  ) {
    val e = AwsErrors.neptune(ApiCallTimeoutException.create(30000L))
    assert(
      !e.retryable,
      s"classified as $e, so the query is sent again while the server may still run it"
    )
  }

  test(
    "15. B03-9 (related): a Neptune response that fails after the status line is final, not a timeout"
  ) {
    val reset = SdkClientException
      .builder()
      .message("Unable to execute HTTP request: Connection reset")
      .cause(new java.io.IOException("Connection reset"))
      .build()
    val e = AwsErrors.neptune(reset)
    assert(!e.retryable, s"classified as $e; AwsErrors.neptune documents this case as final")
  }

  // ------------------------------------------------------------------ 10: missing graph metadata

  test(
    "10. a Researcher row without name or counts decodes to empty fields; a link without its window fails"
  ) {
    val t        = StoreTime(0)
    val bare     = ujson.Obj("researcherId" -> R3, "name" -> ujson.Null)
    val noWindow = ujson.Obj.from(linkRow.value.toSeq.filterNot(_._1 == "windowStartYear"))
    val port     = RecordingCypherPort(
      Map(
        CypherTemplate.ResearcherById    -> Vector(bare),
        CypherTemplate.CoauthorsInWindow -> Vector(noWindow)
      )
    )
    val read =
      GraphReader(port, CypherQueries(10, 4), neptunePointers(runtimeStore(), t), retrier(t))
    assertEquals(ok(read.researcher(R3)), Some(ResearcherNode(R3, None, None, None)))
    read.coauthors(R1, Window, 10) match
      case Left(StorageError.Invalid(msg)) => assert(msg.contains("windowStartYear"), msg)
      case other => fail(s"a link without its window must fail the read, was $other")
  }

  // ------------------------------------------------------------------ 16: DynamoDB conditions

  private final class Ledger:
    val time                    = StoreTime(1000)
    val under                   = runtimeStore()
    val store                   = AmbiguousPutStore(under)
    val r                       = retrier(time)
    val main                    = RunLedger(store, names, r)
    val clean                   = RunLedger(under, names, r)
    def started: RunLedgerEntry =
      ok(main.start(runManifest, "2026-11-20T00:00:00Z")) match
        case StartOutcome.Started(e) => e
        case other                   => fail(s"expected a fresh start, was $other")

  test("16. an ambiguous timeout after a successful run start replays as AlreadyStarted") {
    val l = Ledger()
    l.store.armed = 1
    ok(l.main.start(runManifest, "2026-11-20T00:00:00Z")) match
      case StartOutcome.AlreadyStarted(e) => assertEquals(e.status, RunStatus.Started)
      case other                          => fail(s"expected AlreadyStarted, was $other")
  }

  test("16. an ambiguous timeout after a successful transition replays as AlreadyInState") {
    val l = Ledger()
    val e = l.started
    l.store.armed = 1
    ok(
      l.main.transition(e.runId, RunStatus.Started, RunStatus.Running, "2026-11-20T00:01:00Z", None)
    ) match
      case TransitionOutcome.AlreadyInState(s) => assertEquals(s.status, RunStatus.Running)
      case other                               => fail(s"expected AlreadyInState, was $other")
  }

  test("16. a conflicting concurrent transition is a Conflict; the stored terminal state is kept") {
    val l = Ledger()
    val e = l.started
    assert(
      ok(
        l.clean.transition(
          e.runId,
          RunStatus.Started,
          RunStatus.Succeeded,
          "2026-11-20T00:01:00Z",
          None
        )
      ).isInstanceOf[TransitionOutcome.Transitioned]
    )
    l.main.transition(
      e.runId,
      RunStatus.Started,
      RunStatus.Failed,
      "2026-11-20T00:02:00Z",
      Some("late")
    ) match
      case Left(_: StorageError.Conflict) => ()
      case other                          => fail(s"expected a conflict, was $other")
    assertEquals(ok(l.clean.get(e.runId)).map(_.status), Some(RunStatus.Succeeded))
    // progress on a terminal run is refused, never written
    assert(
      l.main
        .recordProgress(e.runId, "{\"n\":1}", "2026-11-20T00:03:00Z")
        .left
        .exists(_.isInstanceOf[StorageError.Conflict])
    )
  }

  test(
    "16. B03-11: an ambiguous timeout after a successful progress write is not reported as a conflict"
  ) {
    val l    = Ledger()
    val e    = l.started
    val json = "{\"embedded\":3}"
    l.store.armed = 1
    val out = l.main.recordProgress(e.runId, json, "2026-11-20T00:01:00Z")
    // the write did apply
    assertEquals(ok(l.clean.get(e.runId)).flatMap(_.progress), Some(json))
    assert(
      out.toOption.flatMap(_.progress).contains(json),
      s"a progress write that succeeded was reported as $out"
    )
  }

  private def plan(bounds: QueryBounds): QueryPlan =
    QueryPlan(
      "query-plan-v1",
      "q-1",
      QueryOperation.ResearcherProfile,
      Window,
      Vector(R1),
      Vector.empty,
      Vector.empty,
      Vector.empty,
      None,
      Map.empty,
      bounds,
      Provenance(SourceType.ScholarChain, Snapshot, "q-1", RunA, None, None, "query-plan-v1")
    )

  test(
    "16. query plans: an ambiguous retry replays Unchanged; another plan under the same key is a Conflict"
  ) {
    val time  = StoreTime(1000)
    val under = runtimeStore()
    val store = AmbiguousPutStore(under)
    val qs    = QuerySessions(store, names, dynamo, time, retrier(time))
    store.armed = 1
    assertEquals(
      qs.recordPlan("s-1", plan(QueryBounds(10, 5, 3)), "2026-11-20T00:00:00Z"),
      Right(PutOnce.Unchanged)
    )
    qs.recordPlan("s-1", plan(QueryBounds(20, 5, 3)), "2026-11-20T00:00:00Z") match
      case Left(_: StorageError.Conflict) => ()
      case other                          => fail(s"expected a conflict, was $other")
    assertEquals(ok(qs.get("s-1", "q-1")).map(_._1.bounds), Some(QueryBounds(10, 5, 3)))
  }

  test("16. B03-11: a query-session item without planHash gives an error, never an exception") {
    val time       = StoreTime(1000)
    val store      = runtimeStore()
    val qs         = QuerySessions(store, names, dynamo, time, retrier(time))
    val item: Item = Map(
      "sessionId"               -> AttrValue.S("s-1"),
      "queryId"                 -> AttrValue.S("q-1"),
      "planJson"                -> AttrValue.S(Json.encode(plan(QueryBounds(10, 5, 3)))),
      "createdAt"               -> AttrValue.S("2026-11-20T00:00:00Z"),
      "expiresAt"               -> AttrValue.integer(999999L),
      ItemAttributes.ItemFormat -> AttrValue.S(ItemAttributes.FormatV1)
    )
    assert(store.put(physical("query-session"), item, None).isRight)
    val text   = "Ada has three publications."
    val hash   = StableHash.contentHash(text)
    val ev     = EvidenceId.derive(R1, Snapshot, EvidenceType.MetricRecord.wire, 0, hash)
    val answer = AnswerResponse(
      "answer-response-v2",
      "q-1",
      text,
      Window,
      Vector.empty,
      Vector.empty,
      Vector(ev),
      Provenance(
        SourceType.ScholarChain,
        Snapshot,
        "q-1",
        RunA,
        None,
        Some(hash),
        "answer-response-v2"
      )
    )
    val out = Try(qs.recordAnswer("s-1", answer))
    assert(out.isSuccess, s"recordAnswer threw ${out.failed.toOption}")
    assert(out.get.isLeft, out.get.toString)
  }

  // ------------------------------------------------------------------ S3 Vectors environment

  private val Template = "researcher-profile-v1"
  private val Dir      = "load/s3-vectors/researcher-profile"
  private val Index    = "researcher-profile-v1"

  private val vset = S3VectorsSettings(
    vectorBucket = "sc-vectors",
    indexes = VectorIndexes(
      "researcher-profile-v1",
      "collaboration-community-v1",
      "paper-abstract-v1",
      "collaboration-path-v1",
      "topic-institution-summary-v1"
    ),
    dimension = 8,
    distanceMetric = DistanceMetric.Cosine,
    putBatchSize = 500,
    maxRequestBytes = ServiceLimits.VectorMaxRequestBytes,
    getBatchSize = 100,
    minPutIntervalMillis = 200,
    maxFilterableMetadataBytes = 2048,
    maxInValues = 10,
    maxFilterConstraints = 100,
    maxTopK = 50,
    maxRejects = 10,
    embeddingModelId = "adv.embedding-model",
    embeddingModelVersion = "v1",
    embeddingProvider = "adv-provider",
    maxMetadataListValues = 10
  )

  private val s3 = S3Settings(
    S3Location("raw-b", "raw/"),
    S3Location("cur-b", "curated/"),
    S3Location("graph-b", "graph/"),
    S3Location("rag-b", "semantic-context/"),
    S3Location("rep-b", "reports/"),
    S3Location("log-b", "logs/"),
    maxMetadataBytes = 2048,
    listPageSize = 2
  )

  private def eset(s: S3VectorsSettings) =
    EmbeddingSettings(s.embeddingModel, 100, 100000L, 4000, 1000, 10000000L, 50L)

  private def profile(researcher: String, text: String, run: String): SemanticSummary =
    val hash = StableHash.contentHash(text)
    SemanticSummary(
      RecordKind.SemanticSummary.current,
      SemanticSummaryId
        .derive(SummaryKind.ResearcherProfile, Vector(researcher), Some(Window), Template),
      SummaryKind.ResearcherProfile,
      Vector(researcher),
      Some(Window),
      Template,
      text,
      hash,
      Vector(s"researcher-metrics/$WindowNm/$researcher"),
      Provenance(
        SourceType.ScholarChain,
        Snapshot,
        s"summaries/$researcher",
        run,
        Some(Policy),
        Some(hash),
        RecordKind.SemanticSummary.current
      )
    )

  private val Run1               = RunId.derive(runManifest)
  private val rm2                = runManifest.copy(nonce = "nonce-adv-2")
  private val Run2               = RunId.derive(rm2)
  private def three(run: String) = Vector(
    profile(R1, "Ada wrote 3 papers on engines.", run),
    profile(R2, "Grace wrote 2 papers on compilers.", run),
    profile(R3, "Alan wrote 1 paper on machines.", run)
  )

  private def manifest(
      records: Vector[SemanticSummary],
      rm: RunManifest,
      rows: Long,
      files: Int
  ): LoadManifest =
    val e = LoadManifestEntry(
      tableName = "summaries/researcher-profiles",
      recordKind = RecordKind.SemanticSummary.family,
      recordSchemaVersion = RecordKind.SemanticSummary.current,
      format = FileFormat.JsonLines,
      path = Dir,
      partitionColumns = Vector("windowName"),
      rowCount = rows,
      fileCount = files,
      fileContentHash = StableHash.contentHash(records.map(Json.encode(_)).mkString("\n")),
      logicalContentHash =
        if records.isEmpty then LogicalTableHash.Empty else LogicalTableHash.compute(records),
      logicalHashVersion = LogicalTableHash.Version,
      neptune = None,
      dynamoDb = None,
      s3Vectors = Some(
        S3VectorsLoadSpec(
          SummaryKind.ResearcherProfile,
          "summaryId",
          "text",
          "contentHash",
          VectorMetadata.ManifestFields
        )
      )
    )
    val runId = RunId.derive(rm)
    val hash  = RunManifestHash.compute(rm)
    // Phase 11 fixture maintenance (work order 32; human ruling 3, `load-manifest-v3.1`): loaders
    // accept only v3.1 manifests with `runId` and `expectedCounts`. The run's only serving store is
    // S3 Vectors, which expects the entry's rows.
    new LoadManifest(
      LoadManifest.V3_1,
      LoadManifestId.derive(LoadTarget.S3Vectors, runId, hash, Policy),
      LoadTarget.S3Vectors,
      hash,
      "abc123",
      Vector(NamedYearWindow(WindowNm, Window)),
      Vector(e),
      Provenance(
        SourceType.ScholarChain,
        Snapshot,
        "run-manifest.json",
        runId,
        Some(Policy),
        None,
        LoadManifest.V3_1
      ),
      Some(runId),
      Some(StoreCounts(0L, 0L, rows))
    )

  private def partFile(i: Int) = f"$Dir/windowName=$WindowNm/part-$i%05d-c000.json"

  private final class VectorEnv(val settings: S3VectorsSettings = vset):
    val time     = StoreTime(1000)
    val r        = retrier(time)
    val vectors  = InMemoryVectorStore()
    val objects  = InMemoryObjectStore(Set("rag-b", "log-b"))
    val kv       = runtimeStore()
    val once     = WriteOnceObjects(objects, s3, r)
    val contexts = SemanticContextStore(once, s3)
    val cache    = ObjectStoreEmbeddingCache(objects, s3.location(S3Area.SemanticContext), r)
    val registry = ArtifactRegistry(kv, names, r, ArtifactRegistry.VectorIndexNamespace)
    val pointers = ActiveRunPointers(kv, names, r, time)
    VectorIndexSpecs.all(settings).foreach(vectors.createIndex(settings.vectorBucket, _))

    final class Model(val s: S3VectorsSettings, writer: VectorWriter = vectors):
      val embedder = DeterministicEmbedder(s.embeddingModel)
      val runner   = EmbeddingWorkRunner(
        EmbeddingWorkPlanner(s, eset(s), contexts, CharTokenEstimator(4), cache),
        embedder,
        cache,
        once,
        RunLedger(kv, names, r),
        eset(s),
        r,
        time,
        time
      )
      val loader = VectorIndexLoader(
        vectors,
        writer,
        cache,
        contexts,
        once,
        registry,
        pointers,
        s,
        r,
        time,
        time
      )
      val search = VectorSearch(vectors, s, pointers, r)

      /**
       * Load `files` (relative path to lines) of `records` under `rm`; `embed` runs the embedding
       * work first.
       */
      def load(
          files: Map[String, Vector[String]],
          records: Vector[SemanticSummary],
          rm: RunManifest,
          embed: Boolean = true,
          nonce: String = "embed-1"
      ): IndexLoadResult =
        val lines = files.values.map(_.size).sum.toLong
        val m     = manifest(records, rm, lines, files.size)
        val ex    = InMemoryExportFiles(files.map((k, v) => k -> v.map(_ + "\n").mkString))
        if embed then runner.run(m, ex, EmbeddingRunRequest("abc123", 1, nonce))
        ok(loader.load(m, ex)).indexes.head

      def loadAll(
          records: Vector[SemanticSummary],
          rm: RunManifest,
          embed: Boolean = true,
          nonce: String = "embed-1"
      ) =
        load(Map(partFile(0) -> records.map(Json.encode(_))), records, rm, embed, nonce)

    val v1                                 = Model(settings)
    def keys: Vector[String]               = vectors.keys(settings.vectorBucket, Index)
    def runOf(key: String): Option[String] =
      vectors
        .stored(settings.vectorBucket, Index, key)
        .flatMap(x => VectorMetadata.fromMap(x._2).toOption)
        .map(_.runId)
    def query: Vector[Float] = v1.embedder.vectorOf("Grace wrote 2 papers on compilers.")

  // ------------------------------------------------------------------ 11: keys and models

  test(
    "11. the same vector key in two part files rejects every copy; nothing is written or activated"
  ) {
    val env = VectorEnv()
    val rs  = three(Run1)
    val r   = env.v1.load(
      Map(partFile(0) -> rs.map(Json.encode(_)), partFile(1) -> Vector(Json.encode(rs.head))),
      rs,
      runManifest
    )
    assertEquals(r.outcome, IndexOutcome.Partial(2), r.toString)
    assertEquals(
      r.rejects.map(x => (x.file, x.line, x.reason)).toSet,
      Set(
        (partFile(0), 1L, VectorRejectReason.DuplicateKey),
        (partFile(1), 1L, VectorRejectReason.DuplicateKey)
      )
    )
    assertEquals(env.keys, Vector.empty)
    assertEquals(env.registry.current(Index), Right(None))
    assertEquals(
      env.v1.search.search(SummaryKind.ResearcherProfile, env.query, 10, None),
      Left(StorageError.NoActiveRun(s"s3-vectors/$Index"))
    )
  }

  test("11. byte-identical duplicate lines are rejected too, never silently collapsed") {
    val env  = VectorEnv()
    val rs   = three(Run1)
    val line = Json.encode(rs(1))
    val r    = env.v1.load(Map(partFile(0) -> (rs.map(Json.encode(_)) :+ line)), rs, runManifest)
    assertEquals(r.outcome, IndexOutcome.Partial(2), r.toString)
    assertEquals(
      r.rejects.map(x => (x.line, x.reason)),
      Vector(2L -> VectorRejectReason.DuplicateKey, 4L -> VectorRejectReason.DuplicateKey)
    )
    assertEquals(env.keys, Vector.empty)
  }

  test(
    "11. a stale-model reload without new embeddings is partial; the old run stays active; new-model search fails closed"
  ) {
    val env = VectorEnv()
    assertEquals(env.v1.loadAll(three(Run1), runManifest).outcome, IndexOutcome.Loaded)
    val v2 = env.Model(vset.copy(embeddingModelVersion = "v2"))
    // run 2 is loaded under the v2 configuration, but no v2 embedding work was run
    val r = v2.loadAll(three(Run2), rm2, embed = false)
    assertEquals(r.outcome, IndexOutcome.Partial(3), r.toString)
    assert(r.rejects.forall(_.reason == VectorRejectReason.NotEmbedded), r.rejects)
    assert(r.pointer.isInstanceOf[PointerOutcome.NotMoved], r.pointer.toString)
    assertEquals(
      ok(env.registry.current(Index)).flatMap(_.embeddingModel),
      Some(vset.embeddingModel.label)
    )
    assertEquals(ok(env.pointers.active(RunTarget.vectorIndex(Index))).map(_.runId), Some(Run1))
    env.keys.foreach(k => assertEquals(env.runOf(k), Some(Run1)))
    v2.search.search(SummaryKind.ResearcherProfile, env.query, 10, None) match
      case Left(StorageError.EmbeddingModelMismatch(_, expected, found)) =>
        assertEquals((expected, found), (v2.s.embeddingModel.label, vset.embeddingModel.label))
      case other => fail(s"a v2 query over v1 vectors must fail closed, was $other")
    assertEquals(
      ok(env.v1.search.search(SummaryKind.ResearcherProfile, env.query, 10, None))
        .map(_.metadata.runId)
        .distinct,
      Vector(Run1)
    )
  }

  // ------------------------------------------------------------------ 17: throttling

  private def throttled =
    StorageError.Throttled(Service.S3Vectors, "TooManyRequestsException", "slow down")

  test(
    "17. throttling on every PutVectors attempt fails the load; nothing becomes CURRENT or active; a reload resumes"
  ) {
    val env = VectorEnv()
    env.vectors.faults.inject("put", Vector.fill(retry.maxAttempts)(throttled)*)
    val r = env.v1.loadAll(three(Run1), runManifest)
    r.outcome match
      case IndexOutcome.Failed(msg) => assert(msg.contains("throttled"), msg)
      case other                    => fail(s"expected a failed load, was $other")
    assertEquals(env.vectors.putSizes, Vector.empty)
    assertEquals(env.registry.current(Index), Right(None))
    assert(r.pointer.isInstanceOf[PointerOutcome.NotMoved], r.pointer.toString)
    assert(
      env.v1.search
        .search(SummaryKind.ResearcherProfile, env.query, 10, None)
        .left
        .exists(_.isInstanceOf[StorageError.NoActiveRun])
    )
    val again = env.v1.loadAll(three(Run1), runManifest)
    assertEquals((again.outcome, again.vectorsWritten), (IndexOutcome.Loaded, 3L))
  }

  test("17. throttling on GetVectors during the compare step fails the load before any write") {
    val env = VectorEnv()
    env.vectors.faults.inject("get", Vector.fill(retry.maxAttempts)(throttled)*)
    val r = env.v1.loadAll(three(Run1), runManifest)
    assert(r.outcome.isInstanceOf[IndexOutcome.Failed], r.toString)
    assertEquals(env.vectors.putSizes, Vector.empty)
    assertEquals(env.keys, Vector.empty)
  }

  test(
    "17. a transient 503 on QueryVectors is retried; a persistent one fails the search with no partial hits"
  ) {
    val env = VectorEnv()
    assertEquals(env.v1.loadAll(three(Run1), runManifest).outcome, IndexOutcome.Loaded)
    val unavailable =
      StorageError.ServerError(Service.S3Vectors, 503, "ServiceUnavailableException", "busy")
    env.vectors.faults.inject("query", unavailable)
    assertEquals(
      ok(env.v1.search.search(SummaryKind.ResearcherProfile, env.query, 10, None)).size,
      3
    )
    env.vectors.faults.inject("query", Vector.fill(retry.maxAttempts)(unavailable)*)
    env.v1.search.search(SummaryKind.ResearcherProfile, env.query, 10, None) match
      case Left(StorageError.RetriesExhausted(last, n, _)) =>
        assertEquals((last, n), (unavailable, retry.maxAttempts))
      case other => fail(s"expected retries exhausted, was $other")
  }

  // ------------------------------------------------------------------ B03b-8: index lag

  test("B03b-8. a vector index that lags a reload never returns the previous run's vectors") {
    val env = VectorEnv()
    assertEquals(env.v1.loadAll(three(Run1), runManifest).outcome, IndexOutcome.Loaded)
    val r2 = env.v1.loadAll(three(Run2), rm2, nonce = "embed-2")
    assertEquals(r2.outcome, IndexOutcome.Loaded, r2.toString)
    assertEquals(ok(env.pointers.active(RunTarget.vectorIndex(Index))).map(_.runId), Some(Run2))
    val lagging = LaggingVectorReader(env.vectors, Run1)
    val search  = VectorSearch(lagging, vset, env.pointers, env.r)
    // (1) a stale view that ignores the run filter: the search fails closed
    lagging.ignoreFilter = true
    search.search(SummaryKind.ResearcherProfile, env.query, 10, None) match
      case Left(StorageError.Invalid(msg)) => assert(msg.contains("another run"), msg)
      case other => fail(s"stale-run hits must fail the search, was $other")
    // (2) a stale view that applies the run filter: no hit at all, never a hit of run 1
    lagging.ignoreFilter = false
    assertEquals(
      search.search(SummaryKind.ResearcherProfile, env.query, 10, None),
      Right(Vector.empty)
    )
    // the index catches up: every hit belongs to the active run
    lagging.lag = false
    assertEquals(
      ok(search.search(SummaryKind.ResearcherProfile, env.query, 10, None)).map(_.metadata.runId),
      Vector.fill(3)(Run2)
    )
  }

  // ------------------------------------------------------------------ work order 32: rulings 3, 4

  private def notComplete(
      e: Either[StorageError, ?]
  ): Option[(String, Option[String], Option[String], Option[String])] =
    e match
      case Left(StorageError.RunNotComplete(t, active, load, status)) =>
        Some((t, active, load, status))
      case _ => None

  test(
    "R3. a run whose loaded count no longer matches the manifest's expected count is not COMPLETE and is never served"
  ) {
    val env    = VectorEnv()
    val target = RunTarget.vectorIndex(Index)
    assertEquals(env.v1.loadAll(three(Run1), runManifest).outcome, IndexOutcome.Loaded)
    val st = ok(env.pointers.states.get(target)).getOrElse(fail("no index load state"))
    assertEquals(
      (st.status, st.runId, st.expectedCount, st.loadedCount),
      (LoadRunStatus.Complete, Run1, 3L, 3L)
    )
    val whole = ok(env.pointers.states.get(RunTarget.VectorManifest)).getOrElse(fail("no state"))
    assertEquals((whole.status, whole.expectedCount, whole.loadedCount), (st.status, 3L, 3L))
    assertEquals(
      ok(env.v1.search.search(SummaryKind.ResearcherProfile, env.query, 10, None)).size,
      3
    )
    // a recount of the same run finds 2 of the 3 expected vectors, with no reported failure
    val short = ok(env.pointers.states.finish(target, Run1, st.loadManifestId, 3L, 2L, None))
    assertEquals(short.status, LoadRunStatus.Incomplete)
    val searched = env.v1.search.search(SummaryKind.ResearcherProfile, env.query, 10, None)
    assertEquals(
      notComplete(searched),
      Some((target.id, Some(Run1), Some(Run1), Some("INCOMPLETE"))),
      s"a short run was served: $searched"
    )
    val inRun = env.v1.search.searchInRun(Run1, SummaryKind.ResearcherProfile, env.query, 10, None)
    assert(notComplete(inRun).nonEmpty, s"searchInRun served a short run: $inRun")
    // the same mismatch on the manifest-level state: the vector store does not serve the run
    val _ = ok(
      env.pointers.states.finish(RunTarget.VectorManifest, Run1, whole.loadManifestId, 3L, 2L, None)
    )
    val ids = ok(env.pointers.activeRunIds(Vector(Index)))
    assert(notComplete(ids.vectorManifest).nonEmpty, ids.toString)
    assert(ids.agreed.isLeft, ids.toString)
    // a pointer move to the short run is refused (COMPLETE runs only), although every registry
    // CURRENT still verifies
    val entry = manifest(three(Run1), runManifest, 3L, 1).entries.head
    val cand  =
      RunCandidate(
        Run1,
        st.loadManifestId,
        Vector(LoadCompletion.of(env.registry.namespace, Index, entry))
      )
    assertEquals(ok(env.pointers.unverified(Run1, cand.completions)), Vector.empty[String])
    ok(env.pointers.advance(target, cand)) match
      case PointerOutcome.NotMoved(why) => assert(why.contains("INCOMPLETE"), why)
      case other                        => fail(s"the pointer accepted a short run: $other")
    // the counts agree again: the run is COMPLETE and served again
    val _ = ok(env.pointers.states.finish(target, Run1, st.loadManifestId, 3L, 3L, None))
    assertEquals(
      ok(env.v1.search.search(SummaryKind.ResearcherProfile, env.query, 10, None))
        .map(_.metadata.runId),
      Vector.fill(3)(Run1)
    )
  }

  test(
    "R3/R4. a reload that dies after part of its vectors is INCOMPLETE (0 of 3); the mixed index is never read"
  ) {
    val env    = VectorEnv()
    val target = RunTarget.vectorIndex(Index)
    assertEquals(env.v1.loadAll(three(Run1), runManifest).outcome, IndexOutcome.Loaded)
    // run 2 re-stamps the same three vectors in PutVectors batches of 2; the second batch fails
    val dying = env.Model(
      vset.copy(putBatchSize = 2),
      FailingAfterPutsWriter(env.vectors, 1, throttled)
    )
    val r = dying.loadAll(three(Run2), rm2, embed = false)
    assert(r.outcome.isInstanceOf[IndexOutcome.Failed], r.toString)
    // precondition of the case: the index now physically holds vectors of both runs
    assertEquals(
      env.keys.flatMap(env.runOf).groupBy(identity).view.mapValues(_.size).toMap,
      Map(Run1 -> 1, Run2 -> 2)
    )
    val st = ok(env.pointers.states.get(target)).getOrElse(fail("no index load state"))
    assertEquals(
      (st.status, st.runId, st.expectedCount, st.loadedCount),
      (LoadRunStatus.Incomplete, Run2, 3L, 0L)
    )
    val whole = ok(env.pointers.states.get(RunTarget.VectorManifest)).getOrElse(fail("no state"))
    assertEquals((whole.status, whole.runId), (LoadRunStatus.Incomplete, Run2))
    assert(r.pointer.isInstanceOf[PointerOutcome.NotMoved], r.pointer.toString)
    assertEquals(ok(env.pointers.active(target)).map(_.runId), Some(Run1))
    // ruling 4: neither the old run nor the new one is read from the mixed index
    val searched = env.v1.search.search(SummaryKind.ResearcherProfile, env.query, 10, None)
    assertEquals(
      notComplete(searched),
      Some((target.id, Some(Run1), Some(Run2), Some("INCOMPLETE"))),
      s"the partly reloaded index was read: $searched"
    )
    Vector(Run1, Run2).foreach { run =>
      val x = env.v1.search.searchInRun(run, SummaryKind.ResearcherProfile, env.query, 10, None)
      assert(x.isLeft, s"searchInRun($run) read the partly reloaded index: $x")
    }
    assert(notComplete(env.pointers.served(RunTarget.VectorManifest)).nonEmpty)
    // a clean reload of run 2 repairs it: COMPLETE at 3 of 3, the pointer moves, one run is read
    val again = env.v1.loadAll(three(Run2), rm2, embed = false)
    assertEquals(again.outcome, IndexOutcome.Loaded, again.toString)
    val fixed = ok(env.pointers.states.get(target)).getOrElse(fail("no index load state"))
    assertEquals((fixed.status, fixed.runId, fixed.loadedCount), (LoadRunStatus.Complete, Run2, 3L))
    assertEquals(
      ok(env.v1.search.search(SummaryKind.ResearcherProfile, env.query, 10, None))
        .map(_.metadata.runId),
      Vector.fill(3)(Run2)
    )
  }
