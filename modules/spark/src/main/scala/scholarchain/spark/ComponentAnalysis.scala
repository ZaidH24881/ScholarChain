package scholarchain.spark

import org.apache.spark.sql.{DataFrame, functions as F}
import org.apache.spark.sql.types.{DataTypes, StructType}
import scholarchain.core.RecordKind

/**
 * Job 4: connected components of the coauthorship graph, per window.
 *
 * Vertices of window `w`: the researchers with a metrics row for `w` (at least one dated work in
 * `w`). Edges: the coauthor edges of `w`. Components come from [[ConnectedComponents]] with the
 * window name as the group key, so every window is computed in the same iterative job without
 * mixing windows.
 *
 *   - `componentId` = `component:` + the minimum researcher ID of the component (ordinal order). It
 *     is stable while the component's minimum member stays the same, and it is per window (the same
 *     ID in two windows may name different member sets).
 *   - `componentSize` = number of researchers in the component.
 *   - A singleton is a researcher with no coauthor edge in the window (component size 1).
 *
 * The per-window summary (number of components, largest size, fraction of researchers in the
 * largest component, singletons) is computed with DataFrame aggregations; only one summary row per
 * window reaches the driver.
 *
 * Shuffle boundaries: those of [[ConnectedComponents]] (keyed by `(window, researcher)`), plus the
 * `groupBy(window, label)` for sizes and the joins back by `(window, label)`.
 */
object ComponentAnalysis:

  final case class Output(
      components: DataFrame,
      metrics: DataFrame,
      summary: DataFrame,
      iterations: Int,
      converged: Boolean
  )

  val ComponentPrefix: String        = "component:"
  val ComponentSchemaVersion: String = "researcher-component-v1"

  /**
   * @param metrics
   *   [[CollaborationMetrics.build]] output
   * @param edges
   *   coauthor edges with `windowName`
   */
  def build(metrics: DataFrame, edges: DataFrame, ctx: RunContext): Output =
    val cc = ConnectedComponents.run(
      metrics.select(F.col("windowName").as("grp"), F.col("researcherId").as("id")),
      edges.select(
        F.col("windowName").as("grp"),
        F.col("researcherA").as("src"),
        F.col("researcherB").as("dst")
      ),
      ctx.spec.componentMaxIterations,
      ctx.spec.checkpointInterval
    )
    val labels = cc.labels.select(
      F.col("grp").as("windowName"),
      F.col("id").as("researcherId"),
      F.col("label")
    )
    val sizes    = labels.groupBy("windowName", "label").agg(F.count(F.lit(1)).as("componentSize"))
    val withSize = labels
      .join(sizes, Seq("windowName", "label"))
      .withColumn("componentId", F.concat(F.lit(ComponentPrefix), F.col("label")))

    val windowBounds = metrics.select("windowName", "startYear", "endYear").distinct()
    val components   = withSize
      .join(windowBounds, Seq("windowName"))
      .select(
        F.lit(ComponentSchemaVersion).as("schemaVersion"),
        F.col("researcherId"),
        F.struct(F.col("startYear"), F.col("endYear")).as("window"),
        F.col("componentId"),
        F.col("componentSize"),
        ctx.derivedProvenance(F.col("componentId"), ComponentSchemaVersion).as("provenance"),
        F.col("windowName")
      )

    val metricsVersion = RecordKind.ResearcherMetrics.current
    val nullBridge     =
      F.lit(null)
        .cast(new StructType().add("name", DataTypes.StringType).add("value", DataTypes.DoubleType))
    val fullMetrics = metrics
      .join(
        withSize.select("windowName", "researcherId", "componentId", "componentSize"),
        Seq("windowName", "researcherId"),
        "left"
      )
      .select(
        F.lit(metricsVersion).as("schemaVersion"),
        F.col("researcherId"),
        F.struct(F.col("startYear"), F.col("endYear")).as("window"),
        F.col("publicationCount"),
        F.col("distinctCoauthorCount"),
        F.col("totalCoauthorOccurrences"),
        F.col("averageCoauthorsPerPaper"),
        F.col("maximumCoauthorsOnOnePaper"),
        F.col("maximumTeamWorkIds"),
        F.col("weightedDegree"),
        F.col("componentId"),
        F.lit(null).cast("string").as("communityId"),
        nullBridge.as("bridge"),
        F.lit(null).cast("int").as("coreness"),
        ctx
          .derivedProvenance(
            F.concat(
              F.lit("researcher-metrics/"),
              F.col("windowName"),
              F.lit("/"),
              F.col("researcherId")
            ),
            metricsVersion
          )
          .as("provenance"),
        // Extension columns (not core contract fields):
        F.col("maximumTeamWorkCount"),
        F.col("soloPublicationCount"),
        F.col("componentSize"),
        F.col("windowName")
      )

    val summary = sizes
      .groupBy("windowName")
      .agg(
        F.count(F.lit(1)).as("components"),
        F.sum("componentSize").as("researchers"),
        F.max("componentSize").as("largestComponentSize"),
        F.sum(F.when(F.col("componentSize") === 1, 1L).otherwise(0L)).as("singletons")
      )
      .withColumn(
        "largestComponentFraction",
        F.col("largestComponentSize").cast("double") / F.col("researchers").cast("double")
      )

    Output(components, fullMetrics, summary, cc.iterations, cc.converged)
