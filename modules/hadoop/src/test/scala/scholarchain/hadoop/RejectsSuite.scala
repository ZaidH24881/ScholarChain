package scholarchain.hadoop

import scholarchain.core.*
import scholarchain.hadoop.TestSupport.*
import scholarchain.hadoop.normalize.{OrcidNormalizer, RecordBuilders, RecordGate}

/** Versioned reject records and reject counting: one reject per rejected record. */
class RejectsSuite extends munit.FunSuite:

  private def sink(s: TaskSettings, stage: String = Stage.SourceNormalize) =
    val counters = new MapCounterSink
    val written  = Vector.newBuilder[RejectRecord]
    (new RejectSink(new RejectFactory(s, stage), stage, counters, written += _), counters, written)

  test("a blank sourceRecordId gives two validation errors and exactly one rejected record") {
    val s = settings()
    val b = RecordBuilders(s)
    val w = b
      .work(
        SourceType.Crossref,
        "10.1234/abc",
        "A Title.",
        None,
        None,
        Some("10.1234/abc"),
        None,
        Vector.empty,
        None
      )
      .fold(f => fail(f.toString), identity)
    val unhashed =
      w.copy(sourceRecordId = " ", provenance = w.provenance.copy(sourceRecordId = " "))
    // Keep the content hash consistent, so the blank ID is the only defect.
    val blank = unhashed.copy(provenance =
      unhashed.provenance.copy(contentHash = Some(WorkContentHash.compute(unhashed)))
    )
    val errors = Validation.validate(blank).left.toOption.get
    assertEquals(errors.size, 2, errors.mkString("\n"))
    val failure = RecordGate.admit(blank, Some(blank.sourceRecordId)).left.toOption.get
    assertEquals(failure.reason, RejectReason.SchemaValidation)
    val (rejects, counters, written) = sink(s)
    rejects.reject(SourceType.Crossref, raw("""{"DOI":" "}""", 42L), failure)
    assertEquals(counters.pipelineValue(Counters.Rejected), 1L)
    assertEquals(counters.pipelineValue(Counters.SchemaFailures), 1L)
    assertEquals(
      counters
        .get(Counters.RejectReasons, s"${Stage.SourceNormalize}.${RejectReason.SchemaValidation}"),
      1L
    )
    val r = written.result()
    assertEquals(r.size, 1)
    // No usable record ID: the locator is <inputPath>@<byteOffset>.
    assertEquals(r.head.sourceRecordId, None)
    assertEquals(r.head.provenance.sourceRecordId, "test/input.jsonl@42")
  }

  test(
    "reject records validate with Validator.rejectRecord(hadoopConfig.rejects) and carry the raw-byte hash"
  ) {
    val s                         = settings()
    given Validator[RejectRecord] = Validator.rejectRecord(s.hadoop.rejects)
    val (rejects, counters, _)    = sink(s)
    val in                        = raw("{broken")
    val r                         = rejects.reject(
      SourceType.OpenAlex,
      in,
      NormalizeFailure(RejectReason.MissingKey, "no id", None)
    )
    validOrThrow(r)
    assertEquals(r.schemaVersion, "reject-v1")
    assertEquals(r.provenance.contentHash, Some(StableHash.contentHash(in.bytes)))
    assertEquals(r.provenance.snapshot, "2026-11-12")
    assertEquals(r.excerpt, Some("{broken"))
    assertEquals(counters.pipelineValue(Counters.MissingKey), 1L)
  }

  test("the excerpt is bounded by hadoop.rejects.max-excerpt-chars in code points") {
    val s               = settings(hadoopConfig("hadoop.rejects.max-excerpt-chars = 10"))
    val (rejects, _, _) = sink(s)
    val text            = "😀" * 25 // 25 code points, 50 UTF-16 units
    val r               = rejects.reject(
      SourceType.Dblp,
      raw(text),
      NormalizeFailure(RejectReason.MalformedXml, "x" * 40, Some("a/b/c"))
    )
    assertEquals(r.excerpt.get.codePointCount(0, r.excerpt.get.length), 10)
    assert(r.excerptTruncated)
    assertEquals(r.detail.get.length, 10)
    assertEquals(r.provenance.sourceRecordId, "a/b/c")
    Validation
      .validate(r)(using Validator.rejectRecord(s.hadoop.rejects))
      .fold(e => fail(e.toString), identity)
  }

  // ------------------------------------------------------------------ B02b-1: excerpt redaction

  private val Email   = "person.private@example.org"
  private val Street  = "ZZ-PRIVATE-STREET-42"
  private val Verify  = "ZZ-VERIFIED-HISTORY"
  private val Secrets = Vector(Email, Street, Verify, "person.private")
  private val maxed   = settings(hadoopConfig("hadoop.rejects.max-excerpt-chars = 65536"))

  /** An ORCID summary whose private elements lie past the default 512-character excerpt. */
  private def orcidDoc(withId: Boolean, tail: String = ""): String =
    val id =
      if withId then "<c:orcid-identifier><c:path>0000-0001-5022-4000</c:path></c:orcid-identifier>"
      else ""
    s"""<?xml version="1.0" encoding="UTF-8"?>
       |<r:record xmlns:r="http://www.orcid.org/ns/record" xmlns:c="http://www.orcid.org/ns/common"
       |  xmlns:p="http://www.orcid.org/ns/person" xmlns:m="http://www.orcid.org/ns/email"
       |  xmlns:a="http://www.orcid.org/ns/address" xmlns:h="http://www.orcid.org/ns/history"
       |  xmlns:pd="http://www.orcid.org/ns/personal-details">
       |  <!-- ${"x" * 700} -->
       |  $id
       |  <h:history><h:verified-email>$Verify</h:verified-email></h:history>
       |  <p:person>
       |    <p:name><pd:given-names>Q</pd:given-names></p:name>
       |    <m:emails><m:email visibility="private"><m:email>$Email</m:email></m:email></m:emails>
       |    <a:addresses><a:address><a:country>$Street</a:country></a:address></a:addresses>
       |  </p:person>
       |  <c:kept>after-the-drops</c:kept>$tail
       |</r:record>""".stripMargin

  private def leaks(text: String): Vector[String] = Secrets.filter(text.contains)

  private def orcidRaw(doc: String) = raw(doc, 0L, "orcid/b02b1.xml")

  test("B02b-1: a rejected ORCID summary's reject excerpt holds no dropped element at any limit") {
    Vector(settings(), maxed).foreach { st =>
      val doc     = orcidDoc(withId = false)
      val failure = new OrcidNormalizer(st).normalize(orcidRaw(doc)).result.left.toOption
      assertEquals(failure.map(_.reason), Some(RejectReason.MissingKey))
      val (rejects, counters, _) = sink(st)
      val r                      = rejects.reject(SourceType.Orcid, orcidRaw(doc), failure.get)
      assertEquals(leaks(r.excerpt.getOrElse("")), Vector.empty[String], r.excerpt)
      // Counters and reasons are unchanged by redaction.
      assertEquals(counters.pipelineValue(Counters.Rejected), 1L)
      assertEquals(counters.pipelineValue(Counters.MissingKey), 1L)
      // The hash is still the hash of the raw bytes, not of the redacted excerpt.
      assertEquals(r.provenance.contentHash, Some(StableHash.contentHash(orcidRaw(doc).bytes)))
      assert(r.excerptTruncated, "a redacted excerpt is not the verbatim raw input")
      Validation
        .validate(r)(using Validator.rejectRecord(st.hadoop.rejects))
        .fold(e => fail(e.toString), identity)
    }
    // With the maximum limit the excerpt is still a useful diagnostic: the structure is kept.
    val r = RejectFactory(maxed, Stage.SourceNormalize).build(
      SourceType.Orcid,
      orcidRaw(orcidDoc(withId = false)),
      NormalizeFailure(RejectReason.MissingKey, "summary has no ORCID iD", None)
    )
    val ex = r.excerpt.get
    assert(ex.contains(s"<m:emails>${ExcerptRedaction.Marker}</m:emails>"), ex)
    assert(ex.contains(s"<a:addresses>${ExcerptRedaction.Marker}</a:addresses>"), ex)
    assert(ex.contains(s"<h:verified-email>${ExcerptRedaction.Marker}</h:verified-email>"), ex)
    assert(ex.contains("<pd:given-names>Q</pd:given-names>"), ex)
    assert(ex.contains("after-the-drops"), ex)
  }

  test("B02b-1: an accepted ORCID summary's origin excerpt and its conflict reject hold no drops") {
    val doc = orcidDoc(withId = true)
    val env = new OrcidNormalizer(maxed).normalize(orcidRaw(doc)).result.toOption.get
    assertEquals(leaks(env.origin.excerpt), Vector.empty[String], env.origin.excerpt)
    assert(env.origin.excerpt.contains("0000-0001-5022-4000"))
    val conflict = RejectFactory(maxed, Stage.SourceNormalize).build(
      SourceType.Orcid,
      RawInputs.fromOrigin(env.origin),
      NormalizeFailure(RejectReason.ConflictingDuplicate, "differs", Some(env.sourceRecordId))
    )
    assertEquals(leaks(conflict.excerpt.getOrElse("")), Vector.empty[String])
    // Redaction is idempotent, so the reduce-side rebuild keeps the origin excerpt as it was.
    assertEquals(conflict.excerpt, Some(env.origin.excerpt))
  }

  test("B02b-1: malformed ORCID XML is redacted too: an unclosed dropped element runs to the end") {
    val unclosed =
      orcidDoc(withId = false).replace(s"</m:email></m:email></m:emails>", "") + " trailing"
    val prefixed =
      orcidDoc(withId = false).replace("m:email", "EMAIL").replace("a:address", "x:Address")
    Vector(unclosed, prefixed, "<email " + Email, s"<a:address <a:country>$Street").foreach { doc =>
      val r = RejectFactory(maxed, Stage.SourceNormalize).build(
        SourceType.Orcid,
        orcidRaw(doc),
        NormalizeFailure(RejectReason.MalformedXml, "XML error", None)
      )
      assertEquals(leaks(r.excerpt.getOrElse("")), Vector.empty[String], r.excerpt)
    }
  }

  test("B02b-1: a Crossref abstract never reaches a reject excerpt, terminated or not") {
    val good =
      s"""{"title":["T"],"abstract":"<jats:p>Secret \\"abs\\" text $Street</jats:p>","x":1}"""
    val cut = s"""{"title":["T"],"abstract" : "<jats:p>Secret text $Street"""
    Vector(good, cut).foreach { line =>
      val r = RejectFactory(maxed, Stage.SourceNormalize).build(
        SourceType.Crossref,
        raw(line),
        NormalizeFailure(RejectReason.MissingKey, "message has no DOI", None)
      )
      val ex = r.excerpt.get
      assert(!ex.contains("Secret") && !ex.contains(Street), ex)
      assert(ex.contains(ExcerptRedaction.Marker), ex)
    }
    val r = RejectFactory(maxed, Stage.SourceNormalize).build(
      SourceType.Crossref,
      raw(good),
      NormalizeFailure(RejectReason.MissingKey, "message has no DOI", None)
    )
    assert(r.excerpt.get.endsWith(""","x":1}"""), r.excerpt)
  }

  test("B02b-1: e-mail addresses are redacted from the excerpts of every source") {
    SourceType.all.filterNot(_ == SourceType.ScholarChain).foreach { src =>
      val r = RejectFactory(maxed, Stage.DblpExtract).build(
        src,
        raw(s"<article key=\"a/b\">contact: $Email</article>"),
        NormalizeFailure(RejectReason.MalformedXml, "bad", Some("a/b"))
      )
      assertEquals(r.excerpt.map(leaks), Some(Vector.empty[String]), r.excerpt)
    }
    // Text without personal data is unchanged, and its excerpt is not marked truncated.
    val plain = RejectFactory(maxed, Stage.DblpExtract).build(
      SourceType.Orcid,
      raw("<not-xml"),
      NormalizeFailure(RejectReason.MalformedXml, "bad", None)
    )
    assertEquals(plain.excerpt, Some("<not-xml"))
    assert(!plain.excerptTruncated)
  }

  test("reject IDs are deterministic and distinct per input offset") {
    val s       = settings()
    val f       = new RejectFactory(s, Stage.DblpExtract)
    val failure = NormalizeFailure(RejectReason.MalformedXml, "bad", None)
    assertEquals(
      f.build(SourceType.Dblp, raw("<a", 1L), failure).rejectId,
      f.build(SourceType.Dblp, raw("<a", 1L), failure).rejectId
    )
    assertNotEquals(
      f.build(SourceType.Dblp, raw("<a", 1L), failure).rejectId,
      f.build(SourceType.Dblp, raw("<a", 2L), failure).rejectId
    )
  }
