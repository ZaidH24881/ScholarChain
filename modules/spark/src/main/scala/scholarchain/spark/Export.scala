package scholarchain.spark

import org.apache.spark.sql.{Column, DataFrame, functions as F}
import scholarchain.core.*
import scholarchain.core.Validator.given

/**
 * Job 11: export. Writes the contract tables as partitioned Parquet below `<runRoot>/export/` with
 * columns that map 1:1 onto the `core` records (plus the Hive partition column `windowName` where a
 * table is windowed), the Neptune openCypher bulk-load CSV files of the graph, and one `core`
 * `LoadManifest` per target store.
 *
 * '''Contract tables only.''' The run's working tables below `<runRoot>/` (for example
 * `metrics/researcher-metrics` with its extension columns `componentSize`, `degree`, ...) stay
 * Spark-internal; the export selects exactly the contract fields. The temporal tables of job 9 have
 * no `core` contract: they are exported below `parquet/temporal/` as Spark-internal tables
 * (`spark-temporal-delta-v1`, `spark-window-comparison-v1`) and are in no load manifest.
 *
 * '''Path status mapping''' ([[coreStatus]]): `FOUND` -> `FOUND`; `NO_PATH_WITHIN_BOUND` with bound
 * `MAX_DEPTH` -> `NO_PATH_WITHIN_BOUND`; with bound `FRONTIER_CAP` -> `FRONTIER_CAP`;
 * `DIFFERENT_COMPONENT` and `ENDPOINT_NOT_IN_WINDOW` unchanged; `NO_PATH` (`EXHAUSTED`, an
 * invariant failure of job 5) has no core status and is not exported. A same-researcher pair whose
 * researcher is not in a window (job 5 `ENDPOINT_NOT_IN_WINDOW`) is not exported either: the core
 * contract allows a self-pair only as `FOUND` with length 0. Both exclusions are counted in the run
 * summary.
 *
 * '''Graph tables.''' `GraphNode` for researchers, works, venues, institutions, and topics;
 * `GraphEdge` for `AUTHORED` (researcher to work; evidence: the researcher's mention IDs on the
 * work), `COAUTHORED_WITH` (per window, canonical pair order; evidence: the window's coauthor edge
 * ID), `PUBLISHED_IN` (work to venue, when the venue exists), and `HAS_TOPIC` (canonical work to
 * topic; evidence: the work-topic link IDs). Graph edge IDs follow core `GraphEdgeId`.
 *
 * '''Neptune.''' One CSV table per node label and relationship type, with the openCypher load
 * headers (`:ID`, `:LABEL`, `:START_ID`, `:END_ID`, `:TYPE`, `name:Type` properties). Text
 * properties are sanitized like summary text ([[SemanticSummaries.clean]]) so every record is one
 * line. Neptune relationships are directed; `COAUTHORED_WITH` is stored from `researcherA` to
 * `researcherB` (the canonical order), one relationship per window, with the window as a property.
 *
 * '''Manifests.''' `NEPTUNE` (the CSV tables), `DYNAMODB` (keyed tables with logical table names
 * and keys), `S3_VECTORS` (one semantic-summary table per kind), `S3` (every Parquet contract
 * table). The manifests are `load-manifest-v3.1` (with the run ID and the run's expected rows per
 * serving store; written only for a run without invariant failures, after the run summary, see
 * [[ExportJob]]): each entry has row and file counts, the byte-level `fileContentHash`
 * (`TableContentHash` of the data files, process-specific for Parquet), the `logicalContentHash` of
 * its rows with `logicalHashVersion = logical-table-v1` ([[LogicalHash]]; equal across runs of the
 * same run manifest), and a path relative to the export root; each manifest carries the
 * run-manifest hash and is validated with the core validator before it is written (an error is an
 * invariant failure, so no manifest is written).
 *
 * '''Loader-ready JSON Lines (Phase 7, work order 03).''' The storage loaders read plain files
 * without Parquet or Spark, so every `DYNAMODB` and `S3_VECTORS` entry points at a JSON Lines copy
 * of its Parquet table below [[LoadDir]]: `load/dynamodb/<logical table>/` and
 * `load/s3-vectors/<summary kind>/` ([[loadPath]]). Each line is the compact core JSON of one
 * record (written from the Parquet table read back, so the rows are the same; see
 * [[ExportWriter.jsonLines]] for the writer options), and the Hive partition column `windowName`
 * stays a directory, never a JSON field. The entry's `logicalContentHash` is the Parquet table's
 * (same rows), so a table in the `S3` and the `DYNAMODB` or `S3_VECTORS` manifest has one logical
 * hash in both. The `S3` manifest keeps the Parquet tables.
 *
 * '''DynamoDB keys.''' Window-scoped tables use the sort key `windowKey`, the core
 * [[scholarchain.core.WindowKey]] that the loader derives from `window` (it is not written into the
 * JSON line). Canonical researchers and works are not DynamoDB tables: core gives their record
 * kinds no loadable attributes ([[scholarchain.core.LoadableAttributes]]), so they are loaded from
 * the `S3` manifest only.
 *
 * '''Shuffle boundaries.''' Each table's `repartition` (by partition column and first key); the
 * `groupBy` of AUTHORED edges by (researcher, work) and of components and topic links; the
 * existence joins of edge endpoints and the canonical topic-link join (by work ID).
 */
object Export:

  /** Root of the export below the run root. */
  val ExportDir: String = "export"

  /** Root of the loader-ready JSON Lines tables below the export root. */
  val LoadDir: String = "load"

  /** DynamoDB sort key of every window-scoped table: the derived core `windowKey`. */
  val WindowSortKey: String = DerivedAttribute.Key.attributeName

  /** Directory name of a summary kind, for example `collaboration-path`. */
  def summaryDir(k: SummaryKind): String = k.wire.toLowerCase.replace('_', '-')

  /**
   * The loader-ready JSON Lines path (relative to the export root, without a trailing `/`) of a
   * planned table: `load/dynamodb/<logical table>` for a DynamoDB table, `load/s3-vectors/<summary
   * kind>` for a summary table; `None` for every other table.
   */
  def loadPath(p: Planned): Option[String] =
    p.dynamo
      .map((table, _, _) => s"$LoadDir/dynamodb/$table")
      .orElse(p.vectors.map(k => s"$LoadDir/s3-vectors/${summaryDir(k)}"))

  /** The core status of a job 5 result, or null when it has none (see the object documentation). */
  def coreStatus(status: Column, boundReason: Column): Column =
    F.when(status === PathAnalysis.Found, F.lit(PathStatus.Found.wire))
      .when(
        status === PathAnalysis.NoPathWithinBound && boundReason === FrontierBfs.MaxDepth,
        F.lit(PathStatus.NoPathWithinBound.wire)
      )
      .when(
        status === PathAnalysis.NoPathWithinBound && boundReason === FrontierBfs.FrontierCap,
        F.lit(PathStatus.FrontierCap.wire)
      )
      .when(status === PathAnalysis.DifferentComponent, F.lit(PathStatus.DifferentComponent.wire))
      .when(
        status === PathAnalysis.EndpointNotInWindow,
        F.lit(PathStatus.EndpointNotInWindow.wire)
      )

  /** A provenance struct column with its `schemaVersion` replaced. */
  def reversioned(provenance: Column, version: String): Column =
    provenance.withField("schemaVersion", F.lit(version))

  private def nonNullMap(entries: (String, Column)*): Column =
    if entries.isEmpty then F.map().cast("map<string,string>")
    else
      F.map_filter(
        F.map(entries.flatMap((k, v) => Seq(F.lit(k), v.cast("string")))*),
        (_, v) => v.isNotNull
      )

  /** Canonical work-topic links `(workId, topicId, linkIds, score)` and unmapped-link counts. */
  def canonicalTopicLinks(
      links: DataFrame,
      workResolution: DataFrame,
      topics: DataFrame
  ): (DataFrame, DataFrame) =
    val mapped = links
      .select("linkId", "workId", "topicId", "score")
      .join(workResolution.select("workId", "canonicalWorkId"), Seq("workId"), "left")
      .join(topics.select(F.col("topicId"), F.lit(true).as("topicExists")), Seq("topicId"), "left")
    val ok        = F.col("canonicalWorkId").isNotNull && F.col("topicExists").isNotNull
    val canonical = mapped
      .filter(ok)
      .groupBy(F.col("canonicalWorkId").as("workId"), F.col("topicId"))
      .agg(
        F.array_sort(F.collect_set(F.col("linkId"))).as("linkIds"),
        F.max("score").as("score")
      )
    val stats = mapped.agg(
      F.count(F.lit(1)).as("links"),
      F.sum(F.when(F.col("canonicalWorkId").isNull, 1L).otherwise(0L)).as("unknownWork"),
      F.sum(
        F.when(F.col("canonicalWorkId").isNotNull && F.col("topicExists").isNull, 1L)
          .otherwise(0L)
      ).as("unknownTopic")
    )
    (canonical, stats)

  /** The working tables job 11 exports (all read back from the run's Parquet tables). */
  final case class Sources(
      researchers: DataFrame,
      works: DataFrame,
      authored: DataFrame,
      venues: DataFrame,
      institutions: DataFrame,
      topics: DataFrame,
      topicLinks: DataFrame,
      edges: DataFrame,
      metrics: DataFrame,
      components: DataFrame,
      communities: DataFrame,
      membership: DataFrame,
      crossEdges: DataFrame,
      bridges: DataFrame,
      pathResults: DataFrame,
      pathHops: DataFrame,
      summaries: DataFrame,
      temporalComparisons: DataFrame,
      temporalDeltas: DataFrame
  )

  /**
   * One planned export table.
   *
   * @param recordKind
   *   the core record kind of a contract table, `None` for a Spark-internal table
   * @param keys
   *   the table's unique key (also its sort order)
   * @param required
   *   columns that must never be null (full-table check)
   * @param dynamo
   *   DynamoDB `(logicalTable, partitionKey, sortKey)` when the table is loaded into DynamoDB
   */
  final case class Planned(
      name: String,
      df: DataFrame,
      recordKind: Option[RecordKind],
      keys: Seq[String],
      partitionBy: Seq[String],
      required: Seq[String],
      dynamo: Option[(String, String, Option[String])] = None,
      vectors: Option[SummaryKind] = None
  )

  /** The contract and internal Parquet tables of the export (see the object documentation). */
  def plan(s: Sources, ctx: RunContext): Vector[Planned] =
    val policy                                      = F.lit(ctx.recordPolicyVersion)
    val w                                           = Seq("windowName")
    def rid(prefix: String, parts: Column*): Column =
      F.concat((F.lit(prefix) +: parts.flatMap(p => Seq(F.lit("/"), p)))*)

    // ---- typed node tables ---------------------------------------------------------------------
    val researchers = s.researchers.select(
      "schemaVersion",
      "researcherId",
      "displayName",
      "normalizedName",
      "externalIds",
      "memberMentionIds",
      "institutionIds",
      "provenance"
    )
    val works = s.works.select(
      "schemaVersion",
      "workId",
      "title",
      "normalizedTitle",
      "year",
      "venueId",
      "doi",
      "arxivId",
      "memberWorkIds",
      "sourceRecords",
      "sourceRecordCount",
      "yearConflict",
      "provenance"
    )
    val venues = s.venues.select("schemaVersion", "venueId", "name", "venueType", "provenance")
    val institutions =
      s.institutions.select("schemaVersion", "institutionId", "name", "countryCode", "provenance")
    val topics = s.topics.select("schemaVersion", "topicId", "name", "provenance")

    // ---- GraphNode -----------------------------------------------------------------------------
    val nodeVersion = RecordKind.GraphNode.current
    def node(df: DataFrame, id: String, t: NodeType, label: Column, props: (String, Column)*) =
      df.select(
        F.lit(nodeVersion).as("schemaVersion"),
        F.col(id).as("nodeId"),
        F.lit(t.wire).as("nodeType"),
        label.as("label"),
        nonNullMap(props*).as("properties"),
        reversioned(F.col("provenance"), nodeVersion).as("provenance")
      )
    val graphNodes = Seq(
      node(
        s.researchers,
        "researcherId",
        NodeType.Researcher,
        F.col("displayName"),
        "normalizedName" -> F.col("normalizedName"),
        "idBasis"        -> F.col("idBasis"),
        "mentionCount"   -> F.size(F.col("memberMentionIds"))
      ),
      node(
        s.works,
        "workId",
        NodeType.Work,
        F.col("title"),
        "year"    -> F.col("year"),
        "venueId" -> F.col("venueId"),
        "doi"     -> F.col("doi")
      ),
      node(s.venues, "venueId", NodeType.Venue, F.col("name"), "venueType" -> F.col("venueType")),
      node(
        s.institutions,
        "institutionId",
        NodeType.Institution,
        F.col("name"),
        "countryCode" -> F.col("countryCode")
      ),
      node(s.topics, "topicId", NodeType.Topic, F.col("name"))
    ).reduce(_ union _)

    // ---- GraphEdge -----------------------------------------------------------------------------
    val edgeVersion = RecordKind.GraphEdge.current
    def graphEdge(
        df: DataFrame,
        t: EdgeType,
        from: Column,
        to: Column,
        evidence: Column,
        record: Column,
        props: (String, Column)*
    ): DataFrame =
      df.select(
        F.lit(edgeVersion).as("schemaVersion"),
        SparkIds.graphEdgeId(t, from, to, policy, evidence).as("edgeId"),
        F.lit(t.wire).as("edgeType"),
        from.as("fromId"),
        to.as("toId"),
        nonNullMap(props*).as("properties"),
        F.array_sort(F.array_distinct(evidence)).as("sourceEvidenceIds"),
        ctx.derivedProvenance(record, edgeVersion).as("provenance")
      )
    val authoredPairs = s.authored
      .groupBy("researcherId", "workId")
      .agg(F.array_sort(F.collect_set(F.col("mentionId"))).as("mentionIds"))
    val authored = graphEdge(
      authoredPairs,
      EdgeType.Authored,
      F.col("researcherId"),
      F.col("workId"),
      F.col("mentionIds"),
      rid("authored", F.col("workId"), F.col("researcherId")),
      "mentionCount" -> F.size(F.col("mentionIds"))
    )
    val coauthored = graphEdge(
      s.edges,
      EdgeType.CoauthoredWith,
      F.col("researcherA"),
      F.col("researcherB"),
      F.array(F.col("edgeId")),
      F.col("provenance.sourceRecordId"),
      "windowName"            -> F.col("windowName"),
      "startYear"             -> F.col("window.startYear"),
      "endYear"               -> F.col("window.endYear"),
      "jointPublicationCount" -> F.col("jointPublicationCount"),
      "weight"                -> F.col("weight"),
      "firstYear"             -> F.col("collaborationSpan.startYear"),
      "lastYear"              -> F.col("collaborationSpan.endYear")
    ).withColumn("windowName", F.col("properties").getItem("windowName"))
    val publishedIn = graphEdge(
      s.works
        .filter(F.col("venueId").isNotNull)
        .join(s.venues.select("venueId"), Seq("venueId"), "left_semi"),
      EdgeType.PublishedIn,
      F.col("workId"),
      F.col("venueId"),
      F.array(F.col("workId")),
      rid("published-in", F.col("workId"))
    )
    val hasTopic = graphEdge(
      s.topicLinks,
      EdgeType.HasTopic,
      F.col("workId"),
      F.col("topicId"),
      F.col("linkIds"),
      rid("has-topic", F.col("workId"), F.col("topicId")),
      "score" -> F.col("score")
    )

    // ---- analytics contract tables --------------------------------------------------------------
    val coauthorEdges = s.edges.select(
      "schemaVersion",
      "edgeId",
      "researcherA",
      "researcherB",
      "window",
      "jointPublicationCount",
      "collaborationSpan",
      "weight",
      "representativeWorkIds",
      "provenance",
      "windowName"
    )
    val metrics = s.metrics.select(
      "schemaVersion",
      "researcherId",
      "window",
      "publicationCount",
      "distinctCoauthorCount",
      "totalCoauthorOccurrences",
      "averageCoauthorsPerPaper",
      "maximumCoauthorsOnOnePaper",
      "maximumTeamWorkIds",
      "weightedDegree",
      "componentId",
      "communityId",
      "bridge",
      "coreness",
      "provenance",
      "windowName"
    )
    val componentVersion = RecordKind.Component.current
    val components       = s.components
      .groupBy("windowName", "componentId")
      .agg(F.first("window").as("window"), F.max("componentSize").as("componentSize"))
      .select(
        F.lit(componentVersion).as("schemaVersion"),
        F.col("componentId"),
        F.col("window"),
        F.col("componentSize"),
        ctx
          .derivedProvenance(
            rid("components", F.col("windowName"), F.col("componentId")),
            componentVersion
          )
          .as("provenance"),
        F.col("windowName")
      )
    val communities = s.communities.select(
      "schemaVersion",
      "communityId",
      "window",
      "communitySize",
      "internalEdges",
      "internalWeight",
      "degreeSum",
      "weightedDegreeSum",
      "algorithm",
      "algorithmParameters",
      "iterations",
      "converged",
      "provenance",
      "windowName"
    )
    val membership = s.membership.select(
      "schemaVersion",
      "researcherId",
      "window",
      "communityId",
      "communitySize",
      "provenance",
      "windowName"
    )
    val crossEdges = s.crossEdges.select(
      "schemaVersion",
      "edgeId",
      "researcherA",
      "researcherB",
      "window",
      "communityA",
      "communityB",
      "weight",
      "provenance",
      "windowName"
    )
    val bridges = s.bridges.select(
      "schemaVersion",
      "researcherId",
      "window",
      "communityId",
      "degree",
      "weightedDegree",
      "crossCommunityDegree",
      "crossCommunityWeight",
      "distinctNeighbourCommunities",
      "participationCoefficient",
      "weightedParticipationCoefficient",
      "provenance",
      "windowName"
    )
    val (pathResults, pathHops) = paths(s.pathResults, s.pathHops, ctx)

    val summaryTables = SummaryKind.all.map { k =>
      val df = s.summaries.filter(F.col("summaryKind") === k.wire)
      Planned(
        s"semantic-summaries/${summaryDir(k)}",
        if k.requiresWindow then df else df.drop("windowName"),
        Some(RecordKind.SemanticSummary),
        Seq("summaryId"),
        if k.requiresWindow then w else Nil,
        Seq("summaryId", "summaryKind", "text", "contentHash", "templateVersion", "provenance"),
        vectors = Some(k)
      )
    }

    Vector(
      Planned(
        "nodes/researchers",
        researchers,
        Some(RecordKind.CanonicalResearcher),
        Seq("researcherId"),
        Nil,
        Seq("researcherId", "displayName", "provenance")
      ),
      Planned(
        "nodes/works",
        works,
        Some(RecordKind.CanonicalWork),
        Seq("workId"),
        Nil,
        Seq("workId", "title", "provenance")
      ),
      Planned("nodes/venues", venues, Some(RecordKind.Venue), Seq("venueId"), Nil, Seq("venueId")),
      Planned(
        "nodes/institutions",
        institutions,
        Some(RecordKind.Institution),
        Seq("institutionId"),
        Nil,
        Seq("institutionId")
      ),
      Planned("nodes/topics", topics, Some(RecordKind.Topic), Seq("topicId"), Nil, Seq("topicId")),
      Planned(
        "nodes/graph-nodes",
        graphNodes,
        Some(RecordKind.GraphNode),
        Seq("nodeId", "nodeType"),
        Nil,
        Seq("nodeId", "nodeType", "label")
      ),
      Planned(
        "edges/authored",
        authored,
        Some(RecordKind.GraphEdge),
        Seq("edgeId"),
        Nil,
        Seq("edgeId", "fromId", "toId")
      ),
      Planned(
        "edges/coauthored-with",
        coauthored,
        Some(RecordKind.GraphEdge),
        Seq("edgeId"),
        w,
        Seq("edgeId", "fromId", "toId")
      ),
      Planned(
        "edges/published-in",
        publishedIn,
        Some(RecordKind.GraphEdge),
        Seq("edgeId"),
        Nil,
        Seq("edgeId", "fromId", "toId")
      ),
      Planned(
        "edges/has-topic",
        hasTopic,
        Some(RecordKind.GraphEdge),
        Seq("edgeId"),
        Nil,
        Seq("edgeId", "fromId", "toId")
      ),
      Planned(
        "graph/coauthor-edges",
        coauthorEdges,
        Some(RecordKind.CoauthorEdge),
        Seq("edgeId"),
        w,
        Seq("edgeId", "researcherA", "researcherB"),
        dynamo = Some(("coauthor-edges", "edgeId", None))
      ),
      Planned(
        "metrics/researcher-metrics",
        metrics,
        Some(RecordKind.ResearcherMetrics),
        Seq("researcherId"),
        w,
        Seq("researcherId", "componentId", "communityId"),
        dynamo = Some(("researcher-metrics", "researcherId", Some(WindowSortKey)))
      ),
      Planned(
        "components/components",
        components,
        Some(RecordKind.Component),
        Seq("componentId"),
        w,
        Seq("componentId", "componentSize"),
        dynamo = Some(("components", "componentId", Some(WindowSortKey)))
      ),
      Planned(
        "communities/communities",
        communities,
        Some(RecordKind.Community),
        Seq("communityId"),
        w,
        Seq("communityId", "algorithm", "iterations", "converged"),
        dynamo = Some(("communities", "communityId", Some(WindowSortKey)))
      ),
      Planned(
        "communities/membership",
        membership,
        Some(RecordKind.CommunityMembership),
        Seq("researcherId"),
        w,
        Seq("researcherId", "communityId"),
        dynamo = Some(("community-membership", "researcherId", Some(WindowSortKey)))
      ),
      Planned(
        "communities/cross-community-edges",
        crossEdges,
        Some(RecordKind.CrossCommunityEdge),
        Seq("edgeId"),
        w,
        Seq("edgeId", "communityA", "communityB")
      ),
      Planned(
        "bridges/researcher-bridges",
        bridges,
        Some(RecordKind.ResearcherBridge),
        Seq("researcherId"),
        w,
        Seq("researcherId", "communityId"),
        dynamo = Some(("researcher-bridges", "researcherId", Some(WindowSortKey)))
      ),
      Planned(
        "paths/path-results",
        pathResults,
        Some(RecordKind.PathResult),
        Seq("pathResultId"),
        w,
        Seq("pathResultId", "status"),
        dynamo = Some(("path-results", "pathResultId", None))
      ),
      Planned(
        "paths/path-hops",
        pathHops,
        Some(RecordKind.PathHop),
        Seq("pathResultId", "hopIndex"),
        w,
        Seq("pathResultId", "hopIndex", "edgeId"),
        dynamo = Some(("path-hops", "pathResultId", Some("hopIndex")))
      )
    ) ++ summaryTables ++ Vector(
      Planned(
        "temporal/window-comparisons",
        s.temporalComparisons,
        None,
        Seq("comparisonName"),
        Nil,
        Seq("comparisonName")
      ),
      Planned(
        "temporal/researcher-deltas",
        s.temporalDeltas,
        None,
        Seq("researcherId"),
        Seq("comparisonName"),
        Seq("researcherId", "presence")
      )
    )

  /**
   * The contract path results and hops of the job 5 tables (with `pathResultId`), and the job 5
   * results that are not exported (with an `exclusion` reason column).
   */
  def paths(results: DataFrame, hops: DataFrame, ctx: RunContext): (DataFrame, DataFrame) =
    pathsWithExclusions(results, hops, ctx)._1

  def pathsWithExclusions(
      results: DataFrame,
      hops: DataFrame,
      ctx: RunContext
  ): ((DataFrame, DataFrame), DataFrame) =
    val resultVersion = RecordKind.PathResult.current
    val hopVersion    = RecordKind.PathHop.current
    val classified    = results
      .withColumn("coreStatus", coreStatus(F.col("status"), F.col("boundReason")))
      .withColumn(
        "exclusion",
        F.when(F.col("coreStatus").isNull, F.concat(F.lit("NO_CORE_STATUS:"), F.col("status")))
          .when(
            F.col("sourceResearcherId") === F.col("targetResearcherId") &&
              F.col("coreStatus") =!= PathStatus.Found.wire,
            F.lit("SELF_PAIR_NOT_FOUND")
          )
      )
      .withColumn(
        "pathResultId",
        SparkIds.pathResultId(
          F.col("sourceResearcherId"),
          F.col("targetResearcherId"),
          F.col("window.startYear"),
          F.col("window.endYear"),
          F.col("maxDepth"),
          F.col("frontierCap"),
          F.lit(ctx.recordPolicyVersion)
        )
      )
    val kept = classified.filter(F.col("exclusion").isNull)
    val out  = kept.select(
      F.lit(resultVersion).as("schemaVersion"),
      F.col("pathResultId"),
      F.col("pairId"),
      F.col("selectionReason"),
      F.col("sourceResearcherId"),
      F.col("targetResearcherId"),
      F.col("window"),
      F.col("coreStatus").as("status"),
      F.col("pathLength"),
      F.coalesce(F.col("pathResearcherIds"), F.array().cast("array<string>")).as("researcherIds"),
      F.coalesce(F.col("hopEdgeIds"), F.array().cast("array<string>")).as("hopEdgeIds"),
      F.col("searchDepth"),
      F.col("maxDepth"),
      F.col("frontierCap"),
      reversioned(F.col("provenance"), resultVersion).as("provenance"),
      F.col("windowName")
    )
    val hopOut = hops
      .join(
        kept.select("windowName", "pairId", "pathResultId"),
        Seq("windowName", "pairId")
      )
      .select(
        F.lit(hopVersion).as("schemaVersion"),
        F.col("pathResultId"),
        F.col("hopIndex"),
        F.col("fromResearcherId"),
        F.col("toResearcherId"),
        F.col("window"),
        F.col("edgeId"),
        F.col("jointPublicationCount"),
        F.col("representativeWorkIds").as("supportingWorkIds"),
        F.col("pairWorkPointer"),
        reversioned(F.col("provenance"), hopVersion).as("provenance"),
        F.col("windowName")
      )
    ((out, hopOut), classified.filter(F.col("exclusion").isNotNull))

  /** Neptune openCypher CSV tables: `(name, label, role, frame, sort key, header)`. */
  def neptune(
      s: Sources,
      graphNodes: DataFrame,
      graphEdges: Map[EdgeType, DataFrame],
      spec: SummarySpec
  ): Vector[(String, String, GraphElementRole, DataFrame, String, Seq[String])] =
    def text(c: Column): Column = SemanticSummaries.clean(c, spec.titleMaxCodePoints)
    def nodes(t: NodeType, label: String, props: (String, String, Column)*) =
      val df = graphNodes
        .filter(F.col("nodeType") === t.wire)
        .select(
          (Seq(
            F.col("nodeId").as("id"),
            F.lit(label).as("label"),
            text(F.col("label")).as("name")
          ) ++
            props.map((n, _, c) => c.as(n)))*
        )
      (
        s"neptune/nodes/${label.toLowerCase}",
        label,
        GraphElementRole.Node,
        df,
        "id",
        Seq(":ID", ":LABEL", "name:String") ++ props.map((n, ty, _) => s"$n:$ty")
      )
    def prop(k: String): Column                              = F.col("properties").getItem(k)
    def edges(t: EdgeType, props: (String, String, Column)*) =
      val df = graphEdges(t).select(
        (Seq(
          F.col("edgeId").as("id"),
          F.col("fromId").as("start"),
          F.col("toId").as("end"),
          F.lit(t.wire).as("type")
        ) ++ props.map((n, _, c) => c.as(n)))*
      )
      (
        s"neptune/edges/${t.wire.toLowerCase.replace('_', '-')}",
        t.wire,
        GraphElementRole.Edge,
        df,
        "id",
        Seq(":ID", ":START_ID", ":END_ID", ":TYPE") ++ props.map((n, ty, _) => s"$n:$ty")
      )
    Vector(
      nodes(
        NodeType.Researcher,
        "Researcher",
        ("normalizedName", "String", text(prop("normalizedName"))),
        ("mentionCount", "Int", prop("mentionCount").cast("int"))
      ),
      nodes(
        NodeType.Work,
        "Work",
        ("year", "Int", prop("year").cast("int")),
        ("doi", "String", prop("doi")),
        ("venueId", "String", prop("venueId"))
      ),
      nodes(NodeType.Venue, "Venue", ("venueType", "String", text(prop("venueType")))),
      nodes(
        NodeType.Institution,
        "Institution",
        ("countryCode", "String", prop("countryCode"))
      ),
      nodes(NodeType.Topic, "Topic"),
      edges(EdgeType.Authored, ("mentionCount", "Int", prop("mentionCount").cast("int"))),
      edges(
        EdgeType.CoauthoredWith,
        ("window", "String", prop("windowName")),
        ("startYear", "Int", prop("startYear").cast("int")),
        ("endYear", "Int", prop("endYear").cast("int")),
        ("jointPublicationCount", "Long", prop("jointPublicationCount").cast("long")),
        ("weight", "Double", prop("weight").cast("double")),
        ("firstYear", "Int", prop("firstYear").cast("int")),
        ("lastYear", "Int", prop("lastYear").cast("int")),
        ("coauthorEdgeId", "String", F.col("sourceEvidenceIds").getItem(0))
      ),
      edges(EdgeType.PublishedIn),
      edges(EdgeType.HasTopic, ("score", "Double", prop("score").cast("double")))
    )

  /**
   * The `load-manifest-v3.1` manifest of one target: `runId` is the run, and `expectedCounts` the
   * run's expected rows per serving store ([[ExportJob.expectedCounts]]), the same in every
   * manifest of the run.
   */
  def manifest(
      target: LoadTarget,
      entries: Vector[LoadManifestEntry],
      runManifestHash: String,
      ctx: RunContext,
      expectedCounts: StoreCounts
  ): LoadManifest =
    new LoadManifest(
      schemaVersion = LoadManifest.V3_1,
      manifestId =
        LoadManifestId.derive(target, ctx.runId, runManifestHash, ctx.recordPolicyVersion),
      target = target,
      runManifestHash = runManifestHash,
      codeVersion = SparkGraphVersions.CodeVersion,
      windows = ctx.spec.windows.map(w => NamedYearWindow(w.name, w.window)),
      entries = entries,
      provenance = Provenance(
        SourceType.ScholarChain,
        ctx.snapshot,
        "_run-manifest.json",
        ctx.runId,
        Some(ctx.recordPolicyVersion),
        None,
        LoadManifest.V3_1
      ),
      runId = Some(ctx.runId),
      expectedCounts = Some(expectedCounts)
    )

  /**
   * A manifest entry of one exported table. `tableName` defaults to the exported table's name; a
   * loader-ready JSON Lines copy passes the name of its Parquet table, so the same logical table
   * has the same `tableName` (and logical hash) in the `S3` manifest and in its load manifest.
   */
  def entry(
      e: ExportWriter.Exported,
      kind: RecordKind,
      neptune: Option[NeptuneLoadSpec] = None,
      dynamo: Option[DynamoDbLoadSpec] = None,
      vectors: Option[S3VectorsLoadSpec] = None,
      tableName: Option[String] = None
  ): LoadManifestEntry =
    LoadManifestEntry(
      tableName = tableName.getOrElse(e.name),
      recordKind = kind.family,
      recordSchemaVersion = kind.current,
      format = e.format,
      path = e.path,
      partitionColumns = e.partitionColumns,
      rowCount = e.rows,
      fileCount = e.fileCount.toLong,
      fileContentHash = e.fileContentHash,
      logicalContentHash = e.logicalContentHash,
      logicalHashVersion = e.logicalHashVersion,
      neptune = neptune,
      dynamoDb = dynamo,
      s3Vectors = vectors
    )

  /**
   * Metadata fields of an S3 Vectors summary entry: loadable attributes of `SemanticSummary` only
   * (never the text, the content hash, `window`, or `provenance`). `windowKey`, `windowStartYear`,
   * and `windowEndYear` are derived by the loader from `window` and are absent for a summary
   * without one. `evidenceIds` is left out on purpose: a long evidence list can exceed the 2 KB
   * filterable-metadata limit per vector (`docs/agent-runs/phase-07/service-limits.md`); the
   * evidence stays in ordinary S3 behind a pointer.
   */
  val VectorMetadataFields: Vector[String] =
    Vector(
      "summaryKind",
      "subjectIds",
      DerivedAttribute.Key.attributeName,
      DerivedAttribute.StartYear.attributeName,
      DerivedAttribute.EndYear.attributeName,
      "templateVersion"
    )

  /** Validation errors of a manifest (empty when valid). */
  def manifestErrors(m: LoadManifest): Vector[String] =
    summon[Validator[LoadManifest]].errors(m, "").map(e => s"${e.path}: ${e.message}")

  /**
   * Every `PathEvidence.errors` message of the exported paths, plus every record's own validation
   * messages. Bounded driver collection: one row per benchmark pair and window, and at most
   * `maxDepth` hops each.
   */
  def pathEvidenceErrors(results: DataFrame, hops: DataFrame): (Int, Vector[String]) =
    val rs  = results.collect().toVector.map(ContractRows.pathResult)
    val hs  = hops.collect().toVector.map(ContractRows.pathHop).groupBy(_.pathResultId)
    val own =
      rs.flatMap(r => summon[Validator[PathResult]].errors(r, r.pathResultId)) ++
        hs.values.flatten.toVector.flatMap(h =>
          summon[Validator[PathHopEvidence]].errors(h, s"${h.pathResultId}#${h.hopIndex}")
        )
    val cross = rs.flatMap(r =>
      PathEvidence
        .errors(r, hs.getOrElse(r.pathResultId, Vector.empty))
        .map(e => e.copy(path = s"${r.pathResultId}.${e.path}"))
    )
    val orphanHops = hs.keySet -- rs.map(_.pathResultId).toSet
    (
      rs.size,
      (own ++ cross).map(e => s"${e.path}: ${e.message}") ++
        orphanHops.toVector.sorted.map(id => s"hops of '$id' have no exported result")
    )
