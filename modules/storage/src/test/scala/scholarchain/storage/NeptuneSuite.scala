package scholarchain.storage

import scholarchain.core.*
import scholarchain.storage.fake.{InMemoryExportFiles, InMemoryNeptuneLoader}
import Fixtures.*

class NeptuneSuite extends munit.FunSuite:
  import RowValue.{Int64, Float64, Null, Text}

  /**
   * A small CSV table, rendered as Spark writes it (`""` for an empty string, nothing for null).
   */
  private final case class CsvTable(
      name: String,
      label: String,
      role: GraphElementRole,
      rows: Vector[Vector[RowValue]]
  ):
    val header: Vector[String] = NeptuneSchema.expected(label)._2
    def path: String           = s"$name/"
    def csv: String            =
      (header.mkString(",") +: rows.map(_.map(cell).mkString(","))).map(_ + "\n").mkString
    def files: Map[String, String] =
      Map(s"${path}part-00000-c000.csv" -> csv, s"${path}_SUCCESS" -> "")
    def entry: LoadManifestEntry =
      LoadManifestEntry(
        tableName = name,
        recordKind = (if role == GraphElementRole.Node then RecordKind.GraphNode
                      else RecordKind.GraphEdge).family,
        recordSchemaVersion = (if role == GraphElementRole.Node then RecordKind.GraphNode
                               else RecordKind.GraphEdge).current,
        format = FileFormat.CsvNeptuneOpenCypher,
        path = path,
        partitionColumns = Vector.empty,
        rowCount = rows.size.toLong,
        fileCount = 1,
        fileContentHash = StableHash.contentHash(csv),
        logicalContentHash =
          if rows.isEmpty then LogicalTableHash.Empty
          else LogicalTableHash.computeRows(rows.map(r => RowValue.Obj(header.zip(r)))),
        logicalHashVersion = LogicalTableHash.Version,
        neptune = Some(NeptuneLoadSpec(role, label)),
        dynamoDb = None,
        s3Vectors = None
      )

  private def cell(v: RowValue): String = v match
    case Null    => ""
    case Text(s) =>
      if s.isEmpty || s.exists(c => c == ',' || c == '"' || c == '\n' || c == '\r') then
        "\"" + s.replace("\"", "\"\"") + "\""
      else s
    case Int64(n)         => n.toString
    case Float64(d)       => d.toString
    case RowValue.Bool(b) => b.toString
    case other            => fail(s"no CSV form for $other")

  private def researcherRow(id: String, name: String) =
    Vector(Text(id), Text("Researcher"), Text(name), Text(name.toLowerCase), Int64(3))

  private val researchers = CsvTable(
    "neptune/nodes/researcher",
    "Researcher",
    GraphElementRole.Node,
    Vector(
      researcherRow(R1, "Lovelace, Ada \"Countess\""),
      researcherRow(R2, "Grace\nHopper"),
      researcherRow(R3, "")
    )
  )
  private val works = CsvTable(
    "neptune/nodes/work",
    "Work",
    GraphElementRole.Node,
    Vector(
      Vector(Text(Work1), Text("Work"), Text("A title"), Int64(2021), Null, Text("venue:icse"))
    )
  )
  private def coauthorRow(
      id: String = "ge:12",
      start: String = R1,
      end: String = R2,
      first: Long = 2016,
      last: Long = 2020,
      evidence: RowValue = Text(Edge12),
      count: Long = 2
  ) =
    Vector(
      Text(id),
      Text(start),
      Text(end),
      Text("COAUTHORED_WITH"),
      Text(WindowNm),
      Int64(2015),
      Int64(2026),
      Int64(count),
      Float64(1.5),
      Int64(first),
      Int64(last),
      evidence
    )
  private def coauthors(rows: Vector[RowValue]*) =
    CsvTable(
      "neptune/edges/coauthored-with",
      "COAUTHORED_WITH",
      GraphElementRole.Edge,
      rows.toVector
    )

  private def neptuneManifest(ts: Vector[CsvTable], rm: RunManifest = runManifest): LoadManifest =
    val m = manifest(ts.map(_.entry), rm)
    m.copy(
      target = LoadTarget.Neptune,
      manifestId =
        LoadManifestId.derive(LoadTarget.Neptune, m.provenance.runId, m.runManifestHash, Policy)
    )

  private val dynamoEdges =
    table(RecordKind.CoauthorEdge, "coauthor-edges", "edgeId", None, Vector(EdgeRec))
  private def dynamoEvidence(rm: RunManifest = runManifest) =
    Some((manifest(Vector(entry(dynamoEdges)), rm), InMemoryExportFiles(dynamoEdges.files)))

  private def validate(ts: Vector[CsvTable], evidence: Boolean = true): NeptuneValidation =
    NeptuneValidator(50)
      .validate(
        neptuneManifest(ts),
        InMemoryExportFiles(ts.flatMap(_.files).toMap),
        if evidence then dynamoEvidence() else None
      )
      .fold(e => fail(e.message), identity)

  private def reasons(v: NeptuneValidation) = v.rejects.map(r => (r.line, r.reason))

  // ---- headers -------------------------------------------------------------------------------

  test("the expected header of every label equals its golden file and passes the N1 rules") {
    assertEquals(NeptuneSchema.expected.size, 9)
    NeptuneSchema.expected.foreach { case (label, (role, header)) =>
      assertEquals(header.mkString(","), Golden.text(s"neptune/headers/$label.csv"), label)
      assertEquals(NeptuneHeader.errors(role, header), Vector.empty, label)
    }
  }

  test("a header with a space or a type outside N1 is rejected") {
    val h = NeptuneSchema.expected("Researcher")._2
    assert(NeptuneHeader.errors(GraphElementRole.Node, h.updated(2, "full name:String")).nonEmpty)
    assert(
      NeptuneHeader.errors(GraphElementRole.Node, h.updated(4, "mentionCount:Integer")).nonEmpty
    )
    assert(NeptuneHeader.errors(GraphElementRole.Edge, h).nonEmpty)
    val bad   = researchers.csv.replaceFirst("mentionCount:Int", "mentionCount:Integer")
    val files = (researchers.files + (s"${researchers.path}part-00000-c000.csv" -> bad)).toMap
    val v     = NeptuneValidator(50)
      .validate(neptuneManifest(Vector(researchers)), InMemoryExportFiles(files), None)
      .fold(e => fail(e.message), identity)
    assertEquals(reasons(v), Vector(1L -> GraphRejectReason.BadHeader))
  }

  // ---- rows and evidence ---------------------------------------------------------------------

  test("a valid manifest passes: quoted commas, quotes, and newlines; nulls; the logical hash") {
    val v = validate(Vector(researchers, works, coauthors(coauthorRow())))
    assertEquals(v.rejects, Vector.empty)
    assertEquals(v.rowsRead("neptune/nodes/researcher"), 3L)
    assertEquals(v.ignoredFiles.size, 3)
  }

  test("an edge endpoint missing from the Researcher file is rejected") {
    val v = validate(Vector(researchers, coauthors(coauthorRow(end = "openalex:A9"))))
    assertEquals(reasons(v), Vector(2L -> GraphRejectReason.MissingEndpoint))
  }

  test("a self-loop is rejected") {
    val v = validate(Vector(researchers, coauthors(coauthorRow(end = R1))), evidence = false)
    assertEquals(reasons(v), Vector(2L -> GraphRejectReason.SelfLoop))
  }

  test("firstYear after lastYear, or a zero count, is rejected") {
    val v = validate(
      Vector(
        researchers,
        coauthors(coauthorRow(first = 2021, last = 2019), coauthorRow(id = "ge:2", count = 0))
      ),
      evidence = false
    )
    assertEquals(
      reasons(v),
      Vector(2L -> GraphRejectReason.BadYears, 3L -> GraphRejectReason.BadCount)
    )
  }

  test("a missing or malformed coauthorEdgeId is rejected") {
    val v = validate(
      Vector(
        researchers,
        coauthors(
          coauthorRow(evidence = Null),
          coauthorRow(id = "ge:2", evidence = Text("ce:not-a-hash"))
        )
      ),
      evidence = false
    )
    assertEquals(
      reasons(v),
      Vector(2L -> GraphRejectReason.MissingEvidence, 3L -> GraphRejectReason.MalformedEvidence)
    )
  }

  test("an evidence pointer that disagrees with the DynamoDB coauthor-edge record is rejected") {
    val other = right(CoauthorEdgeId.derive(R1, R3, Window, Policy))
    val v     = validate(
      Vector(
        researchers,
        coauthors(
          coauthorRow(end = R3),
          coauthorRow(id = "ge:13", end = R3, evidence = Text(other))
        )
      )
    )
    // row 2 points at the R1-R2 record; row 3 names a record the DynamoDB export does not have
    assertEquals(
      reasons(v),
      Vector(2L -> GraphRejectReason.EvidenceMismatch, 3L -> GraphRejectReason.EvidenceMismatch)
    )
  }

  test("a duplicate edge ID is rejected") {
    val v = validate(Vector(researchers, coauthors(coauthorRow(), coauthorRow())))
    assertEquals(reasons(v), Vector(3L -> GraphRejectReason.DuplicateId))
  }

  test("an unexpected file under the source prefix, or a row-count mismatch, is rejected") {
    val files = researchers.files + (s"${researchers.path}notes.txt" -> "x")
    val v1    = NeptuneValidator(50)
      .validate(neptuneManifest(Vector(researchers)), InMemoryExportFiles(files), None)
      .fold(e => fail(e.message), identity)
    assertEquals(v1.rejects.map(_.reason), Vector(GraphRejectReason.UnexpectedFile))
    val m  = neptuneManifest(Vector(researchers))
    val m2 = m.copy(entries = m.entries.map(_.copy(rowCount = 4)))
    val v2 = NeptuneValidator(50)
      .validate(m2, InMemoryExportFiles(researchers.files), None)
      .fold(e => fail(e.message), identity)
    assertEquals(v2.rejects.map(_.reason), Vector(GraphRejectReason.RowCountMismatch))
  }

  // ---- loader --------------------------------------------------------------------------------

  private val neptuneSettings = NeptuneSettings(
    endpoint = "graph.cluster.local",
    port = 8182,
    queryTimeoutMillis = 5000,
    region = "us-east-1",
    loaderRoleArn = "arn:aws:iam::123456789012:role/sc-neptune-load",
    failOnError = true,
    parallelism = LoadParallelism.Medium,
    queueRequest = true,
    maxQueuedJobs = 64,
    maxRejects = 50,
    statusPollIntervalMillis = 1000,
    maxStatusPolls = 5,
    graphLimit = 100,
    maxPathDepth = 6
  )
  private val exportRoot = S3Location("graph-b", "graph/runs/r1/export/")

  private final case class LoaderEnv(port: InMemoryNeptuneLoader, time: FakeTime):
    val store    = fake.InMemoryKeyValueStore(runtimeSchemas)
    val r        = retrier(time)
    val registry = ArtifactRegistry(store, names, r, ArtifactRegistry.NeptuneNamespace)
    def loader(s: NeptuneSettings = neptuneSettings) =
      NeptuneBulkLoader(port, registry, s, s3.graph, r, time, time)
    def load(
        ts: Vector[CsvTable],
        rm: RunManifest = runManifest,
        s: NeptuneSettings = neptuneSettings
    ) =
      loader(s)
        .load(
          neptuneManifest(ts, rm),
          InMemoryExportFiles(ts.flatMap(_.files).toMap),
          exportRoot,
          dynamoEvidence(rm)
        )
        .fold(e => fail(e.message), identity)

  private val all = Vector(researchers, works, coauthors(coauthorRow()))

  test(
    "the loader request matches its golden JSON; nodes are submitted before edges, which depend on them"
  ) {
    val env = LoaderEnv(InMemoryNeptuneLoader(), FakeTime(0))
    val r   = env.load(all)
    assert(r.succeeded, r.toString)
    val reqs = env.port.requests
    assertEquals(
      reqs.map(_._2.source.stripPrefix("s3://graph-b/graph/runs/r1/export/")),
      Vector("neptune/nodes/researcher/", "neptune/nodes/work/", "neptune/edges/coauthored-with/")
    )
    assertEquals(reqs.take(2).map(_._2.dependencies), Vector(Vector.empty, Vector.empty))
    assertEquals(
      ujson.write(reqs(2)._2.toJson, indent = 2),
      Golden.text("neptune/loader-request-coauthored-with.json")
    )
    assertEquals(
      r.entries.map(_.outcome),
      Vector("load-1", "load-2", "load-3").map(GraphLoadOutcome.Loaded(_))
    )
    // one in-progress poll per job, each followed by the configured wait
    assertEquals(env.time.sleeps.toVector, Vector.fill(3)(1000L))
  }

  test("without queueRequest the edges are submitted only after the node loads completed") {
    val env = LoaderEnv(InMemoryNeptuneLoader(), FakeTime(0))
    val r   = env.load(all, s = neptuneSettings.copy(queueRequest = false))
    assert(r.succeeded, r.toString)
    assert(env.port.requests.forall(_._2.dependencies.isEmpty))
    val failing = LoaderEnv(InMemoryNeptuneLoader(failSources = Set("nodes/work")), FakeTime(0))
    val r2      = failing.load(all, s = neptuneSettings.copy(queueRequest = false))
    assert(!r2.succeeded)
    assertEquals(failing.port.requests.size, 2) // the edge job was never submitted
    assert(r2.entries.last.outcome.isInstanceOf[GraphLoadOutcome.NotSubmitted])
  }

  test(
    "an unchanged entry is skipped on reload; a changed one is loaded with updateSingleCardinalityProperties"
  ) {
    val env = LoaderEnv(InMemoryNeptuneLoader(), FakeTime(0))
    assert(env.load(all).succeeded)
    val again = env.load(all)
    assert(again.entries.forall(_.outcome.isInstanceOf[GraphLoadOutcome.Skipped]), again.toString)
    assertEquals(env.port.requests.size, 3)
    // a new run where only the coauthor edge's weight changed
    val changedRow = coauthorRow().updated(8, Float64(2.5))
    val next       = Vector(researchers, works, coauthors(changedRow))
    val r          = env.load(next, runManifest.copy(nonce = "nonce-2"))
    assert(r.succeeded, r.toString)
    assertEquals(
      r.entries.take(2).map(_.outcome.isInstanceOf[GraphLoadOutcome.Skipped]),
      Vector(true, true)
    )
    val req = env.port.requests.last._2
    assert(req.updateSingleCardinalityProperties)
    assertEquals(req.dependencies, Vector.empty) // the node loads were skipped
    assertEquals(
      ujson.read(ujson.write(req.toJson))("updateSingleCardinalityProperties").str,
      "TRUE"
    )
  }

  test(
    "a rejected manifest submits nothing, and an export root outside the graph area is refused"
  ) {
    val env = LoaderEnv(InMemoryNeptuneLoader(), FakeTime(0))
    val r   = env.load(Vector(researchers, coauthors(coauthorRow(end = R1))))
    assert(!r.succeeded)
    assertEquals(env.port.requests, Vector.empty)
    assert(r.entries.forall(_.outcome.isInstanceOf[GraphLoadOutcome.NotSubmitted]))
    val outside = env
      .loader()
      .load(
        neptuneManifest(all),
        InMemoryExportFiles(all.flatMap(_.files).toMap),
        S3Location("other-b", "graph/"),
        None
      )
    assert(outside.isLeft)
  }

  test(
    "a throttled submit is retried; a load that never finishes is reported after the poll bound"
  ) {
    val env = LoaderEnv(InMemoryNeptuneLoader(pollsUntilDone = 99), FakeTime(0))
    env.port.faults
      .inject("start", StorageError.Throttled(Service.Neptune, "ThrottlingException", "slow down"))
    val r = env.load(Vector(researchers), s = neptuneSettings.copy(maxStatusPolls = 3))
    assertEquals(env.port.requests.size, 1)
    r.entries.head.outcome match
      case GraphLoadOutcome.Failed(msg) => assert(msg.contains("after 3 status calls"), msg)
      case other                        => fail(s"expected a failure, was $other")
    assertEquals(env.registry.current("neptune/nodes/researcher"), Right(None))
  }

  test(
    "with no registry CURRENT (a job that outlived polling), the reload still sends updateSingleCardinalityProperties TRUE"
  ) {
    val env   = LoaderEnv(InMemoryNeptuneLoader(pollsUntilDone = 4), FakeTime(0))
    val s     = neptuneSettings.copy(maxStatusPolls = 2)
    val first = env.load(Vector(researchers), s = s).entries.head.outcome
    // the job outlived the poll bound: the data may be in Neptune, but CURRENT was never recorded
    assert(first.isInstanceOf[GraphLoadOutcome.Failed], first.toString)
    assertEquals(env.registry.current("neptune/nodes/researcher"), Right(None))
    val r = env.load(Vector(researchers), runManifest.copy(nonce = "nonce-2"))
    assert(r.succeeded, r.toString)
    val reqs = env.port.requests.map(_._2)
    assertEquals(reqs.size, 2)
    assertEquals(reqs.map(_.updateSingleCardinalityProperties), Vector(true, true))
    val wire = ujson.read(ujson.write(reqs.last.toJson))
    assertEquals(wire("updateSingleCardinalityProperties").str, "TRUE")
  }

  test("CSV parsing follows RFC 4180") {
    val text = "a,\"b,c\",\"d\"\"e\"\n\"multi\nline\",,\"\"\r\nlast"
    val got  = Csv.parse(text).fold(e => fail(e.toString), identity)
    assertEquals(got.map(_.line), Vector(1L, 2L, 4L))
    assertEquals(got(0).fields.map(_.value), Vector("a", "b,c", "d\"e"))
    assertEquals(
      got(1).fields,
      Vector(CsvField("multi\nline", true), CsvField("", false), CsvField("", true))
    )
    assert(Csv.parse("a,\"open").isLeft)
    assert(Csv.parse("a,b\"c").isLeft)
  }
