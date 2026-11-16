package scholarchain.entityresolution

class SimilaritySuite extends munit.FunSuite:
  private val eps = 1e-4

  test("Jaro and Jaro-Winkler known answers (Winkler 1990 examples)") {
    assertEqualsDouble(Similarity.jaro("martha", "marhta"), 0.9444, eps)
    assertEqualsDouble(Similarity.jaroWinkler("martha", "marhta"), 0.9611, eps)
    assertEqualsDouble(Similarity.jaroWinkler("dwayne", "duane"), 0.8400, eps)
    assertEqualsDouble(Similarity.jaroWinkler("dixon", "dicksonx"), 0.8133, eps)
    assertEqualsDouble(Similarity.jaroWinkler("abc", "xyz"), 0.0, eps)
    assertEqualsDouble(Similarity.jaroWinkler("same", "same"), 1.0, eps)
  }

  test("Jaro-Winkler is exactly symmetric") {
    val words = Seq("smith", "smyth", "schmidt", "dicksonx", "dixon", "a", "ab", "王小明", "王明")
    for x <- words; y <- words do
      assertEquals(Similarity.jaroWinkler(x, y), Similarity.jaroWinkler(y, x))
  }

  test("empty inputs compare as zero, not as agreement") {
    assertEquals(Similarity.jaroWinkler("", ""), 0.0)
    assertEquals(Similarity.jaroWinkler(null, "x"), 0.0)
    assertEquals(Similarity.levenshteinSimilarity("", ""), 0.0)
    assertEquals(Similarity.jaccard(Set.empty[String], Set.empty[String]), 0.0)
  }

  test("Levenshtein known answers, by code point") {
    assertEquals(Similarity.levenshtein("kitten", "sitting"), 3)
    assertEquals(Similarity.levenshtein("", "abc"), 3)
    assertEquals(Similarity.levenshtein("𠀋a", "𠀋b"), 1)
    assertEqualsDouble(
      Similarity.levenshteinSimilarity("kitten", "sitting"),
      1.0 - 3.0 / 7.0,
      1e-12
    )
  }

  test("Jaccard known answers") {
    assertEqualsDouble(Similarity.jaccard(Set(1, 2, 3), Set(2, 3, 4)), 0.5, 1e-12)
    assertEqualsDouble(Similarity.jaccard(Set(1), Set(1)), 1.0, 1e-12)
  }
