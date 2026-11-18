package scholarchain.spark

import org.apache.spark.sql.{Column, DataFrame, functions as F}
import org.apache.spark.sql.expressions.Window
import scholarchain.core.RecordKind

/**
 * Job 1: canonical researchers, works, authorship (AUTHORED), publication teams, venues,
 * institutions, and topics.
 *
 * '''Researchers.''' Author mentions are clustered by [[ClusterResolution]] over `ACCEPTED`
 * researcher decisions only. Each final cluster is one canonical researcher.
 *
 * Researcher ID (core `ResearcherId` precedence, with a uniqueness guard): the cluster's ORCID iD
 * when its members carry exactly one distinct valid ORCID iD and no other cluster carries it; else
 * its OpenAlex author ID under the same rule; else `sc:r:v1:<idHash(anchor)>` with the anchor the
 * minimum member mention ID. The guard keeps distinct clusters from receiving one ID (which would
 * merge them silently). Its limitation: an external ID can stop being unique when new data adds
 * another cluster with it, so the ID of that researcher changes to the next rule.
 *
 * `externalIds` holds the members' source researcher IDs that core `ResearcherId.validate` accepts
 * (checksum-valid ORCID iDs and `openalex:A` IDs); any other value is kept in the
 * `rejectedExternalIds` extension column instead of being dropped silently.
 *
 * Display name: the member `rawName` that occurs most often; ties go to the longer name, then the
 * smaller string (ordinal); `normalizedName` comes from the same mention group.
 *
 * '''Works.''' Works are clustered the same way over `ACCEPTED` work decisions. The canonical work
 * ID of a cluster follows core `WorkId` precedence: the smallest `doi:` member ID, else the
 * smallest `arxiv:`, else the smallest source-native ID. The canonical work's year is the earliest
 * year of its source records (`yearConflict` marks records that disagree); title, normalized title,
 * DOI, and arXiv ID come from a representative source record (the one whose work ID is the
 * canonical ID, preferring records with a year, then the smallest `(source, sourceRecordId)`); the
 * venue is the representative's, else the smallest venue named by any member record.
 *
 * '''AUTHORED.''' One `AuthorshipRecord` per author-paper row whose mention and work resolve. The
 * work is the canonical work, the year is the canonical work's year, and `resolutionConfidence` is
 * 1.0 for a mention that stays its own researcher and, for a merged mention, the highest confidence
 * of an `ACCEPTED` decision incident to it (clamped to `[0, 1]`). Rows with an unknown mention or
 * work are excluded and recorded as violations.
 *
 * '''Publication teams.''' The distinct canonical researchers of each canonical work (the team
 * after resolution), sorted; `teamSize` is their number. Two mentions of one researcher on one work
 * count once.
 *
 * '''Venues, institutions, topics.''' One row per ID; when several source records describe one ID,
 * the row with the smallest `(sourceDataset, sourceRecordId)` is kept.
 *
 * Shuffle boundaries: clustering ([[ConnectedComponents]]); mention and decision joins keyed by
 * mention ID; `groupBy(anchor)` for researcher aggregation and the display-name window; work joins
 * keyed by work ID; `groupBy(canonical work ID)` for works and teams. Every join is a sort-merge or
 * broadcast join chosen by Spark from table sizes.
 */
object CanonicalBuilder:

  final case class Output(
      researchers: DataFrame,
      mentionResolution: DataFrame,
      works: DataFrame,
      workResolution: DataFrame,
      authored: DataFrame,
      teams: DataFrame,
      venues: DataFrame,
      institutions: DataFrame,
      topics: DataFrame,
      violations: DataFrame,
      researcherIterations: Int,
      researcherConverged: Boolean,
      workIterations: Int,
      workConverged: Boolean
  )

  val CanonicalWorkSchemaVersion: String     = "canonical-work-v1"
  val MentionResolutionSchemaVersion: String = "mention-resolution-v1"
  val WorkResolutionSchemaVersion: String    = "work-resolution-v1"

  /** Keep one row per key: the one with the smallest `order` columns (deterministic). */
  def firstBy(df: DataFrame, keys: Seq[String], order: Seq[Column]): DataFrame =
    val w = Window.partitionBy(keys.map(F.col)*).orderBy(order*)
    df.withColumn("__rank", F.row_number().over(w)).filter(F.col("__rank") === 1).drop("__rank")

  private def clamp01(c: Column): Column = F.least(F.greatest(c, F.lit(0.0)), F.lit(1.0))

  def build(in: InputTables, ctx: RunContext): Output =
    val spec = ctx.spec

    val mentions = firstBy(
      in.mentions,
      Seq("mentionId"),
      Seq(F.col("provenance.sourceDataset"), F.col("provenance.sourceRecordId"), F.col("position"))
    )

    // ---- researcher clusters -------------------------------------------------------------
    val researcherDecisions = InputTables.decisionEdges(in.researcherDecisions)
    val rc                  = ClusterResolution.run(
      "AUTHOR_MENTION",
      mentions.select(F.col("mentionId").as("id")),
      researcherDecisions,
      spec.policy,
      spec.clusterMaxIterations,
      spec.checkpointInterval
    )

    // Checkpointed: `members` feeds five aggregations below (plan truncation, see ClusterResolution).
    val members = rc.assignment.join(mentions, F.col("id") === F.col("mentionId")).checkpoint(true)

    val allExternalIds = members
      .select(F.col("anchor"), F.explode(F.col("sourceResearcherIds")).as("extId"))
      .distinct()
      .withColumn(
        "valid",
        SparkIds.isOrcidId("extId") || SparkIds.isOpenAlexAuthorId(F.col("extId"))
      )
    // Only IDs in a form core `ResearcherId.validate` accepts become `externalIds`; any other value
    // a mention carries is kept visible in the `rejectedExternalIds` extension column.
    val externalIds     = allExternalIds.filter(F.col("valid")).drop("valid")
    val externalIdLists = allExternalIds
      .groupBy("anchor")
      .agg(
        F.array_sort(F.collect_set(F.when(F.col("valid"), F.col("extId")))).as("externalIds"),
        F.array_sort(F.collect_set(F.when(!F.col("valid"), F.col("extId"))))
          .as("rejectedExternalIds")
      )
    def chosen(valid: Column, name: String): DataFrame =
      val ids    = externalIds.filter(valid)
      val owners = ids.groupBy("extId").agg(F.count_distinct(F.col("anchor")).as("owners"))
      ids
        .join(owners, Seq("extId"))
        .groupBy("anchor")
        .agg(
          F.count_distinct(F.col("extId")).as("n"),
          F.min("extId").as("extId"),
          F.max("owners").as("owners")
        )
        .select(
          F.col("anchor"),
          F.when(F.col("n") === 1 && F.col("owners") === 1, F.col("extId")).as(name),
          (F.col("n") > 1).as(s"${name}Multiple"),
          (F.col("owners") > 1).as(s"${name}Shared")
        )
    val orcid    = chosen(SparkIds.isOrcidId("extId"), "orcid")
    val openAlex = chosen(SparkIds.isOpenAlexAuthorId(F.col("extId")), "openAlex")

    val nameRank = Window
      .partitionBy("anchor")
      .orderBy(
        F.col("n").desc,
        F.length(F.col("rawName")).desc,
        F.col("rawName").asc,
        F.col("normalizedName").asc
      )
    val names = members
      .groupBy("anchor", "rawName", "normalizedName")
      .agg(F.count(F.lit(1)).as("n"))
      .withColumn("__rank", F.row_number().over(nameRank))
      .filter(F.col("__rank") === 1)
      .select(F.col("anchor"), F.col("rawName").as("displayName"), F.col("normalizedName"))

    val clusters = members
      .groupBy("anchor")
      .agg(
        F.array_sort(F.collect_list(F.col("mentionId"))).as("memberMentionIds"),
        F.array_sort(F.array_distinct(F.flatten(F.collect_list(F.col("affiliationIds")))))
          .as("institutionIds"),
        F.max("clusterSize").as("clusterSize"),
        F.max("isolated").as("isolated")
      )
      .join(names, Seq("anchor"))
      .join(externalIdLists, Seq("anchor"), "left")
      .join(orcid, Seq("anchor"), "left")
      .join(openAlex, Seq("anchor"), "left")
      .withColumn(
        "researcherId",
        F.coalesce(
          F.col("orcid"),
          F.col("openAlex"),
          SparkIds.scholarChainResearcherId(F.col("anchor"))
        )
      )
      .withColumn(
        "idBasis",
        F.when(F.col("orcid").isNotNull, F.lit("ORCID"))
          .when(F.col("openAlex").isNotNull, F.lit("OPENALEX"))
          .otherwise(F.lit("SCHOLARCHAIN"))
      )
      .checkpoint(true) // reused by the researcher and mention-resolution tables

    val researcherVersion = RecordKind.CanonicalResearcher.current
    val researchers       = clusters.select(
      F.lit(researcherVersion).as("schemaVersion"),
      F.col("researcherId"),
      F.col("displayName"),
      F.col("normalizedName"),
      F.coalesce(F.col("externalIds"), F.array().cast("array<string>")).as("externalIds"),
      F.col("memberMentionIds"),
      F.col("institutionIds"),
      ctx.derivedProvenance(F.col("anchor"), researcherVersion).as("provenance"),
      // Extension columns (not core contract fields):
      F.col("idBasis"),
      F.coalesce(F.col("rejectedExternalIds"), F.array().cast("array<string>"))
        .as("rejectedExternalIds"),
      F.col("clusterSize"),
      F.col("isolated"),
      F.coalesce(F.col("orcidMultiple"), F.lit(false)).as("multipleOrcids"),
      F.coalesce(F.col("orcidShared"), F.lit(false)).as("orcidSharedWithOtherCluster"),
      F.coalesce(F.col("openAlexMultiple"), F.lit(false)).as("multipleOpenAlexIds"),
      F.coalesce(F.col("openAlexShared"), F.lit(false)).as("openAlexSharedWithOtherCluster")
    )

    // ---- mention resolution ---------------------------------------------------------------
    val endpointOutcomes = researcherDecisions
      .select(F.col("sourceId").as("id"), F.col("decision"))
      .union(researcherDecisions.select(F.col("targetId").as("id"), F.col("decision")))
      .groupBy("id")
      .agg(
        F.sum(F.when(F.col("decision") === ClusterResolution.Accepted, 1).otherwise(0)).as("acc"),
        F.sum(F.when(F.col("decision") === ClusterResolution.Rejected, 1).otherwise(0)).as("rej"),
        F.sum(F.when(F.col("decision") === ClusterResolution.Unresolved, 1).otherwise(0)).as("unr"),
        F.sum(F.when(F.col("decision") === ClusterResolution.Conflict, 1).otherwise(0)).as("con")
      )
    val zero              = F.lit(0L)
    val mentionResolution = rc.assignment
      .join(clusters.select("anchor", "researcherId"), Seq("anchor"))
      .join(endpointOutcomes, Seq("id"), "left")
      .select(
        F.lit(MentionResolutionSchemaVersion).as("schemaVersion"),
        F.col("id").as("mentionId"),
        F.col("researcherId"),
        F.col("anchor"),
        F.col("clusterSize"),
        F.col("isolated"),
        F.coalesce(F.col("acc").cast("long"), zero).as("acceptedDecisions"),
        F.coalesce(F.col("rej").cast("long"), zero).as("rejectedDecisions"),
        F.coalesce(F.col("unr").cast("long"), zero).as("unresolvedDecisions"),
        F.coalesce(F.col("con").cast("long"), zero).as("conflictDecisions"),
        F.when(
          F.col("clusterSize") > 1,
          clamp01(F.coalesce(F.col("maxAcceptedConfidence"), F.lit(1.0)))
        ).otherwise(F.lit(1.0))
          .as("resolutionConfidence")
      )
      .withColumn(
        "status",
        F.when(F.col("clusterSize") > 1, F.lit("MERGED"))
          .when(F.col("isolated"), F.lit("ISOLATED_BY_VIOLATION"))
          .when(F.col("unresolvedDecisions") > 0, F.lit("UNRESOLVED"))
          .when(F.col("conflictDecisions") > 0, F.lit("CONFLICT"))
          .when(F.col("rejectedDecisions") > 0, F.lit("REJECTED_ONLY"))
          .otherwise(F.lit("NEVER_COMPARED"))
      )

    // ---- work clusters and canonical works ------------------------------------------------
    val workRows = firstBy(
      in.works,
      Seq("workId", "source", "sourceRecordId"),
      Seq(F.col("title"), F.col("year"))
    )
    val wc = ClusterResolution.run(
      "WORK",
      workRows.select(F.col("workId").as("id")),
      InputTables.decisionEdges(in.workDecisions),
      spec.policy,
      spec.clusterMaxIterations,
      spec.checkpointInterval
    )
    val rank = F
      .when(F.col("id").startsWith("doi:"), 0)
      .when(F.col("id").startsWith("arxiv:"), 1)
      .otherwise(2)
    val canonicalIds = wc.assignment
      .groupBy("anchor")
      .agg(
        F.min(F.struct(rank.as("rank"), F.col("id").as("id"))).getField("id").as("canonicalWorkId")
      )
    val workResolution = wc.assignment
      .join(canonicalIds, Seq("anchor"))
      .select(
        F.lit(WorkResolutionSchemaVersion).as("schemaVersion"),
        F.col("id").as("workId"),
        F.col("canonicalWorkId"),
        F.col("anchor"),
        F.col("clusterSize"),
        F.col("isolated")
      )
      .checkpoint(true) // reused by works, AUTHORED, and the written work-resolution table

    val representative = F.min(
      F.struct(
        F.when(F.col("workId") === F.col("canonicalWorkId"), 0).otherwise(1).as("o1"),
        F.when(F.col("year").isNull, 1).otherwise(0).as("o2"),
        F.col("source"),
        F.col("sourceRecordId"),
        F.col("title"),
        F.col("normalizedTitle"),
        F.col("venueId"),
        F.col("doi"),
        F.col("arxivId")
      )
    )
    val works = workRows
      .join(workResolution.select("workId", "canonicalWorkId"), Seq("workId"))
      .groupBy("canonicalWorkId")
      .agg(
        representative.as("rep"),
        F.min("year").as("year"),
        F.max("year").as("maxYear"),
        F.min("venueId").as("anyVenueId"),
        F.array_sort(F.collect_set(F.col("workId"))).as("memberWorkIds"),
        F.array_sort(F.collect_set(F.struct(F.col("source"), F.col("sourceRecordId"))))
          .as("sourceRecords")
      )
      .select(
        F.lit(CanonicalWorkSchemaVersion).as("schemaVersion"),
        F.col("canonicalWorkId").as("workId"),
        F.col("rep.title").as("title"),
        F.col("rep.normalizedTitle").as("normalizedTitle"),
        F.col("year"),
        F.coalesce(F.col("rep.venueId"), F.col("anyVenueId")).as("venueId"),
        F.col("rep.doi").as("doi"),
        F.col("rep.arxivId").as("arxivId"),
        F.col("memberWorkIds"),
        F.col("sourceRecords"),
        F.size(F.col("sourceRecords")).as("sourceRecordCount"),
        F.coalesce(F.col("year") =!= F.col("maxYear"), F.lit(false)).as("yearConflict"),
        ctx
          .provenance(
            F.col("rep.source"),
            F.col("rep.sourceRecordId"),
            CanonicalWorkSchemaVersion,
            SparkIds.contentHash(F.col("rep.title"))
          )
          .as("provenance")
      )

    // ---- AUTHORED --------------------------------------------------------------------------
    val papers = firstBy(
      in.authorPapers,
      Seq("mentionId", "workId"),
      Seq(F.col("provenance.sourceDataset"), F.col("provenance.sourceRecordId"), F.col("position"))
    )
    val resolvedPapers = papers
      .join(
        mentionResolution.select("mentionId", "researcherId", "resolutionConfidence"),
        Seq("mentionId"),
        "left"
      )
      .join(workResolution.select("workId", "canonicalWorkId"), Seq("workId"), "left")
      .join(
        works.select(
          F.col("workId").as("canonicalWorkId"),
          F.col("year").as("canonicalYear"),
          F.lit(true).as("workExists")
        ),
        Seq("canonicalWorkId"),
        "left"
      )
    val authorshipVersion = RecordKind.Authorship.current
    val authored          = resolvedPapers
      .filter(F.col("researcherId").isNotNull && F.col("workExists").isNotNull)
      .select(
        F.lit(authorshipVersion).as("schemaVersion"),
        F.col("canonicalWorkId").as("workId"),
        F.col("researcherId"),
        F.col("mentionId"),
        F.col("position"),
        F.col("canonicalYear").as("year"),
        F.col("resolutionConfidence"),
        ctx
          .provenance(
            F.col("provenance.sourceDataset"),
            F.col("provenance.sourceRecordId"),
            authorshipVersion
          )
          .as("provenance")
      )
    val authorshipViolations = Violations.rows(
      resolvedPapers.filter(F.col("researcherId").isNull || F.col("workExists").isNull),
      F.when(F.col("researcherId").isNull, F.lit("AUTHORSHIP_UNKNOWN_MENTION"))
        .otherwise(F.lit("AUTHORSHIP_UNKNOWN_WORK")),
      "AUTHORSHIP",
      F.col("workId"),
      F.col("mentionId"),
      F.col("workId"),
      Violations.none,
      Violations.none,
      F.col("provenance.sourceRecordId"),
      "EXCLUDED"
    )

    // ---- publication teams ----------------------------------------------------------------
    val teamVersion = RecordKind.PublicationTeam.current
    val teams       = authored
      .groupBy("workId")
      .agg(
        F.max("year").as("year"),
        F.array_sort(F.collect_set(F.col("researcherId"))).as("researcherIds")
      )
      .select(
        F.lit(teamVersion).as("schemaVersion"),
        F.col("workId"),
        F.col("year"),
        F.col("researcherIds"),
        F.size(F.col("researcherIds")).as("teamSize"),
        ctx.derivedProvenance(F.col("workId"), teamVersion).as("provenance")
      )

    // ---- venues, institutions, topics ---------------------------------------------------------
    def entity(df: DataFrame, idCol: String, kind: RecordKind, fields: Seq[String]): DataFrame =
      firstBy(
        df.filter(F.col(idCol).isNotNull),
        Seq(idCol),
        Seq(F.col("provenance.sourceDataset"), F.col("provenance.sourceRecordId"))
      ).select(
        (Seq(F.lit(kind.current).as("schemaVersion"), F.col(idCol)) ++ fields.map(F.col) :+
          ctx
            .provenance(
              F.col("provenance.sourceDataset"),
              F.col("provenance.sourceRecordId"),
              kind.current
            )
            .as("provenance"))*
      )
    val venues       = entity(in.venues, "venueId", RecordKind.Venue, Seq("name", "venueType"))
    val institutions =
      entity(in.institutions, "institutionId", RecordKind.Institution, Seq("name", "countryCode"))
    val topics = entity(in.topics, "topicId", RecordKind.Topic, Seq("name"))

    Output(
      researchers = researchers,
      mentionResolution = mentionResolution,
      works = works,
      workResolution = workResolution,
      authored = authored,
      teams = teams,
      venues = venues,
      institutions = institutions,
      topics = topics,
      violations = rc.violations.union(wc.violations).union(authorshipViolations),
      researcherIterations = rc.iterations,
      researcherConverged = rc.converged,
      workIterations = wc.iterations,
      workConverged = wc.converged
    )
