package scholarchain.spark

import org.apache.spark.sql.{Column, DataFrame, SparkSession, functions as F}
import org.apache.spark.sql.types.{ArrayType, DataTypes, StructType}

/**
 * Explicit read schemas for the versioned upstream files (core wire records as JSON Lines). Only
 * the fields the Spark jobs use are declared; JSON fields outside a schema are ignored by the
 * reader. Field names and types follow the core records (`AuthorMention`, `AuthorPaperRecord`,
 * `MentionPairCandidate`, `WorkRecord`, `Venue`, `Institution`, `Topic`, `MatchDecision`,
 * `Provenance`).
 */
object InputSchemas:
  private def str  = DataTypes.StringType
  private def int  = DataTypes.IntegerType
  private def dbl  = DataTypes.DoubleType
  private def strs = ArrayType(DataTypes.StringType, true)

  val Provenance: StructType = new StructType()
    .add("sourceDataset", str)
    .add("snapshot", str)
    .add("sourceRecordId", str)
    .add("runId", str)
    .add("policyVersion", str)
    .add("contentHash", str)
    .add("schemaVersion", str)

  val AuthorMention: StructType = new StructType()
    .add("mentionId", str)
    .add("workId", str)
    .add("position", int)
    .add("rawName", str)
    .add("normalizedName", str)
    .add("sourceResearcherIds", strs)
    .add("affiliationIds", strs)
    .add("provenance", Provenance)

  val AuthorPaper: StructType = new StructType()
    .add("mentionId", str)
    .add("workId", str)
    .add("position", int)
    .add("teamSize", int)
    .add("year", int)
    .add("provenance", Provenance)

  val MentionPair: StructType = new StructType()
    .add("mentionA", str)
    .add("mentionB", str)
    .add("positionA", int)
    .add("positionB", int)
    .add("workId", str)
    .add("year", int)
    .add("teamSize", int)
    .add("provenance", Provenance)

  val Work: StructType = new StructType()
    .add("workId", str)
    .add("source", str)
    .add("sourceRecordId", str)
    .add("title", str)
    .add("normalizedTitle", str)
    .add("year", int)
    .add("venueId", str)
    .add("doi", str)
    .add("arxivId", str)
    .add("provenance", Provenance)

  val Venue: StructType = new StructType()
    .add("venueId", str)
    .add("name", str)
    .add("venueType", str)
    .add("provenance", Provenance)

  val Institution: StructType = new StructType()
    .add("institutionId", str)
    .add("name", str)
    .add("countryCode", str)
    .add("provenance", Provenance)

  val Topic: StructType = new StructType()
    .add("topicId", str)
    .add("name", str)
    .add("provenance", Provenance)

  val WorkTopicLink: StructType = new StructType()
    .add("linkId", str)
    .add("workId", str)
    .add("topicId", str)
    .add("score", dbl)
    .add("provenance", Provenance)

  val Decision: StructType = new StructType()
    .add("sourceId", str)
    .add("targetId", str)
    .add("decision", str)
    .add("confidence", dbl)
    .add("reasonCodes", strs)
    .add("provenance", Provenance)

/** The upstream tables of one run, as DataFrames. */
final case class InputTables(
    mentions: DataFrame,
    authorPapers: DataFrame,
    mentionPairs: DataFrame,
    works: DataFrame,
    venues: DataFrame,
    institutions: DataFrame,
    topics: DataFrame,
    topicLinks: DataFrame,
    researcherDecisions: DataFrame,
    workDecisions: DataFrame
)

object InputTables:
  /** J07 export directories below the Hadoop run root. */
  val HadoopTables: Vector[String] = Vector(
    "author-mentions",
    "author-papers",
    "mention-pair-candidates",
    "works",
    "venues",
    "institutions",
    "topics",
    "work-topic-links"
  )

  /** Decision directories below the decision root. */
  val DecisionTables: Vector[String] = Vector("researcher-decisions", "work-decisions")

  val ExportDir: String = "j07-export"

  /**
   * Read JSON Lines below `dir` recursively. Partition discovery is off (`recursiveFileLookup`), so
   * Hadoop's `source=...` directories never add or clash with columns; files whose names start with
   * `_` or `.` (`_SUCCESS`, checksums) are skipped by Spark. Malformed lines fail the run
   * (`FAILFAST`): upstream files are validated records, so a parse error is an input fault.
   */
  def readJsonLines(spark: SparkSession, dir: String, schema: StructType): DataFrame =
    spark.read
      .option("recursiveFileLookup", "true")
      .option("mode", "FAILFAST")
      .schema(schema)
      .json(dir)

  def read(spark: SparkSession, hadoopRunRoot: String, decisionRoot: String): InputTables =
    def hadoop(name: String, schema: StructType): DataFrame =
      readJsonLines(spark, s"$hadoopRunRoot/$ExportDir/$name", schema)
    def decisions(name: String): DataFrame =
      readJsonLines(spark, s"$decisionRoot/$name", InputSchemas.Decision)
    InputTables(
      mentions = hadoop("author-mentions", InputSchemas.AuthorMention),
      authorPapers = hadoop("author-papers", InputSchemas.AuthorPaper),
      mentionPairs = hadoop("mention-pair-candidates", InputSchemas.MentionPair),
      works = hadoop("works", InputSchemas.Work),
      venues = hadoop("venues", InputSchemas.Venue),
      institutions = hadoop("institutions", InputSchemas.Institution),
      topics = hadoop("topics", InputSchemas.Topic),
      topicLinks = hadoop("work-topic-links", InputSchemas.WorkTopicLink),
      researcherDecisions = decisions("researcher-decisions"),
      workDecisions = decisions("work-decisions")
    )

  /**
   * Decision rows reduced to what clustering needs: `(sourceId, targetId, decision, confidence,
   * candidateId, matchPath)`. The match path is the first reason code that starts with
   * `MATCH_PATH_` (null when there is none).
   */
  def decisionEdges(decisions: DataFrame): DataFrame =
    decisions.select(
      F.col("sourceId"),
      F.col("targetId"),
      F.col("decision"),
      F.col("confidence"),
      F.col("provenance.sourceRecordId").as("candidateId"),
      F.try_element_at(
        F.filter(F.col("reasonCodes"), (c: Column) => c.startsWith("MATCH_PATH_")),
        F.lit(1)
      ).as("matchPath")
    )
