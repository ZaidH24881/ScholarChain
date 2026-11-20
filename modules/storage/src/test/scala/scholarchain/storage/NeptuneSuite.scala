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

  private val dynamoEdges =
    table(RecordKind.CoauthorEdge, "coauthor-edges", "edgeId", None, Vector(EdgeRec))

  /** The run's expected counts: the graph rows of `ts` and the one DynamoDB evidence row. */
  private def counts(ts: Vector[CsvTable]): StoreCounts =
    StoreCounts(ts.map(_.rows.size.toLong).sum, dynamoEdges.lines.size.toLong, 0L)

  private def neptuneManifest(ts: Vector[CsvTable], rm: RunManifest = runManifest): LoadManifest =
    manifest(ts.map(_.entry), rm, LoadTarget.Neptune, Some(counts(ts)))

  private def dynamoEvidence(rm: RunManifest = runManifest, ts: Vector[CsvTable] = Vector.empty) =
    Some(
      (
        manifest(Vector(entry(dynamoEdges)), rm, LoadTarget.DynamoDb, Some(counts(ts))),
        InMemoryExportFiles(dynamoEdges.files)
      )
    )

  private def validate(ts: Vector[CsvTable], evidence: Boolean = true): NeptuneValidation =
    NeptuneValidator(50)
      .validate(
        neptuneManifest(ts),
        InMemoryExportFiles(ts.flatMap(_.files).toMap),
        if evidence then dynamoEvidence(runManifest, ts) else None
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

  test(
    "every staged header is the golden export header plus runId:String, which the export never has"
  ) {
    NeptuneSchema.expected.foreach { case (label, (role, header)) =>
      val staged = NeptuneSchema.staged(label).get
      assertEquals(
        staged.mkString(","),
        Golden.text(s"neptune/headers/$label.csv") + ",runId:String",
        label
      )
      assertEquals(NeptuneHeader.errors(role, staged), Vector.empty, label)
      assert(!header.exists(_.startsWith("runId:")), label)
    }
  }

  test("a staged file keeps every export value byte for byte and adds the run to every row") {
    val lines   = ExportFiles.splitLines(researchers.csv)
    val records = Csv.parse(lines.mkString("\n")).fold(e => fail(e.toString), identity)
    val staged  = NeptuneStaging.render(records, RunA)
    assertEquals(staged.stripSuffix("\n"), Golden.text("neptune/staged/Researcher.csv"))
    assertEquals(
      NeptuneStaging.check(staged, NeptuneSchema.staged("Researcher").get, 3, RunA),
      Right(())
    )
    val back = Csv.parse(staged).fold(e => fail(e.toString), identity)
    assertEquals(back.map(_.fields.dropRight(1)), records.map(_.fields))
    assert(NeptuneStaging.check(staged, NeptuneSchema.staged("Researcher").get, 3, RunB).isLeft)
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
    region = "us-east-2",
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

  private final class Env[P <: NeptuneBulkLoadPort](
      mkPort: fake.InMemoryObjectStore => P,
      val time: FakeTime
  ):
    val objects  = fake.InMemoryObjectStore(Set("graph-b"))
    val port: P  = mkPort(objects)
    val store    = fake.InMemoryKeyValueStore(runtimeSchemas)
    val r        = retrier(time)
    val registry = ArtifactRegistry(store, names, r, ArtifactRegistry.NeptuneNamespace)
    val pointers = Fixtures.pointers(store, time)
    val staging  = WriteOnceObjects(objects, s3, r)
    def loader(s: NeptuneSettings = neptuneSettings) =
      NeptuneBulkLoader(port, registry, pointers, staging, s, s3.graph, r, time, time)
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
          dynamoEvidence(rm, ts)
        )
        .fold(e => fail(e.message), identity)

  private def LoaderEnv(port: InMemoryNeptuneLoader, time: FakeTime) =
    Env[InMemoryNeptuneLoader](_ => port, time)

  private val all = Vector(researchers, works, coauthors(coauthorRow()))

  private val Run1 = RunId.derive(runManifest)

  test(
    "the loader request matches its golden JSON; nodes are submitted before edges, which depend on them"
  ) {
    val env = LoaderEnv(InMemoryNeptuneLoader(), FakeTime(0))
    val r   = env.load(all)
    assert(r.succeeded, r.toString)
    val reqs = env.port.requests
    // every job loads the staged copy (with the run column), never the export prefix
    val Staged =
      "^s3://graph-b/graph/neptune-staging/([a-z-]+)-[0-9a-f]{12}/snapshot=([^/]+)/run_id=([^/]+)/$".r
    assertEquals(
      reqs.map(_._2.source).collect { case Staged(label, snap, run) => (label, snap, run) },
      Vector("researcher", "work", "coauthored-with").map(l => (l, Snapshot, Run1))
    )
    assertEquals(reqs.take(2).map(_._2.dependencies), Vector(Vector.empty, Vector.empty))
    val wire = reqs(2)._2.toJson
    wire("source") = "<staged-source>"
    assertEquals(
      ujson.write(wire, indent = 2),
      Golden.text("neptune/loader-request-coauthored-with.json")
    )
    // the staged edge file carries the run on its one row
    val (b, k) = env.objects.keys.find(_._2.contains("coauthored-with-")).get
    val body   = new String(env.objects.get(b, k).toOption.flatten.get.bytes, "UTF-8")
    assert(body.startsWith(NeptuneSchema.staged("COAUTHORED_WITH").get.mkString(",") + "\n"), body)
    assert(body.stripSuffix("\n").endsWith("," + Run1), body)
    assertEquals(env.pointers.active(RunTarget.Neptune).map(_.map(_.runId)), Right(Some(Run1)))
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
    // jobs load the staged copy, so the failing source is the staged Work prefix
    val failing =
      LoaderEnv(InMemoryNeptuneLoader(failSources = Set("neptune-staging/work-")), FakeTime(0))
    val r2 = failing.load(all, s = neptuneSettings.copy(queueRequest = false))
    assert(!r2.succeeded)
    assertEquals(failing.port.requests.size, 2) // the edge job was never submitted
    assert(r2.entries.last.outcome.isInstanceOf[GraphLoadOutcome.NotSubmitted])
  }

  test(
    "the same run is skipped on reload; a new run reloads every entry, to re-stamp it, with updateSingleCardinalityProperties"
  ) {
    val env = LoaderEnv(InMemoryNeptuneLoader(), FakeTime(0))
    assert(env.load(all).succeeded)
    val stagedBefore = env.objects.keys
    val again        = env.load(all)
    assert(again.entries.forall(_.outcome.isInstanceOf[GraphLoadOutcome.Skipped]), again.toString)
    assertEquals(env.port.requests.size, 3)
    assertEquals(env.objects.keys, stagedBefore)
    assert(again.pointer.isInstanceOf[PointerOutcome.Unchanged], again.pointer.toString)
    // a new run where only the coauthor edge's weight changed: the unchanged node entries are
    // reloaded too, because their elements must carry the new run
    val rm2        = runManifest.copy(nonce = "nonce-2")
    val changedRow = coauthorRow().updated(8, Float64(2.5))
    val next       = Vector(researchers, works, coauthors(changedRow))
    val r          = env.load(next, rm2)
    assert(r.succeeded, r.toString)
    assert(r.entries.forall(_.outcome.isInstanceOf[GraphLoadOutcome.Loaded]), r.toString)
    assertEquals(env.port.requests.size, 6)
    val reqs = env.port.requests.drop(3).map(_._2)
    assert(reqs.forall(_.source.contains(s"/run_id=${RunId.derive(rm2)}/")), reqs.toString)
    val req = reqs.last
    assert(req.updateSingleCardinalityProperties)
    assertEquals(req.dependencies, Vector("load-4", "load-5"))
    assertEquals(
      ujson.read(ujson.write(req.toJson))("updateSingleCardinalityProperties").str,
      "TRUE"
    )
    assertEquals(
      env.pointers.active(RunTarget.Neptune).map(_.map(_.runId)),
      Right(Some(RunId.derive(rm2)))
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
    assert(r.pointer.isInstanceOf[PointerOutcome.NotMoved], r.pointer.toString)
    assertEquals(env.objects.keys, Vector.empty) // nothing staged
    assertEquals(env.pointers.active(RunTarget.Neptune), Right(None))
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

  test("a different export under the same run conflicts at staging and is never loaded") {
    val env = LoaderEnv(InMemoryNeptuneLoader(), FakeTime(0))
    assert(env.load(Vector(researchers)).succeeded)
    val renamed = researchers.copy(rows = researchers.rows.updated(2, researcherRow(R3, "Alan")))
    val r       = env.load(Vector(renamed))
    r.entries.head.outcome match
      case GraphLoadOutcome.Failed(msg) => assert(msg.contains("staging failed"), msg)
      case other                        => fail(s"expected a staging failure, was $other")
    assertEquals(env.port.requests.size, 1)
    assert(r.pointer.isInstanceOf[PointerOutcome.NotMoved], r.pointer.toString)
  }

  // ---- run-scoped graph reads (Phase 8) ------------------------------------------------------

  private def named(id: String, name: String) =
    Vector(Text(id), Text("Researcher"), Text(name), Text(name.toLowerCase), Int64(3))
  private def people(ids: (String, String)*) =
    researchers.copy(rows = ids.toVector.map(named(_, _)))
  private val authored = CsvTable(
    "neptune/edges/authored",
    "AUTHORED",
    GraphElementRole.Edge,
    Vector(Vector(Text("ae:1"), Text(R1), Text(Work1), Text("AUTHORED"), Int64(1)))
  )
  private val edge13    = Text(right(CoauthorEdgeId.derive(R1, R3, Window, Policy)))
  private val run1Graph = Vector(
    people(R1 -> "Ada", R2 -> "Grace", R3 -> "Alan"),
    works,
    coauthors(coauthorRow(), coauthorRow(id = "ge:13", end = R3, evidence = edge13)),
    authored
  )
  // run 2: Alan and the R1-R3 edge are gone; everything else is unchanged
  private val run2Graph = Vector(
    people(R1 -> "Ada", R2 -> "Grace"),
    works,
    coauthors(coauthorRow()),
    authored
  )
  private val rm2  = runManifest.copy(nonce = "nonce-2")
  private val Run2 = RunId.derive(rm2)

  private final class GraphEnv(failSources: Set[String] = Set.empty):
    val env = Env[fake.InMemoryNeptuneGraph](fake.InMemoryNeptuneGraph(_, failSources), FakeTime(0))
    val reader = GraphReader(env.port, CypherQueries(100, 6), env.pointers, env.r)
    def load(ts: Vector[CsvTable], rm: RunManifest): NeptuneLoadResult =
      env
        .loader()
        .load(
          neptuneManifest(ts, rm),
          InMemoryExportFiles(ts.flatMap(_.files).toMap),
          exportRoot,
          None
        )
        .fold(e => fail(e.message), identity)
    def ok[A](e: Either[StorageError, A]): A = e.fold(x => fail(x.message), identity)

  test("no pointer: every graph read fails closed and sends no query") {
    val g                                          = GraphEnv()
    val results: Vector[Either[StorageError, Any]] = Vector(
      g.reader.researcher(R1),
      g.reader.researchersByName("ada", 5),
      g.reader.coauthors(R1, Window, 5),
      g.reader.coauthorEdge(R1, R2, Window),
      g.reader.works(R1, Window, 5),
      g.reader.boundedPath(R1, R2, Window, 2)
    )
    assert(results.forall(_ == Left(StorageError.NoActiveRun("neptune"))), results.toString)
    assertEquals(g.env.port.queries, Vector.empty)
  }

  test("two runs: after the pointer moves, every graph template returns only run 2's elements") {
    val g  = GraphEnv()
    val r1 = g.load(run1Graph, runManifest)
    assert(r1.pointer.isInstanceOf[PointerOutcome.Advanced], r1.toString)
    // run 1 is active: Alan, the R1-R3 edge, and the R2-R1-R3 path are visible
    assertEquals(g.ok(g.reader.researcher(R3)).map(_.name), Some(Some("Alan")))
    assertEquals(g.ok(g.reader.coauthors(R1, Window, 10)).map(_.researcherId).toSet, Set(R2, R3))
    assertEquals(g.ok(g.reader.boundedPath(R2, R3, Window, 3)).map(_.pathLength), Some(2))

    val r2 = g.load(run2Graph, rm2)
    assert(r2.pointer.isInstanceOf[PointerOutcome.Advanced], r2.toString)
    // the stale elements are still in the graph (nothing is deleted) ...
    assert(g.env.port.node(R3).nonEmpty && g.env.port.edge("ge:13").nonEmpty)
    // ... but no template returns them
    assertEquals(g.ok(g.reader.researcher(R3)), None)
    assertEquals(g.ok(g.reader.researchersByName("alan", 5)), Vector.empty)
    assertEquals(g.ok(g.reader.coauthors(R1, Window, 10)).map(_.researcherId), Vector(R2))
    assertEquals(g.ok(g.reader.coauthorEdge(R1, R3, Window)), None)
    assertEquals(g.ok(g.reader.boundedPath(R2, R3, Window, 3)), None)
    // unchanged elements present in both runs are returned under run 2
    assertEquals(g.ok(g.reader.researcher(R1)).map(_.name), Some(Some("Ada")))
    assertEquals(g.ok(g.reader.coauthorEdge(R2, R1, Window)).map(_.coauthorEdgeId), Some(Edge12))
    assertEquals(g.ok(g.reader.works(R1, Window, 10)).map(_.workId), Vector(Work1))
    assertEquals(g.env.port.node(R1).flatMap(_.props.get("runId")), Some(ujson.Str(Run2)))
    // every query carried the active run as a parameter, never in its text
    assert(g.env.port.queries.forall(q => !q.text.contains("run-")), g.env.port.queries.toString)
    assertEquals(g.env.port.queries.last.parameters("runId").str, Run2)
  }

  test(
    "a run whose load fails part-way does not move the pointer, and graph reads fail closed (ruling 4)"
  ) {
    val g = GraphEnv(failSources = Set(s"run_id=$Run2"))
    assert(g.load(run1Graph, runManifest).pointer.isInstanceOf[PointerOutcome.Advanced])
    assertEquals(g.ok(g.reader.researcher(R3)).map(_.name), Some(Some("Alan")))
    val queries = g.env.port.queries.size
    val r2      = g.load(run2Graph, rm2)
    assert(!r2.succeeded, r2.toString)
    assert(r2.pointer.isInstanceOf[PointerOutcome.NotMoved], r2.pointer.toString)
    assertEquals(
      g.env.pointers.active(RunTarget.Neptune).map(_.map(_.runId)),
      Right(Some(Run1))
    )
    // the graph may hold elements already re-stamped by run 2: never a short read, a typed error
    assertEquals(r2.loadState.map(s => (s.runId, s.status)), Some(Run2 -> LoadRunStatus.Incomplete))
    val notComplete = Left(
      StorageError.RunNotComplete("neptune", Some(Run1), Some(Run2), Some("INCOMPLETE"))
    )
    assertEquals(g.reader.researcher(R3), notComplete)
    assertEquals(g.reader.coauthors(R1, Window, 10), notComplete)
    assertEquals(notComplete.value.failClosedCode, Some("RUN_NOT_COMPLETE"))
    assertEquals(g.env.port.queries.size, queries) // no query was sent
    assertEquals(r2.stagedForCleanup, Vector.empty)
  }

  /**
   * The local graph, whose jobs for sources matching `failing` load their rows and then report
   * `LOAD_FAILED` (a job that failed after it had re-stamped elements); `beforeQuery` runs once,
   * just before the next openCypher query.
   */
  private final class PartlyFailing(
      val inner: fake.InMemoryNeptuneGraph,
      failing: String => Boolean
  ) extends NeptuneBulkLoadPort
      with OpenCypherPort:
    def requests: Vector[(String, NeptuneLoadRequest)]                    = inner.requests
    def node(id: String): Option[scholarchain.storage.local.GraphElement] = inner.node(id)
    private val sources                                                   =
      scala.collection.mutable.Map.empty[String, String]
    var beforeQuery: Option[() => Unit]                                      = None
    def startLoad(request: NeptuneLoadRequest): Either[StorageError, String] =
      inner.startLoad(request).map { id =>
        sources(id) = request.source
        id
      }
    def loadStatus(loadId: String): Either[StorageError, LoaderJobState] =
      if sources.get(loadId).exists(failing) then
        Right(LoaderJobState.Failed("LOAD_FAILED", "simulated failure after rows were loaded"))
      else inner.loadStatus(loadId)
    def execute(query: CypherQuery): Either[StorageError, Vector[ujson.Obj]] =
      val h = beforeQuery
      beforeQuery = None
      h.foreach(_())
      inner.execute(query)

  private final class PartlyFailingEnv:
    val env = Env[PartlyFailing](
      o =>
        PartlyFailing(
          fake.InMemoryNeptuneGraph(o),
          s => s.contains("neptune-staging/researcher-") && s.contains(s"run_id=$Run2")
        ),
      FakeTime(0)
    )
    val reader = GraphReader(env.port, CypherQueries(100, 6), env.pointers, env.r)
    def load(ts: Vector[CsvTable], rm: RunManifest): NeptuneLoadResult =
      env
        .loader()
        .load(
          neptuneManifest(ts, rm),
          InMemoryExportFiles(ts.flatMap(_.files).toMap),
          exportRoot,
          None
        )
        .fold(e => fail(e.message), identity)
    def ok[A](e: Either[StorageError, A]): A = e.fold(x => fail(x.message), identity)

  test(
    "B35b-1: after a partial R2 graph load, an R1 reload reloads every entry before COMPLETE; every R1 element reads"
  ) {
    val g = PartlyFailingEnv()
    assertEquals(
      g.load(run1Graph, runManifest).loadState.map(_.status),
      Some(LoadRunStatus.Complete)
    )
    // run 2 has run 1's content; its Researcher job re-stamps the nodes, then reports a failure,
    // so the nodes carry run 2 while CURRENT(researcher) still records run 1
    val r2 = g.load(run1Graph, rm2)
    assert(!r2.succeeded, r2.toString)
    assertEquals(r2.loadState.map(s => (s.runId, s.status)), Some(Run2 -> LoadRunStatus.Incomplete))
    assertEquals(
      g.env.registry.current("neptune/nodes/researcher").map(_.map(_.runId)),
      Right(Some(Run1))
    )
    assertEquals(g.env.port.node(R3).flatMap(_.props.get("runId")), Some(ujson.Str(Run2)))
    // the operator reloads run 1: no entry may be skipped on its CURRENT alone
    val submitted = g.env.port.requests.size
    val back      = g.load(run1Graph, runManifest)
    assert(back.entries.forall(_.outcome.isInstanceOf[GraphLoadOutcome.Loaded]), back.toString)
    assertEquals(g.env.port.requests.size, submitted + run1Graph.size)
    assertEquals(
      back.loadState.map(s => (s.runId, s.status, s.loadedCount)),
      Some((Run1, LoadRunStatus.Complete, 7L))
    )
    assertEquals(g.env.pointers.scope(RunTarget.Neptune).map(_.runId), Right(Run1))
    // every run 1 element is readable again
    Vector(R1 -> "Ada", R2 -> "Grace", R3 -> "Alan").foreach { (id, name) =>
      assertEquals(g.ok(g.reader.researcher(id)).flatMap(_.name), Some(name), id)
      assertEquals(g.env.port.node(id).flatMap(_.props.get("runId")), Some(ujson.Str(Run1)), id)
    }
    assertEquals(g.ok(g.reader.coauthors(R1, Window, 10)).map(_.researcherId).toSet, Set(R2, R3))
    // now COMPLETE for run 1: a further reload skips every entry and submits nothing
    val state = g.env.pointers.states.get(RunTarget.Neptune)
    val again = g.load(run1Graph, runManifest)
    assert(again.entries.forall(_.outcome.isInstanceOf[GraphLoadOutcome.Skipped]), again.toString)
    assertEquals(g.env.port.requests.size, submitted + run1Graph.size)
    assertEquals(g.env.pointers.states.get(RunTarget.Neptune), state)
  }

  test(
    "B35b-2: a graph load that begins between the state check and the query fails the read closed"
  ) {
    val g = PartlyFailingEnv()
    g.load(run1Graph, runManifest)
    g.env.port.beforeQuery =
      Some(() => assert(g.env.pointers.states.begin(RunTarget.Neptune, Run2, "lm:x", 7L).isRight))
    assertEquals(
      g.reader.researcher(R1),
      Left(StorageError.RunNotComplete("neptune", Some(Run1), Some(Run2), Some("LOADING")))
    )
  }

  test("the graph load state is COMPLETE only at the expected count; the pointer needs COMPLETE") {
    val env = LoaderEnv(InMemoryNeptuneLoader(), FakeTime(0))
    val r   = env.load(all)
    assertEquals(
      r.loadState.map(s => (s.status, s.expectedCount, s.loadedCount)),
      Some((LoadRunStatus.Complete, 5L, 5L))
    )
    // a manifest whose expected graph count differs from its rows is refused before any load
    val m   = neptuneManifest(all, runManifest.copy(nonce = "nonce-x"))
    val bad = m.copy(expectedCounts = m.expectedCounts.map(_.copy(neptune = 6L)))
    assert(
      env
        .loader()
        .load(bad, InMemoryExportFiles(all.flatMap(_.files).toMap), exportRoot, None)
        .isLeft
    )
    // a v3 manifest (no runId, no expectedCounts) is not loadable
    val v3 = m.copy(
      schemaVersion = LoadManifest.V3,
      provenance = m.provenance.copy(schemaVersion = LoadManifest.V3),
      runId = None,
      expectedCounts = None
    )
    val refused =
      env.loader().load(v3, InMemoryExportFiles(all.flatMap(_.files).toMap), exportRoot, None)
    assert(refused.left.exists(_.message.contains("not loadable")), refused.toString)
    // an evidence manifest of another run, or with other expected counts, is refused
    val other = dynamoEvidence(runManifest.copy(nonce = "nonce-y"), all)
    assert(
      env
        .loader()
        .load(m, InMemoryExportFiles(all.flatMap(_.files).toMap), exportRoot, other)
        .isLeft
    )
    assertEquals(env.port.requests.size, 3) // only the first load submitted jobs
  }

  test("B03-12: a COMPLETE graph load lists exactly its staged copies for cleanup, never exports") {
    val env    = LoaderEnv(InMemoryNeptuneLoader(), FakeTime(0))
    val r      = env.load(all)
    val staged =
      env.objects.keys.filter(_._2.contains("neptune-staging/")).map((b, k) => s"s3://$b/$k")
    assertEquals(staged.size, 3)
    assertEquals(r.stagedForCleanup.toSet, staged.toSet)
    assert(r.stagedForCleanup.forall(_.startsWith("s3://graph-b/graph/neptune-staging/")))
    // nothing was deleted by the loader
    assertEquals(env.objects.keys.size, 3)
    // a replay of the same run submits nothing, so it lists nothing new
    assertEquals(env.load(all).stagedForCleanup, Vector.empty)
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
