package scholarchain.hadoop

import scholarchain.core.*
import scholarchain.hadoop.TestSupport.*
import scholarchain.hadoop.identifiers.IdentifierConsolidation
import scholarchain.hadoop.normalize.RecordBuilders

/** Identifier extraction and join preparation (J03) as pure functions. */
class IdentifierConsolidationSuite extends munit.FunSuite:
  private val b = RecordBuilders(settings())

  private def doiLink(
      raw: String,
      value: String,
      derivation: IdentifierDerivation,
      workId: String = "dblp:conf/x/Y20",
      record: String = "conf/x/Y20"
  ) =
    b.link(
      SourceType.Dblp,
      record,
      LinkSubjectType.Work,
      workId,
      IdentifierKind.Doi,
      raw,
      value,
      derivation
    ).fold(fail(_), identity)

  private val upper = doiLink(
    "https://doi.org/10.1234/X",
    "https://doi.org/10.1234/X",
    IdentifierDerivation.SourceField
  )
  private val lower = doiLink(
    "https://dx.doi.org/10.1234/x",
    "https://dx.doi.org/10.1234/x",
    IdentifierDerivation.SourceField
  )

  test("two raw forms of one DOI on one record share one il: ID (rulings-05 item 2)") {
    assertEquals(upper.linkId, lower.linkId)
    assertNotEquals(upper.rawValue, lower.rawValue)
  }

  test(
    "collapse keeps the ordinally smallest rawValue and counts the duplicate, in both arrival orders"
  ) {
    val (a, na)  = IdentifierConsolidation.collapse(Seq(upper, lower))
    val (b2, nb) = IdentifierConsolidation.collapse(Seq(lower, upper))
    assertEquals(a, b2)
    assertEquals(na, 1)
    assertEquals(nb, 1)
    val smallest = Seq(upper.rawValue, lower.rawValue).min
    assertEquals(a.rawValue, smallest)
    assertEquals(a.rawValue, "https://doi.org/10.1234/X")
  }

  test("collapse of a single observation emits it unchanged with no duplicate") {
    assertEquals(IdentifierConsolidation.collapse(Seq(upper)), (upper, 0))
  }

  test("collapse refuses observations of different link IDs") {
    val url =
      doiLink("http://pub.example/doi/10.1234/x", "10.1234/x", IdentifierDerivation.UrlDerived)
    assertNotEquals(url.linkId, upper.linkId)
    intercept[IllegalArgumentException](IdentifierConsolidation.collapse(Seq(upper, url)))
  }

  test(
    "a single-valued kind with two values on one subject is a conflict; multi-valued kinds are not"
  ) {
    val other = doiLink(
      "https://doi.org/10.9999/z",
      "https://doi.org/10.9999/z",
      IdentifierDerivation.SourceField
    )
    val c = IdentifierConsolidation.conflict(Seq(upper, other)).get
    assertEquals(c.normalizedValues, Vector("10.1234/x", "10.9999/z"))
    assertEquals(IdentifierConsolidation.conflict(Seq(upper, lower)), None)
    val issn = (v: String) =>
      b.link(
        SourceType.Crossref,
        "10.1234/a",
        LinkSubjectType.Work,
        "doi:10.1234/a",
        IdentifierKind.Issn,
        v,
        v,
        IdentifierDerivation.SourceField
      ).fold(fail(_), identity)
    assertEquals(IdentifierConsolidation.conflict(Seq(issn("0028-0836"), issn("1476-4687"))), None)
  }

  test("join keys list each distinct subject once, sorted; shared keys count every subject") {
    val crossref = b
      .link(
        SourceType.Crossref,
        "10.1234/x",
        LinkSubjectType.Work,
        "doi:10.1234/x",
        IdentifierKind.Doi,
        "10.1234/X",
        "10.1234/X",
        IdentifierDerivation.SourceField
      )
      .fold(fail(_), identity)
    val jk = IdentifierConsolidation.joinKey(Seq(crossref, upper, upper))
    assertEquals(jk.joinKey, "doi:10.1234/x")
    assertEquals(jk.subjectCount, 2)
    assertEquals(jk.subjects.map(_.subjectId), Vector("dblp:conf/x/Y20", "doi:10.1234/x"))
    assertEquals(IdentifierConsolidation.joinKey(Seq(upper, crossref)), jk)
  }

  test("every observation is keyed by link ID, join key, and subject-kind") {
    val ks = IdentifierConsolidation.keysOf(upper)
    assertEquals(ks.map(_.take(2)), Vector("L\t", "J\t", "S\t"))
    assert(ks(0).endsWith(upper.linkId) && ks(1).endsWith("doi:10.1234/x"))
  }
