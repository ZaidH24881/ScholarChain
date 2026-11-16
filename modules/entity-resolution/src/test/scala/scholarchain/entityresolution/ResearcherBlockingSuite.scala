package scholarchain.entityresolution

import scholarchain.core.SourceType
import ErFixtures.*

class ResearcherBlockingSuite extends munit.FunSuite:

  private val Orcid = "orcid:0000-0002-1825-0097"

  test("key-set version, family codes, and bounds are pinned") {
    assertEquals(ResearcherBlocking.KeySetVersion, "rbk-v2")
    assertEquals(ResearcherBlocking.FamilyCodes, Vector("sfi", "sin", "tok", "xid", "aff", "coa"))
    assertEquals(ResearcherBlocking.MaxInitials, 4)
    assertEquals(ResearcherBlocking.MaxContextKeysPerFamily, 8)
    assertEquals(BlockingKey.MaxValueCodePoints, 256)
    assertEquals(
      ResearcherBlocking.ContextSelectionDomain,
      "scholarchain/er/rbk-v1/context-selection"
    )
  }

  test("format characters in a name give exactly the keys of the plain name") {
    val plain = ResearcherBlocking.keys(mention(SourceType.Dblp, "p", 0, "Wei Wang"))
    assertEquals(plain, Vector("rbk-v2:sfi:wang|w", "rbk-v2:tok:wang|wei"))
    Seq(0x200b, 0x200c, 0x200d, 0x2060, 0xfeff, 0x200e, 0x200f, 0x202e, 0x2066).foreach { cp =>
      val c = new String(Character.toChars(cp))
      val m = mention(SourceType.Dblp, "f", 0, s"W${c}ei Wa${c}ng")
      assertEquals(ResearcherBlocking.keys(m), plain, f"U+$cp%04X")
    }
  }

  test("known keys for a mention with an ORCID and an affiliation") {
    val m = mention(
      SourceType.Dblp,
      "conf/x/A1",
      0,
      "John R. Smith",
      researcherIds = Vector(Orcid),
      affiliations = Vector("ror:03vek6s52")
    )
    assertEquals(
      ResearcherBlocking.keys(m),
      Vector(
        "rbk-v2:aff:smith|j|ror:03vek6s52",
        "rbk-v2:sfi:smith|j",
        "rbk-v2:sin:smith|jr",
        "rbk-v2:tok:john|r|smith",
        s"rbk-v2:xid:$Orcid"
      )
    )
  }

  test("diacritic, case, punctuation, and inverted variants share every name key") {
    val variants = Seq("José García-Márquez", "Jose Garcia-Marquez", "GARCIA-MARQUEZ, JOSE")
    val keys     = variants.zipWithIndex.map((n, i) =>
      ResearcherBlocking.keys(mention(SourceType.Crossref, s"r$i", 0, n))
    )
    assertEquals(keys.distinct.size, 1)
    assertEquals(
      keys.head,
      Vector("rbk-v2:sfi:garciamarquez|j", "rbk-v2:tok:garciamarquez|jose")
    )
  }

  test("common names: homonym-numbered DBLP names share name blocks") {
    val a = ResearcherBlocking.keys(mention(SourceType.Dblp, "a", 0, "Wei Wang 0001"))
    val b = ResearcherBlocking.keys(mention(SourceType.Dblp, "b", 0, "Wei Wang 0002"))
    assertEquals(a, b)
    assertEquals(a, Vector("rbk-v2:sfi:wang|w", "rbk-v2:tok:wang|wei"))
  }

  test("a format character alone before a homonym number joins it to the surname key") {
    // U+200B is built from its code point, never written as a literal in source.
    val v      = ResearcherBlocking.KeySetVersion
    val zwsp   = new String(Character.toChars(0x200b))
    val glued  = ResearcherBlocking.keys(mention(SourceType.Dblp, "g", 0, s"Wei Wang${zwsp}0001"))
    val spaced = ResearcherBlocking.keys(mention(SourceType.Dblp, "s", 0, "Wei Wang 0001"))
    assertEquals(glued, Vector(s"$v:sfi:wang0001|w", s"$v:tok:wang0001|wei"))
    assertEquals(spaced, Vector(s"$v:sfi:wang|w", s"$v:tok:wang|wei"))
    // The two spellings share no block, so they are never compared by name keys.
    assertEquals(glued.toSet intersect spaced.toSet, Set.empty[String])
  }

  test("swapped name order meets only through the token key") {
    val a = ResearcherBlocking.keys(mention(SourceType.Dblp, "a", 0, "Zhang Wei")).toSet
    val b = ResearcherBlocking.keys(mention(SourceType.OpenAlex, "W1", 0, "Wei Zhang")).toSet
    assertEquals(a intersect b, Set("rbk-v2:tok:wei|zhang"))
  }

  test("the exact-identifier key ignores the name") {
    val a      = mention(SourceType.Orcid, "o1", 0, "J. Smith", researcherIds = Vector(Orcid))
    val b      = mention(SourceType.Dblp, "d1", 0, "Johann Schmidt", researcherIds = Vector(Orcid))
    val shared = ResearcherBlocking.keys(a).toSet intersect ResearcherBlocking.keys(b).toSet
    assertEquals(shared, Set(s"rbk-v2:xid:$Orcid"))
  }

  test("coauthor keys: one per distinct coauthor name, self excluded, order independent") {
    val team =
      Vector("Ada Lovelace", "Charles Babbage", "Mary Somerville", "Ada Lovelace").zipWithIndex
        .map((n, i) => mention(SourceType.Dblp, "conf/x/T", i, n))
    val self = team(0)
    val k1   = ResearcherBlocking.keys(self, team)
    val k2   = ResearcherBlocking.keys(self, team.reverse)
    val k3   = ResearcherBlocking.keys(self, team.tail)
    assertEquals(k1, k2)
    assertEquals(k1, k3)
    assertEquals(
      k1.filter(_.startsWith("rbk-v2:coa:")),
      Vector(
        "rbk-v2:coa:lovelace|a|babbage|c",
        "rbk-v2:coa:lovelace|a|lovelace|a",
        "rbk-v2:coa:lovelace|a|somerville|m"
      )
    )
  }

  test("context families are bounded and the bounded choice is order independent") {
    val affs = (1 to 20).map(i => s"openalex:I$i").toVector
    val m    = mention(SourceType.OpenAlex, "W9", 0, "Ada Lovelace", affiliations = affs)
    val m2   = m.copy(affiliationIds = affs.reverse)
    val aff  = ResearcherBlocking.keys(m).filter(_.startsWith("rbk-v2:aff:"))
    assertEquals(aff.size, ResearcherBlocking.MaxContextKeysPerFamily)
    assertEquals(ResearcherBlocking.keys(m2), ResearcherBlocking.keys(m))

    val team =
      (0 until 60).map(i => mention(SourceType.Dblp, "conf/big/P", i, s"Author$i Person$i"))
    val coa = ResearcherBlocking.keys(team(0), team).filter(_.startsWith("rbk-v2:coa:"))
    assertEquals(coa.size, ResearcherBlocking.MaxContextKeysPerFamily)
    assertEquals(
      ResearcherBlocking.keys(team(0), team.reverse),
      ResearcherBlocking.keys(team(0), team)
    )
    // The kept coauthors are not simply the alphabetically first ones.
    val alphabetical = team.tail
      .map(m => NameNormalizer.parse(m.rawName).surnameInitialKey)
      .sorted
      .take(ResearcherBlocking.MaxContextKeysPerFamily)
      .map(c => s"rbk-v2:coa:person0|a|$c")
    assertNotEquals(coa, alphabetical.sorted)
    // Total keys per mention stay within 3 + 3 * MaxContextKeysPerFamily.
    assert(ResearcherBlocking.keys(team(0), team).size <= 3 + 3 * 8)
  }

  test("an unusable name yields only exact-identifier keys") {
    val noName = mention(SourceType.Dblp, "a", 0, "???", normalizedName = "  ")
    assertEquals(ResearcherBlocking.keys(noName), Vector.empty)
    val withId = noName.copy(sourceResearcherIds = Vector(Orcid), affiliationIds = Vector("ror:x"))
    assertEquals(ResearcherBlocking.keys(withId), Vector(s"rbk-v2:xid:$Orcid"))
  }

  test("normalizedName is the fallback when rawName has no surname") {
    val m = mention(SourceType.Dblp, "a", 0, "--", normalizedName = "ada lovelace")
    assertEquals(
      ResearcherBlocking.keys(m),
      Vector("rbk-v2:sfi:lovelace|a", "rbk-v2:tok:ada|lovelace")
    )
  }

  test("null and malformed inputs never throw") {
    assertEquals(ResearcherBlocking.keys(null), Vector.empty)
    assertEquals(ResearcherBlocking.keys(null, Seq.empty), Vector.empty)
    assertEquals(ResearcherBlocking.keysByMention(null), Map.empty)
    val m = mention(SourceType.Dblp, "a", 0, null, normalizedName = null)
      .copy(sourceResearcherIds = null, affiliationIds = null)
    assertEquals(ResearcherBlocking.keys(m, Seq(null, m)), Vector.empty)
  }

  test("rendered keys are sorted, distinct, whitespace-free, and parse back") {
    val m = mention(
      SourceType.Dblp,
      "a",
      0,
      "Ada  King\tLovelace",
      researcherIds = Vector("dblp-person:Ada King", Orcid)
    )
    val ks = ResearcherBlocking.keys(m)
    assertEquals(ks, ks.distinct.sorted)
    ks.foreach { k =>
      assert(!k.exists(c => Character.isWhitespace(c) || Character.isISOControl(c)), k)
      val parsed = BlockingKey.parse(k).getOrElse(fail(s"unparseable $k"))
      assertEquals(parsed.keySetVersion, "rbk-v2")
      assert(ResearcherBlocking.FamilyCodes.contains(parsed.family), k)
    }
    assert(ks.contains("rbk-v2:xid:dblp-person:Ada%20;King"), ks.toString)
  }

  test("keysByMention gives each author its own keys with coauthor context") {
    val w = work(
      SourceType.Dblp,
      "conf/x/W",
      "T",
      Some(2020),
      authorNames = Vector("Ada Lovelace", "Charles Babbage")
    )
    val km = ResearcherBlocking.keysByMention(w)
    assertEquals(km.keySet, w.authors.map(_.mentionId).toSet)
    assert(km(w.authors(0).mentionId).contains("rbk-v2:coa:lovelace|a|babbage|c"))
    assert(km(w.authors(1).mentionId).contains("rbk-v2:coa:babbage|c|lovelace|a"))
  }

  test("key values are escaped injectively and bounded") {
    assertEquals(BlockingKey.escape("a%b c"), "a%25b%20;c")
    assertNotEquals(BlockingKey.escape("a c"), BlockingKey.escape("a%20;c"))
    val long = BlockingKey.of(ResearcherBlocking.KeySetVersion, "sfi", "x" * 1000)
    assertEquals(long.value.length, BlockingKey.MaxValueCodePoints)
    assertEquals(BlockingKey.parse("only:two"), None)
    assertEquals(BlockingKey.parse(null), None)
  }
