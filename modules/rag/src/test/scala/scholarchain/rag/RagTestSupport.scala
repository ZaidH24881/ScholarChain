package scholarchain.rag

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*
import scholarchain.core.*
import scholarchain.rag.config.RagConfig
import scholarchain.rag.embedding.{HttpReply, HttpTransport, TransportFailure}
import scholarchain.storage.*

/** Deterministic clock and sleeper: sleeping advances the clock; no wall-clock time passes. */
final class FakeTime(start: Long) extends Clock with Sleeper:
  private var now                 = start
  val sleeps                      = scala.collection.mutable.ArrayBuffer.empty[Long]
  def nowMillis(): Long           = synchronized(now)
  def advance(millis: Long): Unit = synchronized(now += millis)
  def sleep(millis: Long): Unit   = synchronized {
    sleeps += millis
    now += millis
  }

/**
 * A deterministic lexical embedder: lower-case word tokens hashed into dimensions 1 to d-1, plus a
 * constant in dimension 0 (never all zero). Texts sharing words are close under cosine, so ranking,
 * filters, and expected neighbors can be tested without a provider.
 */
object BagOfWords:
  private val Word = "[\\p{L}\\p{N}]+".r

  def words(text: String): Vector[String] =
    Word.findAllIn(text.toLowerCase(java.util.Locale.ROOT)).toVector

  def vector(text: String, dim: Int): Vector[Float] =
    val a = Array.fill(dim)(0f)
    a(0) = 0.25f
    words(text).foreach { w =>
      val h = scala.util.hashing.MurmurHash3.stringHash(w, 441)
      val i = 1 + Math.floorMod(h, dim - 1)
      a(i) += 1f
    }
    a.toVector

/** The bag-of-words embedder as an [[EmbeddingPort]] (no network). */
final class BagOfWordsEmbedder(val model: EmbeddingModel) extends EmbeddingPort:
  var calls = 0
  def embedBatch(
      texts: Vector[String],
      inputType: EmbeddingInputType
  ): Either[StorageError, EmbeddingResult] =
    calls += 1
    Right(
      EmbeddingResult(
        texts.map(BagOfWords.vector(_, model.outputDimension)),
        Some(texts.map(BagOfWords.words(_).size.toLong).sum)
      )
    )

/**
 * A Voyage-shaped HTTP stub: answers each request with bag-of-words vectors, listed in reverse
 * input order (so mapping by `index` is exercised), unless `reply` overrides the answer. Records
 * every request's URI, headers, and body.
 */
final class VoyageStub(
    var reply: Option[String => Either[TransportFailure, HttpReply]] = None,
    var tokensPerText: Option[Long] = None
) extends HttpTransport:
  val requests =
    scala.collection.mutable.ArrayBuffer.empty[(String, Vector[(String, String)], String)]

  def postJson(
      uri: java.net.URI,
      headers: Vector[(String, String)],
      body: String,
      timeoutMillis: Long
  ): Either[TransportFailure, HttpReply] = synchronized {
    requests += ((uri.toString, headers, body))
    reply.fold(Right(VoyageStub.answer(body, tokensPerText)))(_(body))
  }

object VoyageStub:
  def answer(body: String, tokensPerText: Option[Long]): HttpReply =
    val req   = ujson.read(body)
    val texts = req("input").arr.map(_.str).toVector
    val dim   = req("output_dimension").num.toInt
    val data  = texts.zipWithIndex.reverse.map((t, i) =>
      ujson.Obj(
        "object"    -> "embedding",
        "embedding" -> ujson.Arr.from(BagOfWords.vector(t, dim).map(f => ujson.Num(f.toDouble))),
        "index"     -> i.toDouble
      )
    )
    val tokens = tokensPerText.fold(texts.map(BagOfWords.words(_).size.toLong).sum)(_ * texts.size)
    HttpReply(
      200,
      ujson.write(
        ujson.Obj(
          "object" -> "list",
          "data"   -> ujson.Arr.from(data),
          "model"  -> req("model").str,
          "usage"  -> ujson.Obj("total_tokens" -> tokens.toDouble)
        )
      )
    )

object RagTestSupport:
  /** The repository root: the nearest ancestor of the working directory with `build.sbt`. */
  lazy val repoRoot: Path =
    Iterator
      .iterate(Paths.get("").toAbsolutePath)(_.getParent)
      .takeWhile(_ != null)
      .find(p =>
        Files.isRegularFile(p.resolve("build.sbt")) && Files.isDirectory(p.resolve("prompts"))
      )
      .getOrElse(
        throw IllegalStateException("repository root with build.sbt and prompts/ not found")
      )

  lazy val promptsDir: Path = repoRoot.resolve("prompts")

  def ragConfig: RagConfig =
    RagConfig.load(None).fold(e => throw AssertionError(e.mkString("; ")), identity)

  def resource(name: String): String =
    val in = getClass.getClassLoader.getResourceAsStream(name)
    try new String(in.readAllBytes(), StandardCharsets.UTF_8)
    finally in.close()

  def deleteTree(p: Path): Unit =
    if Files.exists(p) then
      val s = Files.walk(p)
      try s.iterator.asScala.toVector.reverse.foreach(Files.deleteIfExists)
      finally s.close()

  def ok[A](e: Either[String, A]): A = e.fold(m => throw AssertionError(m), identity)

/**
 * A small Spark-shaped run root: one `S3_VECTORS` manifest with one entry per summary kind and
 * texts in the shapes of the five Spark templates (researchers and communities of two groups, one
 * path, four works, two topics).
 */
object RunFixture:
  val Policy   = "graph-v1"
  val Snapshot = "2026-11-01"
  val AllYears = YearWindow(1900, 2100)
  val WindowNm = "all-years"
  val SrcRun   = "run-" + "c" * 32

  final case class Person(id: String, name: String, community: String)

  val people: Vector[Person] = Vector(
    Person("openalex:A1", "Ada Lovelace", "openalex:A1"),
    Person("openalex:A2", "Alan Turing", "openalex:A1"),
    Person("openalex:A3", "Grace Hopper", "openalex:A1"),
    Person("openalex:A4", "Edsger Dijkstra", "openalex:A4"),
    Person("openalex:A5", "Barbara Liskov", "openalex:A4"),
    Person("openalex:A6", "Donald Knuth", "openalex:A4")
  )

  private def summary(
      kind: SummaryKind,
      subjects: Vector[String],
      window: Option[YearWindow],
      template: String,
      text: String,
      evidence: Vector[String]
  ): SemanticSummary =
    val hash = StableHash.contentHash(text)
    SemanticSummary(
      RecordKind.SemanticSummary.current,
      SemanticSummaryId.derive(kind, subjects, window, template),
      kind,
      subjects,
      window,
      template,
      text,
      hash,
      evidence,
      Provenance(
        SourceType.ScholarChain,
        Snapshot,
        s"src/${subjects.head}",
        SrcRun,
        Some(Policy),
        Some(hash),
        RecordKind.SemanticSummary.current
      )
    )

  private val windowText = "in window \"all-years\" (years 1900 to 2100)"

  def profile(p: Person, template: String = "researcher-profile-v1"): SemanticSummary =
    val size = if p.community == "openalex:A1" then 3 else 4
    summary(
      SummaryKind.ResearcherProfile,
      Vector(p.id),
      Some(AllYears),
      template,
      s"Researcher profile of \"${p.name}\" $windowText: 2 publications, 2 distinct coauthors. " +
        s"Member of the largest connected component of the window (6 researchers) and of a " +
        s"label-propagation community of $size researchers.",
      Vector(
        s"researcher-metrics/$WindowNm/${p.id}",
        p.id,
        "component:openalex:A1",
        s"community:${p.community}"
      )
    )

  def community(anchor: String): SemanticSummary =
    val members = people.filter(_.community == anchor)
    summary(
      SummaryKind.Community,
      Vector(s"community:$anchor"),
      Some(AllYears),
      "community-summary-v1",
      s"Collaboration community $windowText, found by label propagation: ${members.size} researchers. " +
        "Members with the most coauthors: " +
        members.map(m => s"\"${m.name}\" (2 coauthors)").mkString("; ") + ".",
      Vector(s"communities/$WindowNm/community:$anchor", s"community:$anchor") ++ members.map(_.id)
    )

  val path: SemanticSummary =
    summary(
      SummaryKind.CollaborationPath,
      Vector("openalex:A1", "openalex:A3"),
      Some(AllYears),
      "collaboration-path-v1",
      s"Shortest collaboration path $windowText from \"Ada Lovelace\" to \"Grace Hopper\": 2 hops. " +
        "Hop 1: \"Ada Lovelace\" and \"Alan Turing\", 1 joint publications. Hop 2: \"Alan Turing\" " +
        "and \"Grace Hopper\", 1 joint publications.",
      Vector("pr:" + "1" * 32, "openalex:A1", "openalex:A3", "ce:" + "2" * 32, "ce:" + "3" * 32)
    )

  final case class Paper(
      id: String,
      title: String,
      year: Int,
      authors: Vector[Person],
      topic: Option[(String, String)]
  )

  val papers: Vector[Paper] = Vector(
    Paper(
      "dblp:conf/x/Ada1843",
      "Notes on the Analytical Engine",
      1843,
      Vector(people(0)),
      Some("openalex:T1" -> "Computing History")
    ),
    Paper(
      "dblp:conf/x/Turing1950",
      "Computing Machinery and Intelligence",
      1950,
      Vector(people(1)),
      Some("openalex:T2" -> "Machine Intelligence")
    ),
    Paper(
      "dblp:conf/x/Hopper1952",
      "The Education of a Computer",
      1952,
      Vector(people(2), people(0)),
      None
    ),
    Paper(
      "dblp:conf/x/Dijkstra1968",
      "Go To Statement Considered Harmful",
      1968,
      Vector(people(3)),
      None
    )
  )

  def work(p: Paper): SemanticSummary =
    summary(
      SummaryKind.Work,
      Vector(p.id),
      None,
      "work-summary-v1",
      s"Work \"${p.title}\" (${p.year}), with ${p.authors.size} resolved authors, including " +
        p.authors.map(a => s"\"${a.name}\"").mkString(", ") + "." +
        p.topic.fold("")((_, n) => s" Topics: \"$n\"."),
      Vector(p.id) ++ p.authors.map(_.id) ++ p.topic.map(_._1).toVector
    )

  def topic(id: String, name: String, example: Paper): SemanticSummary =
    summary(
      SummaryKind.Topic,
      Vector(id),
      None,
      "topic-summary-v1",
      s"Topic \"$name\": 1 linked works with 1 distinct resolved authors. Example works: " +
        s"\"${example.title}\" (${example.year}).",
      Vector(id, example.id)
    )

  def all: Vector[SemanticSummary] =
    people.map(profile(_)) ++ Vector(community("openalex:A1"), community("openalex:A4"), path) ++
      papers.map(work) ++
      Vector(
        topic("openalex:T1", "Computing History", papers(0)),
        topic("openalex:T2", "Machine Intelligence", papers(1))
      )

  private val Dirs = Vector(
    SummaryKind.ResearcherProfile -> "researcher-profile",
    SummaryKind.Community         -> "community",
    SummaryKind.CollaborationPath -> "collaboration-path",
    SummaryKind.Work              -> "work",
    SummaryKind.Topic             -> "topic"
  )

  /** The relative export files and the manifest of `records` under run `nonce`. */
  def exportOf(
      records: Vector[SemanticSummary],
      nonce: String
  ): (Map[String, String], LoadManifest) =
    val rm =
      RunManifest("run-manifest-v1", "spark-graph", "abc123", 1, Vector("in"), Map.empty, nonce)
    val runId  = RunId.derive(rm)
    val rmHash = RunManifestHash.compute(rm)
    val parts  = Dirs.map { (kind, dir) =>
      val rs  = records.filter(_.summaryKind == kind)
      val sub = if kind.requiresWindow then s"load/s3-vectors/$dir/windowName=$WindowNm"
      else s"load/s3-vectors/$dir"
      val body  = rs.map(Json.encode(_) + "\n").mkString
      val entry = LoadManifestEntry(
        tableName = s"semantic-summaries/$dir",
        recordKind = RecordKind.SemanticSummary.family,
        recordSchemaVersion = RecordKind.SemanticSummary.current,
        format = FileFormat.JsonLines,
        path = s"load/s3-vectors/$dir/",
        partitionColumns = if kind.requiresWindow then Vector("windowName") else Vector.empty,
        rowCount = rs.size.toLong,
        fileCount = 1,
        fileContentHash = StableHash.contentHash(body),
        logicalContentHash =
          if rs.isEmpty then LogicalTableHash.Empty else LogicalTableHash.compute(rs),
        logicalHashVersion = LogicalTableHash.Version,
        neptune = None,
        dynamoDb = None,
        s3Vectors = Some(
          S3VectorsLoadSpec(kind, "summaryId", "text", "contentHash", VectorMetadata.ManifestFields)
        )
      )
      (s"$sub/part-00000-c000.json" -> body, entry)
    }
    // load-manifest-v3.1 (Phase 11, ruling 3): the producing run and the run's expected rows per
    // serving store. This run root holds only the vector store's manifest, so the graph and
    // DynamoDB expect no rows.
    val vectors = parts.map(_._2.rowCount).sum
    val m       = LoadManifest(
      LoadManifest.V3_1,
      LoadManifestId.derive(LoadTarget.S3Vectors, runId, rmHash, Policy),
      LoadTarget.S3Vectors,
      rmHash,
      "abc123",
      Vector(NamedYearWindow(WindowNm, AllYears)),
      parts.map(_._2),
      Provenance(
        SourceType.ScholarChain,
        Snapshot,
        "run-manifest.json",
        runId,
        Some(Policy),
        None,
        LoadManifest.V3_1
      ),
      Some(runId),
      Some(StoreCounts(0L, 0L, vectors))
    )
    (parts.map(_._1).toMap, m)

  /** Write a run root under `root` (`export/manifests/s3-vectors.json` and the part files). */
  def writeRunRoot(root: Path, records: Vector[SemanticSummary], nonce: String): LoadManifest =
    val (files, m) = exportOf(records, nonce)
    files.foreach { (rel, body) =>
      val p = root.resolve("export").resolve(rel)
      Files.createDirectories(p.getParent)
      Files.write(p, body.getBytes(StandardCharsets.UTF_8))
    }
    val mp = root.resolve("export/manifests/s3-vectors.json")
    Files.createDirectories(mp.getParent)
    Files.write(mp, Json.encodePretty(m).getBytes(StandardCharsets.UTF_8))
    m
