package scholarchain.spark

import org.apache.hadoop.fs.Path
import org.apache.spark.sql.{DataFrame, Row, SparkSession, functions as F}
import org.apache.spark.storage.StorageLevel
import scholarchain.core.{Json, LoadManifest, LoadTarget, RunManifest, RunManifestHash}

/**
 * Entry point of the Spark graph run (jobs 1 to 8), for an EMR step and for local runs.
 *
 * {{{
 *   spark-submit --class scholarchain.spark.SparkGraphJob <assembly jar> <spec-or-manifest.json>
 * }}}
 *
 * The single argument is either a [[RunSpec]] JSON file or a `_run-manifest.json` written by an
 * earlier run (its `spec` is reused, and the run fails unless the recomputed run ID equals the
 * recorded one, so a re-run proves its inputs are unchanged).
 *
 * The run:
 *   1. validates the spec, resolves the upstream manifests, hashes every input file, builds the
 *      core `RunManifest`, and derives the run ID (`RunId.derive`), with no clock involved;
 *   2. writes `<outputRoot>/run_id=<run ID>/_run-manifest.json` (spec, resolved inputs, core
 *      manifest, Spark settings) before any table;
 *   3. runs jobs 1 to 4, then jobs 5 to 8 ([[GraphMeasures]]: paths, communities, bridges, k-core),
 *      writing each table through [[TableWriter]] and reading it back; the researcher metrics table
 *      is written last, with component, community, bridge, and coreness merged in;
 *   4. checks invariants, validates a bounded sample of every contract table with the core
 *      validators, removes this attempt's checkpoint directory, and writes `_run-summary.json`
 *      (counts, distributions, invariant failures, checkpoint cleanup, the load decision, and the
 *      Spark job, stage, and shuffle statistics from [[RunStatistics]]);
 *   5. writes the `load-manifest-v3.1` load manifests ([[ExportJob]]) after the summary, and only
 *      when `invariantFailureCount` is 0. Otherwise it writes none and fails with
 *      [[RunNotLoadable]], so a run that hit an iteration cap (components, clusters, peeling) or
 *      failed any other invariant can never be loaded (Phase 11, ruling 3 and B03-1; this also
 *      covers B03b-2, pairs marked `DIFFERENT_COMPONENT` from non-converged component labels).
 *
 * Driver-side collection is limited to scalars and fixed-size summaries (counts, one row per
 * window, the cluster-size histogram, the bounded validation sample); each is marked where it
 * happens.
 */
object SparkGraphJob:

  final case class Outcome(runId: String, runRoot: String, summary: ujson.Obj)

  /** The per-logical-job stage DAGs of the run ([[RunStatistics]]), next to the summary. */
  val StageDagFile: String = "_spark-stage-dags.json"

  /** Directory of the saved `explain("formatted")` plans. */
  val PlanDir: String = "_plans"

  /**
   * The run summary, written after every table and before any load manifest: its presence marks a
   * completed run, and every load manifest on disk has one next to it.
   */
  val SummaryFile: String = "_run-summary.json"

  /**
   * The refusal of a run whose run directory already exists (review m6). The job never deletes,
   * replaces, or writes into existing run output, whether the earlier attempt completed or not, so
   * a concurrent or repeated attempt cannot destroy another attempt's files. Removing run output is
   * data destruction, which needs explicit human approval and an approved script (`CLAUDE.md`,
   * escalation policy), as for the Hadoop pipeline's output directories.
   */
  def existingRunMessage(runRoot: String, completed: Boolean): String =
    val state = if completed then "a completed run" else "an incomplete attempt (no run summary)"
    s"run directory $runRoot already exists ($state); the Spark graph job never deletes, " +
      "replaces, or writes into existing run output. Use a new output root (spec outputRoot, or " +
      "--output-root for LocalSliceRun) for a new run; removing existing run output is data " +
      "destruction and needs explicit human approval through an approved script."

  def main(args: Array[String]): Unit =
    if args.length != 1 then
      System.err.println("usage: SparkGraphJob <run-spec.json | _run-manifest.json>")
      sys.exit(2)
    val spark = SparkSession.builder().appName("scholarchain-spark-graph").getOrCreate()
    try
      val (spec, expected) = loadSpec(spark, args(0))
      val out              = run(spark, spec, expected)
      println(s"SPARK_GRAPH_RUN runId=${out.runId} root=${out.runRoot}")
    finally spark.stop()

  /** A spec file, or a written run manifest (`spec` plus the recorded `runId`). */
  def loadSpec(spark: SparkSession, path: String): (RunSpec, Option[String]) =
    val text = RunResolution.readText(path, spark.sparkContext.hadoopConfiguration)
    val js   = ujson.read(text)
    if js.obj.contains("spec") then
      (upickle.default.read[RunSpec](js("spec")), Some(js("runId").str))
    else (upickle.default.read[RunSpec](js), None)

  /** Summary sections, appended in order on the driver (single-threaded, local to one run). */
  private final class Summary:
    private val fields   = scala.collection.mutable.LinkedHashMap.empty[String, ujson.Value]
    private val failures = Vector.newBuilder[ujson.Value]
    private var failed   = 0
    def put(key: String, value: ujson.Value): Unit            = fields.update(key, value)
    def fail(code: String, count: Long, detail: String): Unit =
      if count != 0L then
        failed += 1
        failures += ujson.Obj("code" -> code, "count" -> count.toDouble, "detail" -> detail)

    /** The number of invariant failures recorded so far (`invariantFailureCount`). */
    def failureCount: Int   = failed
    def result(): ujson.Obj =
      val f = failures.result()
      ujson.Obj.from(
        fields.toSeq ++ Seq(
          "invariantFailures"     -> ujson.Arr.from(f),
          "invariantFailureCount" -> f.size
        )
      )

  private def num(n: Long): ujson.Value = ujson.Num(n.toDouble)

  def run(spark: SparkSession, spec: RunSpec, expectedRunId: Option[String] = None): Outcome =
    RunSpec.validated(spec).left.foreach(e => throw new IllegalArgumentException(e.mkString("; ")))
    // The jobs run with every window (configured plus yearly snapshots); the manifest keeps `spec`.
    val runSpec  = RunSpec.expanded(spec)
    val conf     = spark.sparkContext.hadoopConfiguration
    val resolved = RunResolution.resolve(spec, conf)
    require(
      resolved.decisionInputRunId == resolved.hadoopRunId,
      s"decisions were made for run ${resolved.decisionInputRunId}, not the Hadoop run ${resolved.hadoopRunId}"
    )
    val build    = BuildIdentity.current()
    val manifest = RunResolution.coreManifest(spec, resolved, build)
    val runId    = RunResolution.runId(manifest)
    expectedRunId.foreach { e =>
      require(
        e == runId,
        s"recomputed run ID $runId differs from the manifest's $e: inputs, config, or build changed"
      )
    }
    val runRoot  = s"${spec.outputRoot.stripSuffix("/")}/run_id=$runId"
    val rootPath = new Path(runRoot)
    val fs       = rootPath.getFileSystem(conf)
    // Review m6 (rulings-03): the job never deletes or replaces run output. An existing run
    // directory, complete or left by an incomplete attempt, refuses the run before anything is
    // written; a new run needs a new output root.
    if fs.exists(rootPath) then
      val completed = fs.exists(new Path(rootPath, SummaryFile))
      throw new IllegalStateException(existingRunMessage(runRoot, completed))

    spark.conf.set("spark.sql.shuffle.partitions", spec.shufflePartitions.toString)
    spark.conf.set("spark.sql.adaptive.enabled", spec.adaptiveExecution.toString)
    spark.conf.set("spark.sql.sources.partitionColumnTypeInference.enabled", "false")
    // Constraint propagation is off: the iterative loops build plans over checkpointed relations,
    // where Spark's union constraint rewriting failed on the slice ("key not found" on a union
    // attribute); it also keeps optimizer time flat as loop plans grow. Only filter inference from
    // constraints is lost; results are unchanged.
    spark.conf.set("spark.sql.constraintPropagation.enabled", "false")
    // Checkpoints (Phase 11, B03-12; carry-over m9). `setCheckpointDir` creates a fresh, randomly
    // named (UUID) subdirectory below `<checkpointDir>/<run ID>` on every call, so an earlier
    // attempt's checkpoint files are never reused or replaced. This attempt removes its own UUID
    // subdirectory, and only that, once nothing reads it: after the last Spark action on success,
    // and best effort when the run fails ([[Checkpoints.AttemptCleanup]]). The summary records the
    // directory and whether it was removed, so a directory left behind is listed for cleanup.
    val checkpoints =
      Checkpoints.forRun(spark, s"${spec.checkpointDir.stripSuffix("/")}/$runId")
    try execute(spark, spec, runSpec, resolved, build, manifest, runId, runRoot, checkpoints)
    finally checkpoints.bestEffort()

  /**
   * A run with at least one invariant failure: `_run-summary.json` was written (it lists every
   * failure), and no load manifest was written, so no loader can load the run (Phase 11, ruling 3
   * and B03-1). `outcome` is the run as written.
   */
  final class RunNotLoadable(val outcome: Outcome)
      extends IllegalStateException(
        s"run ${outcome.runId} has ${outcome.summary("invariantFailureCount").num.toLong} " +
          "invariant failure(s) (" +
          outcome.summary("invariantFailures").arr.map(_("code").str).mkString(", ") +
          s"); no load manifest was written; see ${outcome.runRoot}/$SummaryFile"
      )

  private def execute(
      spark: SparkSession,
      spec: RunSpec,
      runSpec: RunSpec,
      resolved: ResolvedInputs,
      build: BuildIdentity,
      manifest: RunManifest,
      runId: String,
      runRoot: String,
      checkpoints: Checkpoints.AttemptCleanup
  ): Outcome =
    val ctx = RunContext(
      runId,
      resolved.datasetSnapshot,
      SparkGraphVersions.recordPolicyVersion(spec.graphPolicyVersion, resolved.erPolicyVersion),
      runSpec
    )
    val writer = new TableWriter(spark, runRoot, spec.outputPartitions)
    writer.writeText(
      "_run-manifest.json",
      manifestJson(spec, resolved, build, manifest, runId, ctx, spark)
    )

    val stats   = RunStatistics.start(spark)
    val summary = new Summary
    val plans   = Vector.newBuilder[(String, String)]
    summary.put("schemaVersion", SparkGraphVersions.SummaryVersion)
    summary.put("runId", runId)
    summary.put("runRoot", runRoot)
    summary.put("recordPolicyVersion", ctx.recordPolicyVersion)
    summary.put("runManifestHash", RunManifestHash.compute(manifest))
    summary.put(
      "windows",
      ujson.Arr.from(
        runSpec.windows.map(w =>
          ujson.Obj(
            "name"      -> w.name,
            "startYear" -> w.startYear,
            "endYear"   -> w.endYear,
            "yearly"    -> spec.yearlyWindows.contains(w)
          )
        )
      )
    )
    RunStatistics.enter(spark, "inputs")
    val started                            = System.nanoTime()
    def timed[A](name: String)(f: => A): A =
      val t0 = System.nanoTime()
      val a  = f
      summary.put(s"durationMs.$name", num((System.nanoTime() - t0) / 1000000L))
      a

    val in     = InputTables.read(spark, spec.hadoopRunRoot, spec.decisionRoot)
    val inputs = InputTables(
      in.mentions.persist(StorageLevel.MEMORY_AND_DISK),
      in.authorPapers,
      in.mentionPairs,
      in.works.persist(StorageLevel.MEMORY_AND_DISK),
      in.venues,
      in.institutions,
      in.topics,
      in.topicLinks,
      in.researcherDecisions.persist(StorageLevel.MEMORY_AND_DISK),
      in.workDecisions.persist(StorageLevel.MEMORY_AND_DISK)
    )
    summary.put(
      "inputs",
      ujson.Obj(
        "authorMentions"      -> num(inputs.mentions.count()),
        "authorPapers"        -> num(inputs.authorPapers.count()),
        "mentionPairs"        -> num(inputs.mentionPairs.count()),
        "workRecords"         -> num(inputs.works.count()),
        "workTopicLinks"      -> num(inputs.topicLinks.count()),
        "researcherDecisions" -> num(inputs.researcherDecisions.count()),
        "workDecisions"       -> num(inputs.workDecisions.count())
      )
    )

    // ---- job 1 ---------------------------------------------------------------------------------
    RunStatistics.enter(spark, "job1")
    val tables                                  = Vector.newBuilder[TableWriter.Written]
    def keep(w: TableWriter.Written): DataFrame =
      tables += w
      w.frame
    val canonical = timed("job1Clustering") { CanonicalBuilder.build(inputs, ctx) }
    val (researchers, mentionRes, works, workRes, authored, teams, venues, institutions, topics) =
      timed("job1") {
        val r =
          keep(writer.write("canonical/researchers", canonical.researchers, Seq("researcherId")))
        val mr = keep(
          writer.write(
            "canonical/mention-resolution",
            canonical.mentionResolution,
            Seq("mentionId")
          )
        )
        val w  = keep(writer.write("canonical/works", canonical.works, Seq("workId")))
        val wr =
          keep(writer.write("canonical/work-resolution", canonical.workResolution, Seq("workId")))
        val a = keep(
          writer.write(
            "canonical/authored",
            canonical.authored,
            Seq("workId", "researcherId", "mentionId")
          )
        )
        val t = keep(writer.write("canonical/publication-teams", canonical.teams, Seq("workId")))
        val v = keep(writer.write("canonical/venues", canonical.venues, Seq("venueId")))
        val i =
          keep(writer.write("canonical/institutions", canonical.institutions, Seq("institutionId")))
        val tp = keep(writer.write("canonical/topics", canonical.topics, Seq("topicId")))
        (r, mr, w, wr, a, t, v, i, tp)
      }

    summary.put(
      "clustering",
      ujson.Obj(
        "researcherIterations" -> canonical.researcherIterations,
        "researcherConverged"  -> canonical.researcherConverged,
        "workIterations"       -> canonical.workIterations,
        "workConverged"        -> canonical.workConverged,
        "maxIterations"        -> spec.clusterMaxIterations,
        "violationPolicy"      -> spec.violationPolicy
      )
    )
    summary.fail(
      "RESEARCHER_CLUSTERS_NOT_CONVERGED",
      if canonical.researcherConverged then 0 else 1,
      "cluster cap reached"
    )
    summary.fail(
      "WORK_CLUSTERS_NOT_CONVERGED",
      if canonical.workConverged then 0 else 1,
      "cluster cap reached"
    )

    // Bounded: one row per distinct cluster size.
    val sizeHistogram = researchers
      .groupBy("clusterSize")
      .agg(F.count(F.lit(1)).as("researchers"))
      .orderBy("clusterSize")
      .collect()
      .map(r =>
        ujson.Obj(
          "clusterSize" -> r.getAs[Long]("clusterSize").toDouble,
          "researchers" -> r.getAs[Long]("researchers").toDouble
        )
      )
    // Bounded: one row per mention status.
    val statuses = mentionRes
      .groupBy("status")
      .agg(F.count(F.lit(1)).as("n"))
      .collect()
      .map(r => r.getAs[String]("status") -> num(r.getAs[Long]("n")))
      .sortBy(_._1)
    val unresolvedMerged =
      mentionRes.filter(F.col("unresolvedDecisions") > 0 && F.col("clusterSize") > 1).count()
    val idBasis = researchers
      .groupBy("idBasis")
      .agg(F.count(F.lit(1)).as("n"))
      .collect()
      .map(r => r.getAs[String]("idBasis") -> num(r.getAs[Long]("n")))
      .sortBy(_._1)
    summary.put(
      "researchers",
      ujson.Obj(
        "canonicalResearchers"        -> num(researchers.count()),
        "mergedClusters"              -> num(researchers.filter(F.col("clusterSize") > 1).count()),
        "mentionsInMergedClusters"    -> num(mentionRes.filter(F.col("clusterSize") > 1).count()),
        "clusterSizeHistogram"        -> ujson.Arr.from(sizeHistogram),
        "mentionStatus"               -> ujson.Obj.from(statuses),
        "unresolvedMentionsSingleton" -> num(
          mentionRes.filter(F.col("status") === "UNRESOLVED").count()
        ),
        "unresolvedMentionsMerged" -> num(unresolvedMerged),
        "neverComparedSingletons"  -> num(
          mentionRes.filter(F.col("status") === "NEVER_COMPARED").count()
        ),
        "idBasis"                    -> ujson.Obj.from(idBasis),
        "clustersWithMultipleOrcids" -> num(researchers.filter(F.col("multipleOrcids")).count()),
        "clustersSharingOrcid"       -> num(
          researchers.filter(F.col("orcidSharedWithOtherCluster")).count()
        )
      )
    )

    // Post-build integrity checks over the written tables.
    val danglingResearcher =
      authored.join(researchers.select("researcherId"), Seq("researcherId"), "left_anti")
    val danglingWork = authored.join(works.select("workId"), Seq("workId"), "left_anti")
    val collisions   =
      researchers.groupBy("researcherId").agg(F.count(F.lit(1)).as("n")).filter(F.col("n") > 1)
    val danglingVenue = works
      .filter(F.col("venueId").isNotNull)
      .join(venues.select("venueId"), Seq("venueId"), "left_anti")
    val postViolations = Violations
      .rows(
        danglingResearcher,
        F.lit("AUTHORED_DANGLING_RESEARCHER"),
        "AUTHORSHIP",
        F.col("workId"),
        F.col("researcherId"),
        F.col("mentionId"),
        Violations.none,
        Violations.none,
        Violations.none,
        "REPORTED"
      )
      .union(
        Violations.rows(
          danglingWork,
          F.lit("AUTHORED_DANGLING_WORK"),
          "AUTHORSHIP",
          F.col("workId"),
          F.col("researcherId"),
          F.col("mentionId"),
          Violations.none,
          Violations.none,
          Violations.none,
          "REPORTED"
        )
      )
      .union(
        Violations.rows(
          collisions,
          F.lit("RESEARCHER_ID_COLLISION"),
          "RESEARCHER",
          F.col("researcherId"),
          Violations.none,
          Violations.none,
          Violations.none,
          Violations.none,
          Violations.none,
          "REPORTED"
        )
      )
      .union(
        Violations.rows(
          danglingVenue,
          F.lit("WORK_DANGLING_VENUE"),
          "WORK",
          F.col("workId"),
          F.col("venueId"),
          Violations.none,
          Violations.none,
          Violations.none,
          Violations.none,
          "REPORTED"
        )
      )
    val danglingR      = danglingResearcher.count()
    val danglingW      = danglingWork.count()
    val collisionCount = collisions.count()
    summary.fail(
      "AUTHORED_DANGLING_RESEARCHER",
      danglingR,
      "AUTHORED rows whose researcher is not in the researcher table"
    )
    summary.fail(
      "AUTHORED_DANGLING_WORK",
      danglingW,
      "AUTHORED rows whose work is not in the work table"
    )
    summary.fail(
      "RESEARCHER_ID_COLLISION",
      collisionCount,
      "researcher IDs assigned to more than one cluster"
    )

    val worksWithoutYear    = works.filter(F.col("year").isNull).count()
    val worksWithoutAuthors = works.join(teams.select("workId"), Seq("workId"), "left_anti").count()
    summary.put(
      "works",
      ujson.Obj(
        "canonicalWorks"     -> num(works.count()),
        "mergedWorkClusters" -> num(
          workRes.filter(F.col("clusterSize") > 1).select("anchor").distinct().count()
        ),
        "multiRecordWorks"      -> num(works.filter(F.col("sourceRecordCount") > 1).count()),
        "worksWithoutYear"      -> num(worksWithoutYear),
        "worksWithYearConflict" -> num(works.filter(F.col("yearConflict")).count()),
        "worksWithoutAuthors"   -> num(worksWithoutAuthors),
        "danglingVenueRefs"     -> num(danglingVenue.count())
      )
    )

    // ---- job 2 ---------------------------------------------------------------------------------
    RunStatistics.enter(spark, "job2")
    val graph =
      CoauthorGraph.build(spark, inputs.mentionPairs, mentionRes, workRes, works, teams, ctx)
    val (pairWorks, edges) = timed("job2") {
      val pw = keep(
        writer.write(
          "graph/coauthor-pair-works",
          graph.pairWorks,
          Seq("researcherA", "researcherB", "workId")
        )
      )
      // Edges are aggregated from the written pair-work table, not from its lineage.
      val edgeFrame = CoauthorGraph.edges(spark, pw, ctx)
      plans += "job2-coauthor-edges" -> Plans.formatted(edgeFrame)
      val e = keep(
        writer.write(
          "graph/coauthor-edges",
          edgeFrame,
          Seq("researcherA", "researcherB"),
          Seq("windowName")
        )
      )
      (pw, e)
    }
    // Bounded: one row.
    val gs = graph.stats.collect().head
    // Bounded: one row per window.
    val edgeCounts = edges
      .groupBy("windowName")
      .agg(F.count(F.lit(1)).as("edges"), F.sum("jointPublicationCount").as("pairWorks"))
      .collect()
      .map(r =>
        r.getAs[String]("windowName") -> ujson.Obj(
          "edges"        -> num(r.getAs[Long]("edges")),
          "pairWorkRows" -> num(r.getAs[Long]("pairWorks"))
        )
      )
      .sortBy(_._1)
    summary.put(
      "graph",
      ujson.Obj(
        "mentionPairRows"            -> num(gs.getAs[Long]("mentionPairRows")),
        "unknownMentionPairs"        -> num(gs.getAs[Long]("unknownMentionPairs")),
        "unknownWorkPairs"           -> num(gs.getAs[Long]("unknownWorkPairs")),
        "selfPairsDropped"           -> num(gs.getAs[Long]("selfPairsDropped")),
        "mappedNonSelfPairRows"      -> num(gs.getAs[Long]("mappedNonSelfPairRows")),
        "logicalPairWorks"           -> num(pairWorks.count()),
        "teamExpansionOnlyPairWorks" -> num(
          pairWorks.filter(F.col("pairSource") === CoauthorGraph.TeamExpansion).count()
        ),
        "pairWorksWithoutYear" -> num(pairWorks.filter(F.col("year").isNull).count()),
        "edgesPerWindow"       -> ujson.Obj.from(edgeCounts)
      )
    )

    // ---- jobs 3 and 4 ----------------------------------------------------------------------------
    RunStatistics.enter(spark, "job3")
    val baseMetrics = timed("job3") {
      val m = CollaborationMetrics
        .build(spark, authored, teams, edges, ctx)
        .persist(StorageLevel.MEMORY_AND_DISK)
      m.count() // materialize once; jobs 3 and 4 both read it
      m
    }
    RunStatistics.enter(spark, "job4")
    val (comp, components) = timed("job4") {
      val c = ComponentAnalysis.build(baseMetrics, edges, ctx)
      plans += "job4-components" -> Plans.formatted(c.components)
      val w =
        keep(writer.write("graph/components", c.components, Seq("researcherId"), Seq("windowName")))
      (c, w)
    }
    summary.fail(
      "COMPONENTS_NOT_CONVERGED",
      if comp.converged then 0 else 1,
      "component cap reached"
    )

    // ---- jobs 5 to 8 ------------------------------------------------------------------------------
    val measures = GraphMeasures.run(spark, ctx, writer, components, edges)
    measures.tables.foreach(keep)
    measures.failures.foreach((code, n, detail) => summary.fail(code, n, detail))
    measures.sections.foreach((k, v) => summary.put(k, v))
    plans ++= measures.plans
    RunStatistics.enter(spark, "metricsMerge")
    val metrics = timed("metricsMerge") {
      keep(
        writer.write(
          "metrics/researcher-metrics",
          GraphMeasures.mergeMetrics(comp.metrics, measures),
          Seq("researcherId"),
          Seq("windowName")
        )
      )
    }
    RunStatistics.enter(spark, "checks")
    summary.fail(
      "METRICS_WITHOUT_COMMUNITY",
      metrics.filter(F.col("communityId").isNull).count(),
      "metrics rows without a community"
    )
    summary.fail(
      "METRICS_WITHOUT_CORENESS",
      metrics.filter(F.col("coreness").isNull).count(),
      "metrics rows without a coreness (peeling cap reached)"
    )
    summary.fail(
      "BRIDGE_NOT_EQUAL_PARTICIPATION",
      metrics
        .filter(
          !(F.col("bridge").isNull && F.col("participationCoefficient").isNull) &&
            !F.coalesce(
              F.col("bridge.value") === F.col("participationCoefficient"),
              F.lit(false)
            )
        )
        .count(),
      "ResearcherMetrics.bridge differs from the participation coefficient column"
    )

    val wNotT = metrics
      .filter(F.col("weightedDegree") =!= F.col("totalCoauthorOccurrences").cast("double"))
      .count()
    summary.fail(
      "WEIGHTED_DEGREE_NOT_EQUAL_TOTAL_OCCURRENCES",
      wNotT,
      "W_r != T_r: pair-works and teams disagree"
    )
    val active            = metrics.select("windowName", "researcherId")
    val inactiveEndpoints = edges
      .select(F.col("windowName"), F.col("researcherA").as("researcherId"))
      .union(edges.select(F.col("windowName"), F.col("researcherB").as("researcherId")))
      .distinct()
      .join(active, Seq("windowName", "researcherId"), "left_anti")
      .count()
    summary.fail(
      "EDGE_ENDPOINT_WITHOUT_METRICS",
      inactiveEndpoints,
      "edge endpoints with no dated work in the window"
    )
    summary.fail(
      "METRICS_WITHOUT_COMPONENT",
      metrics.filter(F.col("componentId").isNull).count(),
      "metrics rows without a component"
    )

    // Bounded: one row per window.
    val compSummary = comp.summary
      .collect()
      .map { r =>
        r.getAs[String]("windowName") -> ujson.Obj(
          "researchers"              -> num(r.getAs[Long]("researchers")),
          "components"               -> num(r.getAs[Long]("components")),
          "largestComponentSize"     -> num(r.getAs[Long]("largestComponentSize")),
          "largestComponentFraction" -> ujson.Num(r.getAs[Double]("largestComponentFraction")),
          "singletons"               -> num(r.getAs[Long]("singletons"))
        )
      }
      .sortBy(_._1)
    summary.put(
      "components",
      ujson.Obj(
        "iterations"    -> comp.iterations,
        "converged"     -> comp.converged,
        "maxIterations" -> spec.componentMaxIterations,
        "perWindow"     -> ujson.Obj.from(compSummary)
      )
    )
    summary.put("metricDistributions", distributions(metrics))

    val measureTable = (name: String) =>
      measures.tables.find(_.name == name).getOrElse(throw new IllegalStateException(name)).frame

    // ---- job 9: temporal analysis -------------------------------------------------------------------
    RunStatistics.enter(spark, "job9")
    val temporal = timed("job9") {
      val t = TemporalJob.run(spark, spec, ctx, writer, metrics)
      keep(t.comparisons)
      keep(t.deltas)
      summary.put("temporal", t.section)
      t.failures.foreach((code, n, detail) => summary.fail(code, n, detail))
      t
    }

    // ---- job 10: semantic summaries -----------------------------------------------------------------
    RunStatistics.enter(spark, "job10")
    val (canonicalLinks, linkStats) = Export.canonicalTopicLinks(inputs.topicLinks, workRes, topics)
    val workTopics                  =
      keep(writer.write("canonical/work-topics", canonicalLinks, Seq("workId", "topicId")))
    // Bounded: one row.
    val ls = linkStats.collect().head
    summary.put(
      "workTopicLinks",
      ujson.Obj(
        "inputLinks"          -> num(ls.getAs[Long]("links")),
        "unknownWork"         -> num(ls.getAs[Long]("unknownWork")),
        "unknownTopic"        -> num(ls.getAs[Long]("unknownTopic")),
        "canonicalWorkTopics" -> num(workTopics.count())
      )
    )
    val ((contractPaths, contractHops), pathExclusions) = Export.pathsWithExclusions(
      measureTable("paths/path-results"),
      measureTable("paths/path-hops"),
      ctx
    )
    val summaries = timed("job10") {
      val s = keep(
        writer.write(
          "semantic/summaries",
          SemanticSummaries.build(
            SemanticSummaries.Inputs(
              metrics,
              researchers,
              works,
              authored,
              teams,
              measureTable("communities/communities"),
              contractPaths,
              contractHops,
              venues,
              topics,
              workTopics
            ),
            spec.summaries,
            ctx
          ),
          Seq("summaryId")
        )
      )
      // Bounded: one row per summary kind.
      val byKind = s
        .groupBy("summaryKind")
        .agg(
          F.count(F.lit(1)).as("n"),
          F.max(F.length(F.col("text"))).as("maxCodePoints"),
          F.min(F.size(F.col("evidenceIds"))).as("minEvidence"),
          F.sum(
            F.when(F.length(F.col("text")) > spec.summaries.maxTextCodePoints, 1L).otherwise(0L)
          ).as("overCap")
        )
        .collect()
        .sortBy(_.getAs[String]("summaryKind"))
      summary.put(
        "semanticSummaries",
        ujson.Obj(
          "templates" -> ujson.Obj(
            "RESEARCHER_PROFILE" -> SemanticSummaries.ProfileTemplate,
            "COMMUNITY"          -> SemanticSummaries.CommunityTemplate,
            "COLLABORATION_PATH" -> SemanticSummaries.PathTemplate,
            "WORK"               -> SemanticSummaries.WorkTemplate,
            "TOPIC"              -> SemanticSummaries.TopicTemplate
          ),
          "maxTextCodePoints" -> spec.summaries.maxTextCodePoints,
          "byKind"            -> ujson.Obj.from(byKind.map { r =>
            r.getAs[String]("summaryKind") -> ujson.Obj(
              "summaries"      -> num(r.getAs[Long]("n")),
              "maxCodePoints"  -> r.getAs[Int]("maxCodePoints"),
              "minEvidenceIds" -> r.getAs[Int]("minEvidence")
            )
          })
        )
      )
      summary.fail(
        "SUMMARY_TEXT_OVER_CAP",
        byKind.map(_.getAs[Long]("overCap")).sum,
        s"summary texts above ${spec.summaries.maxTextCodePoints} code points"
      )
      summary.fail(
        "SUMMARY_WITHOUT_EVIDENCE",
        byKind.count(_.getAs[Int]("minEvidence") < 1).toLong,
        "summary kinds with a summary that cites no evidence"
      )
      s
    }

    // ---- job 11: export ------------------------------------------------------------------------------
    RunStatistics.enter(spark, "job11")
    val exportOut = timed("job11") {
      ExportJob.run(
        spark,
        ctx,
        s"$runRoot/${Export.ExportDir}",
        RunManifestHash.compute(manifest),
        Export.Sources(
          researchers = researchers,
          works = works,
          authored = authored,
          venues = venues,
          institutions = institutions,
          topics = topics,
          topicLinks = workTopics,
          edges = edges,
          metrics = metrics,
          components = components,
          communities = measureTable("communities/communities"),
          membership = measureTable("communities/membership"),
          crossEdges = measureTable("communities/cross-community-edges"),
          bridges = measureTable("bridges/researcher-bridges"),
          pathResults = measureTable("paths/path-results"),
          pathHops = measureTable("paths/path-hops"),
          summaries = summaries,
          temporalComparisons = temporal.comparisons.frame,
          temporalDeltas = temporal.deltas.frame
        ),
        pathExclusions
      )
    }
    plans ++= exportOut.plans
    exportOut.sections.foreach((k, v) => summary.put(k, v))
    exportOut.failures.foreach((code, n, detail) => summary.fail(code, n, detail))

    // ---- violations, contract sample, summary ------------------------------------------------------
    RunStatistics.enter(spark, "summary")
    val violations = keep(
      writer.write(
        "integrity-violations",
        canonical.violations.union(graph.violations).union(postViolations),
        Seq("violationType", "entityType", "subjectId", "relatedIdA", "relatedIdB", "candidateId")
      )
    )
    // Bounded: one row per violation type.
    val byType = violations
      .groupBy("violationType", "resolution")
      .agg(F.count(F.lit(1)).as("n"))
      .collect()
      .map(r =>
        s"${r.getAs[String]("violationType")}/${r.getAs[String]("resolution")}" -> num(
          r.getAs[Long]("n")
        )
      )
      .sortBy(_._1)
    summary.put("violations", ujson.Obj.from(byType))

    val written = tables.result()
    val keys    = Map(
      "canonical/researchers"       -> Seq("researcherId"),
      "canonical/authored"          -> Seq("workId", "researcherId", "mentionId"),
      "canonical/publication-teams" -> Seq("workId"),
      "canonical/venues"            -> Seq("venueId"),
      "canonical/institutions"      -> Seq("institutionId"),
      "canonical/topics"            -> Seq("topicId"),
      "graph/coauthor-edges"        -> Seq("windowName", "researcherA", "researcherB"),
      "metrics/researcher-metrics"  -> Seq("windowName", "researcherId")
    )
    val contract = ContractRows.validators.toSeq.sortBy(_._1).map { (name, validate) =>
      val table = written.find(_.name == name).getOrElse(throw new IllegalStateException(name))
      val (rows, errors) =
        ContractRows.sample(table.frame, keys(name), spec.validationSampleSize, validate)
      summary.fail(s"CONTRACT_INVALID:$name", errors.size.toLong, errors.take(5).mkString(" | "))
      name -> ujson.Obj("sampled" -> rows, "errors" -> errors.size)
    }
    summary.put("contractValidation", ujson.Obj.from(contract))
    summary.put(
      "tables",
      ujson.Arr.from(
        written.map(w =>
          ujson.Obj(
            "name"           -> w.name,
            "path"           -> w.path,
            "rows"           -> num(w.rows),
            "files"          -> w.files,
            "readPartitions" -> w.frame.javaRDD.getNumPartitions
          )
        )
      )
    )
    summary.put("durationMs.total", num((System.nanoTime() - started) / 1000000L))
    // After the last Spark action of the run.
    val (sparkTotals, stageDags) = stats.stop(spec.listenerDrainTimeoutMs)
    summary.put("sparkStatistics", sparkTotals)
    writer.writeText(StageDagFile, ujson.write(stageDags, indent = 2))
    val planFiles = plans.result().map { (name, text) =>
      writer.writeText(s"$PlanDir/$name.txt", text)
      name -> ujson.Str(s"$PlanDir/$name.txt")
    }
    summary.put("physicalPlans", ujson.Obj.from(planFiles))
    // No Spark action follows, so nothing reads the checkpoints any more (B03-12).
    summary.put("checkpoints", checkpoints.remove().json)
    // Ruling 3 (B03-1): the summary is written before any load manifest, and the manifests only
    // when the run has no invariant failure; otherwise the run fails with no manifest on disk.
    val loadable = summary.failureCount == 0
    summary.put(
      "load",
      ujson.Obj(
        "loadable"              -> loadable,
        "manifestSchemaVersion" -> LoadManifest.V3_1,
        "manifests"             -> ujson.Arr.from(
          if loadable then exportOut.manifests.map(p => ujson.Str(s"${Export.ExportDir}/${p.path}"))
          else Vector.empty
        ),
        "rule" -> ("load manifests are written after this summary, and only when " +
          "invariantFailureCount is 0")
      )
    )
    val result = summary.result()
    writer.writeText(SummaryFile, ujson.write(result, indent = 2))
    val manifestFiles =
      if loadable then
        ExportJob.writeManifests(
          spark,
          s"$runRoot/${Export.ExportDir}",
          spec.outputPartitions,
          exportOut.manifests
        )
      else Vector.empty
    require(
      manifestFiles.size == (if loadable then LoadTarget.all.size else 0),
      s"wrote ${manifestFiles.size} load manifests"
    )
    Seq(
      inputs.mentions,
      inputs.works,
      inputs.researcherDecisions,
      inputs.workDecisions,
      baseMetrics
    ).foreach(_.unpersist())
    val outcome = Outcome(runId, runRoot, result)
    if !loadable then throw new RunNotLoadable(outcome)
    outcome

  /** Exact min, median, p90, p99, and max of `P_r`, `C_r`, and `M_r` per window (one row each). */
  def distributions(metrics: DataFrame): ujson.Obj =
    val measures = Seq(
      "publicationCount"           -> "P_r",
      "distinctCoauthorCount"      -> "C_r",
      "maximumCoauthorsOnOnePaper" -> "M_r"
    )
    val aggs = measures.flatMap { (c, label) =>
      Seq(
        F.min(c).cast("double").as(s"${label}_min"),
        F.expr(s"percentile($c, array(0.5, 0.9, 0.99))").as(s"${label}_p"),
        F.max(c).cast("double").as(s"${label}_max")
      )
    }
    // Bounded: one row per window.
    val rows = metrics.groupBy("windowName").agg(aggs.head, aggs.tail*).collect()
    ujson.Obj.from(
      rows
        .map { r =>
          r.getAs[String]("windowName") -> ujson.Obj.from(measures.map { (_, label) =>
            val p = r.getAs[scala.collection.Seq[Double]](s"${label}_p")
            label -> ujson.Obj(
              "min"    -> r.getAs[Double](s"${label}_min"),
              "median" -> p(0),
              "p90"    -> p(1),
              "p99"    -> p(2),
              "max"    -> r.getAs[Double](s"${label}_max")
            )
          })
        }
        .sortBy(_._1)
    )

  private def manifestJson(
      spec: RunSpec,
      resolved: ResolvedInputs,
      build: BuildIdentity,
      manifest: RunManifest,
      runId: String,
      ctx: RunContext,
      spark: SparkSession
  ): String =
    val js = ujson.Obj(
      "schemaVersion"       -> SparkGraphVersions.ManifestVersion,
      "runId"               -> runId,
      "codeVersion"         -> SparkGraphVersions.CodeVersion,
      "recordPolicyVersion" -> ctx.recordPolicyVersion,
      "spec"                -> upickle.default.writeJs(spec),
      "resolved"            -> ujson.Obj(
        "hadoopRunId"            -> resolved.hadoopRunId,
        "datasetSnapshot"        -> resolved.datasetSnapshot,
        "erPolicyVersion"        -> resolved.erPolicyVersion,
        "decisionInputRunId"     -> resolved.decisionInputRunId,
        "decisionManifestSha256" -> resolved.decisionManifestSha256,
        "hadoopManifestSha256"   -> resolved.hadoopManifestSha256,
        "inputFiles"             -> ujson.Arr.from(
          resolved.files.map(f =>
            ujson.Obj(
              "root"   -> f.root,
              "path"   -> f.path,
              "bytes"  -> f.bytes.toDouble,
              "sha256" -> s"sha256:${f.sha256}"
            )
          )
        )
      ),
      "build" -> ujson.Obj(
        "gitCommit" -> build.gitCommit,
        "gitDirty"  -> build.gitDirty,
        "source"    -> build.source
      ),
      "spark" -> ujson.Obj(
        "version"           -> spark.version,
        "master"            -> spark.sparkContext.master,
        "shufflePartitions" -> spec.shufflePartitions,
        "outputPartitions"  -> spec.outputPartitions,
        "adaptiveExecution" -> spec.adaptiveExecution,
        "checkpointDir"     -> s"${spec.checkpointDir.stripSuffix("/")}/$runId"
      ),
      "manifest" -> ujson.read(Json.encode(manifest))
    )
    ujson.write(js, indent = 2)
