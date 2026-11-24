package scholarchain.storage.aws:
  import scholarchain.core.LoadRunStatus
  import scholarchain.storage.*
  import scholarchain.storage.fake.*

  // Test access to `AwsReads.over` (private to storage): the production composition of the hybrid
  // reads over the in-memory fakes. No AWS client exists.
  object AwsReadsFx:
    val Clk: Clock = () => 1800000000000L

    final class Registry(val prefix: String):
      val table = prefix + "artifact-registry"
      val names = TableNames(prefix)
      val kv    = InMemoryKeyValueStore(
        Map(
          (table, RuntimeTableSpecs.ArtifactRegistry.keySchema),
          (prefix + AnalyticsTables.CoauthorEdges, KeySchema("edgeId", KeyType.S, None)),
          (
            prefix + AnalyticsTables.ResearcherMetrics,
            KeySchema("researcherId", KeyType.S, Some("windowKey" -> KeyType.S))
          )
        )
      )
      val pointers: ActiveRunPointers = ActiveRunPointers(kv, names, Retriers.one, Clk)

      private def put(i: Item): Unit =
        kv.put(table, i, None).fold(e => throw AssertionError(e.message), identity)

      /** One analytics item of `run`, with the attributes the analytics reads check. */
      def putRecord(logical: String, key: Item, json: String, run: String): Unit =
        val item = key ++ Map(
          ItemAttributes.RecordJson -> AttrValue.S(json),
          ItemAttributes.RecordHash -> AttrValue.S(scholarchain.core.StableHash.contentHash(json)),
          ItemAttributes.LoadRunId  -> AttrValue.S(run)
        )
        kv.put(prefix + logical, item, None).fold(e => throw AssertionError(e.message), identity)

      def serve(
          t: RunTarget,
          run: String,
          status: LoadRunStatus = LoadRunStatus.Complete
      ): Unit =
        val at = "2026-11-24T00:00:00Z"
        val a  = ActiveRun(
          t,
          run,
          "lm:test",
          "sha256:" + "0" * 64,
          1L,
          PointerMove.Advance,
          at,
          None,
          None
        )
        put(pointers.toItem(a, pointers.Active))
        put(pointers.states.toItem(LoadState(t, run, "lm:test", status, 0L, 0L, 1L, at, None)))

    object Retriers:
      def one: Retrier =
        Retrier(RetrySettings(1, 0L, 0L, 1000L), Clk, Sleeper.thread, java.util.Random(1L))

    def targets(s: AwsReadSettings): Vector[RunTarget] =
      Vector(RunTarget.Neptune, RunTarget.VectorManifest) ++
        VectorIndexSpecs.all(s.vectors).map(i => RunTarget.vectorIndex(i.indexName))

    /** The graph, vector, and object fakes of one side (AWS or baked). */
    final class Stores:
      val objects = InMemoryObjectStore(Set("example-graph", "example-rag"))
      val vectors = InMemoryVectorStore()
      val graph   = InMemoryNeptuneGraph(objects)

      /** Bulk loads openCypher CSV files (`n/part-0.csv`, `e/part-0.csv`). */
      def loadGraph(nodes: String, edges: String): Unit =
        Vector("n" -> nodes, "e" -> edges).foreach { (dir, csv) =>
          val bytes = csv.getBytes(java.nio.charset.StandardCharsets.UTF_8)
          objects
            .putIfAbsent("example-graph", s"staged/$dir/part-0.csv", bytes, Map.empty)
            .fold(e => throw AssertionError(e.message), identity)
          val request = NeptuneLoadRequest(
            s"s3://example-graph/staged/$dir/",
            "test-role",
            "us-east-2",
            true,
            LoadParallelism.values.head,
            false,
            false,
            Vector.empty
          )
          val id = graph.startLoad(request).fold(e => throw AssertionError(e.message), identity)
          assert(graph.loadStatus(id) == Right(LoaderJobState.Completed))
        }

    def open(
        r: Registry,
        closed: () => Unit,
        stores: Stores = Stores()
    )(s: AwsReadSettings, run: String): Either[StorageError, AwsReads] =
      AwsReads.over(
        s,
        run,
        r.kv,
        stores.objects,
        stores.vectors,
        stores.graph,
        Clk,
        Sleeper.thread,
        Vector((() => closed()): AutoCloseable)
      )

package scholarchain.services:
  import scholarchain.core.{LoadRunStatus, Json as CoreJson, *}
  import scholarchain.core.config.{ConfigLoader, SemanticQueryVectors}
  import scholarchain.rag.runtime.*
  import scholarchain.rag.templates.TemplateRegistry
  import scholarchain.storage.*
  import scholarchain.storage.aws.{AwsReadSettings, AwsReads, AwsReadsFx}
  import TestSupport.*

  // Phase 15, work order 09, item 3: the composition of the `aws` hybrid over fakes. The opening of
  // the baked stand-in itself is `ServingStartupSuite` (selection, verification, startup line).
  class HybridServingSuite extends munit.FunSuite:
    private val rc       = baseConfig
    private val settings =
      AwsReadSettings.from(rc).fold(es => throw AssertionError(es.mkString("; ")), identity)
    private val Other = "run-" + "b" * 32

    private final class Env:
      val aws                                  = AwsReadsFx.Registry("example-")
      val baked                                = AwsReadsFx.Registry("local-")
      var closed                               = 0
      def serveAll(run: String = Fx.Run): Unit =
        AwsReadsFx.targets(settings).foreach(aws.serve(_, run))
        baked.serve(RunTarget.DynamoDb, Fx.Run)
      val awsStores   = AwsReadsFx.Stores()
      val bakedStores = AwsReadsFx.Stores()

      def open(run: String = Fx.Run): Either[OpenFailure, (AwsReadSettings, AwsReads)] =
        AwsHybrid.open(rc, run, AwsReadsFx.open(aws, () => closed += 1, awsStores))

      // The ports a serving test does not read through are absent on purpose.
      def bakedPorts: RuntimeReadPorts =
        RuntimeReadPorts(null, null, null, None, null, null, baked.pointers, baked.pointers)

      // Every baked port is real, over the baked fakes, so a port the hybrid failed to replace
      // answers with the baked data. Only the ranking index names are absent (no ranking is read).
      def fullBakedPorts: RuntimeReadPorts =
        val r     = AwsReadsFx.Retriers.one
        val p     = baked.pointers
        val graph = GraphReader(
          bakedStores.graph,
          CypherQueries(settings.graphLimit, settings.maxPathDepth),
          p,
          r
        )
        val analytics = AnalyticsReads(
          AnalyticsReader(baked.kv, baked.names, p, r, settings.reads.maxQueryPages),
          settings.reads,
          null
        )
        RuntimeReadPorts(
          graph,
          analytics,
          CollaborationReads(graph, analytics, settings.reads, settings.graphLimit),
          None,
          VectorSearch(bakedStores.vectors, settings.vectors, p, r),
          contexts(bakedStores),
          p,
          p
        )

      // Both sides serve `Fx.Run` from every target, so only the data tells them apart.
      def serveBoth(): Unit =
        serveAll()
        AwsReadsFx.targets(settings).foreach(baked.serve(_, Fx.Run))

    private def ok[A](e: Either[OpenFailure, A]): A   = e.fold(f => fail(f.message), identity)
    private def got[A](e: Either[StorageError, A]): A = e.fold(f => fail(f.message), identity)

    private def contexts(s: AwsReadsFx.Stores): SemanticContextStore =
      val s3 = settings.storage.s3
      SemanticContextStore(WriteOnceObjects(s.objects, s3, AwsReadsFx.Retriers.one), s3)

    // ---- graph fixtures: the same researchers, other names and other edges on each side ---------

    private val W = Fx.Recent

    private def edge(a: Fx.P, b: Fx.P): CoauthorEdge = Fx.coauthorEdge(a, b, 2L, 1.5, W)

    private val awsPairs   = Vector(Fx.Ada -> Fx.Grace, Fx.Grace -> Fx.Barbara)
    private val bakedPairs = Vector(Fx.Ada -> Fx.Alan, Fx.Alan -> Fx.Barbara)

    private def loadGraph(s: AwsReadsFx.Stores, tag: String, pairs: Vector[(Fx.P, Fx.P)]): Unit =
      val nodes = ":ID,:LABEL,name:String,normalizedName:String,mentionCount:Int,runId:String" +:
        Fx.people.map(p => s"${p.id},Researcher,$tag ${p.name},${p.name.toLowerCase},4,${Fx.Run}")
      val edges = (":ID,:START_ID,:END_ID,:TYPE,window:String,startYear:Int,endYear:Int," +
        "jointPublicationCount:Long,weight:Double,firstYear:Int,lastYear:Int," +
        "coauthorEdgeId:String,runId:String") +:
        pairs.map { (a, b) =>
          val id = edge(a, b).edgeId
          s"ge:${id.drop(3)},${a.id},${b.id},COAUTHORED_WITH,2015-2026,${W.startYear},${W.endYear}," +
            s"2,1.5,2016,2020,$id,${Fx.Run}"
        }
      s.loadGraph(nodes.mkString("", "\n", "\n"), edges.mkString("", "\n", "\n"))

    private val adaMetrics = Fx.metricsOf(Fx.Ada.id, W).get

    private def putMetrics(r: AwsReadsFx.Registry, m: ResearcherMetrics): Unit =
      val key = Map(
        "researcherId" -> AttrValue.S(m.researcherId),
        "windowKey"    -> AttrValue.S(WindowKey.of(m.window).fold(e => fail(e), identity))
      )
      r.putRecord(AnalyticsTables.ResearcherMetrics, key, CoreJson.encode(m), Fx.Run)

    private def putEdge(r: AwsReadsFx.Registry, e: CoauthorEdge): Unit =
      val key = Map("edgeId" -> AttrValue.S(e.edgeId))
      r.putRecord(AnalyticsTables.CoauthorEdges, key, CoreJson.encode(e), Fx.Run)

    test(
      "with different data on each side: graph reads are Neptune's, analytics reads the image's"
    ) {
      val env = Env()
      env.serveBoth()
      loadGraph(env.awsStores, "neptune", awsPairs)
      loadGraph(env.bakedStores, "baked", bakedPairs)
      // the AWS tables hold other values of the same records: nothing may read them
      (awsPairs ++ bakedPairs).map(edge(_, _)).foreach { e =>
        putEdge(env.baked, e)
        putEdge(env.aws, e.copy(jointPublicationCount = 99L))
      }
      putMetrics(env.baked, adaMetrics)
      putMetrics(env.aws, adaMetrics.copy(publicationCount = 99L))

      val bakedPorts = env.fullBakedPorts
      val bakedReads = LocalRuntimeReads(bakedPorts, Fx.Snapshot)
      val (_, aws)   = ok(env.open())
      val ports      = AwsHybrid.over(bakedPorts, aws)
      val reads      = LocalRuntimeReads(ports, Fx.Snapshot)

      def coauthors(r: RuntimeReads): Vector[(String, CoauthorEdge)] =
        got(r.directCoauthors(Fx.Ada.id, W, 10)).map(l => (l.link.researcherId, l.evidence))
      def paths(r: RuntimeReads): Vector[(Vector[String], Vector[CoauthorEdge])] =
        got(r.shortestPaths(Fx.Ada.id, Fx.Barbara.id, W, 2, 2))
          .map(p => (p.path.researcherIds, p.hopEvidence))
      def name(r: RuntimeReads): Option[String]     = got(r.researcher(Fx.Ada.id)).flatMap(_.name)
      def viaPath(through: Fx.P)                    = Vector(Fx.Ada.id, through.id, Fx.Barbara.id)
      def hood(p: RuntimeReadPorts): Vector[String] =
        got(p.graph.coauthors(Fx.Ada.id, W, 10)).map(_.researcherId)

      // the baked ports alone do answer with the baked graph (the fixture tells the sides apart)
      assertEquals(name(bakedReads), Some("baked Ada Lovelace"))
      assertEquals(coauthors(bakedReads), Vector(Fx.Alan.id -> edge(Fx.Ada, Fx.Alan)))
      assertEquals(
        paths(bakedReads),
        Vector(viaPath(Fx.Alan) -> bakedPairs.map(edge(_, _)))
      )
      val bakedQueries = env.bakedStores.graph.queries.size

      // the hybrid: the graph of Neptune, with the evidence records of the baked analytics
      assertEquals(name(reads), Some("neptune Ada Lovelace"))
      assertEquals(hood(ports), Vector(Fx.Grace.id))
      assertEquals(coauthors(reads), Vector(Fx.Grace.id -> edge(Fx.Ada, Fx.Grace)))
      assertEquals(paths(reads), Vector(viaPath(Fx.Grace) -> awsPairs.map(edge(_, _))))
      assertEquals(
        got(reads.pairEdge(Fx.Ada.id, Fx.Grace.id, W)).map(_.evidence),
        Some(edge(Fx.Ada, Fx.Grace))
      )
      assertEquals(got(reads.pairEdge(Fx.Ada.id, Fx.Alan.id, W)), None)
      assertEquals(got(reads.metrics(Fx.Ada.id, W)), Some(adaMetrics))
      assertEquals(
        got(ports.analytics.coauthorEdge(edge(Fx.Ada, Fx.Grace).edgeId)),
        Some(edge(Fx.Ada, Fx.Grace))
      )
      // no hybrid read asked the baked graph
      assertEquals(env.bakedStores.graph.queries.size, bakedQueries)
    }

    test("graph, vectors, and documents come from AWS; analytics, identity stay with the image") {
      val env = Env()
      env.serveAll()
      val (_, aws) = ok(env.open())
      val ports    = AwsHybrid.over(env.bakedPorts, aws)
      assert(ports.graph eq aws.graph)
      assert(ports.vectorSearch eq aws.vectorSearch)
      assert(ports.semanticContext eq aws.semanticContext)
      assert(ports.graphPointers eq aws.pointers)
      assert(ports.analyticsPointers eq env.baked.pointers)
      assertEquals(ports.identity, None)
      val reads = LocalRuntimeReads(ports, Fx.Snapshot)
      assertEquals(reads.servingRun, Right(Fx.Run))
      assertEquals(AwsHybrid.activeRun(aws, reads), Right(Fx.Run))
      // the loaded (empty) Neptune fake answers the graph read; nothing baked is asked
      assertEquals(reads.researcher(Fx.Ada.id), Right(None))
      aws.close()
      assertEquals(env.closed, 1)
    }

    test("refused with the typed code: no pointer, a load not COMPLETE, another run") {
      def code(prepare: Env => Unit): Option[String] =
        val env = Env()
        prepare(env)
        env.open().left.toOption.flatMap(_.awsCode)
      assertEquals(code(_ => ()), Some("NO_ACTIVE_RUN"))
      assertEquals(
        code { e =>
          e.serveAll()
          e.aws.serve(RunTarget.Neptune, Fx.Run, LoadRunStatus.Loading)
        },
        Some("RUN_NOT_COMPLETE")
      )
      assertEquals(code(_.serveAll(Other)), Some("RUN_MISMATCH"))
      // one vector index of another run is enough
      assertEquals(
        code { e =>
          e.serveAll()
          e.aws.serve(AwsReadsFx.targets(settings).last, Other)
        },
        Some("RUN_MISMATCH")
      )
    }

    test("unusable AWS configuration and a failed open are typed too") {
      val bad = rc.copy(core = rc.core.copy(neptune = rc.core.neptune.copy(endpoint = " ")))
      val no: AwsHybrid.Opener = (_, _) => throw AssertionError("opened")
      assertEquals(
        AwsHybrid.open(bad, Fx.Run, no).left.toOption.flatMap(_.awsCode),
        Some(AwsHybrid.ConfigCode)
      )
      val down: AwsHybrid.Opener = (_, _) => Left(StorageError.Unavailable("the AWS reads", "x"))
      assertEquals(
        AwsHybrid.open(rc, Fx.Run, down).left.toOption.flatMap(_.awsCode),
        Some(AwsHybrid.OpenCode)
      )
    }

    test("readiness follows the stores: a later run or a changed index fails the hybrid closed") {
      val env = Env()
      env.serveAll()
      val (_, aws) = ok(env.open())
      val reads    = LocalRuntimeReads(AwsHybrid.over(env.bakedPorts, aws), Fx.Snapshot)
      env.aws.serve(RunTarget.Neptune, Other)
      assertEquals(
        AwsHybrid.activeRun(aws, reads).left.toOption.flatMap(_.failClosedCode),
        Some("RUN_MISMATCH")
      )
      env.aws.serve(RunTarget.Neptune, Fx.Run)
      assertEquals(AwsHybrid.activeRun(aws, reads), Right(Fx.Run))
      env.aws.serve(AwsReadsFx.targets(settings).last, Other)
      assert(AwsHybrid.activeRun(aws, reads).isLeft)
      // the graph and DynamoDB still agree, so only the vector part of the check failed
      assertEquals(reads.servingRun, Right(Fx.Run))
      // the baked analytics of another run fails it as well
      env.serveAll()
      env.baked.serve(RunTarget.DynamoDb, Other)
      assert(AwsHybrid.activeRun(aws, reads).isLeft)
    }

    test("closing the composition closes the AWS clients once") {
      val env = Env()
      env.serveAll()
      val (_, aws) = ok(env.open())
      val ports    = RuntimePorts(
        None,
        None,
        None,
        Vector.empty,
        "",
        None,
        Vector(() => aws.close())
      )
      val c = Composition.build(
        rc,
        ports,
        keySource(),
        Stores.inMemory(rc, Clock.system),
        Clock.system,
        Sleeper.thread,
        CountingIds(),
        CapturingSink()
      )
      assertEquals(env.closed, 0)
      c.close()
      assertEquals(env.closed, 1)
    }

    // ---- semantic fixtures: Ada's profile under one key, other text and vector on each side ----

    private val profileKind = SummaryKind.ResearcherProfile
    private val profileSpec = VectorIndexSpecs.forKind(settings.vectors, profileKind)

    private val adaProfileTemplate: String =
      TemplateRegistry
        .load(repoRoot.resolve("prompts"))
        .fold(e => throw AssertionError(e.toString), identity)
        .forKind(profileKind)
        .get
        .templateVersion

    private def adaProfile(text: String): SemanticSummary =
      val window = ragCfg.window(ragCfg.retrieval.profileWindow).get.window
      val hash   = StableHash.contentHash(text)
      val kv     = RecordKind.SemanticSummary.current
      SemanticSummary(
        kv,
        StoredDocumentVectors.profileKey(Fx.Ada.id, window, adaProfileTemplate),
        profileKind,
        Vector(Fx.Ada.id),
        Some(window),
        adaProfileTemplate,
        text,
        hash,
        Vector(Fx.Ada.id),
        Fx.prov(RecordKind.SemanticSummary, "summary/ada").copy(contentHash = Some(hash))
      )

    private def axis(i: Int): Vector[Float] =
      Vector.tabulate(profileSpec.dimension)(k => if k == i then 1f else 0f)

    // Every list of the metadata holds a value (the fixture does not depend on how an empty list is
    // stored). Returns the document's text reference.
    private def storeProfile(
        s: AwsReadsFx.Stores,
        p: SemanticSummary,
        vector: Vector[Float]
    ): String =
      val v = settings.vectors
      VectorIndexSpecs.all(v).foreach(s.vectors.createIndex(v.vectorBucket, _))
      val ref  = got(contexts(s).put(p))
      val meta = VectorMetadata
        .of(p, ref, v.embeddingModel, EmbeddingInputType.Document, Fx.Run)
        .copy(topicIds = Vector("openalex:T1"), institutionIds = Vector("openalex:I1"))
      val put = PutVector(p.summaryId, vector, VectorMetadata.toMap(meta))
      got(s.vectors.putVectors(v.vectorBucket, profileSpec.indexName, Vector(put)))
      ref.uri

    test(
      "stored-document on the hybrid: AWS vectors, AWS documents, and closed on a run mismatch"
    ) {
      val env = Env()
      env.serveBoth()
      val inAws    = adaProfile("AWS profile of Ada Lovelace.")
      val inImage  = adaProfile("Baked profile of Ada Lovelace.")
      val awsRef   = storeProfile(env.awsStores, inAws, axis(0))
      val bakedRef = storeProfile(env.bakedStores, inImage, axis(1))
      assertEquals(inAws.summaryId, inImage.summaryId)
      assertNotEquals(awsRef, bakedRef)

      val baked    = env.fullBakedPorts
      val (_, aws) = ok(env.open())
      val reads    = LocalRuntimeReads(AwsHybrid.over(baked, aws), Fx.Snapshot)
      val source   = QueryVectorSource
        .configured(
          SemanticQueryVectors.StoredDocument,
          aws.storedVectors.vectorOf(_, _),
          ragCfg,
          repoRoot.resolve("prompts")
        )
        .fold(e => fail(e), identity)
      def lookup = source.lookup("q", profileKind, Vector(Fx.Ada.id))
      val stage  = SemanticStage(
        reads,
        source,
        k => VectorIndexSpecs.forKind(settings.vectors, k).indexName,
        settings.vectors.distanceMetric,
        5,
        identity
      )
      val none  = Vector.empty[String]
      val named = ragCfg.windows.find(_.window == Fx.Recent).get
      val draft = PlanDraft(
        QueryOperation.ResearcherProfile,
        none,
        named,
        None,
        none,
        none,
        none,
        None,
        None,
        None
      )
      def run = stage.run("q", draft, Vector(Fx.Ada.id), Fx.Run)

      // the fixture tells the sides apart: the baked search answers with the baked document
      assertEquals(
        got(baked.vectorSearch.search(profileKind, axis(1), 5, None)).map(_.metadata.textRef),
        Vector(bakedRef)
      )
      val bakedCalls = env.bakedStores.objects.callLog

      // the query vector is the AWS stored one, the hit the AWS one, the text the AWS document's
      assertEquals(lookup, QueryVector.StoredDocument(axis(0), inAws.summaryId))
      assertEquals(
        got(reads.searchVectorsInRun(Fx.Run, profileKind, axis(0), 5, None))
          .map(h => (h.metadata.textRef, h.distance)),
        Vector((awsRef, Some(0.0)))
      )
      assertEquals(got(reads.readContext(awsRef)).text, inAws.text)
      assert(reads.readContext(bakedRef).isLeft, "a baked document was read")
      val out = run
      assertEquals(out.items.map(_.candidate.text), Vector(inAws.text))
      assertEquals(out.selfHits, Vector(inAws.summaryId))
      assertEquals(out.missing ++ out.dropped, none)
      assertEquals(out.failClosed, None)
      assertEquals(env.bakedStores.objects.callLog, bakedCalls)

      // a question of another run than the index serves is refused
      assertEquals(
        reads
          .searchVectorsInRun(Other, profileKind, axis(0), 5, None)
          .left
          .toOption
          .flatMap(_.failClosedCode),
        Some("RUN_MISMATCH")
      )
      // the AWS index moves to another run (the image still serves its own): closed, no context
      env.aws.serve(RunTarget.vectorIndex(profileSpec.indexName), Other)
      lookup match
        case QueryVector.FailClosed(e) => assertEquals(e.failClosedCode, Some("RUN_MISMATCH"))
        case other                     => fail(s"expected a fail-closed lookup, got $other")
      assertEquals(
        reads
          .searchVectorsInRun(Fx.Run, profileKind, axis(0), 5, None)
          .left
          .toOption
          .flatMap(_.failClosedCode),
        Some("RUN_MISMATCH")
      )
      val closed = run
      assertEquals(closed.failClosed.flatMap(_.failClosedCode), Some("RUN_MISMATCH"))
      assertEquals(closed.items, Vector.empty)
    }

    test("semantic-query-vectors: disabled by default; stored-document uses the given lookup") {
      val dflt = ConfigLoader.loadServing(Map.empty).toOption.get.semanticQueryVectors
      assertEquals(dflt, SemanticQueryVectors.Disabled)
      var asked                      = 0
      val lookup: StoredVectorLookup = (_, _) =>
        asked += 1
        Right(Some(Vector(1f, 0f)))
      val dir                             = repoRoot.resolve("prompts")
      def source(m: SemanticQueryVectors) =
        QueryVectorSource.configured(m, lookup, ragCfg, dir).fold(e => fail(e), identity)
      val kind = scholarchain.core.SummaryKind.ResearcherProfile
      assertEquals(source(dflt).lookup("q", kind, Vector(Fx.Ada.id)), QueryVector.Skipped)
      assertEquals(asked, 0)
      source(SemanticQueryVectors.StoredDocument).lookup("q", kind, Vector(Fx.Ada.id)) match
        case QueryVector.StoredDocument(v, _) => assertEquals(v, Vector(1f, 0f))
        case other                            => fail(s"expected a stored vector, got $other")
      assertEquals(asked, 1)
    }
