package scholarchain.entityresolution

import scholarchain.core.SourceType
import ErFixtures.*

class WorkBlockingSuite extends munit.FunSuite:

  test("key-set version, family codes, and token limits are pinned") {
    assertEquals(WorkBlocking.KeySetVersion, "wbk-v2")
    assertEquals(WorkBlocking.FamilyCodes, Vector("tpy", "tpv", "tlt", "xid"))
    assertEquals(WorkBlocking.TitlePrefixTokens, 3)
    assertEquals(WorkBlocking.LongestTitleTokens, 2)
  }

  test("known keys for a work with year, venue, and DOI") {
    val w = work(
      SourceType.Dblp,
      "conf/cvpr/HeZRS16",
      "Deep Residual Learning for Image Recognition",
      Some(2016),
      venueId = Some("dblp-venue:conf/cvpr"),
      doi = Some("10.1109/cvpr.2016.90")
    )
    assertEquals(
      WorkBlocking.keys(w),
      Vector(
        // recognition (11) is longest; learning and residual tie at 8, learning sorts first.
        "wbk-v2:tlt:learning|recognition",
        "wbk-v2:tpv:deep|residual|learning|dblp-venue:conf/cvpr",
        "wbk-v2:tpy:deep|residual|learning|2016",
        "wbk-v2:xid:doi:10.1109/cvpr.2016.90"
      )
    )
  }

  test("case, diacritic, and punctuation variants of a title share title keys") {
    val a = work(SourceType.Dblp, "conf/a/X", "Über Graphen: Eine Studie", Some(2001))
    val b = work(SourceType.OpenAlex, "W77", "UBER GRAPHEN -- EINE STUDIE.", Some(2001))
    assertEquals(WorkBlocking.keys(a), WorkBlocking.keys(b))
    assertEquals(
      WorkBlocking.significantTokens("Über Graphen: Eine Studie"),
      Vector("uber", "graphen", "eine", "studie")
    )
  }

  test("format characters in a title give exactly the keys of the plain title") {
    val plain = work(SourceType.Dblp, "conf/a/F", "Graph Mining at Scale", Some(2020))
    assertEquals(
      WorkBlocking.keys(plain),
      Vector("wbk-v2:tlt:graph|mining", "wbk-v2:tpy:graph|mining|scale|2020")
    )
    Seq(0x200b, 0x200d, 0x2060, 0xfeff, 0x200e, 0x202e, 0x2066, 0x00ad).foreach { cp =>
      val c = new String(Character.toChars(cp))
      val w = plain.copy(title = s"${c}Gr${c}aph Mi${c}ning$c at Sc${c}ale")
      assertEquals(WorkBlocking.keys(w), WorkBlocking.keys(plain), f"U+$cp%04X")
    }
  }

  test("stopwords and one-letter tokens are not significant") {
    assertEquals(
      WorkBlocking.significantTokens("A Study of the X Factor in an Age of AI"),
      Vector("study", "factor", "age", "ai")
    )
  }

  test("the longest-token key ignores the year, so a preprint meets its publication") {
    val pre = work(SourceType.Dblp, "journals/corr/abs-1", "Attention Is All You Need", Some(2017))
    val pub = work(SourceType.OpenAlex, "W2", "Attention is all you need", Some(2018))
    val shared = WorkBlocking.keys(pre).toSet intersect WorkBlocking.keys(pub).toSet
    assertEquals(shared, Set("wbk-v2:tlt:attention|need"))
  }

  test("missing year and venue suppress their families") {
    val w = work(SourceType.OpenAlex, "W3", "Graph Mining at Scale", None)
    assertEquals(WorkBlocking.keys(w), Vector("wbk-v2:tlt:graph|mining"))
  }

  test("a stopword-only title yields only identifier keys") {
    val w = work(SourceType.Crossref, "c1", "On the", Some(2020), doi = Some("10.1234/abc"))
    assertEquals(WorkBlocking.keys(w), Vector("wbk-v2:xid:doi:10.1234/abc"))
    val a = work(SourceType.Crossref, "c2", "...", Some(2020), arxivId = Some("2101.00001"))
    assertEquals(WorkBlocking.keys(a), Vector("wbk-v2:xid:arxiv:2101.00001"))
  }

  test("normalizedTitle is the fallback when title has no significant token") {
    val w = work(SourceType.OpenAlex, "W4", "???", None, normalizedTitle = "graph mining")
    assertEquals(WorkBlocking.keys(w), Vector("wbk-v2:tlt:graph|mining"))
  }

  test("longest-token ties break by ordinal order") {
    val w = work(SourceType.OpenAlex, "W5", "bbb aaa ccc", None)
    assertEquals(WorkBlocking.keys(w), Vector("wbk-v2:tlt:aaa|bbb"))
  }

  test("null and malformed inputs never throw") {
    assertEquals(WorkBlocking.keys(null), Vector.empty)
    val w = work(SourceType.OpenAlex, "W6", null, None, normalizedTitle = null)
      .copy(venueId = null, doi = null, arxivId = null, year = null)
    assertEquals(WorkBlocking.keys(w), Vector.empty)
    assertEquals(WorkBlocking.titleTokensOf(null), Vector.empty)
  }

  test("every work has at most five sorted, distinct, parseable keys") {
    val w = work(
      SourceType.Dblp,
      "conf/a/Y",
      "Scalable Distributed Graph Processing Systems",
      Some(2020),
      venueId = Some("dblp-venue:conf/a"),
      doi = Some("10.5555/x"),
      arxivId = Some("2101.00002")
    )
    val ks = WorkBlocking.keys(w)
    assertEquals(ks.size, 5)
    assertEquals(ks, ks.distinct.sorted)
    ks.foreach(k => assertEquals(BlockingKey.parse(k).map(_.keySetVersion), Some("wbk-v2")))
  }
