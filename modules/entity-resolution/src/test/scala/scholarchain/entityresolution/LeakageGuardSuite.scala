package scholarchain.entityresolution

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*

/**
 * Leakage guard: matching, feature, scoring, and adjudication code must never read gold files or
 * depend on the evaluation or review-queue code. Only `evaluation/` and `review/` may refer to
 * them; every other main source file of the module is scanned.
 */
class LeakageGuardSuite extends munit.FunSuite:

  /** Text that would let matching code see evaluation code, labels, or the gold location. */
  val Forbidden: Vector[String] = Vector(
    "entityresolution.evaluation",
    "entityresolution.review",
    "import evaluation",
    "import review",
    "review.",
    "evaluation.",
    "GoldSet",
    "GoldLabel",
    "LabeledPair",
    "ReviewQueue",
    "SplitRule",
    "Split",
    "Evaluation",
    "review-queue",
    "gold/",
    "/gold",
    ".tsv"
  )

  /**
   * Text removed before matching.
   *
   * `OversizeBlockPolicy.Split` (a core blocking policy) is the only allowed use of `Split`.
   */
  val Allowed: Vector[String] = Vector("OversizeBlockPolicy.Split")

  val Exempt: Vector[String] = Vector("evaluation", "review")

  def violations(text: String): Vector[String] =
    val scanned = Allowed.foldLeft(text)((t, a) => t.replace(a, " "))
    Forbidden.filter(scanned.contains)

  private def mainRoot: Path =
    Vector(
      Paths.get("modules/entity-resolution/src/main/scala/scholarchain/entityresolution"),
      Paths.get("src/main/scala/scholarchain/entityresolution")
    ).find(Files.isDirectory(_))
      .getOrElse(
        fail("cannot find the entity-resolution main sources from " + Paths.get("").toAbsolutePath)
      )

  private def matchingSources: Vector[Path] =
    val root = mainRoot
    val s    = Files.walk(root)
    try
      s.iterator()
        .asScala
        .filter(p => Files.isRegularFile(p) && p.toString.endsWith(".scala"))
        .filterNot(p => Exempt.contains(root.relativize(p).getName(0).toString))
        .toVector
        .sortBy(_.toString)
    finally s.close()

  test("the guard detects a planted reference") {
    assertEquals(
      violations("import scholarchain.entityresolution.evaluation.GoldSet"),
      Vector("entityresolution.evaluation", "evaluation.", "GoldSet")
    )
    assertEquals(
      violations("""val p = "modules/entity-resolution/gold/review-queue-v1.tsv""""),
      Vector("review-queue", "gold/", "/gold", ".tsv")
    )
    assertEquals(violations("object ResearcherFeatures"), Vector.empty)
  }

  test("the guard detects the queue v4 forms: split, evaluation, and qualified names") {
    assertEquals(violations("val r = SplitRule.assign(id)"), Vector("SplitRule", "Split"))
    assertEquals(violations("def f(s: Split) = s"), Vector("Split"))
    assertEquals(violations("val e = Evaluation.metrics(rows)"), Vector("Evaluation"))
    assertEquals(violations("val g: GoldSet = ???"), Vector("GoldSet"))
    assertEquals(violations("import review.Stratum"), Vector("import review", "review."))
    assertEquals(violations("val x = review.Stratum.RLlmBand"), Vector("review."))
    assertEquals(
      violations("import evaluation.SamplingDesign"),
      Vector("import evaluation", "evaluation.")
    )
    assertEquals(violations("val y = evaluation.Predictions"), Vector("evaluation."))
    // The blocking-policy enum value is the one allowed use of the word, and only in that form.
    assertEquals(violations("policy == OversizeBlockPolicy.Split"), Vector.empty)
    assertEquals(violations("policy == Split"), Vector("Split"))
  }

  test(
    "matching, feature, scoring, and adjudication sources never reference evaluation or gold data"
  ) {
    val files = matchingSources
    val names = files.map(_.getFileName.toString).toSet
    // The scan must cover the real matching code, or it proves nothing.
    Vector(
      "ResearcherFeatures.scala",
      "WorkFeatures.scala",
      "MatchPolicy.scala",
      "ScoringPolicy.scala",
      "Adjudication.scala"
    )
      .foreach(n => assert(names.contains(n), s"$n not scanned; scanned: ${names.toSeq.sorted}"))
    val found = files.flatMap { p =>
      violations(new String(Files.readAllBytes(p), StandardCharsets.UTF_8)).map(v => s"$p: $v")
    }
    assertEquals(found, Vector.empty)
  }
