package scholarchain.spark

import org.apache.spark.sql.functions as F
import org.apache.spark.sql.types.{DataTypes, StructType}

/** Untrusted-text handling of job 10 ([[SemanticSummaries.clean]]), by hand. */
class SummaryTextSuite extends SparkTestSession:

  private val schema = new StructType().add("t", DataTypes.StringType)

  private def cleaned(max: Int, values: String*): Vector[String] =
    df(schema, values.map(v => Seq(v)))
      .select(SemanticSummaries.clean(F.col("t"), max).as("c"))
      .collect()
      .toVector
      .map(_.getString(0))

  test("control, format, and separator characters become spaces; quotes become single quotes") {
    val hostile = "\u0000 Evil\nTitle \"quoted\"\t%s {{x}}‮end !"
    assertEquals(cleaned(200, hostile), Vector("Evil Title 'quoted' %s {{x}} end !"))
  }

  test(
    "titles are cut by code points, never inside a surrogate pair, and blanks get a placeholder"
  ) {
    val faces = "😀😁😂" // three code points, six UTF-16 units
    assertEquals(
      cleaned(2, faces, "   ", null),
      Vector("😀😁", "[untitled]", "[untitled]")
    )
    assertEquals(
      cleaned(11, "Evil Title of x"),
      Vector("Evil Title")
    ) // cut to "Evil Title ", trimmed
  }
