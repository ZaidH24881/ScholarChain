package scholarchain.spark

import org.apache.spark.sql.{Column, functions as F}
import scholarchain.core.SourceType

/**
 * Values shared by every job of one run.
 *
 * @param runId
 *   the Spark run ID (`run-<32 hex>`, core `RunId.derive` over the resolved run manifest)
 * @param snapshot
 *   the dataset snapshot tag of the Hadoop run the inputs came from
 * @param recordPolicyVersion
 *   `PolicyVersion.compose(graphPolicyVersion, Seq(erPolicyVersion, codeVersion))`, written to
 *   `provenance.policyVersion` of every derived record and hashed into coauthor edge IDs
 * @param spec
 *   the validated run specification
 */
final case class RunContext(
    runId: String,
    snapshot: String,
    recordPolicyVersion: String,
    spec: RunSpec
):

  /** A null string literal (typed, so unions and Parquet writes keep `string`). */
  def nullString: Column = F.lit(null).cast("string")

  /**
   * A core `Provenance` struct for a record derived by this run.
   *
   * @param sourceDataset
   *   wire string column (for example the dataset of the source record, or `SCHOLARCHAIN`)
   * @param sourceRecordId
   *   the source record or derived input the row traces back to
   * @param schemaVersion
   *   the enclosing record's schema version
   */
  def provenance(
      sourceDataset: Column,
      sourceRecordId: Column,
      schemaVersion: String,
      contentHash: Column = F.lit(null).cast("string")
  ): Column =
    F.struct(
      sourceDataset.cast("string").as("sourceDataset"),
      F.lit(snapshot).as("snapshot"),
      sourceRecordId.cast("string").as("sourceRecordId"),
      F.lit(runId).as("runId"),
      F.lit(recordPolicyVersion).as("policyVersion"),
      contentHash.cast("string").as("contentHash"),
      F.lit(schemaVersion).as("schemaVersion")
    )

  /** Provenance of a record derived by ScholarChain itself. */
  def derivedProvenance(sourceRecordId: Column, schemaVersion: String): Column =
    provenance(F.lit(SourceType.ScholarChain.wire), sourceRecordId, schemaVersion)
