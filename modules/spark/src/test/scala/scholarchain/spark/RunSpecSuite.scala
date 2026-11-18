package scholarchain.spark

import java.nio.file.{Files, Path as JPath}

/** Run-spec validation and the committed local slice spec. */
class RunSpecSuite extends munit.FunSuite:

  private val good = GraphFixture.spec(JPath.of("/h"), JPath.of("/d"), JPath.of("/o"))

  test("a complete spec is valid and its parameters exclude paths") {
    assertEquals(RunSpec.errors(good), Vector.empty)
    assert(!good.parameters.values.exists(_.contains("/h")))
    assertEquals(
      good.parameters("graph.windows"),
      "all-years:1900-2100,w2010-2014:2010-2014,w2015-2020:2015-2020"
    )
  }

  test("invalid windows, counts, tokens, and policies are all reported") {
    val bad = good.copy(
      windows = Vector(WindowSpec("All Years", 2000, 1999), WindowSpec("All Years", 1, 2)),
      shufflePartitions = 0,
      graphPolicyVersion = "graph",
      violationPolicy = "MERGE_ANYWAY",
      specVersion = "v0"
    )
    val e = RunSpec.errors(bad)
    Seq(
      "specVersion",
      "graphPolicyVersion",
      "unique",
      "must match",
      "start 2000 > end 1999",
      "shufflePartitions",
      "violationPolicy"
    )
      .foreach(k => assert(e.exists(_.contains(k)), s"missing error about $k in $e"))
  }

  test("invalid path, community, and coreness settings are all reported") {
    val bad = good.copy(
      paths = good.paths.copy(
        maxDepth = 0,
        frontierCap = 0L,
        selectionWindow = "no-such-window",
        sampledPairs = -1,
        estimatorSourcesPerComponent = 0
      ),
      communities = CommunitySpec(0, 1.0, 1L),
      corenessMaxIterations = 0,
      listenerDrainTimeoutMs = -1
    )
    val e = RunSpec.errors(bad)
    Seq(
      "paths.maxDepth",
      "paths.frontierCap",
      "paths.selectionWindow 'no-such-window'",
      "paths.sampledPairs",
      "paths.estimatorSourcesPerComponent",
      "communities.maxIterations",
      "communities.minChangeFraction",
      "corenessMaxIterations",
      "listenerDrainTimeoutMs"
    ).foreach(k => assert(e.exists(_.contains(k)), s"missing error about $k in $e"))
    assert(good.parameters("paths.configured-pairs").contains(">"))
  }

  test("temporal and summary settings are validated; yearly snapshots extend the windows") {
    assertEquals(
      RunSpec.expanded(good).windows.map(_.name),
      Vector("all-years", "w2010-2014", "w2015-2020", "year-2019")
    )
    assertEquals(good.yearlyWindows, Vector(WindowSpec("year-2019", 2019, 2019)))
    val bad = good.copy(
      windows = good.windows :+ WindowSpec("year-1999", 1999, 1999),
      temporal = TemporalSpec("nowhere", 2020, 2019),
      summaries = good.summaries.copy(
        windows = Vector("missing"),
        workLimit = -1,
        listLimit = 0,
        maxTextCodePoints = scholarchain.core.SemanticSummary.MaxTextCodePoints + 1
      )
    )
    val e = RunSpec.errors(bad)
    Seq(
      "temporal.baselineWindow 'nowhere'",
      "yearly snapshots start 2020 > end 2019",
      "must not start with 'year-'",
      "summaries.windows 'missing'",
      "summaries.workLimit",
      "summaries.listLimit",
      "summaries.maxTextCodePoints"
    ).foreach(k => assert(e.exists(_.contains(k)), s"missing error about $k in $e"))
    assert(good.parameters("temporal.yearly-snapshots") == "2019-2019")
  }

  test("the committed local slice spec parses and validates") {
    val text = Files.readString(
      LocalSliceRun.repoRoot().resolve("modules/spark/src/test/resources/local-slice-spec.json")
    )
    val spec = upickle.default.read[RunSpec](text)
    assertEquals(RunSpec.errors(spec), Vector.empty)
    assertEquals(spec.windows.head.name, "all-years")
  }
