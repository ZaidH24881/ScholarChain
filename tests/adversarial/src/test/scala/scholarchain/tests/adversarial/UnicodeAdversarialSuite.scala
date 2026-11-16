package scholarchain.tests.adversarial

import java.nio.charset.StandardCharsets
import java.text.Normalizer
import scala.concurrent.duration.*
import scholarchain.core.*
import scholarchain.entityresolution.{NameNormalizer, ResearcherBlocking, TextFold, WorkBlocking}
import scholarchain.hadoop.*
import scholarchain.hadoop.jobs.JobSpecs
import scholarchain.tests.adversarial.Adv.*

/**
 * Work order 10, case 2: Unicode names and titles. Pure entity-resolution functions are tested
 * directly; DBLP and Crossref inputs go through the real J01, J02, J03, and J04 jobs.
 */
class UnicodeAdversarialSuite extends munit.FunSuite:
  override val munitTimeout: Duration = 15.minutes

  private def nfc(s: String) = Normalizer.normalize(s, Normalizer.Form.NFC)
  private def nfd(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD)

  /** The string for one code point; keeps invisible format characters out of the source text. */
  private def cp(codePoint: Int): String = new String(Character.toChars(codePoint))

  /** True when `s` holds a surrogate code unit that is not part of a valid pair. */
  private def unpaired(s: String): Boolean =
    s.codePoints().anyMatch(cp => cp >= 0xd800 && cp <= 0xdfff)

  /** Fold output alphabet: lower-case letters, digits, single spaces, no surrogates. */
  private def wellFormedFold(s: String): Unit =
    val f = TextFold.fold(s)
    assertEquals(TextFold.fold(f), f, s"fold not idempotent for '$s'")
    assert(!f.startsWith(" ") && !f.endsWith(" ") && !f.contains("  "), s"bad spacing: '$f'")
    assert(!unpaired(f), s"unpaired surrogate in fold of '$s'")
    var i = 0
    while i < f.length do
      val cp = f.codePointAt(i)
      assert(cp == ' ' || Character.isLetterOrDigit(cp), f"U+$cp%04X in fold of '$s'")
      assert(!Character.isUpperCase(cp), f"upper case U+$cp%04X in fold of '$s'")
      i += Character.charCount(cp)

  private def mention(name: String, coauthors: Seq[String] = Nil): (AuthorMention, WorkRecord) =
    val w = crossrefWork("10.5555/adv.uni", "Unicode Title", name +: coauthors)
    (w.authors.head, w)

  test("NFC and NFD spellings fold, parse, and block identically") {
    val names =
      Seq("José Müller", "Ångström Øresund", "Nguyễn Văn Đức", "Zoë Saldaña-Pérez", "Ægir Þórsson")
    names.foreach { n =>
      val (a, b) = (nfc(n), nfd(n))
      assertNotEquals(a, b, s"fixture '$n' must differ between NFC and NFD")
      assertEquals(TextFold.fold(a), TextFold.fold(b), n)
      assertEquals(NameNormalizer.parse(a), NameNormalizer.parse(b), n)
      val (ma, wa) = mention(a, Seq(nfc("Renée Côté")))
      val (mb, wb) = mention(b, Seq(nfd("Renée Côté")))
      assertEquals(
        ResearcherBlocking.keys(ma, wa.authors),
        ResearcherBlocking.keys(mb, wb.authors),
        n
      )
      wellFormedFold(a)
      wellFormedFold(b)
    }
    val t = "Über Café Résumé Naïve Approaches"
    assertEquals(TextFold.fold(nfc(t)), TextFold.fold(nfd(t)))
    val w1 = crossrefWork("10.5555/adv.t1", nfc(t), Seq("Ada Lovelace"))
    val w2 = crossrefWork("10.5555/adv.t1", nfd(t), Seq("Ada Lovelace"))
    assertEquals(w1.normalizedTitle, w2.normalizedTitle)
    assertEquals(WorkBlocking.keys(w1), WorkBlocking.keys(w2))
  }

  test("combining marks, including stacked and enclosing marks, are folded away") {
    assertEquals(TextFold.fold("ẹ́̂"), "e")
    assertEquals(TextFold.fold("Ångström"), "angstrom")
    assertEquals(TextFold.fold("Zalgo̶̷̸ Name⃝"), "zalgo name")
    assertEquals(TextFold.fold("́́Leading marks"), "leading marks")
    wellFormedFold("Z͓͔͑à́̂̃l̄̅go")
  }

  test("compatibility look-alikes (fullwidth, mathematical, ligatures) fold to the plain letters") {
    assertEquals(TextFold.fold("Ｗｅｉ　Ｗａｎｇ"), "wei wang")
    assertEquals(TextFold.fold("𝐖𝐞𝐢 Wang"), "wei wang") // bold W, e, i
    assertEquals(TextFold.fold("ﬁnite Ⅻ ①"), "finite xii 1")
    val (full, wf)  = mention("Ｗｅｉ Ｗａｎｇ")
    val (plain, wp) = mention("Wei Wang")
    assertEquals(
      ResearcherBlocking.keys(full, wf.authors),
      ResearcherBlocking.keys(plain, wp.authors)
    )
  }

  test("cross-script homoglyphs are never silently transliterated into the Latin spelling") {
    // Cyrillic е (U+0435) and а (U+0430) look like Latin e and a.
    val spoof = "Wеi Wаng"
    assertNotEquals(TextFold.fold(spoof), "wei wang")
    val (s, ws) = mention(spoof)
    val (l, wl) = mention("Wei Wang")
    assert(
      ResearcherBlocking
        .keys(s, ws.authors)
        .intersect(ResearcherBlocking.keys(l, wl.authors))
        .isEmpty,
      "a homoglyph spelling shares a blocking key with the Latin name"
    )
    wellFormedFold(spoof)
    wellFormedFold("Ρаypal Ѕmith")
  }

  test("no-break and other Unicode spaces separate tokens exactly like an ASCII space") {
    Seq(" ", " ", " ", "　", " ", " ").foreach { sp =>
      assertEquals(TextFold.fold(s"Wei${sp}Wang"), "wei wang", f"U+${sp.head.toInt}%04X")
      assertEquals(NameNormalizer.parse(s"Wei${sp}Wang"), NameNormalizer.parse("Wei Wang"))
    }
  }

  test(
    "zero-width and bidirectional format characters inside a name token do not split the token"
  ) {
    val invisible = Seq(
      0x200b, // zero width space
      0x200c, // zero width non-joiner
      0x200d, // zero width joiner
      0x2060, // word joiner
      0xfeff, // zero width no-break space (BOM)
      0x200e, // left-to-right mark
      0x200f, // right-to-left mark
      0x202e, // right-to-left override
      0x2066  // left-to-right isolate
    )
    val failures = invisible.flatMap { cp =>
      val c      = new String(Character.toChars(cp))
      val folded = TextFold.fold(s"W${c}ei Wa${c}ng")
      Option.when(folded != "wei wang")(f"U+$cp%04X -> '$folded'")
    }
    assert(
      failures.isEmpty,
      s"invisible characters changed the folded name: ${failures.mkString(", ")}"
    )
  }

  test("right-to-left names and titles keep their letters; wrapping bidi controls are ignored") {
    assertEquals(TextFold.fold("محمد علي"), "محمد علي")
    assertEquals(TextFold.fold(s"${cp(0x202b)}מחקר גרפים${cp(0x202c)}"), "מחקר גרפים")
    assertEquals(TextFold.fold(s"${cp(0x2067)}محمد علي${cp(0x2069)}"), "محمد علي")
    val p = NameNormalizer.parse("محمد علي")
    assertEquals(p.surname, "علي")
    assertEquals(p.givenTokens, Vector("محمد"))
    wellFormedFold(s"${cp(0x202e)}evil${cp(0x202c)} name")
  }

  test("CJK names fold to themselves, split on the ideographic space, and get blocking keys") {
    assertEquals(TextFold.fold("王伟"), "王伟")
    assertEquals(TextFold.fold("王　伟"), "王 伟")
    assertEquals(NameNormalizer.parse("王 伟").surname, "伟")
    val (m, w) = mention("王伟", Seq("李明"))
    val keys   = ResearcherBlocking.keys(m, w.authors)
    assert(keys.exists(_.startsWith(s"${ResearcherBlocking.KeySetVersion}:sfi:王伟")), keys)
    assertEquals(TextFold.fold("ｶﾀｶﾅ"), TextFold.fold("カタカナ"))
  }

  test("unpaired surrogates and control characters never reach folded output") {
    Seq("Wei\uD800Wang", "\uDC00Wei Wang", "Wei Wang\uD83D", "Jo\u0000hn\u0007 Sm\u001Bith\u0085")
      .foreach { s =>
        wellFormedFold(s)
        val p = NameNormalizer.parse(s)
        assert(
          (p.tokens :+ p.surname).forall(t =>
            t.forall(c => !Character.isISOControl(c) && !Character.isSurrogate(c))
          ),
          s
        )
      }
  }

  test(
    "J01 to J04: NFC and NFD authors share a DBLP person join key and a blocking block; bad code points are rejected"
  ) {
    val dir  = tempDir("unicode-j01")
    val body = Seq(
      article("journals/adv/U1", nfc("Café Über Graphs"), authors = Seq(nfc("José Müller"))),
      article("journals/adv/U2", nfd("Café Über Graphs"), authors = Seq(nfd("José Müller"))),
      article("journals/adv/U3", "图神经网络 研究", authors = Seq("王　伟", "李明")),
      article("journals/adv/U4", "מחקר גרפים", authors = Seq("محمد علي")),
      article("journals/adv/U5", "No-break names", authors = Seq("Ada&#160;Lovelace")),
      article("journals/adv/U6", "Control in name", authors = Seq("Bad&#127;Name")),
      article("journals/adv/U7", "Lone &#xD800; surrogate"),
      article("journals/adv/U8", "Illegal &#1; control")
    ).mkString("\n")
    val file = write(dir, "unicode.xml", dblpDoc(body))
    val s    = steps(dtd = Some(writeDtd(dir)), inputRoot = Some(dir))
    val j1   = s.steps.dblpExtract(Seq(hpath(file)))
    val ws   = works(s, JobSpecs.DblpExtract).map(w => w.sourceRecordId -> w).toMap
    assertEquals(ws.keySet, (1 to 5).map(i => s"journals/adv/U$i").toSet)
    val (u1, u2) = (ws("journals/adv/U1"), ws("journals/adv/U2"))
    assertEquals(u1.authors.head.normalizedName, "jose muller")
    assertEquals(u2.authors.head.normalizedName, "jose muller")
    assertEquals(u1.normalizedTitle, u2.normalizedTitle)
    // rawName keeps the source spelling byte for byte.
    assertEquals(u1.authors.head.rawName, nfc("José Müller"))
    assertEquals(u2.authors.head.rawName, nfd("José Müller"))
    assertEquals(ws("journals/adv/U3").authors.map(_.normalizedName), Vector("王 伟", "李明"))
    assertEquals(ws("journals/adv/U4").authors.map(_.normalizedName), Vector("محمد علي"))
    assertEquals(ws("journals/adv/U5").authors.map(_.normalizedName), Vector("ada lovelace"))
    ws.values.flatMap(_.authors).foreach(m => wellFormedFold(m.normalizedName))
    val rejects =
      s.rejects(JobSpecs.DblpExtract).map(r => (r.sourceRecordId.get, r.reasonCode)).sorted
    assertEquals(
      rejects,
      Vector(
        ("journals/adv/U6", RejectReason.InvalidAuthorName),
        ("journals/adv/U7", RejectReason.MalformedXml),
        ("journals/adv/U8", RejectReason.MalformedXml)
      )
    )
    assertEquals(j1.pipeline(Counters.Rejected), 3L)
    // J03: the DBLP person identifier of the NFC and NFD spellings is one join key with both mentions.
    s.steps.identifierExtract(Seq(s.run.dir(JobSpecs.DblpExtract, Dirs.LinkObservations)))
    val joins  = s.records[IdentifierJoinKey](JobSpecs.IdentifierExtract, Dirs.JoinKeys)
    val person = joins.filter(_.kind == IdentifierKind.DblpPerson)
    val both   = Set(u1.authors.head.mentionId, u2.authors.head.mentionId)
    assert(
      person.exists(jk => both.subsetOf(jk.subjects.map(_.subjectId).toSet)),
      person.map(jk => (jk.joinKey, jk.subjects.map(_.subjectId)))
    )
    // J04: both mentions meet in the surname-first-initial block.
    s.steps.blocking(Seq(s.run.dir(JobSpecs.DblpExtract, Dirs.Works)))
    val blocks = s.records[CandidateBlock](JobSpecs.Blocking, Dirs.CandidateBlocks)
    val sfi    = blocks.find(_.blockKey == s"${ResearcherBlocking.KeySetVersion}:sfi:muller|j")
    assert(sfi.isDefined, blocks.map(_.blockKey))
    assertEquals(sfi.get.members.map(_.memberId).toSet, both)
  }

  test("J01: an ISO-8859-1 file decodes raw bytes and entities to the same name") {
    val dir  = tempDir("unicode-latin1")
    val body = Seq(
      article("journals/adv/L1", "Latin one raw", authors = Seq("Jörg Müller")),
      article("journals/adv/L2", "Latin one entity", authors = Seq("J&ouml;rg M&uuml;ller"))
    ).mkString("\n")
    val file =
      write(dir, "latin1.xml", dblpDoc(body, encoding = "ISO-8859-1"), StandardCharsets.ISO_8859_1)
    val s = steps(dtd = Some(writeDtd(dir)), inputRoot = Some(dir))
    s.steps.dblpExtract(Seq(hpath(file)))
    val ws = works(s, JobSpecs.DblpExtract).map(w => w.sourceRecordId -> w.authors.head).toMap
    assertEquals(ws("journals/adv/L1").rawName, "Jörg Müller")
    assertEquals(ws("journals/adv/L2").rawName, "Jörg Müller")
    assertEquals(ws("journals/adv/L1").normalizedName, "jorg muller")
  }

  test(
    "J02: a Crossref record with unpaired surrogates is rejected or emitted as a valid work, never corrupted"
  ) {
    val dir = tempDir("unicode-j02")
    val bad =
      """{"DOI":"10.5555/adv.sur1","title":["Broken \ud800 title"],"author":[{"given":"Ada","family":"Love\udc00lace"}],"issued":{"date-parts":[[2021]]}}"""
    val ctrl =
      """{"DOI":"10.5555/adv.ctl1","title":["Control \u0007 title"],"author":[{"given":"Ada","family":"Love\u0000lace"}],"issued":{"date-parts":[[2021]]}}"""
    val ok =
      """{"DOI":"10.5555/adv.ok1","title":["Clean title"],"author":[{"given":"Ada","family":"Lovelace"}],"issued":{"date-parts":[[2021]]}}"""
    val file = write(dir, "crossref.jsonl", Seq(bad, ctrl, ok).mkString("", "\n", "\n"))
    val s    = steps(inputRoot = Some(dir))
    val j    = s.steps.sourceNormalize(
      PipelineInputs(
        Vector.empty,
        hpath(file),
        Vector.empty,
        Vector.empty,
        Vector(hpath(file)),
        Vector.empty
      )
    )
    val ws  = works(s, JobSpecs.SourceNormalize)
    val rej = s.rejects(JobSpecs.SourceNormalize).flatMap(_.sourceRecordId).toSet
    assert(ws.exists(_.sourceRecordId == "10.5555/adv.ok1"))
    Seq("10.5555/adv.sur1", "10.5555/adv.ctl1").foreach { id =>
      assert(
        ws.exists(_.sourceRecordId == id) != rej.contains(id),
        s"$id must be exactly one of work or reject"
      )
    }
    assertEquals(j.pipeline(Counters.Input), 3L)
    assertEquals(j.pipeline(Counters.Accepted) + j.pipeline(Counters.Rejected), 3L)
    ws.foreach { w =>
      Validation
        .validate(w)
        .fold(
          e => fail(s"work ${w.sourceRecordId} written by J02 is invalid: ${e.mkString("; ")}"),
          _ => ()
        )
      (w.title +: w.authors.flatMap(m => Seq(m.rawName, m.normalizedName))).foreach { t =>
        assert(!unpaired(t), s"unpaired surrogate written for ${w.sourceRecordId}: $t")
      }
      w.authors.foreach(m => wellFormedFold(m.normalizedName))
    }
  }
