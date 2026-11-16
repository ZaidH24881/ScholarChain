package scholarchain.core

import Fixtures.*
import ValidationCode.*

/**
 * Phase 4 repair (rulings-10 items 1 and 2): the work-topic link record and the policy-version
 * contract of Hadoop pipeline records. One failing case per validator rule.
 */
class WorkTopicLinkSuite extends munit.FunSuite:

  private def errs[A: Validator](a: A): Vector[ValidationError] =
    Validation.validate(a).left.toOption.getOrElse(Vector.empty)

  private def pathCodes[A: Validator](a: A): Set[(String, ValidationCode)] =
    errs(a).map(e => (e.path, e.code)).toSet

  private def relinked(l: WorkTopicLink): WorkTopicLink =
    l.copy(linkId =
      WorkTopicLinkId.derive(
        l.workId,
        l.topicId,
        l.provenance.sourceDataset,
        l.provenance.sourceRecordId
      )
    )

  private val ZeroHash = "0" * StableHash.IdHexLength

  // Known answer and representative record.

  test("known answer: WorkTopicLinkId of the frozen work-topic-link example") {
    assertEquals(
      WorkTopicLinkId
        .derive("doi:10.1234/example.2024", "openalex:T123", SourceType.OpenAlex, "W123"),
      WorkTopicLinkIdV
    )
    assertEquals(relinked(WorkTopicLinkRec).linkId, WorkTopicLinkRec.linkId)
  }

  test("the representative work-topic link is valid, with and without a score") {
    assertEquals(Validation.validate(WorkTopicLinkRec), Right(WorkTopicLinkRec))
    val noScore = WorkTopicLinkRec.copy(score = None)
    assertEquals(Validation.validate(noScore), Right(noScore))
  }

  test("the link record kind is versioned and the wire uses null for an absent score") {
    assertEquals(RecordKind.WorkTopicLink.current, "work-topic-link-v1")
    val js = ujson.read(Json.encode(WorkTopicLinkRec.copy(score = None)))
    assertEquals(js("score"), ujson.Null)
    assertEquals(js("schemaVersion"), ujson.Str("work-topic-link-v1"))
  }

  // Score

  test("score: the closed unit interval is accepted at both ends") {
    Seq(0.0, 1.0, 0.5).foreach { s =>
      val l = WorkTopicLinkRec.copy(score = Some(s))
      assertEquals(Validation.validate(l), Right(l), s.toString)
    }
  }

  test("score: NaN, infinities, negatives, and values above 1 are OutOfRange") {
    Seq(Double.NaN, Double.PositiveInfinity, Double.NegativeInfinity, -0.0001, 1.0001, -1.0, 2.0)
      .foreach { s =>
        val bad = WorkTopicLinkRec.copy(score = Some(s))
        assertEquals(pathCodes(bad), Set(("score", OutOfRange)), s.toString)
      }
  }

  test("score: a score is not part of the link identity") {
    val other = WorkTopicLinkRec.copy(score = Some(0.25))
    assertEquals(relinked(other).linkId, WorkTopicLinkRec.linkId)
    assertEquals(Validation.validate(other), Right(other))
  }

  // IDs

  test("workId must be a valid work ID") {
    val bad = relinked(WorkTopicLinkRec.copy(workId = "isbn:1"))
    assertEquals(pathCodes(bad), Set(("workId", MalformedId)))
  }

  test("topicId must be a namespaced ID") {
    Seq("T123", "openalex:", "Openalex:T123", "openalex:T 123").foreach { t =>
      val bad = relinked(WorkTopicLinkRec.copy(topicId = t))
      assertEquals(pathCodes(bad), Set(("topicId", MalformedId)), t)
    }
  }

  test("linkId must be well formed and follow its formula") {
    val stale = WorkTopicLinkRec.copy(linkId = "wt:" + ZeroHash)
    assertEquals(pathCodes(stale), Set(("linkId", Inconsistent)))
    assertEquals(
      pathCodes(WorkTopicLinkRec.copy(linkId = "wt:XYZ")),
      Set(("linkId", MalformedId), ("linkId", Inconsistent))
    )
    // Another kind's prefix is malformed.
    val otherPrefix = WorkTopicLinkRec.copy(linkId = "il:" + WorkTopicLinkRec.linkId.drop(3))
    assert(pathCodes(otherPrefix).contains(("linkId", MalformedId)), pathCodes(otherPrefix))
  }

  test("links differing in work, topic, source record, or dataset get distinct IDs") {
    val variants = Seq(
      WorkTopicLinkRec.copy(workId = "openalex:W123"),
      WorkTopicLinkRec.copy(topicId = "openalex:T124"),
      WorkTopicLinkRec.copy(provenance = WorkTopicLinkRec.provenance.copy(sourceRecordId = "W124")),
      WorkTopicLinkRec.copy(provenance =
        WorkTopicLinkRec.provenance.copy(sourceDataset = SourceType.Crossref)
      )
    ).map(relinked)
    variants.foreach(v => assertEquals(Validation.validate(v), Right(v)))
    assertEquals((variants.map(_.linkId) :+ WorkTopicLinkRec.linkId).distinct.size, 5)
    // Keeping the frozen ID for a different observation is rejected.
    variants.foreach(v =>
      assertEquals(
        pathCodes(v.copy(linkId = WorkTopicLinkRec.linkId)),
        Set(("linkId", Inconsistent))
      )
    )
  }

  test("the snapshot is not part of the link identity") {
    val later =
      WorkTopicLinkRec.copy(provenance = WorkTopicLinkRec.provenance.copy(snapshot = "2026-12-01"))
    assertEquals(relinked(later).linkId, WorkTopicLinkRec.linkId)
  }

  // Schema version and provenance

  test("an unsupported schemaVersion is rejected by the validator and by the decoder") {
    val v   = "work-topic-link-v99"
    val bad = WorkTopicLinkRec.copy(
      schemaVersion = v,
      provenance = WorkTopicLinkRec.provenance.copy(schemaVersion = v)
    )
    assertEquals(pathCodes(bad), Set(("schemaVersion", UnsupportedSchemaVersion)))
    val js = ujson.read(Json.encode(WorkTopicLinkRec))
    js("schemaVersion") = ujson.Str(v)
    val decoded = Json.decode[WorkTopicLink](ujson.write(js))
    assert(decoded.left.exists(_.contains("unsupported schemaVersion")), decoded)
  }

  test("provenance: blank run ID and snapshot, a foreign schema version, a missing policy") {
    val bad = WorkTopicLinkRec.copy(provenance =
      WorkTopicLinkRec.provenance.copy(
        runId = "",
        snapshot = " ",
        schemaVersion = "topic-v1",
        policyVersion = None
      )
    )
    assertEquals(
      pathCodes(bad),
      Set(
        ("provenance.runId", MissingProvenanceField),
        ("provenance.snapshot", MissingProvenanceField),
        ("provenance.schemaVersion", SchemaVersionMismatch),
        ("provenance.policyVersion", MissingProvenanceField)
      )
    )
  }

  test("provenance: a malformed run ID and a blank source record ID are rejected") {
    val badRun =
      WorkTopicLinkRec.copy(provenance = WorkTopicLinkRec.provenance.copy(runId = "run-xyz"))
    assertEquals(pathCodes(badRun), Set(("provenance.runId", MalformedId)))
    val blankRecord = relinked(
      WorkTopicLinkRec.copy(provenance = WorkTopicLinkRec.provenance.copy(sourceRecordId = " "))
    )
    assertEquals(pathCodes(blankRecord), Set(("provenance.sourceRecordId", MissingProvenanceField)))
  }

  test("provenance: the policy version must follow the record policy-version contract") {
    Seq("hadoop", "Hadoop-v1", "hadoop-v01", "hadoop-v1+", "hadoop-v1+rft-v2+rbk-v2").foreach { v =>
      val bad = WorkTopicLinkRec.copy(provenance =
        WorkTopicLinkRec.provenance.copy(policyVersion = Some(v))
      )
      assertEquals(pathCodes(bad), Set(("provenance.policyVersion", MalformedValue)), v)
    }
    val blank =
      WorkTopicLinkRec.copy(provenance =
        WorkTopicLinkRec.provenance.copy(policyVersion = Some(" "))
      )
    assertEquals(pathCodes(blank), Set(("provenance.policyVersion", MissingProvenanceField)))
    val composite = WorkTopicLinkRec.copy(provenance =
      WorkTopicLinkRec.provenance.copy(policyVersion = Some("hadoop-v2+rbk-v2+rft-v2+wbk-v2"))
    )
    assertEquals(Validation.validate(composite), Right(composite))
  }

  test("strict decoding: an unknown key is rejected") {
    val js = ujson.read(Json.encode(WorkTopicLinkRec))
    js("primary") = ujson.Bool(true)
    val result = Json.decode[WorkTopicLink](ujson.write(js))
    assert(result.left.exists(_.contains("primary")), result)
  }

  // Policy version contract (rulings-10 item 2)

  test("PolicyVersion tokens: family and version grammar") {
    assertEquals(PolicyVersion.family("hadoop-v1"), Right("hadoop"))
    assertEquals(PolicyVersion.family("rbk-v2"), Right("rbk"))
    assertEquals(PolicyVersion.family("entity-resolution-v12"), Right("entity-resolution"))
    Seq("", "hadoop", "hadoop-v0", "hadoop-v01", "Hadoop-v1", "-v1", "hadoop_x-v1", "hadoop-v1 ")
      .foreach(t => assert(PolicyVersion.validateToken(t).isLeft, s"'$t'"))
    assert(PolicyVersion.validateToken(null).isLeft)
  }

  test("PolicyVersion.compose sorts components and is independent of their order") {
    val a = PolicyVersion.compose("hadoop-v2", Seq("wbk-v2", "rbk-v2", "rft-v2"))
    val b = PolicyVersion.compose("hadoop-v2", Seq("rft-v2", "wbk-v2", "rbk-v2"))
    assertEquals(a, Right("hadoop-v2+rbk-v2+rft-v2+wbk-v2"))
    assertEquals(a, b)
    assertEquals(PolicyVersion.compose("hadoop-v1", Seq.empty), Right("hadoop-v1"))
  }

  test("PolicyVersion.compose: a change in any component changes the record policy version") {
    val base = PolicyVersion.compose("hadoop-v2", Seq("rbk-v2", "rft-v2", "wbk-v2"))
    Seq(
      PolicyVersion.compose("hadoop-v3", Seq("rbk-v2", "rft-v2", "wbk-v2")),
      PolicyVersion.compose("hadoop-v2", Seq("rbk-v3", "rft-v2", "wbk-v2")),
      PolicyVersion.compose("hadoop-v2", Seq("rbk-v2", "rft-v3", "wbk-v2")),
      PolicyVersion.compose("hadoop-v2", Seq("rbk-v2", "rft-v2", "wbk-v3")),
      PolicyVersion.compose("hadoop-v2", Seq("rbk-v2", "rft-v2"))
    ).foreach(v => assertNotEquals(v, base))
  }

  test("PolicyVersion.compose rejects malformed tokens and repeated families") {
    assert(PolicyVersion.compose("hadoop", Seq("rbk-v2")).isLeft)
    assert(PolicyVersion.compose("hadoop-v2", Seq("rbk")).isLeft)
    assert(
      PolicyVersion.compose("hadoop-v2", Seq("rbk-v1", "rbk-v2")).left.exists(_.contains("rbk"))
    )
    assert(PolicyVersion.compose("hadoop-v2", Seq("rbk-v2", "rbk-v2")).isLeft)
    assert(PolicyVersion.compose("hadoop-v2", Seq("hadoop-v1")).left.exists(_.contains("hadoop")))
    assert(PolicyVersion.compose("hadoop-v2", Seq("rbk-v2+rft-v2")).isLeft)
  }

  test("PolicyVersion.parse and validate accept only canonical composites") {
    assertEquals(
      PolicyVersion.parse("hadoop-v2+rbk-v2+rft-v2"),
      Right(("hadoop-v2", Vector("rbk-v2", "rft-v2")))
    )
    assertEquals(PolicyVersion.parse("hadoop-v1"), Right(("hadoop-v1", Vector.empty)))
    // The packaged hadoop.policy-version default is a valid bare record policy version.
    val packaged = scholarchain.core.config.ConfigLoader
      .loadHadoop(Map.empty)
      .fold(e => fail(s"unexpected errors: $e"), _.policyVersion)
    assertEquals(PolicyVersion.validate(packaged), Right(packaged))
    Seq(
      "hadoop-v2+rft-v2+rbk-v2", // not sorted
      "hadoop-v2++rbk-v2",
      "+hadoop-v2",
      "hadoop-v2+rbk-v1+rbk-v2",
      "hadoop-v2 + rbk-v2",
      ""
    ).foreach(v => assert(PolicyVersion.validate(v).isLeft, s"'$v'"))
    assert(PolicyVersion.validate(null).isLeft)
  }
