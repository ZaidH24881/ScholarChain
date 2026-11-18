package scholarchain.storage

import java.nio.file.Paths
import scholarchain.core.*
import scholarchain.core.config.*
import Fixtures.*

class SettingsAndFilesSuite extends munit.FunSuite:

  private val extra = StorageExtraKeys(
    semanticContextPrefix = "semantic-context/",
    reportsBucket = "rep-b",
    reportsPrefix = "reports/",
    logsBucket = "log-b",
    logsPrefix = "logs/",
    maxMetadataBytes = 2048,
    listPageSize = 1000,
    endpointOverride = None,
    apiCallTimeoutMillis = 10000,
    apiCallAttemptTimeoutMillis = 3000,
    connectionTimeoutMillis = 2000,
    socketTimeoutMillis = 3000,
    retry = retry,
    batchWriteSize = 25,
    batchGetSize = 100,
    maxItemBytes = ServiceLimits.DynamoDbMaxItemBytes,
    maxRejectsPerTable = 0,
    querySessionTtlSeconds = 86400,
    entityLinkCacheTtlSeconds = 604800
  )

  private val core = ScholarChainConfig(
    1,
    ApplicationConfig("dev"),
    AwsConfig("us-east-1", "CHANGE_ME"),
    StorageConfig("raw-b", "cur-b", "graph-b", "rag-b", "raw/", "curated/", "graph/", "rag/"),
    NeptuneConfig("CHANGE_ME", 8182, 5000),
    DynamoDbConfig("scholarchain-dev-"),
    S3VectorsConfig("CHANGE_ME", VectorIndexes("a1", "a2", "a3", "a4", "a5")),
    OpenSearchConfig(false, None),
    ModelsConfig("m1", "m2", "m3"),
    SecretsConfig(None),
    EntityResolutionConfig("er-v3", 0.93, 0.35, 0.65, 0.93, 0, None),
    GraphConfig(
      "graph-v1",
      Vector(NamedWindow("2015-2026", Window)),
      "2015-2026",
      BridgeConfig("a", 1, 1),
      CommunityConfig("b", 1)
    ),
    RetrievalConfig(1, 1, 1, 1, "fusion-v1"),
    OperationsConfig(1, 1, 1, 1)
  )

  test("settings join the core configuration with the missing keys") {
    val s = StorageSettings.from(core, extra).fold(e => fail(e.mkString("; ")), identity)
    assertEquals(s.s3.semanticContext, S3Location("rag-b", "semantic-context/"))
    assertEquals(s.s3.raw, S3Location("raw-b", "raw/"))
    assertEquals(s.dynamoDb.tablePrefix, "scholarchain-dev-")
    assertEquals(s.aws.region, "us-east-1")
  }

  test("every missing core key is listed, in field order") {
    assertEquals(StorageSettings.MissingCoreKeys.map(_._1), extra.productElementNames.toVector)
  }

  test("settings outside the D1 limits are refused") {
    val errs = StorageSettings
      .from(
        core,
        extra.copy(
          batchWriteSize = 26,
          batchGetSize = 101,
          maxItemBytes = 500000,
          reportsPrefix = "/x",
          apiCallAttemptTimeoutMillis = 20000
        )
      )
      .left
      .getOrElse(Vector.empty)
    assertEquals(errs.size, 5, errs.mkString("\n"))
  }

  test("physical table names follow the D1 rules") {
    assertEquals(
      TableNames("scholarchain-dev-").physical("components"),
      Right("scholarchain-dev-components")
    )
    assert(TableNames("").physical("ab").isLeft)
    assert(TableNames("bad/").physical("components").isLeft)
  }

  test("local export files: a hand-written JSONL table loads through the file system") {
    val root  = Paths.get(getClass.getResource("/export").toURI)
    val files = LocalExportFiles(root)
    val dir   = "load/dynamodb/components"
    val list  = files.listFiles(dir).toOption.get
    assertEquals(list, Vector(s"$dir/windowName=2015-2026/part-00000-c000.json"))
    val recs =
      files.readLines(list.head).toOption.get.map(l => right(Json.decode[ComponentRecord](l)))
    val t    = components(recs*)
    val time = FakeTime(0)
    val st   = store(t)
    val reg  = ArtifactRegistry(st, names, retrier(time))
    val r    = DynamoDbManifestLoader(
      st,
      reg,
      pointers(st, time),
      names,
      dynamo(),
      retrier(time),
      time
    ).load(manifest(Vector(entry(t))), files)
    assertEquals(r.map(_.tables.map(_.itemsWritten)), Right(Vector(2L)))
    assert(files.readLines("../../etc/passwd").isLeft)
  }
