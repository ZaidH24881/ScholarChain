package scholarchain.storage

import java.nio.charset.StandardCharsets.UTF_8
import scholarchain.core.*
import scholarchain.storage.aws.*
import Fixtures.*

/**
 * Bounded live AWS tests (Phase 14/15). Never part of `sbt check`: tagged `AwsLive` (excluded from
 * every Test run) and run only through `sbt storageAwsLive`. Each test also refuses to run unless
 * `SCHOLARCHAIN_AWS_LIVE_ENV` is the approved environment `dev`; credentials and region follow the
 * approved `aws login` path ([[LiveAws]]: the default chain, profile `scholarchain`, `us-east-2`).
 *
 * Resources come only from configuration (`SCHOLARCHAIN_REPORTS_BUCKET`,
 * `SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX`); nothing is created, deleted, or resized (Terraform owns
 * the tables and buckets). Each test writes a handful of objects or items under fresh run IDs and
 * deletes exactly those afterwards.
 */
class AwsLiveSuite extends munit.FunSuite:
  private val AwsLive = new munit.Tag("AwsLive")

  private def env(name: String): Option[String] = sys.env.get(name).map(_.trim).filter(_.nonEmpty)

  private def plan: LiveAws.Plan = LiveAws.plan(sys.env).toOption.get

  private def guard(): Unit =
    val p = LiveAws.plan(sys.env)
    assume(p.isRight, p.left.getOrElse(""))
    Seq("SCHOLARCHAIN_REPORTS_BUCKET", "SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX")
      .foreach(n => assume(env(n).nonEmpty, s"$n is not set"))

  private def clientSettings =
    AwsClientSettings(plan.region, None, 20000, 5000, 3000, 5000)
  private def credentials   = LiveAws.credentials(plan)
  private def liveRetrier   = Retrier(retry, Clock.system, Sleeper.thread, java.util.Random())
  private def liveNames     = TableNames(env("SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX").get)
  private def freshManifest =
    runManifest.copy(jobName = "storage-aws-live", nonce = java.util.UUID.randomUUID().toString)

  test("S3: write-once replay is Unchanged and a different body is a conflict".tag(AwsLive)) {
    guard()
    val client = AwsClients.s3(clientSettings, credentials)
    try
      val store    = S3ObjectStore(client)
      val settings =
        s3.copy(reports = S3Location(env("SCHOLARCHAIN_REPORTS_BUCKET").get, "storage-aws-live/"))
      val objects = WriteOnceObjects(store, settings, liveRetrier)
      val runId   = RunId.derive(freshManifest)
      val key     = ObjectKey(S3Area.Reports, "aws-live", Snapshot, runId, "probe.txt")
      val ref     = SourceRef(SourceType.ScholarChain, Snapshot, "aws-live", runId)
      val (b, k)  = ObjectKey.resolve(settings, key).toOption.get
      try
        assert(
          objects.put(key, "one".getBytes(UTF_8), ref).exists(_.isInstanceOf[WriteOutcome.Created])
        )
        assert(
          objects
            .put(key, "one".getBytes(UTF_8), ref)
            .exists(_.isInstanceOf[WriteOutcome.Unchanged])
        )
        assert(
          objects
            .put(key, "two".getBytes(UTF_8), ref)
            .left
            .exists(_.isInstanceOf[StorageError.Conflict])
        )
      finally store.deleteObject(b, k)
    finally client.close()
  }

  test("DynamoDB: RunLedger start and transition on the configured table".tag(AwsLive)) {
    guard()
    val client = AwsClients.dynamoDb(clientSettings, credentials)
    try
      val store  = DynamoDbKeyValueStore(client)
      val ledger = RunLedger(store, liveNames, liveRetrier)
      val m      = freshManifest
      val runId  = RunId.derive(m)
      try
        assert(ledger.start(m, "2026-11-17T00:00:00Z").exists(_.isInstanceOf[StartOutcome.Started]))
        assert(
          ledger
            .start(m, "2026-11-17T00:00:01Z")
            .exists(_.isInstanceOf[StartOutcome.AlreadyStarted])
        )
        assert(
          ledger
            .transition(runId, RunStatus.Started, RunStatus.Succeeded, "2026-11-17T00:00:02Z", None)
            .isRight
        )
        assert(
          ledger
            .transition(runId, RunStatus.Succeeded, RunStatus.Running, "2026-11-17T00:00:03Z", None)
            .isLeft
        )
      finally
        store.deleteItem(
          liveNames.physical("run-ledger").toOption.get,
          Map("runId" -> AttrValue.S(runId))
        )
    finally client.close()
  }

  test("DynamoDB: one small table load, then a skipped reload".tag(AwsLive)) {
    guard()
    val client = AwsClients.dynamoDb(clientSettings, credentials)
    try
      val store    = DynamoDbKeyValueStore(client)
      val r        = liveRetrier
      val registry = ArtifactRegistry(store, liveNames, r)
      val pointers = ActiveRunPointers(store, liveNames, r, Clock.system)
      // never touch a registry or a pointer that a real load owns
      assume(
        registry.current("components") == Right(None),
        "the components table already has a CURRENT load"
      )
      assume(
        pointers.active(RunTarget.DynamoDb) == Right(None),
        "the dynamodb active-run pointer is already set"
      )
      assume(
        pointers.states.get(RunTarget.DynamoDb) == Right(None),
        "the dynamodb load state is already set"
      )
      val hex   = java.util.UUID.randomUUID().toString.replace("-", "")
      val recs  = (1 to 3).map(i => component(s"sc:r:v1:${hex.take(31)}$i", 1, s"aws-live/$i"))
      val t     = components(recs*)
      val m     = manifest(Vector(entry(t)), freshManifest)
      val files = fake.InMemoryExportFiles(t.files)
      val table = liveNames.physical("components").toOption.get
      val regT  = liveNames.physical("artifact-registry").toOption.get
      try
        val loader =
          DynamoDbManifestLoader(store, registry, pointers, liveNames, dynamo(), r, Clock.system)
        assertEquals(loader.load(m, files).map(_.tables.map(_.itemsWritten)), Right(Vector(3L)))
        assert(
          loader
            .load(m, files)
            .exists(_.tables.forall(_.outcome.isInstanceOf[TableOutcome.Skipped]))
        )
      finally
        recs.foreach(c =>
          store.deleteItem(
            table,
            Map("componentId" -> AttrValue.S(c.componentId), "windowKey" -> AttrValue.S(WindowNm))
          )
        )
        Seq("CURRENT", s"LOAD#${m.manifestId}").foreach(k =>
          store.deleteItem(
            regT,
            Map(
              "artifactId" -> AttrValue.S(registry.artifactId("components")),
              "entryKey"   -> AttrValue.S(k)
            )
          )
        )
        // exactly the pointer items this test's first move wrote
        Seq(pointers.Active, s"RUN#${m.provenance.runId}", "MOVE#000000000001").foreach(k =>
          store.deleteItem(
            regT,
            Map(
              "artifactId" -> AttrValue.S(pointers.artifactId(RunTarget.DynamoDb)),
              "entryKey"   -> AttrValue.S(k)
            )
          )
        )
        // and the load state this test's load recorded (Phase 11)
        store.deleteItem(
          regT,
          Map(
            "artifactId" -> AttrValue.S(pointers.states.artifactId(RunTarget.DynamoDb)),
            "entryKey"   -> AttrValue.S(pointers.states.State)
          )
        )
    finally client.close()
  }
