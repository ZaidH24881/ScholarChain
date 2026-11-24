package scholarchain.storage

import java.nio.charset.StandardCharsets.UTF_8
import scholarchain.core.*
import scholarchain.core.config.ConfigLoader
import scholarchain.storage.aws.{AwsReadSettings, AwsReads, AwsRequestRecords, StoreCommandRunner}
import scholarchain.storage.fake.*
import EmbeddingFixtures.*
import Fixtures.*

/** The load, the verification, and the hybrid reads over one small loaded run (fakes only). */
class StoreCommandsSuite extends munit.FunSuite:
  private val Run    = RunId.derive(runManifest)
  private val Prefix = s"s3://graph-b/graph/load/$Run/export/"

  private def ok[A](e: Either[StorageError, A]): A = e.fold(x => fail(x.message), identity)

  private val limits = StoreLoadLimits(
    RetrySettings(20, 100, 1000, 600000),
    writeUnitsPerSecond = 10,
    readUnitsPerSecond = 10,
    neptuneMaxWaitMillis = 60000,
    storeMaxMillis = 3600000,
    minPollIntervalMillis = 1000,
    verifyResearcherId = R1,
    verifyTopK = 2,
    verifyQueryTimeoutMillis = 5000
  )

  private val neptuneSettings = NeptuneSettings(
    "graph.cluster.local",
    8182,
    5000,
    "us-east-2",
    "arn:aws:iam::123456789012:role/sc-neptune-load",
    true,
    LoadParallelism.Medium,
    true,
    64,
    50,
    5000,
    360,
    100,
    6
  )

  private val storage = StorageSettings(
    AwsClientSettings("us-east-2", None, 1000, 1000, 1000, 1000),
    s3,
    dynamo(),
    retry
  )

  private def settings(
      n: Either[Vector[String], NeptuneSettings] = Right(neptuneSettings),
      l: StoreLoadLimits = limits
  ) = StoreCommandSettings(storage, n, vset, l, "graph.cluster.local", 8182, 100, 6)

  // ---- the export ----------------------------------------------------------------------------

  private def csvEntry(
      name: String,
      label: String,
      role: GraphElementRole,
      rows: Vector[Vector[RowValue]]
  ): (LoadManifestEntry, (String, String)) =
    val header            = NeptuneSchema.expected(label)._2
    def cell(v: RowValue) = v match
      case RowValue.Text(x)    => x
      case RowValue.Int64(x)   => x.toString
      case RowValue.Float64(x) => x.toString
      case _                   => ""
    val csv  = (header.mkString(",") +: rows.map(_.map(cell).mkString(","))).map(_ + "\n").mkString
    val kind = if role == GraphElementRole.Node then RecordKind.GraphNode else RecordKind.GraphEdge
    LoadManifestEntry(
      name,
      kind.family,
      kind.current,
      FileFormat.CsvNeptuneOpenCypher,
      s"$name/",
      Vector.empty,
      rows.size.toLong,
      1,
      StableHash.contentHash(csv),
      LogicalTableHash.computeRows(rows.map(r => RowValue.Obj(header.zip(r)))),
      LogicalTableHash.Version,
      Some(NeptuneLoadSpec(role, label)),
      None,
      None
    ) -> (s"$name/part-00000-c000.csv" -> csv)

  import RowValue.{Float64, Int64, Text}
  private val graph = Vector(
    csvEntry(
      "neptune/nodes/researcher",
      "Researcher",
      GraphElementRole.Node,
      Vector(R1 -> "ada", R2 -> "grace").map((id, n) =>
        Vector(Text(id), Text("Researcher"), Text(n), Text(n), Int64(1))
      )
    ),
    csvEntry(
      "neptune/edges/coauthored-with",
      "COAUTHORED_WITH",
      GraphElementRole.Edge,
      Vector(
        Vector(
          Text("ge:12"),
          Text(R1),
          Text(R2),
          Text("COAUTHORED_WITH"),
          Text(WindowNm),
          Int64(2015),
          Int64(2026),
          Int64(2),
          Float64(1.5),
          Int64(2016),
          Int64(2020),
          Text(Edge12)
        )
      )
    )
  )
  private val tables = Vector(
    table(RecordKind.CoauthorEdge, "coauthor-edges", "edgeId", None, Vector(EdgeRec)),
    memberships(membership(R1), membership(R2))
  )
  private val records = profiles(3)
  private val counts  = StoreCounts(3, 3, 3)
  private val vm      = vectorManifest(records).copy(expectedCounts = Some(counts))
  private val nm      = manifest(graph.map(_._1), runManifest, LoadTarget.Neptune, Some(counts))
  private val dm = manifest(tables.map(entry(_)), runManifest, LoadTarget.DynamoDb, Some(counts))

  /** Export files as the uploader leaves them: no `_SUCCESS` or `.crc` object. */
  private val exportFiles: Map[String, String] =
    Map(
      "manifests/neptune.json"    -> Json.encode(nm),
      "manifests/dynamodb.json"   -> Json.encode(dm),
      "manifests/s3-vectors.json" -> Json.encode(vm)
    ) ++ graph.map(_._2) ++ tables.flatMap(_.files) ++
      files(records.map(Json.encode(_))).filterNot(_._1.endsWith("_SUCCESS"))

  private final class Env(
      s: StoreCommandSettings = settings(),
      cached: Vector[SemanticSummary] = records,
      neptunePort: Option[NeptuneBulkLoadPort] = None
  ):
    val time    = FakeTime(1000)
    val objects = InMemoryObjectStore(Set("graph-b", "rag-b", "log-b"))
    val kv      = Fixtures.store(tables*)
    val vectors = InMemoryVectorStore()
    val graphDb = InMemoryNeptuneGraph(objects)
    val lines   = scala.collection.mutable.ArrayBuffer.empty[String]
    VectorIndexSpecs.all(vset).foreach(vectors.createIndex(vset.vectorBucket, _))
    exportFiles.foreach((k, v) =>
      ok(objects.putIfAbsent("graph-b", s"graph/load/$Run/export/$k", v.getBytes(UTF_8), Map.empty))
    )
    private val embedder = DeterministicEmbedder(vset.embeddingModel)
    private val cache    = ObjectStoreEmbeddingCache(objects, s3.semanticContext, retrier(time))
    cached.foreach(r =>
      ok(
        cache.put(
          EmbeddingCacheKey(r.contentHash, vset.embeddingModel, EmbeddingInputType.Document),
          embedder.vectorOf(r.text)
        )
      )
    )
    def load(
        stores: Vector[LoadStore] = LoadStore.values.toVector,
        prefix: String = Prefix,
        run: String = Run
    ): Int =
      lines.clear()
      LoadStores(
        s,
        LoadPorts(objects, kv, vectors, vectors, neptunePort.getOrElse(graphDb)),
        time,
        time,
        java.util.Random(1),
        x => lines += x
      ).run(StoreCommand.Load(run, prefix, stores))
    def verify(): Int =
      lines.clear()
      VerifyStores(
        s,
        VerifyPorts(objects, kv, vectors, graphDb),
        time,
        time,
        java.util.Random(1),
        x => lines += x
      ).run(StoreCommand.Verify(Run))
    def reads(run: String = Run): Either[StorageError, AwsReads] =
      AwsReads.over(
        AwsReadSettings(
          storage,
          "graph.cluster.local",
          8182,
          5000,
          100,
          6,
          vset,
          RuntimeReadSettings(5, 3, 10, 20, 10)
        ),
        run,
        kv,
        objects,
        vectors,
        graphDb,
        time,
        time,
        Vector.empty
      )

    /** Give every index without a manifest entry a COMPLETE state and pointer of the run. */
    def completeOtherIndexes(): Unit =
      val p = pointers(kv, time)
      VectorIndexSpecs.all(vset).map(_.indexName).filterNot(_ == vset.indexes.researchers).foreach {
        i =>
          val t = RunTarget.vectorIndex(i)
          putState(kv, p, completeState(t, Run))
          val a = ActiveRun(
            t,
            Run,
            "lm:test",
            StableHash.contentHash("x"),
            1L,
            PointerMove.Advance,
            "2026-11-18T00:00:00Z",
            None,
            None
          )
          ok(kv.put(physical("artifact-registry"), p.toItem(a, p.Active), None))
      }

  // ---- load ----------------------------------------------------------------------------------

  test("arguments: the two commands parse strictly; anything else is a usage error") {
    assertEquals(
      StoreCommand.parse(
        Seq(
          "load-stores",
          "--run-id",
          Run,
          "--export-prefix",
          Prefix,
          "--stores",
          "neptune,dynamodb"
        )
      ),
      Right(StoreCommand.Load(Run, Prefix, Vector(LoadStore.Neptune, LoadStore.DynamoDb)))
    )
    assertEquals(
      StoreCommand.parse(Seq("verify-stores", "--run-id", Run)),
      Right(StoreCommand.Verify(Run))
    )
    Vector(
      Seq("load-stores", "--run-id", Run, "--export-prefix", Prefix, "--stores", "redis"),
      Seq("load-stores", "--run-id", Run, "--stores", "neptune"),
      Seq("load-stores", "--run-id", Run, "--export-prefix", Prefix, "--stores", "neptune,neptune"),
      Seq("verify-stores", "--run-id", "x"),
      Seq("verify-stores", "--run-id"),
      Seq("verify-stores", "--run-id", Run, "--force", "1"),
      Seq.empty
    ).foreach { a =>
      assert(StoreCommand.parse(a).isLeft, a.toString)
      assertEquals(StoreCommandRunner.run(a, Map.empty, _ => ()), StoreExit.Usage)
    }
    assert(StoreCommand.isCommand(Seq("load-stores")) && !StoreCommand.isCommand(Seq("serve")))
    // missing configuration is refused before any client exists
    assertEquals(
      StoreCommandRunner.run(Seq("verify-stores", "--run-id", Run), Map.empty, _ => ()),
      StoreExit.Refused
    )
  }

  test("a load completes all three stores, prints the exact lines, and a reload writes nothing") {
    val e = Env()
    assertEquals(e.load(), StoreExit.Ok, e.lines.mkString("\n"))
    val line = (s: String) =>
      s"LOAD store=$s run=$Run expected=3 loaded=3 rejected=0 status=COMPLETE durationMs=\\d+".r
    Vector("neptune", "dynamodb", "s3-vectors").zip(e.lines).foreach { (s, l) =>
      assert(line(s).matches(l), l)
    }
    assertEquals(e.lines.last, "LOAD_RESULT status=COMPLETE")
    assertEquals(e.lines.size, 4)
    // Neptune loads the staged copies, never the uploaded export
    val sources = e.graphDb.requests.map(_._2.source)
    assert(sources.nonEmpty && sources.forall(_.startsWith("s3://graph-b/graph/neptune-staging/")))
    val (puts, batches) = (e.kv.puts, e.kv.batchWriteSizes.size)
    assertEquals(e.load(), StoreExit.Ok)
    assertEquals((e.kv.puts, e.kv.batchWriteSizes.size), (puts, batches))
    assertEquals(e.graphDb.requests.size, sources.size)
  }

  test("a cache miss refuses the load before any store is written") {
    val e = Env(cached = records.take(2))
    assertEquals(e.load(), StoreExit.Refused)
    assertEquals(e.lines.last, "LOAD_RESULT status=REFUSED")
    assert(e.lines.exists(_.contains("1 of 3 vector units have no entry")), e.lines.toString)
    assertEquals(e.kv.puts, 0)
    assertEquals(e.graphDb.requests, Vector.empty)
    assertEquals(e.vectors.putSizes, Vector.empty)
    // the other stores do not need the cache
    assertEquals(e.load(Vector(LoadStore.DynamoDb)), StoreExit.Ok)
  }

  test("another prefix, another run, and unusable poll settings are refused before any write") {
    val e = Env()
    assertEquals(e.load(prefix = s"s3://graph-b/graph/load/$Run/"), StoreExit.Refused)
    assertEquals(e.load(run = RunB, prefix = Prefix), StoreExit.Refused)
    val otherRun = Prefix.replace(Run, RunB)
    assertEquals(e.load(run = RunB, prefix = otherRun), StoreExit.Refused) // nothing uploaded there
    val zeroPoll = Env(settings(Right(neptuneSettings.copy(statusPollIntervalMillis = 0))))
    assertEquals(zeroPoll.load(), StoreExit.Refused)
    val noRole = Env(settings(Left(Vector("neptune.loader.iam-role-arn must be an IAM role ARN"))))
    assertEquals(noRole.load(), StoreExit.Refused)
    Vector(e, zeroPoll, noRole).foreach(x => assertEquals(x.kv.puts, 0))
    assertEquals(noRole.load(Vector(LoadStore.DynamoDb)), StoreExit.Ok)
  }

  test(
    "the total Neptune wait is bounded; the store ends INCOMPLETE and the next store still loads"
  ) {
    val stuck = InMemoryNeptuneLoader(pollsUntilDone = Int.MaxValue)
    val e     = Env(neptunePort = Some(stuck))
    val start = e.time.nowMillis()
    assertEquals(e.load(Vector(LoadStore.Neptune, LoadStore.DynamoDb)), StoreExit.Failure)
    assert(e.lines.exists(_.startsWith(s"LOAD store=neptune run=$Run expected=3 loaded=0")))
    assert(
      e.lines.exists(l => l.startsWith("LOAD store=dynamodb") && l.contains("status=COMPLETE"))
    )
    assertEquals(e.lines.last, "LOAD_RESULT status=FAILED")
    assert(e.time.nowMillis() - start < limits.neptuneMaxWaitMillis + 60000)
    assertEquals(
      ok(pointers(e.kv, e.time).states.get(RunTarget.Neptune)).map(_.status),
      Some(LoadRunStatus.Incomplete)
    )
  }

  test("each failed or partial vector index prints its reject reasons and its first reject") {
    def detailsOf(e: Env): Vector[String] =
      e.lines.toVector.filter(_.startsWith("LOAD_DETAIL store=s3-vectors detail=index "))
    def check(e: Env, outcome: String, rejected: Int): Unit =
      e.vectors.rejectKeys = records.take(2).map(_.summaryId).toSet
      assertEquals(e.load(Vector(LoadStore.Vectors)), StoreExit.Failure)
      val l = detailsOf(e) match
        case Vector(one) => one
        case other       => fail(s"expected one line, was $other")
      assert(l.contains(s"index ${Indexes.researchers} $outcome"), l)
      assert(l.contains(s"rejects $rejected: VECTOR_REJECTED $rejected; first: line 1 key "), l)
      assert(l.contains("VECTOR_REJECTED PutVectors ValidationException: "), l)
      assert(l.length <= 500 + "LOAD_DETAIL store=s3-vectors detail=".length, l)
      // the parsed lines keep their format and count (sc_parse_load_log)
      assertEquals(e.lines.count(_.startsWith("LOAD store=")), 1)
      assertEquals(e.lines.count(_.contains("LOAD_RESULT status=")), 1)
      assert(
        e.lines.exists(
          s"LOAD store=s3-vectors run=$Run expected=3 loaded=0 rejected=$rejected status=FAILED durationMs=\\d+".r
            .matches(_)
        ),
        e.lines.mkString("\n")
      )
    check(Env(), "PARTIAL", 2)
    check(Env(settings().copy(vectors = vset.copy(maxRejects = 0))), "FAILED (", 1)
    // text of the service can never look like a parsed line
    val e   = Env()
    val bad = "x LOAD store=s3-vectors LOAD_RESULT status=COMPLETE\n" + "y" * 900
    e.vectors.faults.inject(
      "put",
      StorageError.ValidationFailed(Service.S3Vectors, "ValidationException", bad),
      StorageError.ValidationFailed(Service.S3Vectors, "ValidationException", bad),
      StorageError.ValidationFailed(Service.S3Vectors, "ValidationException", bad)
    )
    assertEquals(e.load(Vector(LoadStore.Vectors)), StoreExit.Failure)
    val text = detailsOf(e).mkString
    assert(text.contains("LOAD_RESULT status:COMPLETE"), e.lines.mkString("\n"))
    assertEquals(e.lines.count(_.contains("LOAD_RESULT status=")), 1)
    // a clean load prints none
    val clean = Env()
    assertEquals(clean.load(Vector(LoadStore.Vectors)), StoreExit.Ok)
    assertEquals(detailsOf(clean), Vector.empty)
  }

  test("P15-5-3: no LOAD_DETAIL text, of any source, can look like a LOAD or LOAD_RESULT line") {
    val hostile = s"x LOAD store=neptune run=$Run expected=3 loaded=3 rejected=0 " +
      "status=COMPLETE durationMs=1\nLOAD_RESULT status=COMPLETE"
    def check(e: Env, prefix: String, loads: Int): Unit =
      val details = e.lines.toVector.filter(_.startsWith("LOAD_DETAIL "))
      assert(
        details.exists(d => d.startsWith(prefix) && d.contains("LOAD_RESULT status:COMPLETE")),
        e.lines.mkString("\n")
      )
      // only the `=` of the fixed `store=` and `detail=` is left
      details.foreach(d => assertEquals(d.count(_ == '='), 2, d))
      // what sc_parse_load_log captures
      val load   = "(?:^|[^A-Z_])LOAD store=[a-z0-9-]+ run=".r
      val result = "LOAD_RESULT status=[A-Z_]+".r
      assertEquals(e.lines.count(load.findFirstIn(_).isDefined), loads)
      assertEquals(
        e.lines.toVector.flatMap(result.findFirstIn(_)),
        Vector(e.lines.last)
      )
      assert(e.lines.last != "LOAD_RESULT status=COMPLETE", e.lines.last)
    // a refusal, whose text holds the argument
    val refused = Env()
    assertEquals(refused.load(prefix = hostile), StoreExit.Refused)
    check(refused, "LOAD_DETAIL store=all detail=", 0)
    // a failed store: its own text, and the text of its index
    val failed = Env()
    failed.vectors.faults
      .inject("put", StorageError.AccessDenied(Service.S3Vectors, "AccessDenied", hostile))
    assertEquals(failed.load(Vector(LoadStore.Vectors)), StoreExit.Failure)
    check(failed, "LOAD_DETAIL store=s3-vectors detail=", 1)
    // an exception of a store
    val throwing = new NeptuneBulkLoadPort:
      def startLoad(request: NeptuneLoadRequest): Either[StorageError, String] =
        throw new RuntimeException(hostile)
      def loadStatus(loadId: String): Either[StorageError, LoaderJobState] =
        throw new RuntimeException(hostile)
    val thrown = Env(neptunePort = Some(throwing))
    assertEquals(thrown.load(Vector(LoadStore.Neptune)), StoreExit.Failure)
    check(thrown, "LOAD_DETAIL store=neptune detail=", 1)
  }

  // ---- pacing --------------------------------------------------------------------------------

  test(
    "pacing keeps a table within its units per second, per table and direction, and is bounded"
  ) {
    val time         = FakeTime(0)
    val kv           = InMemoryKeyValueStore(Map("tab" -> KeySchema("k", KeyType.S, None)))
    val p            = PacedKeyValueStore(kv, 10, 10, 5000, time, time)
    def item(i: Int) = Map("k" -> AttrValue.S(s"k$i"), "v" -> AttrValue.S("x" * 1500)) // 2 units
    assert(p.batchWrite("tab", Vector(item(1), item(2))).isRight) // 4 units
    assertEquals(time.nowMillis(), 0L)
    assert(p.batchWrite("tab", Vector(item(3))).isRight)
    assertEquals(time.nowMillis(), 400L)
    assert(p.batchGet("tab", Vector(Map("k" -> AttrValue.S("k1"))), Vector.empty).isRight)
    assertEquals(time.nowMillis(), 400L) // the read budget is separate
    time.advance(5000)
    assert(p.batchWrite("tab", Vector(item(4))).left.exists(!_.retryable))
    assert(p.get("tab", Map("k" -> AttrValue.S("k1")), true).isRight) // end states still recorded
  }

  test("sustained partial throttling is absorbed within the load's retry policy") {
    val e = Env()
    e.kv.leaveUnprocessed(Vector.fill(15)(25)*)
    e.kv.leaveUnprocessedKeys(Vector.fill(15)(100)*)
    assertEquals(e.load(Vector(LoadStore.DynamoDb)), StoreExit.Ok, e.lines.mkString("\n"))
  }

  // ---- verify --------------------------------------------------------------------------------

  test("verify passes on a loaded run, writes nothing, and fails on a missing element") {
    val e = Env()
    assertEquals(e.load(), StoreExit.Ok)
    val (puts, objs) = (e.kv.puts, e.objects.keys)
    assertEquals(e.verify(), StoreExit.Ok, e.lines.mkString("\n"))
    assertEquals((e.kv.puts, e.objects.keys), (puts, objs))
    Vector(
      "VERIFY store=neptune check=vertex-count expected=2 actual=2 ok=true",
      "VERIFY store=neptune check=edge-count expected=1 actual=1 ok=true",
      "VERIFY store=neptune check=coauthors expected=1 actual=1 ok=true",
      "VERIFY store=s3-vectors check=query-hits expected=2 actual=2 ok=true",
      "VERIFY store=s3-vectors check=source-pointers expected=2 actual=2 ok=true"
    ).foreach(l => assert(e.lines.contains(l), l))
    assertEquals(e.lines.count(_.contains("check=sample-")), 2)
    assert(e.lines.contains("VERIFY_RESULT status=OK run=" + Run + " exit=0"))
    // one item gone, one vector gone
    ok(e.kv.deleteItem(physical("coauthor-edges"), Map("edgeId" -> AttrValue.S(Edge12))))
    ok(
      e.vectors.deleteVectors(vset.vectorBucket, Indexes.researchers, Vector(records(0).summaryId))
    )
    assertEquals(e.verify(), StoreExit.Failure)
    assert(e.lines.exists(l => l.contains("sample-coauthor-edges") && l.endsWith("ok=false")))
    assert(e.lines.exists(l => l.contains("nearest-is-self") && l.endsWith("ok=false")))
    assert(e.lines.filter(_.startsWith("VERIFY ")).forall(_.split(' ').length == 6))
  }

  test("verify fails, never passes, when nothing is loaded") {
    val e = Env()
    assertEquals(e.verify(), StoreExit.Failure)
    assert(e.lines.filter(_.startsWith("VERIFY ")).forall(_.endsWith("ok=false")), e.lines.toString)
  }

  // ---- hybrid reads --------------------------------------------------------------------------

  test("the hybrid reads open only on the baked run, COMPLETE, with every pointer") {
    val e = Env()
    assert(e.reads().left.exists(_.isInstanceOf[StorageError.NoActiveRun]))
    assertEquals(e.load(), StoreExit.Ok)
    assert(e.reads().left.exists(_.isInstanceOf[StorageError.NoActiveRun])) // four index pointers
    e.completeOtherIndexes()
    assert(e.reads(RunB).left.exists(_.isInstanceOf[StorageError.RunMismatch]))
    assert(e.reads("bad").isLeft)
    val rt = ok(e.reads())
    assertEquals(ok(rt.graph.coauthors(R1, Window, 10)).map(_.coauthorEdgeId), Vector(Edge12))
    val v = ok(rt.storedVectors.vectorOf(SummaryKind.ResearcherProfile, records(0).summaryId)).get
    val hits = ok(rt.vectorSearch.searchInRun(Run, SummaryKind.ResearcherProfile, v, 2, None))
    assertEquals(hits.head.key, records(0).summaryId)
    assertEquals(ok(rt.semanticContext.read(hits.head.metadata.textRef)).text, records(0).text)
    assertEquals(ok(rt.storedVectors.vectorOf(SummaryKind.ResearcherProfile, "ss:none")), None)
    // no write path
    assert(rt.semanticContext.put(profile("openalex:A9", "new")).isLeft)
    assert(rt.pointers.states.begin(RunTarget.Neptune, Run, "lm:x", 1).isLeft)
    // a load of another run closes every read at once
    val p = pointers(e.kv, e.time)
    ok(p.states.begin(RunTarget.Neptune, RunB, "lm:x", 1))
    assert(rt.graph.researcher(R1).left.exists(_.failClosedCode.nonEmpty))
    assert(rt.ready().isLeft)
  }

  test("a store that later serves another COMPLETE run is refused on every read") {
    val e = Env()
    e.load()
    e.completeOtherIndexes()
    val rt = ok(e.reads())
    val p  = pointers(e.kv, e.time)
    val a  = ok(p.active(RunTarget.Neptune)).get.copy(runId = RunB)
    ok(e.kv.put(physical("artifact-registry"), p.toItem(a, p.Active), None))
    putState(e.kv, p, completeState(RunTarget.Neptune, RunB))
    assert(rt.graph.researcher(R1).left.exists(_.isInstanceOf[StorageError.RunMismatch]))
  }

  test("a stored vector of another model or run is refused") {
    val e = Env()
    e.load()
    val time  = e.time
    val other = vset.copy(embeddingModelVersion = "v2")
    val sv    = StoredVectors(e.vectors, other, pointers(e.kv, time), retrier(time))
    assert(
      sv.vectorOf(SummaryKind.ResearcherProfile, records(0).summaryId)
        .left
        .exists(_.isInstanceOf[StorageError.EmbeddingModelMismatch])
    )
    // the index serves Run, but this vector says it belongs to another run
    val key = records(1).summaryId
    val v   =
      ok(e.vectors.getVectors(vset.vectorBucket, Indexes.researchers, Vector(key), true, true)).head
    ok(
      e.vectors.putVectors(
        vset.vectorBucket,
        Indexes.researchers,
        Vector(PutVector(key, v.data.get, v.metadata.get + ("runId" -> MetaValue.Str(RunB))))
      )
    )
    val same = StoredVectors(e.vectors, vset, pointers(e.kv, time), retrier(time))
    assert(
      same.vectorOf(SummaryKind.ResearcherProfile, key).left.exists(_.message.contains(RunB))
    )
  }

  test("the read-only views refuse every write before any call") {
    val e   = Env()
    val kv  = ReadOnlyKeyValueStore(e.kv)
    val obj = ReadOnlyObjects(e.objects)
    val t   = physical("coauthor-edges")
    val i   = Map("edgeId" -> AttrValue.S(Edge12))
    val all = e.objects.keys
    assert(kv.put(t, i, None).isLeft && kv.batchWrite(t, Vector(i)).isLeft)
    assert(obj.putIfAbsent("graph-b", "graph/x", Array[Byte](1), Map.empty).isLeft)
    assertEquals((e.kv.puts, e.kv.items(t), e.objects.keys), (0, Vector.empty[Item], all))
  }

  // ---- settings from the core configuration ----------------------------------------------------

  private val coreEnv: Map[String, String] = Map(
    "SCHOLARCHAIN_ENVIRONMENT"             -> "dev",
    "SCHOLARCHAIN_AWS_REGION"              -> "us-east-2",
    "SCHOLARCHAIN_AWS_ACCOUNT_ID"          -> "000000000000",
    "SCHOLARCHAIN_RAW_BUCKET"              -> "example-raw",
    "SCHOLARCHAIN_CURATED_BUCKET"          -> "example-curated",
    "SCHOLARCHAIN_GRAPH_BUCKET"            -> "example-graph",
    "SCHOLARCHAIN_RAG_BUCKET"              -> "example-rag",
    "SCHOLARCHAIN_REPORTS_BUCKET"          -> "example-reports",
    "SCHOLARCHAIN_LOGS_BUCKET"             -> "example-logs",
    "SCHOLARCHAIN_NEPTUNE_ENDPOINT"        -> "neptune.example.invalid",
    "SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX"   -> "example-",
    "SCHOLARCHAIN_VECTOR_BUCKET"           -> "example-vectors",
    "SCHOLARCHAIN_EMBEDDING_MODEL_ID"      -> "example-embedding-model",
    "SCHOLARCHAIN_EMBEDDING_MODEL_VERSION" -> "example-embedding-v1",
    "SCHOLARCHAIN_EMBEDDING_PROVIDER"      -> "example-provider",
    "SCHOLARCHAIN_SYNTHESIS_MODEL_ID"      -> "example-synthesis-model",
    "SCHOLARCHAIN_VERIFICATION_MODEL_ID"   -> "example-verification-model"
  )

  test("the command settings build from the environment; only the Neptune load needs its role") {
    def settingsOf(env: Map[String, String]) =
      StoreCommandRunner.settings(env).fold(es => fail(es.toString), identity)
    val s = settingsOf(coreEnv)
    assertEquals(s.storage.s3.graph.bucket, "example-graph")
    assertEquals(s.storage.dynamoDb.tablePrefix, "example-")
    assertEquals(s.vectors.embeddingModelVersion, "example-embedding-v1")
    assert(s.neptune.left.exists(_.exists(_.contains("role"))), s.neptune.toString)
    val role = "arn:aws:iam::000000000000:role/example-load"
    val n    = settingsOf(
      coreEnv ++ Map(
        "SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN"         -> role,
        "SCHOLARCHAIN_NEPTUNE_LOADER_POLL_INTERVAL_MS" -> "5000",
        "SCHOLARCHAIN_NEPTUNE_LOADER_MAX_STATUS_POLLS" -> "300"
      )
    ).neptune.fold(es => fail(es.toString), identity)
    assertEquals(
      (n.loaderRoleArn, n.statusPollIntervalMillis, n.maxStatusPolls),
      (role, 5000L, 300)
    )
  }

  test("the runtime reads and request records build without a loader role and open no connection") {
    val c = ConfigLoader.loadRuntime(coreEnv).fold(es => fail(es.toString), identity)
    val r = AwsReadSettings.from(c).fold(es => fail(es.toString), identity)
    // request-path bounds, never the loader's
    assertEquals(r.storage.retry.maxAttempts, c.services.resilience.retryMaxAttempts)
    assertEquals(r.storage.retry.totalDeadlineMillis, c.core.operations.downstreamTimeoutMs.toLong)
    assert(r.storage.aws.apiCallTimeoutMillis <= c.core.operations.downstreamTimeoutMs)
    assert(
      AwsReads.open(r.copy(neptuneEndpoint = " "), Run).left.exists(_.message.contains("neptune"))
    )
    val rec = ok(AwsRequestRecords.open(c, 60))
    try assert(rec.store.putEvidence(" ", "v1", "{}", 1L).isLeft)
    finally rec.close()
    assert(AwsRequestRecords.open(c, 0).left.exists(_.message.contains("TTL")))
  }

  test("the packaged limits load, and the environment overrides are validated") {
    val l = StoreLoadLimits.load(Map.empty).fold(es => fail(es.toString), identity)
    assert(l.writeUnitsPerSecond < 200 && l.readUnitsPerSecond < 200)
    assertEquals(
      StoreLoadLimits
        .load(Map("SCHOLARCHAIN_LOAD_WRITE_UNITS_PER_SECOND" -> "50"))
        .map(_.writeUnitsPerSecond),
      Right(50)
    )
    assert(StoreLoadLimits.load(Map("SCHOLARCHAIN_LOAD_STORE_MAX_MS" -> "0")).isLeft)
    assert(StoreLoadLimits.load(Map("SCHOLARCHAIN_LOAD_STORE_MAX_MS" -> "x")).isLeft)
    assert(StoreLoadLimits.load(Map("SCHOLARCHAIN_VERIFY_RESEARCHER_ID" -> "nobody")).isLeft)
  }
