package scholarchain.storage

import scholarchain.core.*
import scholarchain.storage.aws.*
import Fixtures.*

/**
 * Read-only live checks of one loaded run (Phase 15): DynamoDB and S3 Vectors, from the human's
 * machine. Never part of `sbt check`: tagged `AwsLive`, guarded by [[LiveAws]], and every write
 * port is wrapped read-only. Neptune is in private subnets; its live check is `verify-stores` in
 * the VPC.
 *
 * Environment: `SCHOLARCHAIN_AWS_LIVE_ENV=dev`, `SCHOLARCHAIN_LIVE_RUN_ID`,
 * `SCHOLARCHAIN_LIVE_RESEARCHER_ID`, `SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX`, and for the vectors
 * `SCHOLARCHAIN_VECTOR_BUCKET`, `SCHOLARCHAIN_VECTOR_DIMENSION`, `SCHOLARCHAIN_EMBEDDING_PROVIDER`,
 * `SCHOLARCHAIN_EMBEDDING_MODEL_ID`, `SCHOLARCHAIN_EMBEDDING_MODEL_VERSION`.
 */
class LoadedRunAwsLiveSuite extends munit.FunSuite:
  private val AwsLive = new munit.Tag("AwsLive")

  private def env(name: String): Option[String] = sys.env.get(name).map(_.trim).filter(_.nonEmpty)

  private def guard(names: String*): Unit =
    val p = LiveAws.plan(sys.env)
    assume(p.isRight, p.left.getOrElse(""))
    names.foreach(n => assume(env(n).nonEmpty, s"$n is not set"))

  private val BaseVars = Seq(
    "SCHOLARCHAIN_LIVE_RUN_ID",
    "SCHOLARCHAIN_LIVE_RESEARCHER_ID",
    "SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX"
  )
  private val VectorVars = Seq(
    "SCHOLARCHAIN_VECTOR_BUCKET",
    "SCHOLARCHAIN_VECTOR_DIMENSION",
    "SCHOLARCHAIN_EMBEDDING_PROVIDER",
    "SCHOLARCHAIN_EMBEDDING_MODEL_ID",
    "SCHOLARCHAIN_EMBEDDING_MODEL_VERSION"
  )

  private def ok[A](e: Either[StorageError, A]): A = e.fold(x => fail(x.message), identity)
  private def plan: LiveAws.Plan                   = LiveAws.plan(sys.env).toOption.get
  private def client = AwsClientSettings(plan.region, None, 20000, 5000, 3000, 5000)
  private def live   = Retrier(retry, Clock.system, Sleeper.thread, java.util.Random())
  private def runId  = env("SCHOLARCHAIN_LIVE_RUN_ID").get
  private def id     = env("SCHOLARCHAIN_LIVE_RESEARCHER_ID").get

  private def withPointers[A](f: (KeyValueStore, TableNames, ActiveRunPointers) => A): A =
    val c = AwsClients.dynamoDb(client, LiveAws.credentials(plan))
    try
      val kv    = ReadOnlyKeyValueStore(DynamoDbKeyValueStore(c))
      val names = TableNames(env("SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX").get)
      f(kv, names, ActiveRunPointers(kv, names, live, Clock.system, Some(runId)))
    finally c.close()

  test("DynamoDB: the loaded run is COMPLETE and serves the researcher's metrics".tag(AwsLive)) {
    guard(BaseVars*)
    withPointers { (kv, names, pointers) =>
      assertEquals(ok(pointers.served(RunTarget.DynamoDb)).runId, runId)
      val rows = ok(
        AnalyticsReader(kv, names, pointers, live, 5).query(
          AnalyticsCodecs.researcherMetrics,
          AnalyticsTables.ResearcherMetrics,
          "researcherId" -> AttrValue.S(id),
          10
        )
      )
      assert(rows.nonEmpty && rows.forall(_.researcherId == id))
    }
  }

  test("S3 Vectors: the researcher's stored vector finds itself and source pointers".tag(AwsLive)) {
    guard(BaseVars ++ VectorVars*)
    withPointers { (_, _, pointers) =>
      val c = AwsClients.s3Vectors(client, LiveAws.credentials(plan))
      try
        val settings = EmbeddingFixtures.vset.copy(
          vectorBucket = env("SCHOLARCHAIN_VECTOR_BUCKET").get,
          dimension = env("SCHOLARCHAIN_VECTOR_DIMENSION").get.toInt,
          embeddingProvider = env("SCHOLARCHAIN_EMBEDDING_PROVIDER").get,
          embeddingModelId = env("SCHOLARCHAIN_EMBEDDING_MODEL_ID").get,
          embeddingModelVersion = env("SCHOLARCHAIN_EMBEDDING_MODEL_VERSION").get
        )
        val store  = S3VectorsStore(c)
        val kind   = SummaryKind.ResearcherProfile
        val search = VectorSearch(store, settings, pointers, live)
        assertEquals(ok(VectorIndexVerifier(store, settings, live).verify()), Vector.empty)
        // any valid vector locates the profile by its subject filter
        val probe = Vector.fill(settings.dimension)(1f)
        val found =
          ok(search.searchInRun(runId, kind, probe, 1, Some(VectorFilter.Subject(id)))).headOption
        assert(found.nonEmpty, s"no profile of $id")
        val key  = found.get.key
        val v    = ok(StoredVectors(store, settings, pointers, live).vectorOf(kind, key)).get
        val hits = ok(search.searchInRun(runId, kind, v, 5, None))
        assertEquals(hits.head.key, key)
        assertEquals(hits.size, 5)
        assert(hits.forall(_.metadata.textRef.startsWith("s3://")))
      finally c.close()
    }
  }
