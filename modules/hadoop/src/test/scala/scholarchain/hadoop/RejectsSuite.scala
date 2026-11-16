package scholarchain.hadoop

import scholarchain.core.*
import scholarchain.hadoop.TestSupport.*
import scholarchain.hadoop.normalize.{RecordBuilders, RecordGate}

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
