package scholarchain.spark

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.execution.ExplainMode

/**
 * Physical-plan text of a DataFrame, as `explain("formatted")` prints it, returned as a string so
 * the job can save it next to its outputs (no log scraping). Building the text plans the query but
 * runs no Spark job.
 */
object Plans:
  def formatted(df: DataFrame): String =
    df.queryExecution.explainString(ExplainMode.fromString("formatted"))
