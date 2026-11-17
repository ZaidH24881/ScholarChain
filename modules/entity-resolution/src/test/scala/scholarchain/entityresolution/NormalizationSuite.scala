package scholarchain.entityresolution

class NormalizationSuite extends munit.FunSuite:

  test("title markup: tags, entities, and LaTeX are removed and their text kept") {
    assertEquals(Normalization.stripTitleMarkup("H<sub>2</sub>O in <i>vitro</i>"), "H2O in vitro")
    assertEquals(
      Normalization.stripTitleMarkup("Graphs &amp; Trees &#233;t&#xE9;"),
      "Graphs & Trees été"
    )
    assertEquals(Normalization.stripTitleMarkup("&amp;lt;b&amp;gt;"), "&lt;b&gt;") // decoded once
    assertEquals(Normalization.stripTitleMarkup("The \\emph{$k$-core} of $G$"), "The k-core of G")
    assertEquals(Normalization.stripTitleMarkup(null), "")
  }

  test("folded titles agree across markup, case, diacritics, and punctuation") {
    assertEquals(
      Normalization.title("<i>Deep</i> Résidual Learning: for Image-Recognition."),
      Normalization.title("deep residual learning for imagerecognition")
    )
    assertEquals(Normalization.title("A \\textit{Survey} of &quot;LLMs&quot;"), "a survey of llms")
  }

  test("names: inverted order, initials, and homonym numbers reuse the name normalizer") {
    val a = Normalization.name("Wang, Yi")
    val b = Normalization.name("Yi Wang 0003")
    assertEquals(a.surnameInitialKey, b.surnameInitialKey)
    assertEquals(b.homonym, Some("0003"))
    assertEquals(Normalization.name("J. R. R. Tolkien").initials, "jrr")
  }

  test("DOI prefixes are removed and the DOI is lower-cased") {
    assertEquals(Normalization.doi("https://dx.doi.org/10.1145/ABC.1"), Right("10.1145/abc.1"))
    assertEquals(Normalization.doi("doi:10.1145/abc.1"), Right("10.1145/abc.1"))
    assert(Normalization.doi("not a doi").isLeft)
    assert(Normalization.doi(null).isLeft)
  }
