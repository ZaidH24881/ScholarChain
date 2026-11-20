package scholarchain.tests.adversarial

import scholarchain.entityresolution.TextFold
import scholarchain.rag.runtime.NameFold

/**
 * Work order 07, review item B04b-6: `rag` repeats entity-resolution `TextFold.fold` as
 * `NameFold.fold` because `rag` may not depend on `entityResolution`. Researcher name resolution
 * compares `NameFold.fold(name)` with the stored `normalizedName`, which Hadoop sets with
 * `TextFold.fold`, so any drift between the two silently breaks name lookups. These tests fail on
 * the first input where the two functions disagree.
 */
class NameFoldDriftAdversarialSuite extends munit.FunSuite:
  private def str(cps: Int*): String = cps.map(c => new String(Character.toChars(c))).mkString

  private def drift(inputs: Iterable[String]): Vector[String] = driftOf(inputs.iterator)

  private def driftOf(inputs: Iterator[String]): Vector[String] =
    inputs
      .filter(s => NameFold.fold(s) != TextFold.fold(s))
      .map(s =>
        val cps = s.codePoints().toArray.map(c => f"U+$c%04X").mkString(" ")
        s"[$cps] rag=${NameFold.fold(s)} er=${TextFold.fold(s)}"
      )
      .take(20)
      .toVector

  test("B04b-6. the special-letter and joiner tables are identical") {
    assertEquals(NameFold.SpecialLetters, TextFold.SpecialLetters)
    assertEquals(NameFold.Joiners, TextFold.Joiners)
  }

  test("B04b-6. NameFold equals TextFold on every single code point, alone and between letters") {
    def all = (0 to Character.MAX_CODE_POINT).iterator
      .filter(cp => !(cp >= 0xd800 && cp <= 0xdfff))
      .map(cp => str(cp))
    assertEquals(all.size, Character.MAX_CODE_POINT + 1 - 2048)
    assertEquals(driftOf(all), Vector.empty)
    assertEquals(driftOf(all.map(c => s"Wei${c}Wang")), Vector.empty)
  }

  test("B04b-6. NameFold equals TextFold on an adversarial name corpus") {
    val corpus = Vector(
      null,
      "",
      " ",
      "Ada Lovelace",
      "  Ada\tLovelace \n",
      "ADA LOVELACE",
      "José García-López",
      "O'Brien",
      "O" + str(0x2019) + "Brien",
      "Søren Kierkegaard",
      "Łukasz Ćwikła",
      "Đorđe Đoković",
      "Þór Guðmundsson",
      "Straße Groß",
      "ΟΔΥΣΣΕΥΣ Σίσυφος",
      "İstanbul Iğdır ı",
      "ﬁnance ﬂow",
      "Ｗｅｉ　Ｗａｎｇ",
      "Wen Chen 0001",
      "Wen" + str(0x200b) + "Chen",
      "Wei" + str(0x00ad) + "Wang",
      "W" + str(0x202e) + "ei" + str(0x202c) + " Wang",
      "e" + str(0x0301) + "milie",
      str(0x00e9) + "milie",
      "Zoë" + str(0xfeff),
      "李 伟",
      "محمد علي",
      "Nguyễn Văn A",
      "Ångström Åsa",
      "Æsir Œuvre",
      "x" + str(0x1d400) + "y",
      "Mary-Jane O'Neil-Smith",
      "--''--",
      "!!!???",
      "J. R. R. Tolkien",
      "Ŀlull ŀ",
      "ħ Ħ ŋ Ŋ ſ ς",
      "a" + str(0x0000) + "b" + str(0x007f) + "c"
    )
    assertEquals(drift(corpus), Vector.empty)
    // idempotence must hold for both; a drift in one would show here too
    val folded = corpus.map(NameFold.fold)
    assertEquals(folded.map(NameFold.fold), folded)
    assertEquals(folded.map(TextFold.fold), folded)
  }
