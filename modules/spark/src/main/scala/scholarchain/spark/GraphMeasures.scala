package scholarchain.spark

import org.apache.spark.sql.{Column, DataFrame, Row, SparkSession, functions as F}
import org.apache.spark.sql.expressions.Window

/**
 * Jobs 5 to 8 of one run, per window: benchmark paths and path-length estimates ([[PathAnalysis]]),
 * communities ([[CommunityDetection]]), bridge measures ([[BridgeMeasures]]), and coreness
 * ([[Coreness]]). Every output table carries `windowName` (its partition column) and the window
 * bounds `window`, a schema version, and derived provenance.
 *
 * Tables written (all partitioned by `windowName` except the benchmark-pair list):
 *
 * | table                               | one row per                                                        |
 * |:------------------------------------|:-------------------------------------------------------------------|
 * | `paths/benchmark-pairs`             | benchmark pair (with selection reason, selection window, seed)     |
 * | `paths/path-results`                | benchmark pair and window                                          |
 * | `paths/path-hops`                   | hop of a found path (edge ID, supporting works, pair-work pointer) |
 * | `paths/component-path-estimates`    | estimated component                                                |
 * | `communities/membership`            | researcher (community ID and size)                                 |
 * | `communities/communities`           | community (size, internal edges, degree sums)                      |
 * | `communities/cross-community-edges` | edge whose endpoints are in different communities                  |
 * | `bridges/researcher-bridges`        | researcher (cross-community degree, participation, ...)            |
 * | `kcore/coreness`                    | researcher (coreness, degree)                                      |
 *
 * Inputs are the written (read-back) job 4 component table and job 2 edge table, so the lineage of
 * jobs 5 to 8 starts at Parquet files. Driver-side collection is limited to bounded summaries, each
 * marked where it happens.
 */
object GraphMeasures:

  val BenchmarkPairVersion: String = "benchmark-pair-v1"
  val PathResultVersion: String    = "benchmark-path-result-v1"
  val PathHopVersion: String       = "benchmark-path-hop-v1"
  val PathEstimateVersion: String  = "component-path-estimate-v1"
  val MembershipVersion: String    = "community-membership-v1"
  val CommunityVersion: String     = "community-v1"
  val CrossEdgeVersion: String     = "cross-community-edge-v1"
  val BridgeVersion: String        = "researcher-bridge-v1"
  val CorenessVersion: String      = "researcher-coreness-v1"

  /**
   * @param tables
   *   every table written by jobs 5 to 8
   * @param sections
   *   run-summary sections
   * @param failures
   *   invariant failures `(code, count, detail)`; zero counts are dropped by the summary
   */
  final case class Output(
      tables: Vector[TableWriter.Written],
      sections: Vector[(String, ujson.Value)],
      failures: Vector[(String, Long, String)],
      membership: DataFrame,
      bridges: DataFrame,
      coreness: DataFrame,
      lpa: CommunityDetection.LpaResult,
      plans: Vector[(String, String)]
  )

  private def num(n: Long): ujson.Value = ujson.Num(n.toDouble)

  private def opt(r: Row, f: String): ujson.Value =
    val i = r.fieldIndex(f)
    if r.isNullAt(i) then ujson.Null
    else
      r.get(i) match
        case n: java.lang.Number        => ujson.Num(n.doubleValue)
        case b: java.lang.Boolean       => ujson.Bool(b)
        case s: scala.collection.Seq[?] => ujson.Arr.from(s.map(x => ujson.Str(String.valueOf(x))))
        case other                      => ujson.Str(String.valueOf(other))

  /**
   * Exact count, null count, min, median, p90, p99, and max of each column, per window. Bounded:
   * one row per window.
   */
  def quantiles(df: DataFrame, cols: Seq[String]): ujson.Obj =
    val aggs = cols.flatMap { c =>
      val d = F.col(c).cast("double")
      Seq(
        F.count(F.col(c)).as(s"${c}__n"),
        F.sum(F.when(F.col(c).isNull, 1L).otherwise(0L)).as(s"${c}__nulls"),
        F.min(d).as(s"${c}__min"),
        F.expr(s"percentile(cast($c as double), array(0.5, 0.9, 0.99))").as(s"${c}__p"),
        F.max(d).as(s"${c}__max")
      )
    }
    // Bounded: one row per window.
    val rows = df.groupBy("windowName").agg(aggs.head, aggs.tail*).collect()
    ujson.Obj.from(
      rows.toSeq
        .map { r =>
          r.getAs[String]("windowName") -> ujson.Obj.from(cols.map { c =>
            val p                       = Option(r.getAs[scala.collection.Seq[Any]](s"${c}__p"))
            def at(i: Int): ujson.Value =
              p.flatMap(s => Option(s(i)))
                .fold(ujson.Null: ujson.Value)(x => ujson.Num(x.asInstanceOf[Number].doubleValue))
            c -> ujson.Obj(
              "count"  -> num(r.getAs[Long](s"${c}__n")),
              "nulls"  -> num(r.getAs[Long](s"${c}__nulls")),
              "min"    -> opt(r, s"${c}__min"),
              "median" -> at(0),
              "p90"    -> at(1),
              "p99"    -> at(2),
              "max"    -> opt(r, s"${c}__max")
            )
          })
        }
        .sortBy(_._1)
    )

  /** Rows of `df` matching each named condition, in one aggregation (bounded: one row). */
  def counts(df: DataFrame, conds: (String, Column)*): Map[String, Long] =
    val aggs = conds.map((n, c) => F.sum(F.when(c, 1L).otherwise(0L)).as(n))
    val r    = df.agg(aggs.head, aggs.tail*).collect().head
    conds.map((n, _) => n -> (if r.isNullAt(r.fieldIndex(n)) then 0L else r.getAs[Long](n))).toMap

  def run(
      spark: SparkSession,
      ctx: RunContext,
      writer: TableWriter,
      components: DataFrame,
      edges: DataFrame
  ): Output =
    val spec      = ctx.spec
    val ckpt      = spec.checkpointInterval
    val windowsDf = CoauthorGraph.windows(spark, spec)
    val tables    = Vector.newBuilder[TableWriter.Written]
    val sections  = Vector.newBuilder[(String, ujson.Value)]
    val failures  = Vector.newBuilder[(String, Long, String)]
    def fail(code: String, count: Long, detail: String): Unit = failures += ((code, count, detail))
    def timed[A](name: String)(f: => A): A                    =
      RunStatistics.enter(spark, name)
      val t0 = System.nanoTime()
      val a  = f
      sections += s"durationMs.$name" -> num((System.nanoTime() - t0) / 1000000L)
      a
    def writeW(
        name: String,
        df: DataFrame,
        sortBy: Seq[String],
        partitionBy: Seq[String] = Seq("windowName")
    ): TableWriter.Written =
      val w = writer.write(name, df, sortBy, partitionBy)
      tables += w
      w
    def write(
        name: String,
        df: DataFrame,
        sortBy: Seq[String],
        partitionBy: Seq[String] = Seq("windowName")
    ): DataFrame = writeW(name, df, sortBy, partitionBy).frame

    /** Add `window` bounds, `schemaVersion`, and derived provenance to a windowed table. */
    def decorate(df: DataFrame, version: String, recordId: Column): DataFrame =
      df.withColumn("__record", recordId)
        .join(F.broadcast(windowsDf), Seq("windowName"))
        .withColumn("window", F.struct(F.col("startYear"), F.col("endYear")))
        .withColumn("schemaVersion", F.lit(version))
        .withColumn("provenance", ctx.derivedProvenance(F.col("__record"), version))
        .drop("startYear", "endYear", "__record")
    def rid(prefix: String, parts: Column*): Column =
      F.concat((F.lit(prefix) +: parts.flatMap(p => Seq(F.lit("/"), p)))*)

    val vertices = components.select("windowName", "researcherId", "componentId")
    val evEdges  = edges.select(
      F.col("windowName"),
      F.col("researcherA"),
      F.col("researcherB"),
      F.col("edgeId"),
      F.col("jointPublicationCount"),
      F.col("representativeWorkIds"),
      F.col("weight"),
      F.col("provenance.sourceRecordId").as("pairWorkPointer")
    )

    // ---- job 5: paths ---------------------------------------------------------------------------
    val p = spec.paths
    timed("job5") {
      val pairsW = writeW(
        "paths/benchmark-pairs",
        PathAnalysis
          .selectBenchmarks(spark, vertices, p)
          .withColumn("selectionWindow", F.lit(p.selectionWindow))
          .withColumn("seed", F.lit(p.seed))
          .withColumn("schemaVersion", F.lit(BenchmarkPairVersion))
          .withColumn(
            "provenance",
            ctx.derivedProvenance(rid("benchmark-pairs", F.col("pairId")), BenchmarkPairVersion)
          ),
        Seq("pairId"),
        Nil
      )
      val pairs = pairsW.frame
      val paths = PathAnalysis.shortestPaths(
        windowsDf.select("windowName"),
        vertices,
        evEdges,
        pairs.select("pairId", "selectionReason", "sourceResearcherId", "targetResearcherId"),
        p.maxDepth,
        p.frontierCap,
        ckpt
      )
      val results = write(
        "paths/path-results",
        decorate(
          paths.results,
          PathResultVersion,
          rid("path-results", F.col("windowName"), F.col("pairId"))
        ),
        Seq("pairId")
      )
      val hops = write(
        "paths/path-hops",
        decorate(
          paths.hops,
          PathHopVersion,
          rid("path-hops", F.col("windowName"), F.col("pairId"), F.col("hopIndex").cast("string"))
        ),
        Seq("pairId", "hopIndex")
      )
      paths.release() // both tables are written and read back from Parquet
      val est       = PathAnalysis.estimate(vertices, evEdges, p, ckpt)
      val estimates = write(
        "paths/component-path-estimates",
        decorate(
          est.estimates,
          PathEstimateVersion,
          rid("component-path-estimates", F.col("windowName"), F.col("componentId"))
        ),
        Seq("componentId")
      )
      est.release()

      // Bounded: one row per benchmark pair and window.
      val perPair = results
        .orderBy("windowName", "pairId")
        .collect()
        .map(r =>
          ujson.Obj(
            "window"          -> r.getAs[String]("windowName"),
            "pairId"          -> r.getAs[String]("pairId"),
            "selectionReason" -> r.getAs[String]("selectionReason"),
            "source"          -> r.getAs[String]("sourceResearcherId"),
            "target"          -> r.getAs[String]("targetResearcherId"),
            "status"          -> r.getAs[String]("status"),
            "boundReason"     -> opt(r, "boundReason"),
            "pathLength"      -> opt(r, "pathLength"),
            "searchDepth"     -> opt(r, "searchDepth"),
            "path"            -> opt(r, "pathResearcherIds")
          )
        )
      // Bounded: one row per estimated component.
      val perComponent = estimates
        .orderBy(F.col("windowName"), F.desc("componentSize"), F.col("componentId"))
        .collect()
        .map(r =>
          ujson.Obj(
            "window"              -> r.getAs[String]("windowName"),
            "componentId"         -> r.getAs[String]("componentId"),
            "componentSize"       -> num(r.getAs[Long]("componentSize")),
            "sources"             -> num(r.getAs[Long]("sources")),
            "reachedPairs"        -> num(r.getAs[Long]("reachedPairs")),
            "unreachedPairs"      -> num(r.getAs[Long]("unreachedPairs")),
            "averagePathLength"   -> opt(r, "averagePathLength"),
            "effectiveDiameter"   -> opt(r, "effectiveDiameter"),
            "maxObservedDistance" -> opt(r, "maxObservedDistance"),
            "exact"               -> r.getAs[Boolean]("exact")
          )
        )
      sections += "paths" -> ujson.Obj(
        "benchmarkPairs"         -> num(pairsW.rows),
        "bfsRounds"              -> paths.bfsRounds,
        "maxDepth"               -> p.maxDepth,
        "frontierCap"            -> num(p.frontierCap),
        "selectionWindow"        -> p.selectionWindow,
        "seed"                   -> num(p.seed),
        "results"                -> ujson.Arr.from(perPair),
        "estimatorBfsRounds"     -> est.bfsRounds,
        "estimatorSources"       -> p.estimatorSourcesPerComponent,
        "estimatorMaxDepth"      -> p.estimatorMaxDepth,
        "componentPathEstimates" -> ujson.Arr.from(perComponent)
      )
      val rc = counts(
        results,
        "exhausted" -> (F.col("status") === PathAnalysis.NoPath),
        "mismatch"  -> (F.col("status") === PathAnalysis.Found &&
          (F.size(F.col("pathResearcherIds")) =!= F.col("pathLength") + 1 ||
            F.size(F.col("hopEdgeIds")) =!= F.col("pathLength")))
      )
      fail(
        "PATH_SEARCH_EXHAUSTED_IN_COMPONENT",
        rc("exhausted"),
        "a BFS exhausted a component without reaching a target in the same component"
      )
      fail(
        "PATH_HOP_WITHOUT_EDGE",
        hops.filter(F.col("edgeId").isNull).count(),
        "a path hop with no coauthor edge in its window"
      )
      fail(
        "PATH_LENGTH_MISMATCH",
        rc("mismatch"),
        "found paths whose vertex or hop list disagrees with the path length"
      )
    }

    // ---- job 6: communities ---------------------------------------------------------------------
    val plans                 = Vector.newBuilder[(String, String)]
    var lpaResult             = Option.empty[CommunityDetection.LpaResult]
    val membership: DataFrame = timed("job6") {
      val comm = CommunityDetection.build(
        vertices.select("windowName", "researcherId"),
        evEdges,
        spec.communities,
        ckpt
      )
      lpaResult = Some(comm.lpa)
      plans += "job6-community-membership" -> Plans.formatted(comm.membership)
      val m = writeW(
        "communities/membership",
        decorate(
          comm.membership,
          MembershipVersion,
          rid("community-membership", F.col("windowName"), F.col("researcherId"))
        ),
        Seq("researcherId")
      )
      val params = CommunityDetection.parameters(spec.communities).toSeq.sortBy(_._1)
      // Review m1: convergence, rounds used, and the stop reason are per window, looked up from a
      // literal map keyed by window name (one entry per window; the driver holds them already).
      val convergence = CommunityDetection.windowConvergence(comm.lpa).toSeq.sortBy(_._1)
      def strMap(kv: Seq[(String, String)]): Column =
        F.map(kv.flatMap((k, v) => Seq(F.lit(k), F.lit(v)))*)
      def byWindow(values: Seq[(String, Column)], tpe: String): Column =
        if values.isEmpty then F.lit(null).cast(tpe)
        else
          F.element_at(F.map(values.flatMap((w, v) => Seq(F.lit(w), v))*), F.col("windowName"))
            .cast(tpe)
      val cs = write(
        "communities/communities",
        decorate(
          comm.communities
            .withColumn("algorithm", F.lit(CommunityDetection.AlgorithmName))
            .withColumn(
              "algorithmParameters",
              F.map_concat(
                strMap(params),
                byWindow(
                  convergence.map((w, c) => w -> strMap(c.parameters.toSeq.sortBy(_._1))),
                  "map<string,string>"
                )
              )
            )
            .withColumn(
              "iterations",
              byWindow(convergence.map((w, c) => w -> F.lit(c.iterations)), "int")
            )
            .withColumn(
              "converged",
              byWindow(convergence.map((w, c) => w -> F.lit(c.converged)), "boolean")
            ),
          CommunityVersion,
          rid("communities", F.col("windowName"), F.col("communityId"))
        ),
        Seq("communityId")
      )
      val cross = writeW(
        "communities/cross-community-edges",
        decorate(
          comm.crossEdges,
          CrossEdgeVersion,
          rid("cross-community-edges", F.col("windowName"), F.col("edgeId"))
        ),
        Seq("edgeId")
      )
      // Bounded: at most 10 rows per window.
      val top = cs
        .withColumn(
          "rank",
          F.row_number()
            .over(
              Window
                .partitionBy("windowName")
                .orderBy(F.desc("communitySize"), F.asc("communityId"))
            )
        )
        .filter(F.col("rank") <= 10)
        .collect()
        .groupBy(_.getAs[String]("windowName"))
        .view
        .mapValues(rs =>
          ujson.Arr.from(
            rs.sortBy(_.getAs[Int]("rank"))
              .map(r =>
                ujson.Obj(
                  "communityId"   -> r.getAs[String]("communityId"),
                  "communitySize" -> num(r.getAs[Long]("communitySize"))
                )
              )
          )
        )
        .toMap
      val sizes = quantiles(cs, Seq("communitySize"))
      // Bounded: one row per window.
      val perWindow = comm.quality
        .collect()
        .map { r =>
          val w                 = r.getAs[String]("windowName")
          val (n, unstable, fr) = comm.lpa.lastRound.getOrElse(w, (0L, 0L, 0.0))
          def round(m: Map[String, Int]): ujson.Value =
            m.get(w).fold(ujson.Null: ujson.Value)(i => ujson.Num(i.toDouble))
          val c = convergence.toMap.get(w)
          w -> ujson.Obj(
            "stopReason"  -> c.fold(ujson.Null: ujson.Value)(x => ujson.Str(x.stopReason)),
            "converged"   -> c.fold(ujson.Null: ujson.Value)(x => ujson.Bool(x.converged)),
            "iterations"  -> c.fold(ujson.Null: ujson.Value)(x => ujson.Num(x.iterations.toDouble)),
            "communities" -> num(r.getAs[Long]("communities")),
            "crossCommunityEdges"       -> num(r.getAs[Long]("crossCommunityEdges")),
            "modularity"                -> opt(r, "modularity"),
            "unweightedModularity"      -> opt(r, "unweightedModularity"),
            "researchers"               -> num(n),
            "finalUnstable"             -> num(unstable),
            "finalUnstableFraction"     -> fr,
            "lastAppliedRoundChanged"   -> num(comm.lpa.lastApplied.getOrElse(w, 0L)),
            "windowStoppedAtFixedPoint" -> (unstable == 0L),
            "fixedPointRound"           -> round(comm.lpa.fixedPointRound),
            "stopRuleSinceRound"        -> round(comm.lpa.stopRuleSinceRound),
            "sizeDistribution"          -> sizes.value.getOrElse(w, ujson.Null),
            "top10"                     -> top.getOrElse(w, ujson.Arr())
          )
        }
        .sortBy(_._1)
      sections += "communities" -> ujson.Obj(
        "method" ->
          ("weighted label propagation (round 1 synchronous, then a seeded independent set of " +
            "unstable vertices per round; ties: current label, then smallest label)"),
        "algorithm" -> CommunityDetection.AlgorithmName,
        // Loop level: every evaluated round, and whether the stop rule (not the cap) ended the
        // loop. The per-window `converged` (fixed point only) is in `perWindow` and the records.
        "iterations"             -> comm.lpa.iterations,
        "converged"              -> comm.lpa.converged,
        "maxIterations"          -> spec.communities.maxIterations,
        "minChangeFraction"      -> spec.communities.minChangeFraction,
        "seed"                   -> num(spec.communities.seed),
        "crossCommunityEdgeRows" -> num(cross.rows),
        "perWindow"              -> ujson.Obj.from(perWindow)
      )
      fail(
        "COMMUNITIES_NOT_CONVERGED",
        if comm.lpa.converged then 0L else 1L,
        "label propagation stopped by the iteration cap"
      )
      comm.release() // tables written and the quality figures collected
      val mc = counts(
        vertices
          .select(F.col("windowName"), F.col("researcherId"), F.lit(true).as("isVertex"))
          .join(
            m.frame.select(F.col("windowName"), F.col("researcherId"), F.lit(true).as("isMember")),
            Seq("windowName", "researcherId"),
            "full_outer"
          ),
        "missing" -> F.col("isMember").isNull,
        "extra"   -> F.col("isVertex").isNull
      )
      val (missing, extra) = (mc("missing"), mc("extra"))
      fail(
        "COMMUNITY_MEMBERSHIP_MISMATCH",
        missing + extra,
        s"vertices without a community: $missing; memberships without a vertex: $extra"
      )
      m.frame
    }

    // ---- job 7: bridges -------------------------------------------------------------------------
    val bridges = timed("job7") {
      val b = writeW(
        "bridges/researcher-bridges",
        decorate(
          BridgeMeasures.build(membership, evEdges),
          BridgeVersion,
          rid("researcher-bridges", F.col("windowName"), F.col("researcherId"))
        ),
        Seq("researcherId")
      )
      sections += "bridges" -> ujson.Obj(
        "metricField"   -> s"ResearcherMetrics.bridge = ${BridgeMeasures.BridgeName} (unweighted)",
        "distributions" -> quantiles(
          b.frame,
          Seq(
            "participationCoefficient",
            "weightedParticipationCoefficient",
            "distinctNeighbourCommunities",
            "crossCommunityDegree"
          )
        )
      )
      val bc = counts(
        b.frame,
        "range" -> (F.col("participationCoefficient") < 0.0 ||
          F.col("participationCoefficient") > 1.0 ||
          F.col("weightedParticipationCoefficient") < 0.0 ||
          F.col("weightedParticipationCoefficient") > 1.0),
        "nulls" -> (F.col("participationCoefficient").isNull =!= (F.col("degree") === 0L))
      )
      fail("PARTICIPATION_OUT_OF_RANGE", bc("range"), "participation coefficients outside [0, 1]")
      fail(
        "PARTICIPATION_NULL_WITH_EDGES",
        bc("nulls"),
        "participation must be null exactly when the degree is 0"
      )
      b.frame
    }

    // ---- job 8: coreness ------------------------------------------------------------------------
    val coreness = timed("job8") {
      val core = Coreness.run(
        spark,
        vertices.select(F.col("windowName").as("grp"), F.col("researcherId").as("id")),
        evEdges.select(
          F.col("windowName").as("grp"),
          F.col("researcherA").as("src"),
          F.col("researcherB").as("dst")
        ),
        spec.corenessMaxIterations
      )
      val c = write(
        "kcore/coreness",
        decorate(
          core.coreness.select(
            F.col("grp").as("windowName"),
            F.col("id").as("researcherId"),
            F.col("coreness"),
            F.col("degree")
          ),
          CorenessVersion,
          rid("researcher-coreness", F.col("windowName"), F.col("researcherId"))
        ),
        Seq("researcherId")
      )
      // Bounded: one row per distinct coreness value and window.
      val histogram = c
        .groupBy("windowName", "coreness")
        .agg(F.count(F.lit(1)).as("researchers"))
        .orderBy("windowName", "coreness")
        .collect()
        .groupBy(_.getAs[String]("windowName"))
      val perWindow = histogram.toSeq.sortBy(_._1).map { (w, rs) =>
        val dated = rs.filterNot(_.isNullAt(1))
        val top   = if dated.isEmpty then None else Some(dated.maxBy(_.getAs[Int]("coreness")))
        w -> ujson.Obj(
          "histogram" -> ujson.Arr.from(
            rs.map(r =>
              ujson.Obj(
                "coreness"    -> opt(r, "coreness"),
                "researchers" -> num(r.getAs[Long]("researchers"))
              )
            )
          ),
          "maxCoreness" -> top
            .fold(ujson.Null: ujson.Value)(r => ujson.Num(r.getAs[Int]("coreness").toDouble)),
          "maxCoreSize" -> top.fold(ujson.Null: ujson.Value)(r => num(r.getAs[Long]("researchers")))
        )
      }
      sections += "coreness" -> ujson.Obj(
        "method" -> "batch peeling (remove degree <= k, assign k; k jumps to the minimum degree)",
        "rounds" -> core.rounds,
        "converged"     -> core.converged,
        "maxIterations" -> spec.corenessMaxIterations,
        "perWindow"     -> ujson.Obj.from(perWindow)
      )
      fail(
        "CORENESS_NOT_CONVERGED",
        if core.converged then 0L else 1L,
        "peeling cap reached"
      )
      val cc = counts(
        c.select("windowName", "researcherId", "degree", "coreness")
          .join(
            bridges.select(F.col("windowName"), F.col("researcherId"), F.col("degree").as("bd")),
            Seq("windowName", "researcherId"),
            "full_outer"
          ),
        "exceeds" -> (F.col("coreness") > F.col("degree")),
        "differs" -> !F.coalesce(F.col("degree") === F.col("bd"), F.lit(false))
      )
      fail("CORENESS_EXCEEDS_DEGREE", cc("exceeds"), "coreness above the vertex degree")
      fail(
        "CORENESS_DEGREE_DIFFERS_FROM_BRIDGE_DEGREE",
        cc("differs"),
        "jobs 7 and 8 disagree on a researcher's degree"
      )
      c
    }

    Output(
      tables.result(),
      sections.result(),
      failures.result(),
      membership,
      bridges,
      coreness,
      lpaResult.getOrElse(throw new IllegalStateException("job 6 did not run")),
      plans.result()
    )

  /**
   * The job 3 and 4 metrics (`ComponentAnalysis.Output.metrics`) with `communityId`, `bridge`, and
   * `coreness` filled from jobs 6 to 8, one row per researcher and window. `bridge` is the
   * unweighted participation coefficient named [[BridgeMeasures.BridgeName]], null when the degree
   * is 0. Extension columns (not core contract fields) follow the contract fields: `communitySize`,
   * `degree`, `crossCommunityDegree`, `crossCommunityWeight`, `distinctNeighbourCommunities`,
   * `participationCoefficient`, `weightedParticipationCoefficient`.
   */
  def mergeMetrics(base: DataFrame, out: Output): DataFrame =
    val keys = Seq("windowName", "researcherId")
    base
      .drop("communityId", "bridge", "coreness")
      .join(
        out.membership.select("windowName", "researcherId", "communityId", "communitySize"),
        keys,
        "left"
      )
      .join(
        out.bridges.select(
          "windowName",
          "researcherId",
          "degree",
          "crossCommunityDegree",
          "crossCommunityWeight",
          "distinctNeighbourCommunities",
          "participationCoefficient",
          "weightedParticipationCoefficient"
        ),
        keys,
        "left"
      )
      .join(out.coreness.select("windowName", "researcherId", "coreness"), keys, "left")
      .select(
        F.col("schemaVersion"),
        F.col("researcherId"),
        F.col("window"),
        F.col("publicationCount"),
        F.col("distinctCoauthorCount"),
        F.col("totalCoauthorOccurrences"),
        F.col("averageCoauthorsPerPaper"),
        F.col("maximumCoauthorsOnOnePaper"),
        F.col("maximumTeamWorkIds"),
        F.col("weightedDegree"),
        F.col("componentId"),
        F.col("communityId"),
        F.when(
          F.col("participationCoefficient").isNotNull,
          F.struct(
            F.lit(BridgeMeasures.BridgeName).as("name"),
            F.col("participationCoefficient").as("value")
          )
        ).as("bridge"),
        F.col("coreness"),
        F.col("provenance"),
        // Extension columns (not core contract fields):
        F.col("maximumTeamWorkCount"),
        F.col("soloPublicationCount"),
        F.col("componentSize"),
        F.col("communitySize"),
        F.col("degree"),
        F.col("crossCommunityDegree"),
        F.col("crossCommunityWeight"),
        F.col("distinctNeighbourCommunities"),
        F.col("participationCoefficient"),
        F.col("weightedParticipationCoefficient"),
        F.col("windowName")
      )
