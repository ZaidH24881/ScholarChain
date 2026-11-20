package scholarchain.core

import ExportFixtures.*
import Fixtures.RunIdValue
import ValidationCode.*

/**
 * Phase 11, work order 23 (human ruling 3): `load-manifest-v3.1`, an additive minor version that
 * records the producing run's `runId` and the run's expected rows per serving store
 * (`expectedCounts`), so loaders can mark a run COMPLETE only when every store's loaded count
 * matches. v3 manifests keep decoding and validating unchanged.
 */
class LoadManifestV31Suite extends munit.FunSuite:

  private def pathCodes(m: LoadManifest): Set[(String, ValidationCode)] =
    Validation.validate(m).left.toOption.toVector.flatten.map(e => (e.path, e.code)).toSet

  private def edited(m: LoadManifest)(edit: ujson.Value => Unit): Either[String, LoadManifest] =
    val js = ujson.read(Json.encode(m))
    edit(js)
    Json.decode[LoadManifest](ujson.write(js))

  // ---- Versions and codec ---------------------------------------------------------------------

  test("v3.1 is the current version; v3 stays supported; the family has no minor suffix") {
    assertEquals(RecordKind.LoadManifest.current, LoadManifest.V3_1)
    assert(RecordKind.LoadManifest.isSupported(LoadManifest.V3))
    assertEquals(RecordKind.forVersion("load-manifest-v3.1"), Some(RecordKind.LoadManifest))
    assertEquals(RecordKind.LoadManifest.family, "load-manifest")
    assertEquals(RecordKind.Work.family, "work")
  }

  test("v3.1 manifests of every target round-trip and are valid") {
    RunManifestSetV31.foreach { m =>
      assertEquals(Json.decode[LoadManifest](Json.encode(m)), Right(m), m.target)
      assertEquals(Validation.validate(m), Right(m), m.target)
      assertEquals(m.runId, Some(m.provenance.runId))
      assertEquals(m.expectedCounts, Some(RunCounts))
    }
  }

  test("v3.1 encoding writes runId and expectedCounts as top-level keys") {
    val js = ujson.read(Json.encode(VectorManifestV31Rec))
    assertEquals(js("runId").str, RunIdValue)
    assertEquals(js("expectedCounts")("neptune").num, 1.0)
    assertEquals(js("expectedCounts")("dynamoDb").num, 0.0)
    assertEquals(js("expectedCounts")("s3Vectors").num, 2.0)
  }

  test("additive: a v3 manifest encodes without the new keys and decodes with them None") {
    Seq(VectorManifestRec, NeptuneManifestRec, DynamoManifestRec, S3ManifestRec).foreach { m =>
      assertEquals(m.schemaVersion, LoadManifest.V3)
      val js = ujson.read(Json.encode(m))
      LoadManifest.V3_1Fields.foreach(k => assert(!js.obj.contains(k), s"$k in ${m.target}"))
      val back = Json.decode[LoadManifest](Json.encode(m))
      assertEquals(back, Right(m))
      assertEquals(back.map(b => (b.runId, b.expectedCounts)), Right((None, None)))
      assertEquals(Validation.validate(m), Right(m))
    }
  }

  test("the eight-argument constructor builds the v3 shape") {
    val m = LoadManifest(
      VectorManifestRec.schemaVersion,
      VectorManifestRec.manifestId,
      VectorManifestRec.target,
      VectorManifestRec.runManifestHash,
      VectorManifestRec.codeVersion,
      VectorManifestRec.windows,
      VectorManifestRec.entries,
      VectorManifestRec.provenance
    )
    assertEquals(m, VectorManifestRec)
    assertEquals((m.runId, m.expectedCounts), (None, None))
  }

  test("decoding: a v3 document with either v3.1 key is rejected") {
    LoadManifest.V3_1Fields.foreach { k =>
      val r = edited(VectorManifestRec)(js => js(k) = ujson.Null)
      assert(r.left.exists(m => m.contains(k) && m.contains("load-manifest-v3.1")), r)
    }
  }

  test("decoding: a v3.1 document without either key is rejected") {
    LoadManifest.V3_1Fields.foreach { k =>
      val r = edited(VectorManifestV31Rec)(js => js.obj.remove(k))
      assert(r.left.exists(_.contains(k)), r)
    }
  }

  test("decoding: unknown keys inside expectedCounts and unsupported versions are rejected") {
    val extra = edited(VectorManifestV31Rec)(js => js("expectedCounts")("s3") = ujson.Num(1))
    assert(extra.left.exists(_.contains("s3")), extra)
    Seq("load-manifest-v3.2", "load-manifest-v4", "load-manifest-v2").foreach { v =>
      val r = edited(VectorManifestV31Rec) { js =>
        js("schemaVersion") = ujson.Str(v)
        js("provenance")("schemaVersion") = ujson.Str(v)
      }
      assert(r.left.exists(_.contains(s"unsupported schemaVersion '$v'")), s"$v: $r")
    }
  }

  // ---- Validation -----------------------------------------------------------------------------

  test("v3.1 requires runId and expectedCounts") {
    assertEquals(
      pathCodes(VectorManifestV31Rec.copy(runId = None)),
      Set(("runId", SchemaVersionMismatch))
    )
    assertEquals(
      pathCodes(VectorManifestV31Rec.copy(expectedCounts = None)),
      Set(("expectedCounts", SchemaVersionMismatch))
    )
  }

  test("v3 must not carry runId or expectedCounts") {
    assertEquals(
      pathCodes(VectorManifestRec.copy(runId = Some(RunIdValue))),
      Set(("runId", SchemaVersionMismatch))
    )
    assertEquals(
      pathCodes(VectorManifestRec.copy(expectedCounts = Some(RunCounts))),
      Set(("expectedCounts", SchemaVersionMismatch))
    )
  }

  test("runId must equal provenance.runId and must not be blank") {
    val other = "run-" + "0" * StableHash.IdHexLength
    assertEquals(
      pathCodes(VectorManifestV31Rec.copy(runId = Some(other))),
      Set(("runId", Inconsistent))
    )
    assertEquals(
      pathCodes(VectorManifestV31Rec.copy(runId = Some(" "))),
      Set(("runId", BlankField), ("runId", Inconsistent))
    )
  }

  test("every expected count must be >= 0") {
    assertEquals(
      pathCodes(NeptuneManifestV31Rec.copy(expectedCounts = Some(RunCounts.copy(dynamoDb = -1)))),
      Set(("expectedCounts.dynamoDb", OutOfRange))
    )
    val allNegative = StoreCounts(-1, -2, -3)
    assertEquals(
      pathCodes(S3ManifestV31Rec.copy(expectedCounts = Some(allNegative))),
      Set(
        ("expectedCounts.neptune", OutOfRange),
        ("expectedCounts.dynamoDb", OutOfRange),
        ("expectedCounts.s3Vectors", OutOfRange)
      )
    )
  }

  test("the own store's expected count equals the sum of the entries' rowCount") {
    assertEquals(
      pathCodes(VectorManifestV31Rec.copy(expectedCounts = Some(RunCounts.copy(s3Vectors = 3)))),
      Set(("expectedCounts.s3Vectors", Inconsistent))
    )
    assertEquals(
      pathCodes(NeptuneManifestV31Rec.copy(expectedCounts = Some(RunCounts.copy(neptune = 0)))),
      Set(("expectedCounts.neptune", Inconsistent))
    )
    assertEquals(
      pathCodes(DynamoManifestV31Rec.copy(expectedCounts = Some(RunCounts.copy(dynamoDb = 7)))),
      Set(("expectedCounts.dynamoDb", Inconsistent))
    )
    // Another store's count is not checked against this manifest's entries.
    val otherStore = VectorManifestV31Rec.copy(expectedCounts = Some(RunCounts.copy(neptune = 9)))
    assertEquals(Validation.validate(otherStore), Right(otherStore))
    // S3 is not a serving store, so an S3 manifest has no own count.
    val s3 = S3ManifestV31Rec.copy(expectedCounts = Some(StoreCounts(5, 6, 7)))
    assertEquals(Validation.validate(s3), Right(s3))
  }

  test("several entries: the own count is their sum") {
    val second = SummaryEntry.copy(
      tableName = "summaries/other",
      path = "summaries/other/",
      fileContentHash = SummaryEntry.fileContentHash
    )
    val two = VectorManifestV31Rec.copy(entries = Vector(SummaryEntry, second))
    assertEquals(pathCodes(two), Set(("expectedCounts.s3Vectors", Inconsistent)))
    val fixed = two.copy(expectedCounts = Some(RunCounts.copy(s3Vectors = 4)))
    assertEquals(Validation.validate(fixed), Right(fixed))
  }

  // ---- Run sets and run status ----------------------------------------------------------------

  test("runSetErrors: the complete v3.1 set of one run has no errors") {
    assertEquals(LoadManifest.runSetErrors(RunManifestSetV31), Vector.empty)
  }

  test("runSetErrors: differing runId, runManifestHash, or expectedCounts are reported") {
    val other  = "run-" + "1" * StableHash.IdHexLength
    val hash   = "sha256:" + "0" * 64
    val counts = Some(RunCounts.copy(dynamoDb = 5))
    val set    = Vector(
      NeptuneManifestV31Rec,
      DynamoManifestV31Rec.copy(runId = Some(other)),
      VectorManifestV31Rec.copy(runManifestHash = hash),
      S3ManifestV31Rec.copy(expectedCounts = counts)
    )
    assertEquals(
      LoadManifest.runSetErrors(set).map(e => (e.path, e.code)).toSet,
      Set(
        ("manifests[1].runId", Inconsistent),
        ("manifests[2].runManifestHash", Inconsistent),
        ("manifests[3].expectedCounts", Inconsistent)
      )
    )
  }

  test("runSetErrors: v3 manifests, duplicate targets, missing stores, and empty sets") {
    val withV3 = RunManifestSetV31.updated(0, NeptuneManifestRec)
    assert(
      LoadManifest
        .runSetErrors(withV3)
        .exists(e => e.path == "manifests[0].schemaVersion" && e.code == UnsupportedSchemaVersion)
    )
    val dup = RunManifestSetV31 :+ VectorManifestV31Rec
    assertEquals(
      LoadManifest.runSetErrors(dup).map(e => (e.path, e.code)),
      Vector(("manifests.target", Duplicate))
    )
    // The run expects 2 S3 Vectors rows, so the vector manifest must be in the set.
    val noVectors = RunManifestSetV31.filterNot(_.target == LoadTarget.S3Vectors)
    val missing   = LoadManifest.runSetErrors(noVectors)
    assertEquals(missing.map(e => (e.path, e.code)), Vector(("manifests.target", Inconsistent)))
    assert(missing.head.message.contains("S3_VECTORS"), missing.head.message)
    // DynamoDB expects 0 rows, so its manifest may be absent.
    val noDynamo = RunManifestSetV31.filterNot(_.target == LoadTarget.DynamoDb)
    assertEquals(LoadManifest.runSetErrors(noDynamo), Vector.empty)
    assertEquals(
      LoadManifest.runSetErrors(Vector.empty).map(e => (e.path, e.code)),
      Vector(("manifests", Empty))
    )
  }

  test("StoreCounts: per-target counts and mismatches") {
    assertEquals(RunCounts.forTarget(LoadTarget.Neptune), Some(1L))
    assertEquals(RunCounts.forTarget(LoadTarget.DynamoDb), Some(0L))
    assertEquals(RunCounts.forTarget(LoadTarget.S3Vectors), Some(2L))
    assertEquals(RunCounts.forTarget(LoadTarget.S3), None)
    assertEquals(RunCounts.mismatches(RunCounts), Vector.empty)
    assertEquals(
      RunCounts.mismatches(StoreCounts(1, 3, 1)),
      Vector(LoadTarget.DynamoDb, LoadTarget.S3Vectors)
    )
    assertEquals(
      StoreCounts.ServingStores,
      Vector(LoadTarget.Neptune, LoadTarget.DynamoDb, LoadTarget.S3Vectors)
    )
  }

  test("LoadRunStatus: COMPLETE only when every store's loaded count matches") {
    assertEquals(LoadRunStatus.afterLoad(RunCounts, RunCounts), LoadRunStatus.Complete)
    Seq(StoreCounts(0, 0, 2), StoreCounts(1, 1, 2), StoreCounts(1, 0, 1)).foreach { loaded =>
      assertEquals(LoadRunStatus.afterLoad(RunCounts, loaded), LoadRunStatus.Incomplete, loaded)
    }
    assertEquals(LoadRunStatus.all.map(_.wire), Seq("LOADING", "COMPLETE", "INCOMPLETE"))
    LoadRunStatus.all.foreach { s =>
      assertEquals(Json.decode[LoadRunStatus](Json.encode(s)), Right(s))
    }
    assert(Json.decode[LoadRunStatus]("\"DONE\"").isLeft)
  }
