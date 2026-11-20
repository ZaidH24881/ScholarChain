package scholarchain.storage

import java.nio.file.Paths
import scholarchain.core.{CollaborationMetric, YearWindow}
import scholarchain.storage.local.{LocalRuntime, LocalRuntimeSettings}
import EmbeddingFixtures.Indexes
import Fixtures.*

// One open of the local runtime on the real Phase 8 run (work orders 02 and 03, done criteria).
// It runs only when the environment variable SCHOLARCHAIN_LOCAL_RUNTIME_PROBE names
//   <spark run root>,<vector store dir>,<audit dir>[,<ER decision dir>]
// for example
//   SCHOLARCHAIN_LOCAL_RUNTIME_PROBE=... sbt -J-Xmx2g -batch \
//     "storage/testOnly scholarchain.storage.LocalRuntimeProbeSuite"
// Otherwise it is skipped, so `sbt check` never loads the run. It only reads the run, the vector
// store, and the ER directory, and writes only the audit directory. The values below mirror the
// Phase 8 local configuration (test literals, not runtime defaults).
class LocalRuntimeProbeSuite extends munit.FunSuite:
  override val munitTimeout = scala.concurrent.duration.Duration(20, "min")

  private val Variable = "SCHOLARCHAIN_LOCAL_RUNTIME_PROBE"

  private def settings = LocalRuntimeSettings(
    StorageSettings(
      AwsClientSettings("us-east-2", None, 10000, 10000, 10000, 10000),
      S3Settings(
        S3Location("local-raw", "raw/"),
        S3Location("local-curated", "curated/"),
        S3Location("local-graph", "graph/"),
        S3Location("local-rag", "semantic-context/"),
        S3Location("local-reports", "reports/"),
        S3Location("local-logs", "logs/"),
        maxMetadataBytes = 2048,
        listPageSize = 1000
      ),
      DynamoDbSettings("sc-local-", 25, 100, ServiceLimits.DynamoDbMaxItemBytes, 0, 3600, 7200),
      retry
    ),
    NeptuneSettings(
      endpoint = "graph.local",
      port = 8182,
      queryTimeoutMillis = 5000,
      region = "us-east-2",
      loaderRoleArn = "arn:aws:iam::000000000000:role/local-neptune-load",
      failOnError = true,
      parallelism = LoadParallelism.Medium,
      queueRequest = true,
      maxQueuedJobs = 64,
      maxRejects = 50,
      statusPollIntervalMillis = 0,
      maxStatusPolls = 5,
      graphLimit = 100,
      maxPathDepth = 4
    ),
    EmbeddingFixtures.vset.copy(
      vectorBucket = "scholarchain-local-vectors",
      indexes = Indexes,
      dimension = 1024,
      embeddingModelVersion = "ems1-8904872500bf63ee"
    ),
    RuntimeReadSettings(
      maxPathResults = 5,
      maxQueryPages = 5,
      maxWindowsPerResearcher = 10,
      maxLookupsPerCall = 50,
      maxRankResults = 20
    ),
    "local-",
    IdentitySettings(maxMentionsPerResearcher = 200, maxDecisionsPerCall = 200)
  )

  private def show[A <: Product](label: String, r: Ranking[A]): Unit =
    println(s"PROBE rank $label metric=${r.metric.wire} window=${r.window} run=${r.runId}")
    r.rows.foreach(x => println(s"PROBE   ${x.rank} ${x.researcherId} ${x.value} ${x.record}"))

  test("open the local runtime on the Phase 8 run and report what it loaded") {
    val arg = Option(System.getenv(Variable)).filter(_.trim.nonEmpty)
    assume(arg.nonEmpty, s"set $Variable=<spark run>,<vector store>,<audit dir>[,<ER dir>]")
    val parts = arg.get.split(",").map(_.trim).toVector.map(Paths.get(_))
    val er    = parts.lift(3)
    val rt0   = Runtime.getRuntime
    System.gc()
    val heapBefore = rt0.totalMemory - rt0.freeMemory
    val t0         = System.nanoTime()
    val rt         = LocalRuntime
      .open(parts(0), parts(1), parts(2), settings, Clock.system, Sleeper.thread, er)
      .fold(e => fail(e.message), identity)
    val wallMs = (System.nanoTime() - t0) / 1000000
    System.gc()
    val heapAfter = rt0.totalMemory - rt0.freeMemory
    val rep       = rt.report
    println(s"PROBE runId=${rep.runId}")
    println(
      s"PROBE loadMillis=${rep.loadMillis} wallMillis=$wallMs maxHeapMB=${rt0.maxMemory / 1048576}"
    )
    println(s"PROBE heapUsedMB before=${heapBefore / 1048576} after=${heapAfter / 1048576}")
    rep.graphCounts.toVector.sorted.foreach((l, n) => println(s"PROBE graph $l=$n"))
    rep.tableItems.toVector.sorted.foreach((t, n) => println(s"PROBE table $t=$n"))
    rep.vectorCounts.toVector.sorted.foreach((i, n) =>
      println(s"PROBE vectors $i all=${n._1} activeRun=${n._2}")
    )
    rep.dynamoDbTables.foreach((t, o) => println(s"PROBE dynamodb $t $o"))
    rep.neptuneEntries.foreach((t, o) => println(s"PROBE neptune $t $o"))
    println(s"PROBE missingVectorPointers=${rep.missingVectorPointers.mkString(",")}")
    // one read of each kind, as a smoke check of the loaded state
    val metric = rt.analytics.metricsAcrossWindows("orcid:0000-0001-5109-3495", 10)
    println(s"PROBE metricsWindows=${metric.map(_.map(_.window))}")
    val links =
      rt.graph.coauthors("orcid:0000-0001-5109-3495", scholarchain.core.YearWindow(2022, 2022), 5)
    println(s"PROBE coauthors=${links.map(_.map(l => (l.researcherId, l.weight)))}")
    links.toOption.flatMap(_.headOption).foreach { l =>
      val t1    = System.nanoTime()
      val paths =
        rt.collaboration.shortestPaths("orcid:0000-0001-5109-3495", l.researcherId, l.window, 3, 3)
      println(
        s"PROBE paths=${paths.map(_.map(_.path.researcherIds))} ms=${(System.nanoTime() - t1) / 1000000}"
      )
    }
    println(
      s"PROBE vectorIndex=${rt.pointers.scope(RunTarget.vectorIndex(Indexes.researchers)).map(_.runId)}"
    )
    // ranking reads (work order 03, G2): top 5 by weighted degree and by bridge score
    val w  = YearWindow(2015, 2026)
    val t2 = System.nanoTime()
    val wd = rt.analytics.rankResearchers(CollaborationMetric.WeightedDegree, w, 5)
    println(s"PROBE rankWeightedDegree ms=${(System.nanoTime() - t2) / 1000000}")
    wd.fold(e => println(s"PROBE rankWeightedDegree error=${e.message}"), r => show("wd", r))
    val br = rt.analytics.rankBridges(w, 5)
    br.fold(e => println(s"PROBE rankBridges error=${e.message}"), r => show("bridge", r))
    // identity evidence (work order 03, G1)
    rep.erDecisions.foreach { e =>
      println(s"PROBE er files=${e.files.map(f => f.relativePath + "#" + f.sha256Hex)}")
      println(s"PROBE er policy=${e.policyVersion} lines=${e.linesRead} written=${e.written}")
      println(s"PROBE er unchanged=${e.unchanged} byOutcome=${e.byOutcome.toVector.sorted}")
      println(s"PROBE er sources=${e.distinctSources} targets=${e.distinctTargets}")
    }
    rt.identity.foreach { id =>
      val sample = "am:2ea5abdbad264f20a863fdbeaccc551f"
      val found  = id.byIdentifier(sample, 20)
      println(s"PROBE er byIdentifier=${found.map(_.map(d => (d.sourceId, d.targetId)))}")
      println(s"PROBE er outcomes=${found.map(_.map(d => (d.decision.wire, d.confidence)))}")
      println(s"PROBE er bySourceKey=${id.bySourceKey(sample, 20).map(_.size)}")
      val researcher = id.forResearcher("orcid:0000-0001-5109-3495", 20)
      println(s"PROBE er forResearcher=${researcher.left.map(_.message)}")
    }
    System.gc()
    println(s"PROBE heapUsedMB final=${(rt0.totalMemory - rt0.freeMemory) / 1048576}")
    assert(rt.pointers.scope(RunTarget.Neptune).map(_.runId) == Right(rep.runId))
    assert(rt.pointers.scope(RunTarget.DynamoDb).map(_.runId) == Right(rep.runId))
  }
