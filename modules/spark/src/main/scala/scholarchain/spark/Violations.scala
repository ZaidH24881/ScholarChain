package scholarchain.spark

import org.apache.spark.sql.{Column, DataFrame, functions as F}

/**
 * The integrity-violation table (`integrity-violations`): one row per detected problem, never a
 * silent drop. Columns:
 *
 *   - `violationType`: the code below
 *   - `entityType`: `AUTHOR_MENTION`, `WORK`, `AUTHORSHIP`, `MENTION_PAIR`, `VENUE`, `RESEARCHER`
 *   - `subjectId`: the cluster anchor, work, or record the problem is about
 *   - `relatedIdA`, `relatedIdB`: the pair or the dangling reference
 *   - `decision`, `matchPath`, `candidateId`: the entity-resolution decision involved, when any
 *   - `resolution`: what the run did (`ISOLATED`, `KEPT`, `EXCLUDED`, `REPORTED`)
 *
 * Codes:
 *   - `CLUSTER_CONTAINS_REJECTED_PAIR`, `CLUSTER_CONTAINS_CONFLICT_PAIR`: accepted links joined two
 *     entities whose own decision is `REJECTED` or `CONFLICT`
 *   - `DECISION_UNKNOWN_SUBJECT`: a decision names an ID that is not in the input entities
 *     (excluded from clustering)
 *   - `DECISION_SELF_PAIR`: a decision compares an ID with itself (excluded)
 *   - `AUTHORSHIP_UNKNOWN_MENTION`, `AUTHORSHIP_UNKNOWN_WORK`: an author-paper row references a
 *     mention or work that does not exist (excluded from AUTHORED)
 *   - `AUTHORED_DANGLING_RESEARCHER`, `AUTHORED_DANGLING_WORK`: post-build check of the written
 *     AUTHORED table against the written researcher and work tables (must be zero)
 *   - `PAIR_UNKNOWN_MENTION`, `PAIR_UNKNOWN_WORK`: a mention-pair candidate references an unknown
 *     mention or work (excluded from the coauthorship graph)
 *   - `WORK_DANGLING_VENUE`: a canonical work names a venue that is not in the venue table
 *     (reported; the reference is kept)
 *   - `RESEARCHER_ID_COLLISION`: two canonical researchers received the same ID (must be zero)
 */
object Violations:
  val Columns: Vector[String] = Vector(
    "violationType",
    "entityType",
    "subjectId",
    "relatedIdA",
    "relatedIdB",
    "decision",
    "matchPath",
    "candidateId",
    "resolution"
  )

  private def s(c: Column): Column = c.cast("string")

  /** Shape any frame into the violation columns. */
  def rows(
      df: DataFrame,
      violationType: Column,
      entityType: String,
      subjectId: Column,
      relatedIdA: Column,
      relatedIdB: Column,
      decision: Column,
      matchPath: Column,
      candidateId: Column,
      resolution: String
  ): DataFrame =
    df.select(
      s(violationType).as("violationType"),
      F.lit(entityType).as("entityType"),
      s(subjectId).as("subjectId"),
      s(relatedIdA).as("relatedIdA"),
      s(relatedIdB).as("relatedIdB"),
      s(decision).as("decision"),
      s(matchPath).as("matchPath"),
      s(candidateId).as("candidateId"),
      F.lit(resolution).as("resolution")
    )

  def none: Column = F.lit(null).cast("string")
