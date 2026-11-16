package scholarchain.entityresolution

class TextFoldSuite extends munit.FunSuite:

  test("diacritics are folded") {
    assertEquals(TextFold.fold("Kurt Gödel"), "kurt godel")
    assertEquals(TextFold.fold("Paul Erdős"), "paul erdos")
    assertEquals(TextFold.fold("François Ñúñez"), "francois nunez")
    assertEquals(TextFold.fold("Dvořák"), "dvorak")
  }

  test("letters without a decomposition use the special-letter table") {
    assertEquals(TextFold.fold("Øystein Ørsted"), "oystein orsted")
    assertEquals(TextFold.fold("Łukasiewicz"), "lukasiewicz")
    assertEquals(TextFold.fold("Ægir Þórsson"), "aegir thorsson")
    assertEquals(TextFold.fold("Đorđević"), "dordevic")
    assertEquals(TextFold.fold("Œuvre"), "oeuvre")
  }

  test("full case folding: sharp s, Turkish dotted I, Greek final sigma") {
    assertEquals(TextFold.fold("Straße"), "strasse")
    assertEquals(TextFold.fold("STRASSE"), "strasse")
    assertEquals(TextFold.fold("İnci"), "inci")
    assertEquals(TextFold.fold("ΟΔΥΣΣΕΥΣ"), TextFold.fold("οδυσσευς"))
  }

  test("composed and decomposed forms fold identically") {
    assertEquals(TextFold.fold("José"), TextFold.fold("José"))
    assertEquals(TextFold.fold("José"), "jose")
  }

  test("fullwidth and ligature compatibility forms become plain letters") {
    assertEquals(TextFold.fold("ＡＢＣ　ｄｅｆ"), "abc def")
    assertEquals(TextFold.fold("ﬁnite ﬂow"), "finite flow")
  }

  test("hyphens and apostrophes join; other punctuation separates") {
    assertEquals(TextFold.fold("García-López"), "garcialopez")
    assertEquals(TextFold.fold("O'Brien"), "obrien")
    assertEquals(TextFold.fold("O’Brien"), "obrien")
    assertEquals(TextFold.fold("J.R.R. Tolkien"), "j r r tolkien")
    assertEquals(
      TextFold.fold("Deep learning: a survey (2nd ed.)"),
      "deep learning a survey 2nd ed"
    )
  }

  test("whitespace, tabs, no-break spaces, and control characters collapse to one space") {
    assertEquals(TextFold.fold("  Ada\t Lovelace\u0000\n "), "ada lovelace")
  }

  test("non-Latin scripts are kept") {
    assertEquals(TextFold.fold("王 小明"), "王 小明")
    // Cyrillic is kept; its combining marks fold like Latin diacritics (й decomposes to и + breve).
    assertEquals(TextFold.fold("Сергей Брин"), "сергеи брин")
  }

  test("unusable input folds to the empty string and never throws") {
    assertEquals(TextFold.fold(null), "")
    assertEquals(TextFold.fold(""), "")
    assertEquals(TextFold.fold("   "), "")
    assertEquals(TextFold.fold(".,;:!?()[]"), "")
    assertEquals(TextFold.fold("́̈"), "")
    assertEquals(TextFold.tokens(null), Vector.empty)
    assertEquals(TextFold.tokens("--"), Vector.empty)
  }

  test("unpaired surrogates do not throw") {
    assertEquals(TextFold.fold("a\ud800b"), "a b")
  }

  private def str(cp: Int): String = new String(Character.toChars(cp))

  /** Named format characters (`Cf`) from rulings-07 item 1, plus supplementary-plane ones. */
  private val NamedFormat: Seq[Int] = Seq(
    0x00ad,  // soft hyphen
    0x061c,  // Arabic letter mark
    0x180e,  // Mongolian vowel separator
    0x200b,  // zero width space
    0x200c,  // zero width non-joiner
    0x200d,  // zero width joiner
    0x200e,  // left-to-right mark
    0x200f,  // right-to-left mark
    0x202a,  // left-to-right embedding
    0x202b,  // right-to-left embedding
    0x202c,  // pop directional formatting
    0x202d,  // left-to-right override
    0x202e,  // right-to-left override
    0x2060,  // word joiner
    0x2061,  // function application
    0x2062,  // invisible times
    0x2063,  // invisible separator
    0x2064,  // invisible plus
    0x2066,  // left-to-right isolate
    0x2067,  // right-to-left isolate
    0x2068,  // first strong isolate
    0x2069,  // pop directional isolate
    0x206a,  // inhibit symmetric swapping
    0x206f,  // nominal digit shapes
    0xfeff,  // zero width no-break space (byte order mark)
    0xfff9,  // interlinear annotation anchor
    0xfffb,  // interlinear annotation terminator
    0x110bd, // Kaithi number sign
    0x1d173, // musical symbol begin beam
    0xe0001, // language tag
    0xe0041  // tag latin capital letter a
  )

  /** Every format code point known to the running JDK. */
  private lazy val AllFormat: Vector[Int] =
    (0 to Character.MAX_CODE_POINT).iterator.filter(TextFold.isFormat).toVector

  test("the named fixtures are all format characters, and the full Cf set is covered") {
    NamedFormat.foreach(cp => assert(TextFold.isFormat(cp), f"U+$cp%04X is not Cf"))
    assert(NamedFormat.toSet.subsetOf(AllFormat.toSet))
    // Not format characters: these keep their separator behavior.
    Seq(0x0020, 0x00a0, 0x2028, 0x3000, 0x0000, 0x0007, 0xd800, '-'.toInt, 0x0301).foreach { cp =>
      assert(!TextFold.isFormat(cp), f"U+$cp%04X must not be Cf")
    }
  }

  test("format characters inside a token are removed and never split it") {
    NamedFormat.foreach { cp =>
      val c = str(cp)
      assertEquals(TextFold.fold(s"W${c}ei Wa${c}ng"), "wei wang", f"U+$cp%04X")
      assertEquals(TextFold.tokens(s"Lo${c}ve${c}${c}lace"), Vector("lovelace"), f"U+$cp%04X")
    }
    // Every Cf code point, not only the named ones.
    val failures = AllFormat.filter(cp => TextFold.fold(s"a${str(cp)}b") != "ab")
    assertEquals(failures.map(cp => f"U+$cp%04X"), Vector.empty)
  }

  test("format characters at token edges are removed without leaving a token") {
    NamedFormat.foreach { cp =>
      val c = str(cp)
      assertEquals(TextFold.fold(s"${c}Wei${c} ${c}Wang${c}"), "wei wang", f"U+$cp%04X")
      assertEquals(TextFold.fold(c), "", f"U+$cp%04X")
      assertEquals(TextFold.fold(s"$c$c $c"), "", f"U+$cp%04X")
      assertEquals(TextFold.tokens(s"$c Ada $c"), Vector("ada"), f"U+$cp%04X")
    }
  }

  test("a format character next to a real separator keeps exactly one space") {
    NamedFormat.foreach { cp =>
      val c = str(cp)
      assertEquals(TextFold.fold(s"Wei$c Wang"), "wei wang", f"U+$cp%04X")
      assertEquals(TextFold.fold(s"Wei ${c}Wang"), "wei wang", f"U+$cp%04X")
      assertEquals(TextFold.fold(s"Wei$c$Nbsp${c}Wang"), "wei wang", f"U+$cp%04X")
      assertEquals(TextFold.fold(s"Wei$c.${c}Wang"), "wei wang", f"U+$cp%04X")
      // A format character alone is not a separator.
      assertEquals(TextFold.fold(s"Wei${c}Wang"), "weiwang", f"U+$cp%04X")
    }
  }

  // Fixture characters are built from code points so the source holds no invisible characters.
  private val Zwsp  = str(0x200b)
  private val Zwj   = str(0x200d)
  private val Rlo   = str(0x202e)
  private val Pdf   = str(0x202c)
  private val Bom   = str(0xfeff)
  private val Nbsp  = str(0x00a0)
  private val Acute = str(0x0301)

  test("format characters do not interfere with diacritic and joiner folding") {
    assertEquals(TextFold.fold(s"Jose$Zwj$Acute"), "jose")
    assertEquals(TextFold.fold(s"García$Zwsp-${Zwsp}López"), "garcialopez")
    assertEquals(TextFold.fold(s"${Rlo}Ørsted$Pdf"), "orsted")
  }

  test("other non-letters keep their separator behavior") {
    assertEquals(TextFold.fold("a\u0000b"), "a b")
    assertEquals(TextFold.fold(s"a${Nbsp}b"), "a b")
    assertEquals(TextFold.fold(s"a${str(0x2028)}b"), "a b")
    assertEquals(TextFold.fold(s"a${str(0x3000)}b"), "a b")
    assertEquals(TextFold.fold("a.b"), "a b")
    assertEquals(TextFold.fold("a\ud800b"), "a b")
  }

  test("removeFormat drops only format characters") {
    assertEquals(TextFold.removeFormat(null), "")
    assertEquals(TextFold.removeFormat(""), "")
    assertEquals(
      TextFold.removeFormat(s"W${Zwsp}ei${Nbsp}Wa${Rlo}ng$Bom 0001"),
      s"Wei${Nbsp}Wang 0001"
    )
    assertEquals(TextFold.removeFormat(s"x${str(0xe0041)}y"), "xy")
    assertEquals(TextFold.removeFormat("a\u0000\ud800b"), "a\u0000\ud800b")
  }

  test("folding text with format characters is idempotent and well formed") {
    val samples = NamedFormat.map(str).flatMap { c =>
      Seq(s"W${c}ei Wa${c}ng", s"$c$c", s"Kurt G${c}ödel$c", s"${c}王$c 小明")
    }
    samples.foreach { s =>
      val f = TextFold.fold(s)
      assertEquals(TextFold.fold(f), f, s"not idempotent for '$s'")
      assert(!f.contains("  ") && f == f.trim, s"bad spacing in '$f'")
      assert(f.forall(c => c == ' ' || Character.isLetterOrDigit(c)), s"bad character in '$f'")
      assert(!f.exists(c => TextFold.isFormat(c.toInt)), s"format character left in '$f'")
    }
  }

  test("folding is idempotent and its output alphabet is letters, digits, and single spaces") {
    val samples = Seq(
      "Kurt Gödel",
      "Straße",
      "ΟΔΥΣΣΕΥΣ",
      "ＡＢＣ",
      "Ægir Þórsson",
      "İnci",
      "García-López, José",
      "ǅemal",
      "王 小明",
      "x\u0000y\tz"
    )
    samples.foreach { s =>
      val f = TextFold.fold(s)
      assertEquals(TextFold.fold(f), f, s"not idempotent for '$s'")
      assert(!f.contains("  ") && f == f.trim, s"bad spacing in '$f'")
      assert(f.forall(c => c == ' ' || Character.isLetterOrDigit(c)), s"bad character in '$f'")
    }
  }
