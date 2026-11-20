package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import scholarchain.core.*
import scholarchain.hadoop.TestSupport.*
import scholarchain.hadoop.normalize.*

/** One normalizer per selected external dataset: OpenAlex (works, authors), Crossref, ORCID. */
class SourceNormalizerSuite extends munit.FunSuite:
  private val s = settings()

  private def ok(n: Normalized): SourceEnvelope =
    n.result.fold(f => fail(s"unexpected failure: $f"), identity)

  private def failure(n: Normalized): NormalizeFailure =
    n.result.fold(identity, e => fail(s"expected a failure, got ${e.sourceRecordId}"))

  private def validEnvelope(e: SourceEnvelope): Unit =
    e.work.foreach(validOrThrow(_))
    e.links.foreach(validOrThrow(_))
    e.venues.foreach(validOrThrow(_))
    e.institutions.foreach(validOrThrow(_))
    e.topics.foreach(validOrThrow(_))
    e.topicLinks.foreach(validOrThrow(_))

  // ------------------------------------------------------------------ OpenAlex works

  private lazy val openAlexWorks =
    sampleLines("openalex/works.jsonl").map(l =>
      ok(new OpenAlexNormalizer(s).normalizeWork(raw(l)))
    )

  private def oaWork(id: String) = openAlexWorks.find(_.sourceRecordId == id).getOrElse(fail(id))

  test("OpenAlex works: every sample normalizes to a valid work keyed by its W ID") {
    assertEquals(
      openAlexWorks.map(_.sourceRecordId).sorted,
      Vector("W2293348808", "W2399495781", "W4211079928", "W4389298864")
    )
    openAlexWorks.foreach(validEnvelope)
  }

  test("OpenAlex works: DOI work ID, byline order, raw author names, and researcher IDs are kept") {
    val e = oaWork("W2293348808")
    val w = e.work.get
    assertEquals(w.workId, "doi:10.1201/9781420011296.ch29")
    assertEquals(w.source, SourceType.OpenAlex)
    assertEquals(w.year, Some(2007))
    assertEquals(w.authors.size, 17)
    assertEquals(w.authors.map(_.position), (0 until 17).toVector)
    val gu = w.authors.find(_.rawName == "Ming Gu").get
    assertEquals(
      gu.sourceResearcherIds.sorted,
      Vector("openalex:A5103226688", "orcid:0009-0005-2951-5256")
    )
    assertEquals(
      gu.mentionId,
      AuthorMentionId.derive(SourceType.OpenAlex, "W2293348808", gu.position)
    )
    // raw_author_name wins over display_name ("Jakub Kurzak A").
    assert(w.authors.exists(_.rawName == "Jakub Kurzak"), w.authors.map(_.rawName))
    assertEquals(w.venueId, Some("openalex:S4210211149"))
  }

  test("OpenAlex works: venue, topics, institutions, and ROR are preserved as records and links") {
    val e = oaWork("W4211079928")
    assert(
      e.institutions.exists(i =>
        i.institutionId == "openalex:I111979921" && i.countryCode.contains("US")
      )
    )
    assert(
      e.links.exists(l =>
        l.kind == IdentifierKind.Ror && l.subjectId == "openalex:I111979921" && l.normalizedValue == "000e0be47"
      )
    )
    val w = e.work.get
    assert(w.authors.exists(_.affiliationIds.contains("openalex:I111979921")))
    // "M. Suriya" has no OpenAlex author ID: the mention is kept without one.
    val suriya = w.authors.find(_.rawName.contains("Suriya")).get
    assert(!suriya.sourceResearcherIds.exists(_.startsWith("openalex:")))
    assert(e.topics.nonEmpty && e.topics.forall(_.topicId.startsWith("openalex:T")))
    val v = oaWork("W2293348808")
    assert(
      v.links.exists(l =>
        l.subjectType == LinkSubjectType.Venue && l.kind == IdentifierKind.Issn && l.normalizedValue == "2154-4573"
      )
    )
  }

  test("OpenAlex works: each topic assignment becomes a work-topic link with its score") {
    val e = oaWork("W4211079928")
    e.topicLinks.foreach(validOrThrow(_))
    assert(e.topicLinks.nonEmpty)
    assertEquals(e.topicLinks.map(_.topicId).toSet, e.topics.map(_.topicId).toSet)
    assert(e.topicLinks.forall(_.workId == e.work.get.workId))
    assert(e.topicLinks.forall(_.provenance.sourceRecordId == "W4211079928"))
    assert(e.topicLinks.forall(_.provenance.policyVersion.contains(s.policyVersion)))
    assert(e.topicLinks.exists(_.score.nonEmpty))
  }

  private def topicWork(id: String, doi: String, topics: ujson.Value): ujson.Value =
    ujson.Obj(
      "id"               -> s"https://openalex.org/$id",
      "doi"              -> s"https://doi.org/$doi",
      "title"            -> s"Work $id on shared topics",
      "publication_year" -> 2024,
      "authorships"      -> ujson.Arr(),
      "topics"           -> topics
    )

  test("OpenAlex works: a topic shared by two works gives two links, one per work") {
    val topic =
      ujson.Obj("id" -> "https://openalex.org/T10471", "display_name" -> "Graphs", "score" -> 0.9)
    val n = new OpenAlexNormalizer(s)
    val a = ok(n.normalizeWork(raw(ujson.write(topicWork("W1", "10.5555/a", ujson.Arr(topic))))))
    val c = ok(n.normalizeWork(raw(ujson.write(topicWork("W2", "10.5555/b", ujson.Arr(topic))))))
    val links = a.topicLinks ++ c.topicLinks
    assertEquals(links.size, 2)
    assertEquals(links.map(_.topicId).distinct, Vector("openalex:T10471"))
    assertEquals(links.map(_.workId), Vector("doi:10.5555/a", "doi:10.5555/b"))
    assertEquals(links.map(_.linkId).distinct.size, 2)
    assertEquals(links.map(_.score), Vector(Some(0.9), Some(0.9)))
    links.foreach(validOrThrow(_))
  }

  test("OpenAlex works: dropped topic assignments are counted by reason; repeats collapse") {
    val topics = ujson.Arr(
      ujson.Obj("id"           -> "https://openalex.org/T1", "score" -> 0.2),
      ujson.Obj("id"           -> "https://openalex.org/T1", "score" -> 0.7),
      ujson.Obj("display_name" -> "no id"),
      ujson.Obj("id"           -> "https://openalex.org/W99"),
      ujson.Obj("id"           -> "https://openalex.org/T2", "score" -> 1.5)
    )
    val nr = new OpenAlexNormalizer(s).normalizeWork(
      raw(ujson.write(topicWork("W3", "10.5555/c", topics)))
    )
    val e = ok(nr)
    // T1 twice: one link, the higher score kept; T2 kept without its out-of-range score.
    assertEquals(
      e.topicLinks.map(l => (l.topicId, l.score)),
      Vector(("openalex:T1", Some(0.7)), ("openalex:T2", None))
    )
    assertEquals(nr.notes.count(_ == Notes.TopicLinkDuplicate), 1)
    assertEquals(nr.notes.count(_ == Notes.TopicLinkMissingId), 1)
    assertEquals(nr.notes.count(_ == Notes.TopicLinkMalformedId), 1)
    assertEquals(nr.notes.count(_ == Notes.TopicScoreDropped), 1)
    // Topic entities are unchanged: they still need an ID and a name.
    assertEquals(e.topics, Vector.empty)
  }

  test(
    "OpenAlex works: only core identifier kinds are extracted (no MAG, PMID, or Semantic Scholar)"
  ) {
    val line = sampleLines("openalex/works.jsonl").head
    val js   = ujson.read(line)
    js("ids")("s2") = "https://www.semanticscholar.org/paper/0000"
    js("ids")("pmid") = "https://pubmed.ncbi.nlm.nih.gov/1"
    val e    = ok(new OpenAlexNormalizer(s).normalizeWork(raw(ujson.write(js))))
    val raws = e.links.map(_.rawValue)
    assert(
      !raws.exists(r => r.contains("semanticscholar") || r.contains("pubmed") || r == "2293348808"),
      raws
    )
  }

  test("OpenAlex works: an abstract is referenced, not copied, and counted") {
    val js = ujson.read(sampleLines("openalex/works.jsonl").head)
    js("abstract_inverted_index") = ujson.Obj("Secretword" -> ujson.Arr(0))
    val n = new OpenAlexNormalizer(s).normalizeWork(raw(ujson.write(js)))
    val e = ok(n)
    assertEquals(e.work.get.abstractTextRef, Some("openalex:W2293348808#abstract_inverted_index"))
    assert(n.notes.contains(Notes.AbstractReferenced))
    assert(!Codec.encode(e.payload).contains("Secretword"))
  }

  test(
    "OpenAlex works: malformed JSON, a non-object, and a missing ID are rejected with their reason"
  ) {
    val n = new OpenAlexNormalizer(s)
    assertEquals(failure(n.normalizeWork(raw("{not json"))).reason, RejectReason.MalformedJson)
    assertEquals(failure(n.normalizeWork(raw("[1,2]"))).reason, RejectReason.UnsupportedRecord)
    assertEquals(failure(n.normalizeWork(raw("""{"title":"x"}"""))).reason, RejectReason.MissingKey)
    assertEquals(
      failure(n.normalizeWork(raw("""{"id":"https://openalex.org/A1","title":"x"}"""))).reason,
      RejectReason.MalformedKey
    )
  }

  // ------------------------------------------------------------------ OpenAlex authors

  test("OpenAlex authors: a researcher profile with OpenAlex, ORCID, and institution links") {
    val es = sampleLines("openalex/authors.jsonl").map(l =>
      ok(new OpenAlexNormalizer(s).normalizeAuthor(raw(l)))
    )
    es.foreach(validEnvelope)
    val riedy = es.find(_.sourceRecordId == "A5081699368").get
    assertEquals(riedy.work, None)
    val profileLinks = riedy.links.filter(_.subjectId == "openalex:A5081699368")
    assert(
      profileLinks.exists(l =>
        l.kind == IdentifierKind.Orcid && l.normalizedValue == "0000-0002-4345-4200"
      )
    )
    assert(
      profileLinks.exists(l =>
        l.kind == IdentifierKind.OpenAlexAuthor && l.normalizedValue == "A5081699368"
      )
    )
    assert(profileLinks.exists(_.kind == IdentifierKind.OpenAlexInstitution))
    // `orcid` and `ids.orcid` are two observations of one link: same ID, collapsed later in J03.
    val orcidIds = profileLinks.filter(_.kind == IdentifierKind.Orcid).map(_.linkId)
    assertEquals(orcidIds.size, 2)
    assertEquals(orcidIds.distinct.size, 1)
  }

  // ------------------------------------------------------------------ Crossref

  private lazy val crossref =
    sampleLines("crossref/works.jsonl").map(l => new CrossrefNormalizer(s).normalize(raw(l)))

  test("Crossref: every sample normalizes to a valid work keyed by its normalized DOI") {
    val es = crossref.map(ok)
    es.foreach(validEnvelope)
    assertEquals(
      es.map(_.sourceRecordId).sorted,
      Vector(
        "10.1002/9780470050118.ecse472",
        "10.1201/9781420011296.ch29",
        "10.1201/b16631-16",
        "10.1387/ausart.24927"
      )
    )
    val ch29 = es.find(_.sourceRecordId == "10.1201/9781420011296.ch29").get.work.get
    assertEquals(ch29.authors.size, 17)
    assertEquals(ch29.authors.head.rawName, "Yozo Hida")
    assertEquals(ch29.year, Some(2007))
    assertEquals(ch29.venueId, Some("issn:2154-4573"))
    val noAuthors = es.find(_.sourceRecordId == "10.1201/b16631-16").get.work.get
    assertEquals(noAuthors.authors, Vector.empty)
    val ausart = es.find(_.sourceRecordId == "10.1387/ausart.24927").get
    assertEquals(
      ausart.work.get.authors.head.sourceResearcherIds,
      Vector("orcid:0000-0001-5045-1000")
    )
    assert(
      ausart.links.exists(l =>
        l.kind == IdentifierKind.Orcid && l.subjectType == LinkSubjectType.AuthorMention
      )
    )
  }

  test("Crossref: HTML entities in container titles are decoded for the venue name") {
    val v = crossref.map(ok).flatMap(_.venues).find(_.venueId == "issn:2154-4573").get
    assert(v.name.contains("Chapman & Hall"), v.name)
  }

  test("Crossref: an abstract is never read; its presence is only counted (ruling 6)") {
    val js = ujson.read(sampleLines("crossref/works.jsonl").head)
    js("abstract") = "<jats:p>Confidential abstract text</jats:p>"
    val n = new CrossrefNormalizer(s).normalize(raw(ujson.write(js)))
    assert(n.notes.contains(Notes.AbstractDropped))
    assert(!Codec.encode(ok(n).payload).contains("Confidential abstract text"))
  }

  test("Crossref: missing DOI and missing title are rejected") {
    val n = new CrossrefNormalizer(s)
    assertEquals(failure(n.normalize(raw("""{"title":["x"]}"""))).reason, RejectReason.MissingKey)
    assertEquals(
      failure(n.normalize(raw("""{"DOI":"10.1234/abc"}"""))).reason,
      RejectReason.MissingTitle
    )
  }

  // ------------------------------------------------------------------ ORCID

  private def orcid(rel: String): Normalized =
    val bytes = sampleBytes(rel)
    new OrcidNormalizer(s).normalize(
      RawInput(
        "datasets/samples/" + rel,
        Some(0L),
        bytes,
        new String(bytes, StandardCharsets.UTF_8)
      )
    )

  test("ORCID: a profile with its iD, self DOIs, and disambiguated organizations") {
    val e = ok(orcid("orcid/0000-0001-5045-1000.xml"))
    validEnvelope(e)
    assertEquals(e.sourceRecordId, "0000-0001-5045-1000")
    val dois = e.links.filter(_.kind == IdentifierKind.Doi).map(_.normalizedValue).distinct
    assert(dois.contains("10.1387/ausart.24927"), dois)
    assert(dois.contains("10.1387/ausart.26965"), dois)
    val inst = e.institutions.map(_.institutionId)
    assert(
      inst.contains("ror:011g3me54") && inst.contains("ror:016drwn73") && inst.contains(
        "ringgold:223339"
      ),
      inst
    )
    // Institution location is kept (rulings-04 ruling 2).
    assert(
      e.institutions.exists(i => i.institutionId == "ror:016drwn73" && i.countryCode.contains("EC"))
    )
    // Group-level and summary-level copies of one DOI share one link ID (collapsed in J03).
    val ids = e.links
      .filter(l => l.kind == IdentifierKind.Doi && l.normalizedValue == "10.1387/ausart.26965")
      .map(_.linkId)
    assert(ids.size >= 2 && ids.distinct.size == 1, ids)
  }

  test(
    "ORCID: the ingestion drops remove email, address, and verified-email elements by namespace"
  ) {
    val n = orcid("orcid/0000-0001-5045-1000.xml")
    assertEquals(n.notes.count(_ == Notes.OrcidDroppedElements), 4)
    val doc =
      """<?xml version="1.0" encoding="UTF-8"?>
        |<r:record xmlns:r="http://www.orcid.org/ns/record" xmlns:c="http://www.orcid.org/ns/common"
        |  xmlns:p="http://www.orcid.org/ns/person" xmlns:m="http://www.orcid.org/ns/email"
        |  xmlns:a="http://www.orcid.org/ns/address" xmlns:h="http://www.orcid.org/ns/history"
        |  xmlns:pd="http://www.orcid.org/ns/personal-details">
        |  <c:orcid-identifier><c:path>0000-0001-5022-4000</c:path></c:orcid-identifier>
        |  <h:history><h:verified-email>true</h:verified-email><h:verified-primary-email>true</h:verified-primary-email></h:history>
        |  <p:person>
        |    <p:name><pd:given-names>Q</pd:given-names></p:name>
        |    <m:emails><m:email><m:email>person@example.org</m:email></m:email></m:emails>
        |    <a:addresses><a:address><a:country>ZZ-PRIVATE</a:country></a:address></a:addresses>
        |  </p:person>
        |</r:record>""".stripMargin
    val summary =
      OrcidSummaryReader.read(doc.getBytes(StandardCharsets.UTF_8)).fold(fail(_), identity)
    assertEquals(summary.droppedElements, 4)
    val e    = ok(new OrcidNormalizer(s).normalize(raw(doc)))
    val json = Codec.encode(e.payload)
    assert(!json.contains("person@example.org") && !json.contains("ZZ-PRIVATE"), json)
    // B02b-1: the whole envelope, origin excerpt included, holds none of the dropped content, at
    // the default excerpt limit (the document is shorter than 512) and at the maximum limit.
    val raised = settings(hadoopConfig("hadoop.rejects.max-excerpt-chars = 65536"))
    Vector(s, raised).foreach { st =>
      val env  = ok(new OrcidNormalizer(st).normalize(raw(doc)))
      val full = Codec.encode(env)
      assert(env.origin.excerpt.contains("0000-0001-5022-4000"), env.origin.excerpt)
      Vector("person@example.org", "ZZ-PRIVATE", "<h:verified-email>true").foreach { secret =>
        assert(!full.contains(secret), s"envelope leaks '$secret': $full")
      }
    }
  }

  test("Crossref: the abstract is redacted from the origin excerpt at any excerpt limit (B02b-1)") {
    val js = ujson.read(sampleLines("crossref/works.jsonl").head)
    js("abstract") = "<jats:p>Confidential abstract text</jats:p>"
    val line = ujson.write(js)
    Vector(s, settings(hadoopConfig("hadoop.rejects.max-excerpt-chars = 65536"))).foreach { st =>
      val e = ok(new CrossrefNormalizer(st).normalize(raw(line)))
      assert(!Codec.encode(e).contains("Confidential abstract text"), "abstract in the envelope")
    }
    val full = ok(
      new CrossrefNormalizer(settings(hadoopConfig("hadoop.rejects.max-excerpt-chars = 65536")))
        .normalize(raw(line))
    )
    assert(
      full.origin.excerpt.contains(s"\"abstract\":\"${ExcerptRedaction.Marker}\""),
      "abstract value not replaced by the marker"
    )
  }

  test("ORCID: malformed XML and a missing iD are rejected") {
    val n = new OrcidNormalizer(s)
    assertEquals(failure(n.normalize(raw("<not-xml"))).reason, RejectReason.MalformedXml)
    assertEquals(
      failure(n.normalize(raw("""<r xmlns="http://www.orcid.org/ns/record"/>"""))).reason,
      RejectReason.MissingKey
    )
  }
