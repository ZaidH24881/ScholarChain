package scholarchain.spark

import org.apache.spark.sql.{DataFrame, SparkSession, functions as F}

/**
 * Job 9 inside the run: writes the window comparisons and per-researcher deltas of
 * [[TemporalAnalysis]] and summarizes them (flags, presence counts, largest-component transitions,
 * and delta distributions per comparison). Only bounded summaries reach the driver: one row per
 * comparison and category, and one distribution row per comparison.
 */
object TemporalJob:

  final case class Output(
      comparisons: TableWriter.Written,
      deltas: TableWriter.Written,
      section: ujson.Obj,
      failures: Vector[(String, Long, String)]
  )

  private def num(n: Long): ujson.Value = ujson.Num(n.toDouble)

  /**
   * @param spec
   *   the configured run spec (its `windows` without the yearly snapshots)
   * @param metrics
   *   the written, merged researcher metrics table
   */
  def run(
      spark: SparkSession,
      spec: RunSpec,
      ctx: RunContext,
      writer: TableWriter,
      metrics: DataFrame
  ): Output =
    val cs = TemporalAnalysis.comparisons(
      spec.windows,
      spec.yearlyWindows,
      spec.temporal.baselineWindow
    )
    val comparisons = writer.write(
      "temporal/window-comparisons",
      TemporalAnalysis
        .comparisonTable(spark, cs)
        .withColumn("schemaVersion", F.lit(TemporalAnalysis.ComparisonVersion))
        .withColumn(
          "provenance",
          ctx.derivedProvenance(
            F.concat(F.lit("window-comparisons/"), F.col("comparisonName")),
            TemporalAnalysis.ComparisonVersion
          )
        ),
      Seq("comparisonName")
    )
    val deltas = writer.write(
      "temporal/researcher-deltas",
      TemporalAnalysis
        .deltas(metrics, comparisons.frame)
        .withColumn("schemaVersion", F.lit(TemporalAnalysis.DeltaVersion))
        .withColumn(
          "provenance",
          ctx.derivedProvenance(
            F.concat(
              F.lit("temporal-deltas/"),
              F.col("comparisonName"),
              F.lit("/"),
              F.col("researcherId")
            ),
            TemporalAnalysis.DeltaVersion
          )
        ),
      Seq("researcherId"),
      Seq("comparisonName")
    )
    val d = deltas.frame
    // Bounded: one row per comparison and presence value.
    val presence = d
      .groupBy("comparisonName", "presence")
      .agg(F.count(F.lit(1)).as("n"))
      .collect()
      .map(r => (r.getString(0), r.getString(1)) -> r.getLong(2))
      .toMap
    // Bounded: one row per comparison and transition value.
    val transitions = d
      .filter(F.col("presence") === "BOTH")
      .groupBy("comparisonName", "largestComponentTransition")
      .agg(F.count(F.lit(1)).as("n"))
      .collect()
      .map(r => (r.getString(0), r.getString(1)) -> r.getLong(2))
      .toMap
    val dists = GraphMeasures.quantiles(
      d.filter(F.col("presence") === "BOTH").withColumnRenamed("comparisonName", "windowName"),
      TemporalAnalysis.DeltaColumns
    )
    // Bounded: researchers per window (one row per window).
    val perWindow = metrics
      .groupBy("windowName")
      .agg(F.count(F.lit(1)).as("n"))
      .collect()
      .map(r => r.getString(0) -> r.getLong(1))
      .toMap
    val mismatches = cs.filter { c =>
      val both = presence.getOrElse((c.name, "BOTH"), 0L)
      both + presence.getOrElse((c.name, "FROM_ONLY"), 0L) != perWindow.getOrElse(
        c.from.name,
        0L
      ) ||
      both + presence.getOrElse((c.name, "TO_ONLY"), 0L) != perWindow.getOrElse(c.to.name, 0L)
    }
    val section = ujson.Obj(
      "inclusionRule"   -> TemporalAnalysis.InclusionRule,
      "baselineWindow"  -> spec.temporal.baselineWindow,
      "yearlySnapshots" -> ujson.Arr.from(spec.yearlyWindows.map(w => ujson.Str(w.name))),
      "deltaDirection"  -> "delta = to - from; AGAINST_BASELINE comparisons run from the baseline",
      "communityChange" ->
        ("Jaccard index of the researcher's community co-members (other members) between the two " +
          "windows; null when neither side has co-members"),
      "comparisons" -> ujson.Arr.from(cs.map { c =>
        def p(k: String) = num(presence.getOrElse((c.name, k), 0L))
        ujson.Obj(
          "name" -> c.name,
          "kind" -> c.kind,
          "from" -> ujson.Obj(
            "window"    -> c.from.name,
            "startYear" -> c.from.startYear,
            "endYear"   -> c.from.endYear,
            "length"    -> c.fromLength
          ),
          "to" -> ujson.Obj(
            "window"    -> c.to.name,
            "startYear" -> c.to.startYear,
            "endYear"   -> c.to.endYear,
            "length"    -> c.toLength
          ),
          "differentLength"     -> c.differentLength,
          "overlappingCoverage" -> c.overlappingCoverage,
          "nestedCoverage"      -> c.nestedCoverage,
          "likeForLike"         -> c.likeForLike,
          "limitations"         -> ujson.Arr.from(c.limitations.map(ujson.Str(_))),
          "researchers"         -> ujson.Obj(
            "both"     -> p("BOTH"),
            "fromOnly" -> p("FROM_ONLY"),
            "toOnly"   -> p("TO_ONLY")
          ),
          "largestComponentTransitions" -> ujson.Obj.from(
            Seq("STAYED_IN", "ENTERED", "LEFT", "STAYED_OUT").map(t =>
              t -> num(transitions.getOrElse((c.name, t), 0L))
            )
          ),
          "deltaDistributions" -> dists.value.getOrElse(c.name, ujson.Null)
        )
      })
    )
    Output(
      comparisons,
      deltas,
      section,
      Vector(
        (
          "TEMPORAL_PRESENCE_MISMATCH",
          mismatches.size.toLong,
          s"comparisons whose researcher counts differ from the windows: ${mismatches.map(_.name).mkString(",")}"
        )
      )
    )
