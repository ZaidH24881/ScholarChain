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
      val kv    = InMemoryKeyValueStore(Map(table -> RuntimeTableSpecs.ArtifactRegistry.keySchema))
      val pointers: ActiveRunPointers =
        ActiveRunPointers(kv, TableNames(prefix), Retriers.one, Clk)

      private def put(i: Item): Unit =
        kv.put(table, i, None).fold(e => throw AssertionError(e.message), identity)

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

    def open(
        r: Registry,
        closed: () => Unit
    )(s: AwsReadSettings, run: String): Either[StorageError, AwsReads] =
      val objects = InMemoryObjectStore(Set("example-graph", "example-rag"))
      AwsReads.over(
        s,
        run,
        r.kv,
        objects,
        InMemoryVectorStore(),
        InMemoryNeptuneGraph(objects),
        Clk,
        Sleeper.thread,
        Vector((() => closed()): AutoCloseable)
      )

package scholarchain.services:
  import scholarchain.core.LoadRunStatus
  import scholarchain.core.config.{ConfigLoader, SemanticQueryVectors}
  import scholarchain.rag.runtime.*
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
      def open(run: String = Fx.Run): Either[OpenFailure, (AwsReadSettings, AwsReads)] =
        AwsHybrid.open(rc, run, AwsReadsFx.open(aws, () => closed += 1))

      // The ports a serving test does not read through are absent on purpose.
      def bakedPorts: RuntimeReadPorts =
        RuntimeReadPorts(null, null, null, None, null, null, baked.pointers, baked.pointers)

    private def ok[A](e: Either[OpenFailure, A]): A = e.fold(f => fail(f.message), identity)

    test("graph, vectors, and documents come from AWS; analytics, identity stay with the image") {
      val env = Env()
      env.serveAll()
      val (_, aws) = ok(env.open())
      val ports    = AwsHybrid.over(env.bakedPorts, aws)
      assert(ports.graph eq aws.graph)
      assert(ports.vectorSearch eq aws.vectorSearch)
      assert(ports.semanticContext eq aws.semanticContext)
      assert(ports.graphPointers eq aws.pointers)
      assert(ports.collaboration != null)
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
