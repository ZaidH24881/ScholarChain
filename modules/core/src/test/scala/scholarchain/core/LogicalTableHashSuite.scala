package scholarchain.core

import upickle.default.Writer
import RowValue.*
import ExportFixtures.*

/**
 * Repair 03 (review M1): contract tests of the canonical row encoding [[LogicalRow]] and the
 * logical table hash [[LogicalTableHash]]. The worked-example digests were cross-checked outside
 * the JVM with `shasum -a 256` over the literal row texts and the literal final preimage.
 */
class LogicalTableHashSuite extends munit.FunSuite:

  // ---- worked example ----------------------------------------------------------------------------

  /** Every value kind once: integer, nested object, map-like keys, escapes, double, array, null. */
  private val RowA: RowValue = obj(
    "name"  -> Text("Ada \"A\" \\ Example"),
    "count" -> Int64(-3),
    "score" -> Float64(0.5),
    "tags"  -> arr(Text("x"), Null, Bool(true)),
    "meta"  -> obj("z" -> Float64(3.0), "a" -> Null)
  )

  private val RowB: RowValue = obj("count" -> Int64(2), "name" -> Text("B"))

  private val TextA =
    """{"count":-3,"meta":{"a":null,"z":0x1.8p1},"name":"Ada \"A\" \\ Example","score":0x1.0p-1,"tags":["x",null,true]}"""
  private val TextB = """{"count":2,"name":"B"}"""

  private val DigestA = "28c93aad472340809c2e9b9e0304b2e80742226480f7f226f7fe2973188b5386"
  private val DigestB = "092f92e815f8460de566ef1a3f986789eb81587152f6b230871be1736a17518c"
  private val HashAB  = "sha256:05c0a8443619c7986ae88372343177d3a4873002e548e58a3ddaf5e5404ae7bb"

  /**
   * The literal final preimage of the worked example (ASCII), hashed with shasum outside the JVM.
   */
  private val PreimageAB =
    "10#29:scholarchain/logical-table/v11:28:31f8cd958:5d1b868d8:81958abd8:429d1a718:" +
      "f2c37ad58:d3eea4568:7f1a0aeb8:82a2a512"

  test("known answer: canonical row text of the worked example") {
    assertEquals(LogicalRow.text(RowA), TextA)
    assertEquals(LogicalRow.text(RowB), TextB)
  }

  test("known answer: row digests, lanes, and the table hash of the worked example") {
    assertEquals(LogicalRow.digestHex(RowA), DigestA)
    assertEquals(LogicalRow.digestHex(RowB), DigestB)
    assertEquals(
      LogicalTableHash.lanes(DigestA),
      DigestA.grouped(8).map(java.lang.Long.parseLong(_, 16)).toVector
    )
    val sums = LogicalTableHash
      .lanes(DigestA)
      .zip(LogicalTableHash.lanes(DigestB))
      .map((a, b) => BigInt(a) + BigInt(b))
    assertEquals(LogicalTableHash.fromSums(2, sums), HashAB)
    assertEquals(LogicalTableHash.computeRows(Seq(RowA, RowB)), HashAB)
  }

  test("known answer: the final preimage is StableHash.encode of domain, count, and hex8 lanes") {
    val sums = LogicalTableHash
      .lanes(DigestA)
      .zip(LogicalTableHash.lanes(DigestB))
      .map((a, b) => (a + b) % LogicalTableHash.Modulus)
    val parts = Seq("scholarchain/logical-table/v1", "2") ++ sums.map(v => f"$v%08x")
    assertEquals(
      sums,
      Vector(838389141L, 1562085005L, 2174061245L, 1117592177L, 4072897237L, 3555632214L,
        2132413163L, 2191697170L)
    )
    assertEquals(new String(StableHash.encode(parts), "US-ASCII"), PreimageAB)
    assertEquals("sha256:" + StableHash.sha256Hex(StableHash.encode(parts)), HashAB)
  }

  test("known answer: the hash of no rows") {
    assertEquals(
      LogicalTableHash.Empty,
      "sha256:57de38582d10ce3a6817b622e1be4467f751fe9d49b6463acf0d4b28af348166"
    )
    assertEquals(LogicalTableHash.computeRows(Nil), LogicalTableHash.Empty)
    assertEquals(LogicalTableHash.compute(Nil), LogicalTableHash.Empty)
    assertEquals(LogicalTableHash.fromSums(0, Vector.fill(8)(BigInt(0))), LogicalTableHash.Empty)
  }

  test("known answer: the row of a core record, and the frozen manifest table") {
    assertEquals(
      LogicalRow.text(LogicalRow.fromRecord(ComponentRec)),
      "{\"componentId\":\"component:openalex:A123\",\"componentSize\":3,\"provenance\":{" +
        "\"contentHash\":null,\"policyVersion\":\"graph-v1+er-v3+scholarchain-spark-graph-v2\"," +
        "\"runId\":\"run-d4b6708729fed006cdaf7665682d2c8f\",\"schemaVersion\":\"component-v1\"," +
        "\"snapshot\":\"2026-11-01\",\"sourceDataset\":\"SCHOLARCHAIN\"," +
        "\"sourceRecordId\":\"components/2015-2026/component:openalex:A123\"}," +
        "\"schemaVersion\":\"component-v1\",\"window\":{\"endYear\":2026,\"startYear\":2015}}"
    )
    assertEquals(
      SummaryLogicalHash,
      "sha256:8a46651934715507215c201c7e5bb190e4acd74fa9dc3201f24ede727e1906a6"
    )
  }

  test("constants: version, domain, eight lanes, and the prime lane modulus") {
    assertEquals(LogicalTableHash.Version, "logical-table-v1")
    assertEquals(LogicalTableHash.Domain, "scholarchain/logical-table/v1")
    assertEquals(LogicalTableHash.Supported, Set("logical-table-v1"))
    assertEquals(LogicalTableHash.LaneCount, 8)
    assertEquals(LogicalTableHash.Modulus, (1L << 32) - 5)
    assert(BigInt(LogicalTableHash.Modulus).isProbablePrime(64))
    // It is the largest prime below 2^32.
    (LogicalTableHash.Modulus + 1 until (1L << 32)).foreach(n =>
      assert(!BigInt(n).isProbablePrime(64), n)
    )
  }

  // ---- canonical row encoding --------------------------------------------------------------------

  test("encoding: double tokens are Double.toHexString, with exact known forms") {
    val cases = Seq(
      3.0                     -> "0x1.8p1",
      0.5                     -> "0x1.0p-1",
      1.0                     -> "0x1.0p0",
      0.0                     -> "0x0.0p0",
      -0.0                    -> "-0x0.0p0",
      -1.25                   -> "-0x1.4p0",
      Double.MinPositiveValue -> "0x0.0000000000001p-1022",
      Double.MaxValue         -> "0x1.fffffffffffffp1023",
      Double.NaN              -> "NaN",
      Double.PositiveInfinity -> "Infinity",
      Double.NegativeInfinity -> "-Infinity"
    )
    cases.foreach((d, token) => assertEquals(LogicalRow.text(Float64(d)), token, d))
  }

  test("encoding: double tokens equal java.util.Formatter %a, which Spark format_string uses") {
    val values = Seq(
      0.0,
      -0.0,
      0.5,
      0.48,
      1.0 / 3,
      -1.25,
      1e300,
      1e-300,
      Double.MinPositiveValue,
      java.lang.Double.MIN_NORMAL,
      Double.MaxValue,
      Double.NaN,
      Double.PositiveInfinity,
      Double.NegativeInfinity
    )
    values.foreach { d =>
      assertEquals(
        String.format(java.util.Locale.US, "%a", java.lang.Double.valueOf(d)),
        LogicalRow.text(Float64(d)),
        d
      )
    }
  }

  test("encoding: integers are ASCII decimal, and Int and Long fields encode alike") {
    assertEquals(LogicalRow.text(Int64(Long.MinValue)), "-9223372036854775808")
    assertEquals(LogicalRow.text(Int64(0)), "0")
    assertEquals(LogicalRow.fromAny(7), Int64(7))
    assertEquals(LogicalRow.fromAny(7L), Int64(7))
    assertEquals(LogicalRow.fromAny(7.toShort), Int64(7))
    assertNotEquals(LogicalRow.text(Int64(1)), LogicalRow.text(Float64(1.0)))
  }

  test("encoding: strings escape only backslash and quote, and stay injective") {
    assertEquals(LogicalRow.text(Text("a\\b\"c")), "\"a\\\\b\\\"c\"")
    assertEquals(LogicalRow.text(Text("line\nbreak\ttab")), "\"line\nbreak\ttab\"")
    assertEquals(LogicalRow.text(Text("Zoë 😀")), "\"Zoë 😀\"")
    assertNotEquals(
      LogicalRow.text(arr(Text("a\",\"b"))),
      LogicalRow.text(arr(Text("a"), Text("b")))
    )
    assertNotEquals(
      LogicalRow.text(obj("k" -> Text("v\",\"k2\":\"w"))),
      LogicalRow.text(obj("k" -> Text("v"), "k2" -> Text("w")))
    )
    assertNotEquals(LogicalRow.text(Text("null")), LogicalRow.text(Null))
    assertNotEquals(LogicalRow.text(Text("")), LogicalRow.text(Null))
    assertNotEquals(LogicalRow.text(Text("true")), LogicalRow.text(Bool(true)))
  }

  test("encoding: object members are sorted by unsigned UTF-8 bytes; arrays keep their order") {
    assertEquals(
      LogicalRow.text(obj("b" -> Int64(1), "B" -> Int64(2), ":ID" -> Int64(3), "a" -> Int64(4))),
      """{":ID":3,"B":2,"a":4,"b":1}"""
    )
    // UTF-16 order puts U+1F600 (a surrogate pair, D83D) before U+E000; UTF-8 order does not.
    assertEquals(
      LogicalRow.text(obj("😀" -> Int64(1), "" -> Int64(2))),
      "{\"\":2,\"😀\":1}"
    )
    assertEquals(
      LogicalRow.text(obj("x" -> Int64(1), "y" -> Int64(2))),
      LogicalRow.text(obj("y" -> Int64(2), "x" -> Int64(1)))
    )
    assertNotEquals(
      LogicalRow.text(arr(Int64(1), Int64(2))),
      LogicalRow.text(arr(Int64(2), Int64(1)))
    )
    assertEquals(LogicalRow.text(arr()), "[]")
    assertEquals(LogicalRow.text(obj()), "{}")
  }

  test("encoding: records map onto rows field by field, with options, maps, and enums") {
    val row  = LogicalRow.fromRecord(CommunityRec)
    val text = LogicalRow.text(row)
    assert(
      text.contains(
        "\"algorithmParameters\":{\"maxIterations\":\"30\",\"minChangeFraction\":\"0.001\"}"
      ),
      text
    )
    assert(text.contains("\"converged\":true"), text)
    assert(text.contains("\"internalWeight\":0x1.8p1"), text)
    assert(text.contains("\"window\":{\"endYear\":2026,\"startYear\":2015}"), text)
    assert(text.startsWith("{\"algorithm\":\"weighted-label-propagation\","), text)
    val bridge =
      LogicalRow.text(LogicalRow.fromRecord(BridgeRec.copy(participationCoefficient = None)))
    assert(bridge.contains("\"participationCoefficient\":null"), bridge)
    val path = LogicalRow.text(LogicalRow.fromRecord(PathRec))
    assert(path.contains("\"status\":\"FOUND\""), path)
    assert(path.contains("\"sourceDataset\":\"SCHOLARCHAIN\""), path)
  }

  /** The row has exactly the wire JSON's keys at every level, and equal values. */
  private def matchesWire(v: RowValue, js: ujson.Value, path: String): Unit = (v, js) match
    case (Null, ujson.Null)         => ()
    case (Bool(b), j: ujson.Bool)   => assertEquals(b, j.value, path)
    case (Int64(n), ujson.Num(d))   => assertEquals(n.toDouble, d, path)
    case (Float64(x), ujson.Num(d)) => assertEquals(x, d, path)
    case (Text(s), ujson.Str(t))    => assertEquals(s, t, path)
    case (Arr(items), a: ujson.Arr) =>
      assertEquals(items.size, a.value.size, path)
      items.zip(a.value).zipWithIndex.foreach { case ((x, y), i) =>
        matchesWire(x, y, s"$path[$i]")
      }
    case (Obj(fields), o: ujson.Obj) =>
      assertEquals(fields.map(_._1).toSet, o.value.keySet.toSet, path)
      fields.foreach((k, x) => matchesWire(x, o.value(k), s"$path.$k"))
    case _ => fail(s"$path: row value $v does not match wire value $js")

  private def parity[A <: Product: Writer](a: A)(using munit.Location): Unit =
    matchesWire(LogicalRow.fromRecord(a), ujson.read(Json.encode(a)), a.productPrefix)

  test("encoding: every row has the fields and values of the record's core JSON wire encoding") {
    parity(ComponentRec)
    parity(MembershipRec)
    parity(CommunityRec)
    parity(CrossEdgeRec)
    parity(BridgeRec)
    parity(BridgeRec.copy(participationCoefficient = None, weightedParticipationCoefficient = None))
    parity(PathRec)
    parity(Hop1)
    parity(SummaryRec)
    parity(SummaryRec.copy(window = None))
    parity(CanonicalWorkRec)
    parity(Fixtures.Work)
    parity(Fixtures.Researcher)
    parity(Fixtures.Edge)
    parity(Fixtures.Metrics)
    parity(Fixtures.Node)
    parity(Fixtures.GraphEdgeRec)
    // Phase 11 (work order 23): a load manifest is never a row of a hashed table. The current
    // version, load-manifest-v3.1, writes every field; the v3 shape deliberately omits the two
    // v3.1 keys on the wire (the additive minor version), so it is not a parity subject.
    parity(VectorManifestV31Rec)
  }

  test("encoding: non-wire types, non-string map keys, and duplicate keys are rejected") {
    intercept[IllegalArgumentException](LogicalRow.fromAny(1.5f))
    intercept[IllegalArgumentException](LogicalRow.fromAny(Map(1 -> "x")))
    intercept[IllegalArgumentException](LogicalRow.fromAny(new Object))
    intercept[IllegalArgumentException](LogicalRow.text(obj("a" -> Null, "a" -> Int64(1))))
    intercept[IllegalArgumentException](LogicalTableHash.lanes("abc"))
    intercept[IllegalArgumentException](LogicalTableHash.lanes("G" * 64))
    intercept[IllegalArgumentException](LogicalTableHash.fromSums(-1, Vector.fill(8)(BigInt(0))))
    intercept[IllegalArgumentException](LogicalTableHash.fromSums(1, Vector.fill(7)(BigInt(0))))
    intercept[IllegalArgumentException](LogicalTableHash.fromSums(1, Vector.fill(8)(BigInt(-1))))
  }

  // ---- table hash properties ---------------------------------------------------------------------

  private val Rows: Vector[RowValue] = Vector.tabulate(60)(i =>
    obj(
      "i"      -> Int64(i.toLong),
      "weight" -> Float64(i / 7.0),
      "name"   -> Text(s"researcher-$i"),
      "window" -> (if i % 3 == 0 then Null else obj("startYear" -> Int64(2015 + i % 5)))
    )
  )

  test("order independence: shuffled rows give the same hash") {
    val base = LogicalTableHash.computeRows(Rows)
    (1 to 5).foreach { seed =>
      val shuffled = new scala.util.Random(seed.toLong).shuffle(Rows)
      assertEquals(LogicalTableHash.computeRows(shuffled), base, seed)
    }
    assertEquals(LogicalTableHash.computeRows(Rows.reverse), base)
  }

  test("partition independence: any split into partials, combined in any order, agrees") {
    val base = LogicalTableHash.computeRows(Rows)
    Seq(1, 3, 7, 59, 60, 100).foreach { size =>
      val partials = Rows.grouped(size).map(LogicalTableHash.Partial.ofRows).toVector
      assertEquals(partials.foldLeft(LogicalTableHash.Partial.empty)(_ ++ _).result, base, size)
      assertEquals(partials.reverse.reduce(_ ++ _).result, base, size)
    }
    // Uneven, interleaved partitions (as a hash repartition would produce), including empty ones.
    val byMod = Rows.zipWithIndex.groupBy(_._2 % 4).values.map(g => g.map(_._1)).toVector
    val parts = (byMod :+ Vector.empty).map(LogicalTableHash.Partial.ofRows)
    assertEquals(parts.reduce(_ ++ _).result, base)
    // Reduced and unreduced sums give one result.
    val whole   = LogicalTableHash.Partial.ofRows(Rows)
    val reduced = whole.laneSums.map(_ % BigInt(LogicalTableHash.Modulus))
    assertNotEquals(reduced, whole.laneSums)
    assertEquals(LogicalTableHash.fromSums(whole.rowCount, reduced), base)
  }

  test("format independence: the same records give the same hash however they were stored") {
    // Rows decoded from JSON Lines text equal the records written by Spark to Parquet, so the hash
    // over decoded records is the same for both formats.
    val decoded = SummaryRows.map(s => Json.decode[SemanticSummary](Json.encode(s)).toOption.get)
    assertEquals(LogicalTableHash.compute(decoded), SummaryLogicalHash)
    val pretty =
      SummaryRows.map(s => Json.decode[SemanticSummary](Json.encodePretty(s)).toOption.get)
    assertEquals(LogicalTableHash.compute(pretty.reverse), SummaryLogicalHash)
  }

  test("duplicates: an extra copy of a row changes the hash, and multiplicities count") {
    val a                  = Rows(0)
    val b                  = Rows(1)
    def h(rows: RowValue*) = LogicalTableHash.computeRows(rows)
    assertNotEquals(h(a, a), h(a))
    assertNotEquals(h(a, a), LogicalTableHash.Empty)
    assertNotEquals(h(a, a, b), h(b))       // XOR of digests would cancel the pair
    assertNotEquals(h(a, a, b), h(a, b, b)) // same row count, different multiplicities
    assertNotEquals(h(a, a), h(b, b))
    assertNotEquals(
      LogicalTableHash.computeRows(Rows :+ Rows(5)),
      LogicalTableHash.computeRows(Rows)
    )
  }

  test("sensitivity: a change in any value, key, or row changes the hash") {
    val base                         = LogicalTableHash.computeRows(Rows)
    val edits: Seq[Vector[RowValue]] = Seq(
      Rows.updated(10, obj("i" -> Int64(10))),
      Rows.updated(
        10,
        obj(
          "i"      -> Int64(10),
          "weight" -> Float64(Math.nextUp(10 / 7.0)),
          "name"   -> Text("researcher-10"),
          "window" -> obj("startYear" -> Int64(2015))
        )
      ),
      Rows.updated(
        0,
        obj(
          "i"      -> Int64(0),
          "weight" -> Float64(-0.0),
          "name"   -> Text("researcher-0"),
          "window" -> Null
        )
      ),
      Rows.updated(
        3,
        obj(
          "i"      -> Int64(3),
          "weight" -> Float64(3 / 7.0),
          "name"   -> Text("researcher-3"),
          "window" -> Text("null")
        )
      ),
      Rows.dropRight(1)
    )
    edits.foreach(e => assertNotEquals(LogicalTableHash.computeRows(e), base))
    val wrongField = LogicalTableHash.compute(Seq(SummaryRec.copy(text = SummaryRec.text + " ")))
    assertNotEquals(wrongField, LogicalTableHash.compute(Seq(SummaryRec)))
  }
