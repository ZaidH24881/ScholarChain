package scholarchain.storage

import scholarchain.core.*
import scholarchain.storage.aws.*
import Fixtures.*

/**
 * Bounded live tests of the work order 05 adapters (Phase 14/15). Never part of `sbt check`: tagged
 * `AwsLive` and run only through `sbt storageAwsLive`, and each test refuses to run unless
 * `SCHOLARCHAIN_AWS_LIVE_ENV` is `dev`; credentials and region follow the approved `aws login` path
 * ([[LiveAws]]: the default chain, profile `scholarchain`, `us-east-2`).
 *
 * Resources come from configuration only: `SCHOLARCHAIN_VECTOR_BUCKET`, `SCHOLARCHAIN_VECTOR_INDEX`
 * (an existing index; default `researcher-profile-v1`), `SCHOLARCHAIN_VECTOR_DIMENSION`,
 * `SCHOLARCHAIN_VECTOR_DISTANCE_METRIC`, `SCHOLARCHAIN_NEPTUNE_ENDPOINT`, and
 * `SCHOLARCHAIN_NEPTUNE_PORT` (default 8182). No index, bucket, or cluster is created, deleted, or
 * resized. The vector test writes three vectors under fresh `aws-live-<uuid>-<n>` keys and deletes
 * exactly those keys; the Neptune test runs one read-only parameterized query.
 */
class GraphVectorAwsLiveSuite extends munit.FunSuite:
  private val AwsLive = new munit.Tag("AwsLive")

  private def env(name: String): Option[String] = sys.env.get(name).map(_.trim).filter(_.nonEmpty)

  private def plan: LiveAws.Plan = LiveAws.plan(sys.env).toOption.get

  private def guard(names: String*): Unit =
    val p = LiveAws.plan(sys.env)
    assume(p.isRight, p.left.getOrElse(""))
    names.foreach(n => assume(env(n).nonEmpty, s"$n is not set"))

  private def clientSettings =
    AwsClientSettings(plan.region, None, 20000, 5000, 3000, 5000)
  private def credentials = LiveAws.credentials(plan)
  private def liveRetrier = Retrier(retry, Clock.system, Sleeper.thread, java.util.Random())

  private val VectorVars =
    Seq(
      "SCHOLARCHAIN_VECTOR_BUCKET",
      "SCHOLARCHAIN_VECTOR_DIMENSION",
      "SCHOLARCHAIN_VECTOR_DISTANCE_METRIC"
    )

  private def bucket = env("SCHOLARCHAIN_VECTOR_BUCKET").get
  private def index  = env("SCHOLARCHAIN_VECTOR_INDEX").getOrElse("researcher-profile-v1")
  private def dim    = env("SCHOLARCHAIN_VECTOR_DIMENSION").get.toInt
  private def metric =
    DistanceMetric.fromWire(env("SCHOLARCHAIN_VECTOR_DISTANCE_METRIC").get).toOption.get

  test("S3 Vectors: GetIndex of the configured index matches its specification".tag(AwsLive)) {
    guard(VectorVars*)
    val client = AwsClients.s3Vectors(clientSettings, credentials)
    try
      val store = S3VectorsStore(client)
      val spec  = VectorIndexSpec(
        index,
        SummaryKind.ResearcherProfile,
        VectorIndexSpecs.DataType,
        dim,
        metric,
        VectorMetadata.NonFilterableKeys
      )
      val live = liveRetrier.run(store.getIndex(bucket, index)).fold(e => fail(e.message), identity)
      assertEquals(VectorIndexSpecs.verify(spec, live), Vector.empty)
    finally client.close()
  }

  test("S3 Vectors: three vectors put, overwritten, read, queried, then deleted".tag(AwsLive)) {
    guard(VectorVars*)
    val client = AwsClients.s3Vectors(clientSettings, credentials)
    try
      val store                    = S3VectorsStore(client)
      val r                        = liveRetrier
      val id                       = java.util.UUID.randomUUID().toString
      val keys                     = (1 to 3).toVector.map(i => s"aws-live-$id-$i")
      def md(i: Int, text: String) =
        VectorMetadata.toMap(
          VectorMetadata(
            s"aws-live-$id-$i",
            SummaryKind.ResearcherProfile,
            Vector(s"openalex:A$i"),
            Some(Window),
            "researcher-profile-v1",
            Vector(s"openalex:A$i"),
            None,
            None,
            None,
            Vector.empty,
            Vector.empty, // topicIds and institutionIds are empty, so their keys are absent
            "SCHOLARCHAIN",
            StableHash.contentHash(text),
            s"s3://aws-live/$id",
            s"s3://aws-live/$id#evidenceIds",
            StableHash.contentHash(id),
            "aws-live",
            "aws-live",
            "v1",
            dim,
            EmbeddingInputType.Document,
            RunA
          )
        )
      def vec(i: Int) = Vector.tabulate(dim)(j => ((i * 31 + j) % 17 + 1).toFloat / 18f)
      var passed      = false
      try
        r.run(
          store.putVectors(
            bucket,
            index,
            keys.zipWithIndex.map((k, i) => PutVector(k, vec(i), md(i, s"t$i")))
          )
        ).fold(e => fail(e.message), identity)
        // S7 is unconfirmed: does PutVectors replace an existing key?
        r.run(
          store.putVectors(bucket, index, Vector(PutVector(keys(0), vec(0), md(0, "changed"))))
        ).fold(e => fail(e.message), identity)
        val got = r
          .run(store.getVectors(bucket, index, keys, false, true))
          .fold(e => fail(e.message), identity)
        assertEquals(got.map(_.key).toSet, keys.toSet)
        val first = got.find(_.key == keys(0)).flatMap(_.metadata).map(VectorMetadata.fromMap)
        assertEquals(
          first.flatMap(_.toOption).map(_.contentHash),
          Some(StableHash.contentHash("changed"))
        )
        val filter = VectorFilterCompiler(10, 100)
          .compile(VectorFilter.Researcher("openalex:A1"))
          .toOption
          .map(_.json)
        val hits = r
          .run(store.queryVectors(bucket, index, vec(1), 3, filter, true))
          .fold(e => fail(e.message), identity)
        assert(hits.exists(_.key == keys(1)), hits.toString)
        passed = true
      finally
        // exactly these keys, also on failure; a failed delete never hides the first failure
        r.run(store.deleteVectors(bucket, index, keys)).left.foreach { e =>
          val msg = s"deleting ${keys.mkString(", ")} failed: ${e.message}"
          System.err.println(msg)
          if passed then fail(msg)
        }
    finally client.close()
  }

  test("Neptune: one parameterized read query through the read-only port".tag(AwsLive)) {
    guard("SCHOLARCHAIN_NEPTUNE_ENDPOINT")
    val port   = env("SCHOLARCHAIN_NEPTUNE_PORT").map(_.toInt).getOrElse(8182)
    val client = AwsClients.neptuneData(
      clientSettings,
      env("SCHOLARCHAIN_NEPTUNE_ENDPOINT").get,
      port,
      credentials
    )
    try
      // the query runs through the port with a test run scope (no DynamoDB pointer is read here)
      val port  = NeptuneOpenCypherPort(client, 5000)
      val q     = CypherQueries(10, 3)
      val scope = scopeOf(RunTarget.Neptune, RunA)
      assert(
        q.researcherById(scope, R1).toOption.exists(x => liveRetrier.run(port.execute(x)).isRight)
      )
      // also exercises LIMIT $limit
      assert(
        q.coauthorsInWindow(scope, R1, Window, 5)
          .toOption
          .exists(x => liveRetrier.run(port.execute(x)).isRight)
      )
    finally client.close()
  }
