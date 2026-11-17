package scholarchain.entityresolution

class NameNormalizerSuite extends munit.FunSuite:
  import NameNormalizer.parse

  test("written form: last token is the surname") {
    val n = parse("John Smith")
    assertEquals(n.surname, "smith")
    assertEquals(n.givenTokens, Vector("john"))
    assertEquals(n.tokens, Vector("john", "smith"))
    assertEquals(n.initials, "j")
    assertEquals(n.surnameInitialKey, "smith|j")
    assertEquals(n.homonym, None)
  }

  test("inverted form with initials") {
    val n = parse("Smith, John R.")
    assertEquals(n.surname, "smith")
    assertEquals(n.givenTokens, Vector("john", "r"))
    assertEquals(n.initials, "jr")
  }

  test("inverted and written forms agree") {
    assertEquals(parse("Smith, John R."), parse("John R. Smith"))
    assertEquals(parse("Tolkien, J. R. R."), parse("J.R.R. Tolkien"))
  }

  test("particles join the surname in every form") {
    val expected = "vanbeethoven"
    assertEquals(parse("Ludwig van Beethoven").surname, expected)
    assertEquals(parse("Beethoven, Ludwig van").surname, expected)
    assertEquals(parse("van Beethoven, Ludwig").surname, expected)
    assertEquals(parse("Beethoven, Ludwig van").givenTokens, Vector("ludwig"))
    assertEquals(parse("Ludwig van Beethoven").givenTokens, Vector("ludwig"))
  }

  test("the first token is never absorbed as a particle") {
    assertEquals(parse("Le Thanh").surname, "thanh")
    assertEquals(parse("Le Thanh").givenTokens, Vector("le"))
    assertEquals(parse("Thanh Le").surname, "le")
    assertEquals(parse("De Gaulle").surname, "gaulle")
  }

  test("DBLP homonym numbers are removed from the name and kept") {
    val n = parse("Wei Wang 0001")
    assertEquals(n.surname, "wang")
    assertEquals(n.givenTokens, Vector("wei"))
    assertEquals(n.homonym, Some("0001"))
    assertEquals(parse("Wei Wang 0002").homonym, Some("0002"))
    assertEquals(parse("Wei Wang 0001").copy(homonym = None), parse("Wei Wang"))
  }

  test("withoutHomonym removes exactly the homonym number that parse recognises") {
    import NameNormalizer.withoutHomonym
    assertEquals(withoutHomonym("Wei Zhang 0001"), "Wei Zhang")
    assertEquals(withoutHomonym("Zhang, Wei 0002"), "Zhang, Wei")
    val nbsp = Character.toString(0x00a0)
    val lrm  = Character.toString(0x200e)
    val zwsp = Character.toString(0x200b)
    assertEquals(withoutHomonym(s"Wei Zhang 0001$nbsp"), "Wei Zhang")
    assertEquals(withoutHomonym(s"Wei Zhang$lrm 0001"), "Wei Zhang")
    // Anything parse does not treat as a homonym number is returned unchanged, byte for byte.
    val kept = Vector("Wei Zhang", "Wei Zhang 001", "Wei Zhang 00001", "0001", "Wei 0001 Zhang")
    kept.foreach(n => assertEquals(withoutHomonym(n), n))
    assertEquals(withoutHomonym(""), "")
    assertEquals(withoutHomonym(s"Wei$lrm Zhang"), s"Wei$lrm Zhang")
    assertEquals(withoutHomonym(null), null)
    // Consistent with parse: the stripped name parses to the same name without the number.
    Vector("Wei Zhang 0001", "Zhang, Wei 0002", s"Jian Li$zwsp 0042").foreach { n =>
      assertEquals(parse(withoutHomonym(n)), parse(n).copy(homonym = None), n)
      assertEquals(parse(withoutHomonym(n)).homonym, None, n)
    }
  }

  test("generational suffixes are dropped") {
    assertEquals(parse("Martin Luther King Jr.").surname, "king")
    assertEquals(parse("King, Martin Luther, Jr.").surname, "king")
    assertEquals(parse("King, Martin Luther, Jr."), parse("Martin Luther King Jr."))
    assertEquals(parse("John Smith III").surname, "smith")
  }

  test("diacritic and hyphen variants parse identically") {
    assertEquals(parse("José García-Márquez"), parse("Jose Garcia-Marquez"))
    assertEquals(parse("José García-Márquez").surname, "garciamarquez")
    assertEquals(parse("Søren Kierkegaard"), parse("Soren KIERKEGAARD"))
  }

  test("hyphenated given names give one token and one initial") {
    val n = parse("Jean-Pierre Serre")
    assertEquals(n.givenTokens, Vector("jeanpierre"))
    assertEquals(n.initials, "j")
    assertEquals(parse("J.-P. Serre").initials, "jp")
  }

  test("mononyms have a surname and no initial") {
    val n = parse("Plato")
    assertEquals(n.surname, "plato")
    assertEquals(n.givenTokens, Vector.empty)
    assertEquals(n.firstInitial, "")
    assertEquals(n.surnameInitialKey, "plato|")
  }

  test("swapped name order changes the surname but not the token set") {
    val a = parse("Zhang Wei")
    val b = parse("Wei Zhang")
    assertNotEquals(a.surname, b.surname)
    assertEquals(a.tokens.toSet, b.tokens.toSet)
  }

  test("non-Latin names parse with code-point initials") {
    val n = parse("𠀋田 太郎")
    assertEquals(n.surname, "太郎")
    assertEquals(n.firstInitial, "𠀋")
  }

  test("unusable input gives the empty name and never throws") {
    Seq(null, "", "   ", ",,,", "1234", "\u0000", "Jr.", ".", "0001 0002").foreach { raw =>
      assertEquals(parse(raw), ParsedName.Empty, s"input '$raw'")
      assert(parse(raw).isEmpty)
    }
    assertEquals(ParsedName.Empty.initials, "")
  }

  test("control characters are treated as spaces") {
    assertEquals(parse("Ada\u0000Lovelace"), parse("Ada Lovelace"))
  }

  test("format characters inside or around name tokens are removed, never split a token") {
    val plain = parse("Wei Wang")
    Seq(0x200b, 0x200d, 0x2060, 0xfeff, 0x200e, 0x202e, 0x2066, 0x00ad).foreach { cp =>
      val c = new String(Character.toChars(cp))
      assertEquals(parse(s"W${c}ei Wa${c}ng"), plain, f"U+$cp%04X")
      assertEquals(parse(s"${c}Wei$c Wang$c"), plain, f"U+$cp%04X")
      assertEquals(parse(s"Wa${c}ng, W${c}ei"), plain, f"U+$cp%04X")
    }
  }

  test("a format character next to a DBLP homonym number does not hide it") {
    def ch(cp: Int) = new String(Character.toChars(cp))

    val (lrm, rlm, bom) = (ch(0x200e), ch(0x200f), ch(0xfeff))
    assertEquals(parse(s"Wei Wang 0001$lrm").homonym, Some("0001"))
    assertEquals(parse(s"Wei Wang ${rlm}0001").homonym, Some("0001"))
    assertEquals(parse(s"Wei Wang$bom 0001"), parse("Wei Wang 0001"))
    assertEquals(parse(s"Wei Wang 0001$lrm").surname, "wang")
  }

  test("a homonym number separated from the surname only by a format character is not a homonym") {
    // Built from a code point so the source holds no invisible character (U+200B zero width space).
    val zwsp = new String(Character.toChars(0x200b))
    val n    = parse(s"Wei Wang${zwsp}0001")
    // The format character is removed, not turned into a space, so "Wang0001" is one token: the
    // homonym rule needs a real separator, and a token with letters is not digit-only.
    assertEquals(n.homonym, None)
    assertEquals(n.surname, "wang0001")
    assertEquals(n.givenTokens, Vector("wei"))
    assertEquals(n.tokens, Vector("wei", "wang0001"))
    assertEquals(n.surnameInitialKey, "wang0001|w")
    assertEquals(n, parse("Wei Wang0001"))
    // Contrast: a real space before the number gives the DBLP homonym.
    val spaced = parse("Wei Wang 0001")
    assertEquals(spaced.homonym, Some("0001"))
    assertEquals(spaced.surname, "wang")
    assertEquals(spaced.tokens, Vector("wei", "wang"))
    assertEquals(parse(s"Wei Wang $zwsp${zwsp}0001"), spaced)
  }

  test("a comma with an empty side falls back to the written form") {
    assertEquals(parse("Smith,"), parse("Smith"))
    assertEquals(parse(", John Smith"), parse("John Smith"))
  }
