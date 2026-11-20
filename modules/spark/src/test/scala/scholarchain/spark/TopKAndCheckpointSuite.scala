package scholarchain.spark

import java.nio.file.Files
import org.apache.spark.sql.{Column, DataFrame, functions as F}
import org.apache.spark.sql.execution.{SparkPlan, TakeOrderedAndProjectExec}
import org.apache.spark.sql.execution.window.WindowExec
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.types.{DataTypes, StructType}

/**
 * Phase 11 work order 24, by hand:
 *   - B03b-3: [[SemanticSummaries.topK]] selects exactly the rows, in exactly the order, of the
 *     unpartitioned `row_number()` window it replaced, and is planned without a window;
 *   - B03-12: [[Checkpoints.AttemptCleanup]] removes only the attempt directory it owns.
 */
class TopKAndCheckpointSuite extends SparkTestSession:

  /** The replaced form: `row_number()` over an unpartitioned window, then `rank <= k`, by rank. */
  private def windowReference(df: DataFrame, k: Int, order: Seq[Column]): DataFrame =
    df.withColumn("__rank", F.row_number().over(Window.orderBy(order*)))
      .filter(F.col("__rank") <= k)
      .orderBy("__rank")
      .drop("__rank")

  private def ordered(df: DataFrame): Vector[String] =
    df.collect().toVector.map(r => show(r))

  private def plan(df: DataFrame): SparkPlan = df.queryExecution.sparkPlan

  private def unpartitionedWindows(p: SparkPlan): Seq[WindowExec] =
    p.collect { case w: WindowExec if w.partitionSpec.isEmpty => w }

  private def topKNodes(p: SparkPlan): Seq[TakeOrderedAndProjectExec] =
    p.collect { case t: TakeOrderedAndProjectExec => t }

  // 61 works over 7 partitions: team sizes 1 to 4 (many ties), every fifth year missing (null), and
  // work IDs that do not sort like the row order, so ties fall through to the year, then the ID.
  private lazy val works: DataFrame =
    val schema = new StructType()
      .add("workId", DataTypes.StringType, false)
      .add("teamSize", DataTypes.IntegerType, false)
      .add("year", DataTypes.IntegerType, true)
    df(
      schema,
      (0 to 60).map { i =>
        Seq(
          f"w${(i * 37) % 61}%03d",
          1 + (i * 7) % 4,
          if i % 5 == 0 then null else Integer.valueOf(2000 + (i * 3) % 9)
        )
      }
    ).repartition(7)

  private lazy val topics: DataFrame =
    val schema = new StructType()
      .add("topicId", DataTypes.StringType, false)
      .add("linkedWorks", DataTypes.LongType, false)
    df(schema, (0 until 23).map(i => Seq(s"openalex:T${(i * 11) % 23}", (i % 4).toLong)))
      .repartition(5)

  test("B03b-3: topK selects the window form's rows in the window form's order, for every k") {
    Seq(0, 1, 2, 3, 5, 17, 60, 61, 75).foreach { k =>
      val got = ordered(SemanticSummaries.topK(works, k, SemanticSummaries.WorkOrder*))
      val ref = ordered(windowReference(works, k, SemanticSummaries.WorkOrder))
      assertEquals(got, ref, s"WORK k=$k")
      assertEquals(got.size, math.min(k, 61), s"WORK k=$k")
      val gotT = ordered(SemanticSummaries.topK(topics, k, SemanticSummaries.TopicOrder*))
      val refT = ordered(windowReference(topics, k, SemanticSummaries.TopicOrder))
      assertEquals(gotT, refT, s"TOPIC k=$k")
    }
    // By hand: team size 4 needs i * 7 % 4 == 3, so i = 1, 5, 9, ..., 57; years are 2000 + (3i % 9),
    // null for i = 5, 25, 45. The most recent is 2006 (i = 17, 29, 41, 53), and the smallest work
    // ID of those wins: (17*37)%61 = 19, (29*37)%61 = 36, (41*37)%61 = 53, (53*37)%61 = 9: w009.
    val first = SemanticSummaries.topK(works, 1, SemanticSummaries.WorkOrder*).collect().head
    assertEquals(first.getAs[Int]("teamSize"), 4)
    assertEquals(first.getAs[Int]("year"), 2006)
    assertEquals(first.getAs[String]("workId"), "w009")
  }

  test("B03b-3: topK is planned as a distributed top-K with no unpartitioned window") {
    val p = plan(SemanticSummaries.topK(works, 3, SemanticSummaries.WorkOrder*))
    assertEquals(unpartitionedWindows(p).size, 0, p.toString)
    assertEquals(topKNodes(p).size, 1, p.toString)
    assertEquals(topKNodes(p).head.limit, 3)
    // The detector does see the replaced form.
    val old = plan(windowReference(works, 3, SemanticSummaries.WorkOrder))
    assertEquals(unpartitionedWindows(old).size, 1, old.toString)
    intercept[IllegalArgumentException](SemanticSummaries.topK(works, -1, F.col("workId")))
  }

  test("B03-12: the cleanup removes exactly its own attempt directory, once") {
    val root     = tempDir("sc-ckpt-cleanup")
    val runRoot  = root.resolve("ckpt").resolve("run-x")
    val attempt  = runRoot.resolve("attempt-1")
    val sibling  = runRoot.resolve("attempt-2")
    val outside  = root.resolve("outputs")
    val dataFile = attempt.resolve("rdd-1").resolve("part-00000")
    Seq(dataFile.getParent, sibling, outside).foreach(Files.createDirectories(_))
    Files.writeString(dataFile, "checkpoint bytes")
    val c = new Checkpoints.AttemptCleanup(spark, runRoot.toString, attempt.toString)
    val r = c.remove()
    assert(r.removed, r.toString)
    assertEquals(r.error, None)
    assert(!Files.exists(attempt))
    // A concurrent attempt of the same run and the run checkpoint root are left alone.
    assert(Files.isDirectory(sibling))
    assert(Files.isDirectory(runRoot))
    // A second call returns the first result and touches nothing.
    assertEquals(c.remove(), r)
    c.bestEffort()
    assert(Files.isDirectory(sibling))
    assertEquals(r.json("removed").bool, true)
    assertEquals(r.json("attemptDir").str, attempt.toString)
  }

  test("B03-12: the cleanup refuses a directory that is not an attempt of the run") {
    val root    = tempDir("sc-ckpt-refuse")
    val runRoot = root.resolve("ckpt").resolve("run-x")
    val outside = root.resolve("export")
    val nested  = runRoot.resolve("a").resolve("b")
    Seq(runRoot, outside, nested).foreach(Files.createDirectories(_))
    Seq(outside, nested, runRoot).foreach { dir =>
      val r = new Checkpoints.AttemptCleanup(spark, runRoot.toString, dir.toString).remove()
      assert(!r.removed, dir.toString)
      assert(r.error.exists(_.contains("not a direct child")), r.toString)
      assert(Files.isDirectory(dir), dir.toString)
    }
  }

  test("B03-12: forRun sets a fresh attempt directory below the run checkpoint root") {
    val root    = tempDir("sc-ckpt-forrun")
    val runRoot = root.resolve("run-y").toString
    val before  = spark.sparkContext.getCheckpointDir
    try
      val c   = Checkpoints.forRun(spark, runRoot)
      val dir = spark.sparkContext.getCheckpointDir.get
      assert(dir.contains("run-y/"), dir)
      // A checkpoint lands in the attempt directory, and the cleanup removes it.
      val one = spark.range(3).toDF("n")
      assertEquals(Checkpoints.reliable(one).count(), 3L)
      val path = new org.apache.hadoop.fs.Path(dir)
      val fs   = path.getFileSystem(spark.sparkContext.hadoopConfiguration)
      assert(fs.listStatus(path).nonEmpty)
      val r = c.remove()
      assert(r.removed, r.toString)
      assert(!fs.exists(path))
      assert(Files.isDirectory(java.nio.file.Path.of(runRoot)))
    finally before.foreach(d => spark.sparkContext.setCheckpointDir(d))
  }
