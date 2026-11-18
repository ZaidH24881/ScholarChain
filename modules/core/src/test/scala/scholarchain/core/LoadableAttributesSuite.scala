package scholarchain.core

import upickle.default.{ReadWriter, writeJs}
import Fixtures.{Edge, Metrics, Window}
import ExportFixtures.*
import LoadableValue.*
import ValidationCode.*

/**
 * Phase 7 (work order 02, Phase 6 carry-over m4): the window key, the loadable attributes of each
 * record kind, and the `load-manifest-v3` rules that DynamoDB keys and S3 Vectors fields are
 * loadable scalars and that DynamoDB and S3 Vectors tables are JSON Lines.
 */
class LoadableAttributesSuite extends munit.FunSuite:

  private def pathCodes[A: Validator](a: A): Set[(String, ValidationCode)] =
    Validation.validate(a).left.toOption.getOrElse(Vector.empty).map(e => (e.path, e.code)).toSet

  private def withEntry(m: LoadManifest, f: LoadManifestEntry => LoadManifestEntry): LoadManifest =
    m.copy(entries = m.entries.map(f))

  private def dynamo(pk: String, sk: Option[String]): LoadManifest =
    withEntry(DynamoManifestRec, _.copy(dynamoDb = Some(DynamoDbLoadSpec("t", pk, sk))))

  private def dynamoOf(kind: RecordKind, pk: String, sk: Option[String]): LoadManifest =
    withEntry(
      DynamoManifestRec,
      _.copy(
        recordKind = kind.family,
        recordSchemaVersion = kind.current,
        dynamoDb = Some(DynamoDbLoadSpec("t", pk, sk))
      )
    )

  private def vectors(f: S3VectorsLoadSpec => S3VectorsLoadSpec): LoadManifest =
    withEntry(VectorManifestRec, e => e.copy(s3Vectors = e.s3Vectors.map(f)))

  // ---- window key ------------------------------------------------------------------------------

  test("window key: known values") {
    assertEquals(WindowKey.of(YearWindow(1900, 2100)), Right("1900-2100"))
    assertEquals(WindowKey.of(YearWindow(2022, 2022)), Right("2022-2022"))
    assertEquals(WindowKey.of(Window), Right("2015-2026"))
    assertEquals(WindowKey.of(YearWindow(15, 999)), Right("0015-0999"))
    assertEquals(WindowKey.of(YearWindow(0, 9999)), Right("0000-9999"))
  }

  test("window key: parse is the inverse of of, and keys sort in (start, end) order") {
    val windows = Seq(
      YearWindow(0, 0),
      YearWindow(15, 999),
      YearWindow(1900, 2100),
      YearWindow(2015, 2026),
      YearWindow(2022, 2022),
      YearWindow(9999, 9999)
    )
    windows.foreach { w =>
      assertEquals(WindowKey.of(w).flatMap(WindowKey.parse), Right(w), w)
    }
    assertEquals(WindowKey.parse("1900-2100"), Right(YearWindow(1900, 2100)))
    val keys = windows.map(w => WindowKey.of(w).toOption.get)
    assertEquals(keys.sorted, keys)
  }

  test("window key: windows without a key and malformed keys are rejected") {
    Seq(YearWindow(2026, 2015), YearWindow(-1, 2000), YearWindow(2000, 10000)).foreach { w =>
      assert(WindowKey.of(w).isLeft, w)
    }
    Seq(
      "",
      null,
      "1900",
      "1900-210",
      "900-2100",
      "1900_2100",
      "1900--2100",
      "2026-2015",
      " 1900-2100",
      "1900-2100 ",
      "-100-2100",
      "19OO-2100",
      "1900-2100-2200",
      "+900-2100",
      "１９００-2100"
    ).foreach(k => assert(WindowKey.parse(k).isLeft, String.valueOf(k)))
    assert(WindowKey.isValid("2015-2026"))
    assert(!WindowKey.isValid("2015-2026x"))
  }

  // ---- loadable attribute tables ---------------------------------------------------------------

  private val ExpectedKinds = Set(
    RecordKind.CoauthorEdge,
    RecordKind.ResearcherMetrics,
    RecordKind.Component,
    RecordKind.Community,
    RecordKind.CommunityMembership,
    RecordKind.ResearcherBridge,
    RecordKind.PathResult,
    RecordKind.PathHop,
    RecordKind.SemanticSummary
  )

  test("loadable attributes: the kinds of DYNAMODB and S3_VECTORS manifests, and no structs") {
    assertEquals(LoadableAttributes.byKind.keySet, ExpectedKinds)
    LoadableAttributes.byKind.foreach { (k, attrs) =>
      assertEquals(attrs.map(_.name).distinct.size, attrs.size, k)
      Seq("window", "provenance", "collaborationSpan", "bridge", "algorithmParameters").foreach {
        s => assertEquals(LoadableAttributes.find(k, s), None, (k, s))
      }
      assertEquals(
        attrs.filter(_.derived.isDefined).map(_.name),
        Vector("windowKey", "windowStartYear", "windowEndYear"),
        k
      )
      if k != RecordKind.SemanticSummary then
        assert(attrs.forall(_.loadableType.isScalar), k)
        assert(attrs.filter(_.derived.isDefined).forall(!_.optional), k)
    }
    assertEquals(LoadableAttributes.forKind(RecordKind.Work), Vector.empty)
    assertEquals(
      LoadableAttributes.find(RecordKind.SemanticSummary, "subjectIds").map(_.loadableType),
      Some(LoadableType.TextList)
    )
    assertEquals(
      LoadableAttributes.find(RecordKind.SemanticSummary, "windowKey").map(_.optional),
      Some(true)
    )
    assertEquals(
      LoadableAttributes.find(RecordKind.ResearcherMetrics, "windowKey").map(_.isKeyEligible),
      Some(true)
    )
    assertEquals(
      LoadableAttributes.find(RecordKind.PathHop, "hopIndex").map(_.isKeyEligible),
      Some(true)
    )
  }

  private def jsonType(v: ujson.Value): Option[LoadableType] = v match
    case _: ujson.Str                                          => Some(LoadableType.Text)
    case _: ujson.Bool                                         => Some(LoadableType.Flag)
    case ujson.Num(n) if n == math.rint(n)                     => Some(LoadableType.Integer)
    case _: ujson.Num                                          => Some(LoadableType.Decimal)
    case ujson.Arr(xs) if xs.forall(_.isInstanceOf[ujson.Str]) => Some(LoadableType.TextList)
    case _                                                     => None

  /**
   * The own attributes of a kind are exactly the record's scalar JSON fields (plus string lists for
   * summaries), with matching types; a JSON integer may carry a `Decimal` field.
   */
  private def matchesRecord[A: ReadWriter](kind: RecordKind, a: A)(using munit.Location): Unit =
    val obj   = writeJs(a).obj
    val owned = LoadableAttributes.forKind(kind).filter(_.derived.isEmpty)
    owned.foreach { attr =>
      val v = obj.get(attr.name)
      assert(v.isDefined, (kind, attr.name))
      v.get match
        case ujson.Null => assert(attr.optional, (kind, attr.name))
        case js         =>
          val t = jsonType(js)
          assert(
            t.contains(attr.loadableType) ||
              (attr.loadableType == LoadableType.Decimal && t.contains(LoadableType.Integer)),
            (kind, attr.name, js)
          )
    }
    val scalarFields = obj.collect { case (k, _: ujson.Str | _: ujson.Num | _: ujson.Bool) =>
      k
    }.toSet
    val listFields =
      if kind == RecordKind.SemanticSummary then obj.collect { case (k, ujson.Arr(_)) => k }.toSet
      else Set.empty[String]
    val nullable = owned.filter(_.optional).map(_.name).toSet
    assertEquals(
      owned.map(_.name).toSet -- nullable,
      (scalarFields ++ listFields) -- nullable,
      kind
    )

  test("loadable attributes: own attributes are the records' scalar fields, with their types") {
    matchesRecord(RecordKind.CoauthorEdge, Edge)
    matchesRecord(RecordKind.ResearcherMetrics, Metrics)
    matchesRecord(RecordKind.Component, ComponentRec)
    matchesRecord(RecordKind.Community, CommunityRec)
    matchesRecord(RecordKind.CommunityMembership, MembershipRec)
    matchesRecord(RecordKind.ResearcherBridge, BridgeRec)
    matchesRecord(RecordKind.PathResult, PathRec)
    matchesRecord(RecordKind.PathHop, Hop1)
    matchesRecord(RecordKind.SemanticSummary, SummaryRec)
  }

  // ---- derived attributes ----------------------------------------------------------------------

  private def derivedOf[A](a: A)(using lw: LoadWindow[A]): Map[String, LoadableValue] =
    LoadableAttributes.derivedValues(a).fold(m => fail(m), identity)

  private val Expected2015 = Map(
    "windowKey"       -> TextValue("2015-2026"),
    "windowStartYear" -> IntegerValue(2015L),
    "windowEndYear"   -> IntegerValue(2026L)
  )

  test("derived attributes: each windowed record yields its bounds and window key") {
    assertEquals(derivedOf(Edge), Expected2015)
    assertEquals(derivedOf(Metrics), Expected2015)
    assertEquals(derivedOf(ComponentRec), Expected2015)
    assertEquals(derivedOf(CommunityRec), Expected2015)
    assertEquals(derivedOf(MembershipRec), Expected2015)
    assertEquals(derivedOf(BridgeRec), Expected2015)
    assertEquals(derivedOf(PathRec), Expected2015)
    assertEquals(derivedOf(Hop1), Expected2015)
    assertEquals(derivedOf(SummaryRec), Expected2015)
    assertEquals(
      derivedOf(MembershipRec.copy(window = YearWindow(1900, 2100))),
      Map(
        "windowKey"       -> TextValue("1900-2100"),
        "windowStartYear" -> IntegerValue(1900L),
        "windowEndYear"   -> IntegerValue(2100L)
      )
    )
    Expected2015.values.foreach(v =>
      assertEquals(
        Some(v.loadableType),
        LoadableAttributes
          .forKind(RecordKind.Component)
          .find(a => Expected2015.get(a.name).contains(v))
          .map(_.loadableType)
      )
    )
  }

  test("derived attributes: absent for a summary without a window; Left without a window key") {
    assertEquals(derivedOf(SummaryRec.copy(window = None)), Map.empty[String, LoadableValue])
    assert(
      LoadableAttributes.derivedValues(ComponentRec.copy(window = YearWindow(2015, 10000))).isLeft
    )
  }

  // ---- load-manifest-v3 rules ------------------------------------------------------------------

  test("v3: a valid manifest of each target validates and round-trips through JSON") {
    Seq(VectorManifestRec, DynamoManifestRec, NeptuneManifestRec, S3ManifestRec).foreach { m =>
      assertEquals(m.schemaVersion, "load-manifest-v3")
      assertEquals(Validation.validate(m), Right(m), m.target)
      assertEquals(Json.decode[LoadManifest](Json.encode(m)), Right(m), m.target)
    }
  }

  test("v3: a struct is never a DynamoDB key; the derived windowKey is") {
    assertEquals(
      pathCodes(dynamo("researcherId", Some("window"))),
      Set(("entries[0].dynamoDb.sortKey", Inconsistent))
    )
    assertEquals(
      pathCodes(dynamo("provenance", Some("windowKey"))),
      Set(("entries[0].dynamoDb.partitionKey", Inconsistent))
    )
    val ok = dynamo("researcherId", Some("windowKey"))
    assertEquals(Validation.validate(ok), Right(ok))
    val byStart = dynamo("researcherId", Some("windowStartYear"))
    assertEquals(Validation.validate(byStart), Right(byStart))
  }

  test("v3: lists, booleans, decimals, optional fields, and unknown names are not DynamoDB keys") {
    assertEquals(
      pathCodes(dynamo("maximumTeamWorkIds", Some("windowKey"))),
      Set(("entries[0].dynamoDb.partitionKey", Inconsistent))
    )
    assertEquals(
      pathCodes(dynamoOf(RecordKind.PathResult, "pathResultId", Some("researcherIds"))),
      Set(("entries[0].dynamoDb.sortKey", Inconsistent))
    )
    assertEquals(
      pathCodes(dynamoOf(RecordKind.Community, "communityId", Some("converged"))),
      Set(("entries[0].dynamoDb.sortKey", Inconsistent))
    )
    assertEquals(
      pathCodes(dynamo("researcherId", Some("weightedDegree"))),
      Set(("entries[0].dynamoDb.sortKey", Inconsistent))
    )
    assertEquals(
      pathCodes(dynamo("communityId", Some("windowKey"))),
      Set(("entries[0].dynamoDb.partitionKey", Inconsistent))
    )
    assertEquals(
      pathCodes(dynamo("researcherID", None)),
      Set(("entries[0].dynamoDb.partitionKey", Inconsistent))
    )
    // A kind without loadable attributes has no DynamoDB keys at all.
    assertEquals(
      pathCodes(dynamoOf(RecordKind.CanonicalWork, "workId", None)),
      Set(("entries[0].dynamoDb.partitionKey", Inconsistent))
    )
    // The Phase 6 Spark tables, with windowKey in place of window, are all valid.
    Seq(
      (RecordKind.CoauthorEdge, "edgeId", None),
      (RecordKind.ResearcherMetrics, "researcherId", Some("windowKey")),
      (RecordKind.Component, "componentId", Some("windowKey")),
      (RecordKind.Community, "communityId", Some("windowKey")),
      (RecordKind.CommunityMembership, "researcherId", Some("windowKey")),
      (RecordKind.ResearcherBridge, "researcherId", Some("windowKey")),
      (RecordKind.PathResult, "pathResultId", None),
      (RecordKind.PathHop, "pathResultId", Some("hopIndex"))
    ).foreach { (k, pk, sk) =>
      val m = dynamoOf(k, pk, sk)
      assertEquals(Validation.validate(m), Right(m), k)
    }
  }

  test("v3: S3 Vectors metadata takes string lists and derived scalars, never structs") {
    val lists = vectors(_.copy(metadataFields = Vector("subjectIds")))
    assertEquals(Validation.validate(lists), Right(lists))
    assertEquals(
      pathCodes(vectors(v => v.copy(metadataFields = v.metadataFields :+ "window"))),
      Set(("entries[0].s3Vectors.metadataFields[7]", Inconsistent))
    )
    assertEquals(
      pathCodes(vectors(_.copy(metadataFields = Vector("provenance", "subjectIds")))),
      Set(("entries[0].s3Vectors.metadataFields[0]", Inconsistent))
    )
    assertEquals(
      pathCodes(vectors(_.copy(keyField = "subjectIds"))),
      Set(
        ("entries[0].s3Vectors.keyField", Inconsistent),
        ("entries[0].s3Vectors.fields", Duplicate)
      )
    )
    assertEquals(
      pathCodes(vectors(_.copy(textField = "window"))),
      Set(("entries[0].s3Vectors.textField", Inconsistent))
    )
    // The text and content-hash fields are never metadata.
    assertEquals(
      pathCodes(vectors(v => v.copy(metadataFields = v.metadataFields :+ "contentHash"))),
      Set(("entries[0].s3Vectors.fields", Duplicate))
    )
  }

  test("v3: DYNAMODB and S3_VECTORS entries are JSON Lines; S3 entries may be Parquet") {
    assertEquals(
      pathCodes(withEntry(DynamoManifestRec, _.copy(format = FileFormat.Parquet))),
      Set(("entries[0].format", Inconsistent))
    )
    assertEquals(
      pathCodes(withEntry(VectorManifestRec, _.copy(format = FileFormat.Parquet))),
      Set(("entries[0].format", Inconsistent))
    )
    assertEquals(S3ManifestRec.entries.head.format, FileFormat.Parquet)
    val s3Jsonl = withEntry(S3ManifestRec, _.copy(format = FileFormat.JsonLines))
    assertEquals(Validation.validate(s3Jsonl), Right(s3Jsonl))
  }

  test("v3: every manifest window has a window key") {
    assertEquals(
      pathCodes(
        VectorManifestRec.copy(windows =
          ManifestWindows :+ NamedYearWindow("far", YearWindow(2000, 10000))
        )
      ),
      Set(("windows[2].window", OutOfRange))
    )
  }

  // ---- logical change detection ----------------------------------------------------------------

  test("changed: decided by the logical hash and its version, never the file hash") {
    val rewritten = SummaryEntry.copy(
      fileContentHash = TableContentHash.compute(Seq(Fixtures.ChunkHash)),
      fileCount = 1,
      format = FileFormat.JsonLines,
      path = "summaries/elsewhere/"
    )
    assert(rewritten.sameLogicalContent(SummaryEntry))
    assert(SummaryEntry.sameLogicalContent(SummaryEntry))
    assert(
      !SummaryEntry.sameLogicalContent(
        SummaryEntry.copy(logicalContentHash = LogicalTableHash.Empty)
      )
    )
    assert(
      !SummaryEntry.sameLogicalContent(SummaryEntry.copy(logicalHashVersion = "logical-table-v2"))
    )
    assert(!SummaryEntry.sameLogicalContent(null))
  }
