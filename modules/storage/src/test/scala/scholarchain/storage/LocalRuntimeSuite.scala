package scholarchain.storage

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scholarchain.core.*
import scholarchain.storage.local.{LocalRuntime, LocalRuntimeSettings, LocalStandIn}
import EmbeddingFixtures.*
import Fixtures.*

/**
 * The public local runtime stand-in (work order 02, item 1) on a small Spark run written to a
 * temporary directory and a Phase 8-style vector store built by the real ingestion path.
 */
class LocalRuntimeSuite extends munit.FunSuite:
  import RowValue.{Int64, Float64, Null, Text}

  private val dir = FunFixture[Path](
    _ => Files.createTempDirectory("scholarchain-runtime-test"),
    p =>
      val s = Files.walk(p)
      try s.iterator.asScala.toVector.reverse.foreach(Files.deleteIfExists)
      finally s.close()
  )

  private def ok[A](e: Either[StorageError, A]): A = e.fold(x => fail(x.message), identity)

  // ---- a small Spark export ------------------------------------------------------------------

  private final case class CsvTable(
      name: String,
      label: String,
      role: GraphElementRole,
      rows: Vector[Vector[RowValue]]
  ):
    val header: Vector[String]            = NeptuneSchema.expected(label)._2
    private def cell(v: RowValue): String = v match
      case Null    => ""
      case Text(s) =>
        if s.isEmpty || s.exists(",\"\n\r".contains(_)) then "\"" + s.replace("\"", "\"\"") + "\""
        else s
      case Int64(n)   => n.toString
      case Float64(d) => d.toString
      case other      => fail(s"no CSV form for $other")
    def csv: String =
      (header.mkString(",") +: rows.map(_.map(cell).mkString(","))).map(_ + "\n").mkString
    def files: Map[String, String] =
      Map(s"$name/part-00000-c000.csv" -> csv, s"$name/_SUCCESS" -> "")
    def entry: LoadManifestEntry =
      val kind =
        if role == GraphElementRole.Node then RecordKind.GraphNode else RecordKind.GraphEdge
      LoadManifestEntry(
        tableName = name,
        recordKind = kind.family,
        recordSchemaVersion = kind.current,
        format = FileFormat.CsvNeptuneOpenCypher,
        path = s"$name/",
        partitionColumns = Vector.empty,
        rowCount = rows.size.toLong,
        fileCount = 1,
        fileContentHash = StableHash.contentHash(csv),
        logicalContentHash =
          LogicalTableHash.computeRows(rows.map(r => RowValue.Obj(header.zip(r)))),
        logicalHashVersion = LogicalTableHash.Version,
        neptune = Some(NeptuneLoadSpec(role, label)),
        dynamoDb = None,
        s3Vectors = None
      )

  private def person(id: String, name: String) =
    Vector(Text(id), Text("Researcher"), Text(name), Text(name.toLowerCase), Int64(3))

  private val graphTables = Vector(
    CsvTable(
      "neptune/nodes/researcher",
      "Researcher",
      GraphElementRole.Node,
      Vector(person(R1, "Ada"), person(R2, "Grace"), person(R3, "Alan"))
    ),
    CsvTable(
      "neptune/nodes/work",
      "Work",
      GraphElementRole.Node,
      Vector(Vector(Text(Work1), Text("Work"), Text("A title"), Int64(2021), Null, Null))
    ),
    CsvTable(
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

  private val dynamoTables = Vector(
    table(RecordKind.CoauthorEdge, "coauthor-edges", "edgeId", None, Vector(EdgeRec)),
    table(
      RecordKind.ResearcherMetrics,
      "researcher-metrics",
      "researcherId",
      Some("windowKey"),
      Vector(MetricsRec)
    ),
    memberships(membership(R1), membership(R2))
  )

  /** The run's expected counts, as Spark writes them into both manifests (load-manifest-v3.1). */
  private val runCounts = StoreCounts(
    graphTables.map(_.rows.size.toLong).sum,
    dynamoTables.map(_.lines.size.toLong).sum,
    0L
  )

  private def dynamoManifest(rm: RunManifest) =
    manifest(dynamoTables.map(entry(_)), rm, LoadTarget.DynamoDb, Some(runCounts))

  private def neptuneManifest(rm: RunManifest) =
    manifest(graphTables.map(_.entry), rm, LoadTarget.Neptune, Some(runCounts))
  private val Run = RunId.derive(runManifest)

  private def write(root: Path, rel: String, text: String): Unit =
    val p = root.resolve(rel)
    Files.createDirectories(p.getParent)
    Files.write(p, text.getBytes(StandardCharsets.UTF_8))

  /** The Spark run root: `export/` with its manifests and files, and `_run-manifest.json`. */
  private def sparkRun(root: Path, rm: RunManifest = runManifest): Path =
    val run = root.resolve(s"run_id=${RunId.derive(rm)}")
    val ex  = "export/"
    write(run, ex + LocalRuntime.DynamoDbManifest, Json.encode(dynamoManifest(rm)))
    write(run, ex + LocalRuntime.NeptuneManifest, Json.encode(neptuneManifest(rm)))
    write(run, "_run-manifest.json", s"""{"manifest":${Json.encode(rm)}}""")
    (dynamoTables.flatMap(_.files) ++ graphTables.flatMap(_.files)).foreach((k, v) =>
      write(run, ex + k, v)
    )
    run

  private val records = profiles(4)

  /** A Phase 8-style vector store: the stand-in directory after a real ingestion run. */
  private def vectorStore(root: Path, rm: RunManifest = runManifest): Path =
    val d  = root.resolve("rag-store")
    val st = ok(LocalStandIn.open(d, runtimeSchemas))
    ok(st.ensureIndexes(vset))
    val env =
      EmbeddingFixtures.Env(objects = st.objects, kv = st.keyValues, vectorStore = Some(st.vectors))
    val m         = vectorManifest(records, rm)
    val (_, load) = ok(env.ingestion.run(m, exportOf(records), request.copy(nonce = rm.nonce)))
    assertEquals(load.map(_.indexes.head.outcome), Some(IndexOutcome.Loaded))
    d

  private val neptuneSettings = NeptuneSettings(
    endpoint = "graph.cluster.local",
    port = 8182,
    queryTimeoutMillis = 5000,
    region = "us-east-2",
    loaderRoleArn = "arn:aws:iam::123456789012:role/sc-neptune-load",
    failOnError = true,
    parallelism = LoadParallelism.Medium,
    queueRequest = true,
    maxQueuedJobs = 64,
    maxRejects = 50,
    statusPollIntervalMillis = 1000,
    maxStatusPolls = 5,
    graphLimit = 100,
    maxPathDepth = 6
  )

  private val settings = LocalRuntimeSettings(
    StorageSettings(
      AwsClientSettings("us-east-2", None, 1000, 1000, 1000, 1000),
      s3,
      dynamo(),
      retry
    ),
    neptuneSettings,
    vset,
    RuntimeReadSettings(
      maxPathResults = 5,
      maxQueryPages = 3,
      maxWindowsPerResearcher = 10,
      maxLookupsPerCall = 20,
      maxRankResults = 10
    ),
    "ix-",
    IdentitySettings(maxMentionsPerResearcher = 5, maxDecisionsPerCall = 10)
  )

  /** Path, size, and SHA-256 of every file below `root`. */
  private def snapshot(root: Path): Vector[(String, Long, String)] =
    val s = Files.walk(root)
    try
      s.iterator.asScala
        .filter(Files.isRegularFile(_))
        .map(p =>
          (
            root.relativize(p).toString,
            Files.size(p),
            StableHash.contentHash(Files.readAllBytes(p))
          )
        )
        .toVector
        .sorted
    finally s.close()

  private def open(spark: Path, vec: Path, audit: Path, time: FakeTime = FakeTime(0)) =
    LocalRuntime.open(spark, vec, audit, settings, time, time)

  dir.test("the runtime loads the run through the real loaders and serves every read surface") {
    root =>
      val spark  = sparkRun(root)
      val vec    = vectorStore(root)
      val before = (snapshot(spark), snapshot(vec))
      val rt     = ok(open(spark, vec, root.resolve("audit")))

      // pointers: neptune and dynamodb advanced to the run; the vector pointer reused
      Vector(RunTarget.Neptune, RunTarget.DynamoDb, RunTarget.vectorIndex(vset.indexes.researchers))
        .foreach(t => assertEquals(ok(rt.pointers.scope(t)).runId, Run, t.id))
      // graph and analytics reads of the run
      assertEquals(ok(rt.graph.coauthors(R1, Window, 10)).map(_.coauthorEdgeId), Vector(Edge12))
      assertEquals(ok(rt.analytics.metrics(R1, Window)), Some(MetricsRec))
      assertEquals(
        ok(rt.collaboration.shortestPaths(R2, R1, Window, 2, 1)).map(_.hopEvidence),
        Vector(Vector(EdgeRec))
      )
      // vectors and their text, read from the Phase 8 store
      val embedder = fake.DeterministicEmbedder(eset.model)
      val hits     = ok(
        rt.vectorSearch
          .search(SummaryKind.ResearcherProfile, embedder.vectorOf(records(1).text), 2, None)
      )
      assertEquals(hits.head.key, records(1).summaryId)
      assertEquals(ok(rt.semanticContext.read(hits.head.metadata.textRef)).text, records(1).text)
      // the stored document vector is the one ingested (Phase 15)
      val stored = ok(rt.storedVectors.vectorOf(SummaryKind.ResearcherProfile, hits.head.key))
      assertEquals(stored.map(_.toVector), Some(embedder.vectorOf(records(1).text).toVector))

      // the report
      val rep = rt.report
      assertEquals(rep.runId, Run)
      assertEquals(rep.graphCounts, Map("Researcher" -> 3, "Work" -> 1, "COAUTHORED_WITH" -> 1))
      assertEquals(rep.tableItems(physical("coauthor-edges")), 1)
      assertEquals(rep.tableItems(physical("community-membership")), 2)
      assertEquals(rep.vectorCounts(vset.indexes.researchers), (4, 4))
      assertEquals(rep.missingVectorPointers.size, 4)

      // audit writes land in the audit directory only
      assertEquals(
        rt.querySessions.recordPlan("s-1", Plan, "2026-11-18T00:00:00Z"),
        Right(PutOnce.Written)
      )
      assertEquals(rt.evidenceBundles.put(Bundle), Right(PutOnce.Written))
      val key = ObjectKey(S3Area.Logs, "query-audit", Snapshot, RunA, "q-1.json")
      assert(
        rt.auditWriteOnce
          .put(
            key,
            "{}".getBytes(StandardCharsets.UTF_8),
            SourceRef(SourceType.ScholarChain, Snapshot, "q-1", RunA)
          )
          .isRight
      )
      assert(snapshot(root.resolve("audit")).exists(_._1.contains("query-audit")))
      assertEquals((snapshot(spark), snapshot(vec)), before)
  }

  dir.test("each open rebuilds the same state; the inputs are never written") { root =>
    val spark = sparkRun(root)
    val vec   = vectorStore(root)
    val a     = ok(open(spark, vec, root.resolve("audit-1"))).report
    val b     = ok(open(spark, vec, root.resolve("audit-2"))).report
    assertEquals(a, b)
  }

  dir.test("overlapping directories and a vector pointer of another run are refused") { root =>
    val spark = sparkRun(root)
    val vec   = vectorStore(root)
    assert(open(spark, vec, vec.resolve("audit")).isLeft)
    assert(open(spark, vec, spark.resolve("audit")).isLeft)
    assert(open(spark, spark, root.resolve("audit")).isLeft)
    val other = vectorStore(root.resolve("other"), runManifest.copy(nonce = "nonce-other"))
    open(spark, other, root.resolve("audit")) match
      case Left(e)  => assert(e.message.contains("another run"), e.message)
      case Right(_) => fail("a vector pointer of another run must be refused")
  }

  dir.test("ranking and identity reads; an ER output the run did not consume is refused") { root =>
    val d    = Decision.copy(sourceId = "am:" + "1" * 32, targetId = "am:" + "2" * 32)
    val er   = root.resolve("er")
    val line = Json.encode(d) + "\n"
    val mSha = StableHash.sha256Hex("{}".getBytes(StandardCharsets.UTF_8))
    val dSha = StableHash.sha256Hex(line.getBytes(StandardCharsets.UTF_8))
    write(er, "_decision-manifest.json", "{}")
    write(er, "researcher-decisions/part-00000.jsonl", line)
    val inputs = Vector(
      s"decisions:_decision-manifest.json#sha256=$mSha",
      s"decisions:researcher-decisions/part-00000.jsonl#sha256=$dSha"
    )
    val rm    = runManifest.copy(nonce = "nonce-er", inputs = inputs)
    val spark = sparkRun(root, rm)
    val vec   = vectorStore(root, rm)
    val time  = FakeTime(0)
    val audit = root.resolve("audit")
    val rt    = ok(LocalRuntime.open(spark, vec, audit, settings, time, time, Some(er)))
    // G2: the rank indexes are wired into the runtime's tables
    val rank = ok(rt.analytics.rankResearchers(CollaborationMetric.WeightedDegree, Window, 1))
    assertEquals((rank.runId, rank.rows.map(_.record)), (RunId.derive(rm), Vector(MetricsRec)))
    // G1: the decisions are in the entity-link cache, by either identifier
    val id = rt.identity.getOrElse(fail("no identity reads"))
    assertEquals(ok(id.byIdentifier(d.targetId, 5)), Vector(d))
    assertEquals(rt.report.erDecisions.map(r => (r.linesRead, r.written)), Some((1L, 1L)))
    assert(id.forResearcher(R1, 5).left.exists(_.isInstanceOf[StorageError.Unavailable]))
    // a decision file that differs from what the run consumed is refused before any load
    write(er, "researcher-decisions/part-00000.jsonl", Json.encode(d.copy(confidence = 0.5)))
    LocalRuntime.open(spark, vec, root.resolve("audit-2"), settings, time, time, Some(er)) match
      case Left(_: StorageError.ErOutputMismatch) => ()
      case other                                  => fail(s"expected an ER mismatch, got $other")
  }

  test("the runtime surface exposes no fake class and no SDK type") {
    val types = classOf[LocalRuntime].getMethods.toVector
      .filter(_.getDeclaringClass == classOf[LocalRuntime])
      .map(_.getReturnType.getName)
    assert(types.nonEmpty)
    assert(
      types.forall(t =>
        !t.startsWith("scholarchain.storage.fake") && !t.startsWith("software.amazon")
      ),
      types.toString
    )
  }
