package scholarchain.spark

import org.apache.spark.sql.{DataFrame, functions as F}

/**
 * Turns entity-resolution decisions into entity clusters, for author mentions (researchers) and for
 * works alike.
 *
 * Rules:
 *   - Clusters are the connected components of the graph whose vertices are the input entities and
 *     whose edges are the `ACCEPTED` decisions only ([[ConnectedComponents]]). `UNRESOLVED`,
 *     `REJECTED`, and `CONFLICT` decisions never merge anything; an entity without an accepted link
 *     stays its own cluster.
 *   - The cluster anchor is the minimum member ID (ordinal string order), the anchor core's
 *     `ResearcherId.scholarChain` uses.
 *   - A decision whose endpoint is not an input entity is excluded and recorded
 *     (`DECISION_UNKNOWN_SUBJECT`); one that compares an entity with itself is excluded and
 *     recorded (`DECISION_SELF_PAIR`).
 *   - Integrity: a `REJECTED` or `CONFLICT` decision whose two endpoints end up in one cluster is a
 *     violation (`CLUSTER_CONTAINS_REJECTED_PAIR` / `CLUSTER_CONTAINS_CONFLICT_PAIR`), recorded
 *     with the cluster anchor, the pair, the decision, and its candidate ID. The cluster is then
 *     handled by the configured [[ViolationPolicy]]: `ISOLATE` turns every member of the cluster
 *     into its own singleton (`isolated = true`); `KEEP_AND_FLAG` keeps the cluster.
 *
 * Output `assignment` columns: `id`, `anchor`, `clusterSize`, `isolated`, `maxAcceptedConfidence`
 * (the highest confidence of an accepted decision incident to the entity, null when none).
 */
object ClusterResolution:

  final case class Result(
      assignment: DataFrame,
      violations: DataFrame,
      iterations: Int,
      converged: Boolean
  )

  val Accepted: String   = "ACCEPTED"
  val Rejected: String   = "REJECTED"
  val Unresolved: String = "UNRESOLVED"
  val Conflict: String   = "CONFLICT"

  /**
   * @param entityType
   *   `AUTHOR_MENTION` or `WORK` (written to violation rows)
   * @param entities
   *   one column `id`
   * @param decisions
   *   [[InputTables.decisionEdges]] rows
   */
  def run(
      entityType: String,
      entities: DataFrame,
      decisions: DataFrame,
      policy: ViolationPolicy,
      maxIterations: Int,
      checkpointInterval: Int
  ): Result =
    val ids = entities.select(F.col("id")).distinct()

    val selfPairs = decisions.filter(F.col("sourceId") === F.col("targetId"))
    val pairs     = decisions.filter(F.col("sourceId") =!= F.col("targetId"))
    val flagged   = pairs
      .join(
        ids.select(F.col("id").as("sourceId"), F.lit(true).as("sKnown")),
        Seq("sourceId"),
        "left"
      )
      .join(
        ids.select(F.col("id").as("targetId"), F.lit(true).as("tKnown")),
        Seq("targetId"),
        "left"
      )
    val isKnown = F.col("sKnown").isNotNull && F.col("tKnown").isNotNull
    val known   = flagged.filter(isKnown).drop("sKnown", "tKnown")
    val unknown = flagged.filter(!isKnown).drop("sKnown", "tKnown")

    val group  = F.lit("cluster")
    val result = ConnectedComponents.run(
      ids.select(group.as("grp"), F.col("id")),
      known
        .filter(F.col("decision") === Accepted)
        .select(group.as("grp"), F.col("sourceId").as("src"), F.col("targetId").as("dst")),
      maxIterations,
      checkpointInterval
    )
    val labels = result.labels.select(F.col("id"), F.col("label"))

    val negative = known
      .filter(F.col("decision").isin(Rejected, Conflict))
      .join(
        labels.withColumnRenamed("id", "sourceId").withColumnRenamed("label", "sLabel"),
        Seq("sourceId")
      )
      .join(
        labels.withColumnRenamed("id", "targetId").withColumnRenamed("label", "tLabel"),
        Seq("targetId")
      )
      .filter(F.col("sLabel") === F.col("tLabel"))

    val violatedClusters = negative.select(F.col("sLabel").as("label")).distinct()
    val finalLabels      = policy match
      case ViolationPolicy.KeepAndFlag =>
        labels.withColumn("isolated", F.lit(false))
      case ViolationPolicy.Isolate =>
        labels
          .join(violatedClusters.withColumn("violated", F.lit(true)), Seq("label"), "left")
          .select(
            F.col("id"),
            F.when(F.col("violated"), F.col("id")).otherwise(F.col("label")).as("label"),
            F.coalesce(F.col("violated"), F.lit(false)).as("isolated")
          )

    val sizes      = finalLabels.groupBy("label").agg(F.count(F.lit(1)).as("clusterSize"))
    val accepted   = known.filter(F.col("decision") === Accepted)
    val confidence = accepted
      .select(F.col("sourceId").as("id"), F.col("confidence"))
      .union(accepted.select(F.col("targetId").as("id"), F.col("confidence")))
      .groupBy("id")
      .agg(F.max("confidence").as("maxAcceptedConfidence"))

    // Reliable checkpoint: the assignment is reused many times downstream, and without it every
    // reuse would repeat this whole plan (decisions, labels, violations) inside the next plan.
    val assignment = finalLabels
      .join(sizes, Seq("label"))
      .join(confidence, Seq("id"), "left")
      .select(
        F.col("id"),
        F.col("label").as("anchor"),
        F.col("clusterSize"),
        F.col("isolated"),
        F.col("maxAcceptedConfidence")
      )
      .checkpoint(true)

    val clusterViolations = Violations.rows(
      negative,
      F.when(F.col("decision") === Rejected, F.lit("CLUSTER_CONTAINS_REJECTED_PAIR"))
        .otherwise(F.lit("CLUSTER_CONTAINS_CONFLICT_PAIR")),
      entityType,
      F.col("sLabel"),
      F.col("sourceId"),
      F.col("targetId"),
      F.col("decision"),
      F.col("matchPath"),
      F.col("candidateId"),
      policy.resolution
    )
    val unknownViolations = Violations.rows(
      unknown,
      F.lit("DECISION_UNKNOWN_SUBJECT"),
      entityType,
      Violations.none,
      F.col("sourceId"),
      F.col("targetId"),
      F.col("decision"),
      F.col("matchPath"),
      F.col("candidateId"),
      "EXCLUDED"
    )
    val selfViolations = Violations.rows(
      selfPairs,
      F.lit("DECISION_SELF_PAIR"),
      entityType,
      F.col("sourceId"),
      F.col("sourceId"),
      F.col("targetId"),
      F.col("decision"),
      F.col("matchPath"),
      F.col("candidateId"),
      "EXCLUDED"
    )
    Result(
      assignment,
      clusterViolations.union(unknownViolations).union(selfViolations),
      result.iterations,
      result.converged
    )
