package scholarchain.spark

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path as JPath}
import scholarchain.core.*

/**
 * A hand-checkable upstream run written as real core wire records (JSON Lines) in the Hadoop and
 * decision-export layouts. The resolved picture (see `PipelineSuite` for every expected number):
 *
 * {{{
 *   work (year)            source records            resolved team
 *   dblp:conf/t/1 (2010)   DBLP                      Alice, Bob, Carol
 *   dblp:conf/t/2 (2012)   DBLP                      Alice, Bob
 *   dblp:conf/t/3 (2015)   DBLP                      Alice, Dave
 *   dblp:conf/t/4 (none)   DBLP                      Bob3, Eve           (no year)
 *   dblp:conf/t/5 (2016)   DBLP                      Frank               (solo)
 *   dblp:conf/t/6 (2020)   DBLP                      Gina, Hank
 *   doi:10.1000/x7 (2018)  DBLP + OPENALEX           Alice, Bob, Ivan    (two records)
 *   doi:10.1000/x9 (2019)  OPENALEX + dblp:conf/t/8  Gina, Hank, Hank3   (accepted work merge)
 *   dblp:conf/t/10..12     DBLP (2014)               X1 / X2 / X3        (violation, isolated)
 *   dblp:conf/t/13 (2014)  DBLP                      Alice (twice), Bob  (self-pair after merge)
 *   dblp:conf/t/14, 15     DBLP (2015)               Y1 / Y2             (conflict, no merge)
 * }}}
 */
object GraphFixture:
  val HadoopRunId: String = "run-00000000000000000000000000000001"
  val SnapshotTag: String = "dblp-2026-11-01_openalex-2026-11-12"
  val Policy: String      = "hadoop-v1"

  val AliceOrcid: String  = "orcid:0000-0002-1825-0097"
  val SharedOrcid: String =
    s"orcid:0000-0001-5109-370${Orcid.checkCharacter("000000015109370")}"
  val BadOrcid: String = "orcid:0000-0002-1825-0098"

  private val snapshots = Map(SourceType.Dblp -> "2026-11-01", SourceType.OpenAlex -> "2026-11-12")

  private def prov(src: SourceType, rec: String, version: String, hash: Option[String] = None) =
    Provenance(src, snapshots(src), rec, HadoopRunId, Some(Policy), hash, version)

  /** One source work record with its ordered author mentions `(rawName, externalIds)`. */
  final case class Rec(
      source: SourceType,
      recordId: String,
      doi: Option[String],
      year: Option[Int],
      venueId: Option[String],
      authors: Vector[(String, Vector[String])]
  ):
    val workId: String =
      WorkId.derive(source, recordId, doi, None).fold(m => sys.error(m), identity)
    def mention(i: Int): String         = AuthorMentionId.derive(source, recordId, i)
    def mentions: Vector[AuthorMention] = authors.zipWithIndex.map { case ((name, ext), i) =>
      AuthorMention(
        RecordKind.AuthorMention.current,
        mention(i),
        workId,
        i,
        name,
        name.toLowerCase,
        ext,
        Vector.empty,
        prov(source, recordId, RecordKind.AuthorMention.current, Some(StableHash.contentHash(name)))
      )
    }

  private def dblp(n: Int, year: Option[Int], authors: (String, Vector[String])*): Rec =
    Rec(SourceType.Dblp, s"conf/t/$n", None, year, Some("dblp-venue:conf/t"), authors.toVector)

  private def a(name: String, ext: String*): (String, Vector[String]) = (name, ext.toVector)

  val r1 =
    dblp(1, Some(2010), a("Alice Smith", AliceOrcid), a("Bob Jones"), a("Carol King", BadOrcid))
  val r2 = dblp(2, Some(2012), a("Alice Smith"), a("Robert Jones"))
  val r3 = dblp(3, Some(2015), a("Alice Smith"), a("Dave Lee"))
  val r4 = dblp(4, None, a("Bob Jones"), a("Eve Moss", SharedOrcid))
  val r5 = dblp(5, Some(2016), a("Frank Ode", SharedOrcid))
  val r6 =
    dblp(6, Some(2020), a("Gina Park"), a("Hank Hill")).copy(venueId = Some("dblp-venue:missing"))
  val r7a = Rec(
    SourceType.Dblp,
    "conf/t/7",
    Some("10.1000/x7"),
    Some(2018),
    Some("dblp-venue:conf/t"),
    Vector(a("Alice Smith"), a("Bob Jones"))
  )
  val r7b = Rec(
    SourceType.OpenAlex,
    "W7",
    Some("10.1000/x7"),
    Some(2018),
    None,
    Vector(a("A. Smith", "openalex:A1"), a("Ivan Roe", "openalex:A2"))
  )
  val r8 = dblp(8, Some(2019), a("Gina Park"), a("Hank Hill"))
  val r9 = Rec(
    SourceType.OpenAlex,
    "W9",
    Some("10.1000/x9"),
    Some(2019),
    None,
    Vector(a("Gina Park"), a("Hank Hill"))
  )
  val r10 = dblp(10, Some(2014), a("Xavier Wu"))
  val r11 = dblp(11, Some(2014), a("Xavier Wu"))
  val r12 = dblp(12, Some(2014), a("Xavier Wu"))
  val r13 = dblp(13, Some(2014), a("Alice Smith"), a("Alice Smith"), a("Robert Jones"))
  val r14 = dblp(14, Some(2015), a("Yuri Gal"))
  val r15 = dblp(15, Some(2015), a("Yuri Gal"))

  val records: Vector[Rec] =
    Vector(r1, r2, r3, r4, r5, r6, r7a, r7b, r8, r9, r10, r11, r12, r13, r14, r15)

  /** A mention whose work (`dblp:conf/t/99`) is not in the work table. */
  val zed: AuthorMention =
    dblp(99, Some(2015), a("Zed Orphan")).mentions.head
  val unknownMention: String = AuthorMentionId.derive(SourceType.Dblp, "conf/t/unknown", 0)

  // Named mentions.
  val alice: Vector[String] = Vector(
    r1.mention(0),
    r2.mention(0),
    r3.mention(0),
    r7a.mention(0),
    r7b.mention(0),
    r13.mention(0),
    r13.mention(1)
  )
  val bob: Vector[String]    = Vector(r1.mention(1), r2.mention(1), r7a.mention(1), r13.mention(2))
  val bob3: String           = r4.mention(0)
  val gina: Vector[String]   = Vector(r6.mention(0), r8.mention(0), r9.mention(0))
  val hank: Vector[String]   = Vector(r6.mention(1), r8.mention(1))
  val hank3: String          = r9.mention(1)
  val xavier: Vector[String] = Vector(r10.mention(0), r11.mention(0), r12.mention(0))

  private def decision(
      s: String,
      t: String,
      outcome: MatchOutcome,
      conf: Double,
      path: String
  ): MatchDecision =
    MatchDecision(
      RecordKind.MatchDecision.current,
      s,
      t,
      Map("policy.score" -> conf),
      Vector.empty,
      None,
      None,
      outcome,
      conf,
      Vector(s"MATCH_PATH_$path"),
      "2026-11-17T00:00:00Z",
      Provenance(
        SourceType.ScholarChain,
        SnapshotTag,
        "mc:" + StableHash.idHash("fixture", s, t),
        HadoopRunId,
        Some("er-v3"),
        None,
        RecordKind.MatchDecision.current
      )
    )

  import MatchOutcome.*
  private def chain(ms: Vector[String], conf: Double): Vector[MatchDecision] =
    ms.sliding(2).map(p => decision(p(0), p(1), Accepted, conf, "PROBABILISTIC")).toVector

  val researcherDecisions: Vector[MatchDecision] =
    chain(alice, 0.96) ++ chain(bob, 0.95) ++ chain(gina, 0.99) ++ chain(hank, 0.98) ++
      chain(xavier, 0.94) ++ Vector(
        decision(bob3, bob.head, Unresolved, 0.7, "PROBABILISTIC"),
        decision(hank3, hank.head, Unresolved, 0.7, "LLM_ADJUDICATED"),
        decision(xavier(0), xavier(2), Rejected, 0.1, "EXACT_ID"),
        decision(r14.mention(0), r15.mention(0), Conflict, 0.5, "PROBABILISTIC"),
        decision(r1.mention(2), r3.mention(1), Rejected, 0.05, "PROBABILISTIC"),
        decision(alice.head, unknownMention, Accepted, 0.99, "EXACT_ID")
      )

  val workDecisions: Vector[MatchDecision] = Vector(
    decision(r8.workId, r9.workId, Accepted, 0.97, "PROBABILISTIC"),
    decision(r14.workId, r15.workId, Conflict, 0.5, "PROBABILISTIC"),
    decision(r1.workId, r2.workId, Rejected, 0.01, "EXACT_ID")
  )

  /**
   * The DBLP title of `doi:10.1000/x7` is hostile on purpose: control characters, double quotes, a
   * format directive, template braces, and a bidi override. Job 10 must render it as inert text.
   */
  val HostileTitle: String = "Evil\u0007 \"%s\" {{x}}‮\nTitle of conf/t/7"

  /**
   * Topic links: one onto a merged work's source ID (`r8` resolves to `doi:10.1000/x9`), one onto
   * `x7`, one to an unknown topic (counted, not linked).
   */
  def topicLinks: Vector[WorkTopicLink] =
    def link(work: String, topic: String, score: Double) = WorkTopicLink(
      RecordKind.WorkTopicLink.current,
      "wt:" + StableHash.idHash("fixture-topic", work, topic),
      work,
      topic,
      Some(score),
      prov(SourceType.OpenAlex, "W7", RecordKind.WorkTopicLink.current)
    )
    Vector(
      link(r8.workId, "openalex:T1", 0.5),
      link(r7a.workId, "openalex:T1", 0.25),
      link(r7a.workId, "openalex:T999", 0.1)
    )

  private def workRecord(r: Rec): WorkRecord =
    val title = if r eq r7a then HostileTitle else s"Title of ${r.recordId}"
    val w0    = WorkRecord(
      RecordKind.Work.current,
      r.workId,
      r.source,
      r.recordId,
      title,
      title.toLowerCase,
      r.year,
      r.venueId,
      r.doi,
      None,
      r.mentions,
      None,
      prov(r.source, r.recordId, RecordKind.Work.current)
    )
    w0.copy(provenance = w0.provenance.copy(contentHash = Some(WorkContentHash.compute(w0))))

  private def paper(m: AuthorMention, r: Rec): AuthorPaperRecord =
    AuthorPaperRecord(
      RecordKind.AuthorPaper.current,
      m.mentionId,
      m.workId,
      m.position,
      r.authors.size,
      r.year,
      prov(r.source, r.recordId, RecordKind.AuthorPaper.current)
    )

  private def pairs(r: Rec): Vector[MentionPairCandidate] =
    val ms = r.mentions
    for
      i <- ms.indices.toVector
      j <- ms.indices.toVector if i < j
    yield
      val (x, y) = if ms(i).mentionId < ms(j).mentionId then (ms(i), ms(j)) else (ms(j), ms(i))
      MentionPairCandidate(
        RecordKind.MentionPairCandidate.current,
        x.mentionId,
        y.mentionId,
        x.position,
        y.position,
        r.workId,
        r.year,
        r.authors.size,
        prov(r.source, r.recordId, RecordKind.MentionPairCandidate.current)
      )

  private def write(dir: JPath, lines: Seq[String]): Unit =
    Files.createDirectories(dir.getParent)
    Files.writeString(dir, lines.mkString("", "\n", "\n"), StandardCharsets.UTF_8)

  /** Write the fixture below `root`; returns `(hadoopRunRoot, decisionRoot)`. */
  def writeTo(root: JPath): (JPath, JPath) =
    val hadoop    = root.resolve(s"hadoop/run_id=$HadoopRunId/dataset_snapshot=$SnapshotTag")
    val decisions = root.resolve("decisions")
    val exportDir = hadoop.resolve("j07-export")
    def bySource[A](table: String, rows: Seq[(SourceType, A)])(enc: A => String): Unit =
      rows.groupBy(_._1).foreach { (src, rs) =>
        write(exportDir.resolve(s"$table/source=${src.wire}/part-r-00000"), rs.map(x => enc(x._2)))
      }
    val mentions =
      records.flatMap(r => r.mentions.map(m => r.source -> m)) :+ (SourceType.Dblp -> zed)
    bySource("author-mentions", mentions)(Json.encode(_))
    val papers = records.flatMap(r => r.mentions.map(m => r.source -> paper(m, r))) ++ Vector(
      SourceType.Dblp -> paper(zed, dblp(99, Some(2015), a("Zed Orphan"))),
      SourceType.Dblp -> paper(zed.copy(mentionId = unknownMention), r5).copy(workId = r5.workId)
    )
    bySource("author-papers", papers)(Json.encode(_))
    val unknownPair = MentionPairCandidate(
      RecordKind.MentionPairCandidate.current,
      if unknownMention < r5.mention(0) then unknownMention else r5.mention(0),
      if unknownMention < r5.mention(0) then r5.mention(0) else unknownMention,
      0,
      1,
      r5.workId,
      r5.year,
      2,
      prov(SourceType.Dblp, r5.recordId, RecordKind.MentionPairCandidate.current)
    )
    bySource(
      "mention-pair-candidates",
      records.flatMap(r => pairs(r).map(r.source -> _)) :+ (SourceType.Dblp -> unknownPair)
    )(Json.encode(_))
    bySource("works", records.map(r => r.source -> workRecord(r)))(Json.encode(_))
    // Two source records describe the same venue; the smaller (dataset, record) wins.
    val venue = (rec: String) =>
      Venue(
        RecordKind.Venue.current,
        "dblp-venue:conf/t",
        s"Venue T via $rec",
        Some("conference"),
        prov(SourceType.Dblp, rec, RecordKind.Venue.current)
      )
    bySource(
      "venues",
      Seq(SourceType.Dblp -> venue("conf/t/2"), SourceType.Dblp -> venue("conf/t/1"))
    )(Json.encode(_))
    bySource(
      "institutions",
      Seq(
        SourceType.OpenAlex -> Institution(
          RecordKind.Institution.current,
          "openalex:I1",
          "Inst One",
          Some("US"),
          prov(SourceType.OpenAlex, "W7", RecordKind.Institution.current)
        )
      )
    )(Json.encode(_))
    bySource(
      "topics",
      Seq(
        SourceType.OpenAlex -> Topic(
          RecordKind.Topic.current,
          "openalex:T1",
          "Topic One",
          prov(SourceType.OpenAlex, "W7", RecordKind.Topic.current)
        )
      )
    )(Json.encode(_))
    bySource("work-topic-links", topicLinks.map(SourceType.OpenAlex -> _))(Json.encode(_))
    Files.writeString(
      hadoop.resolve("_run-manifest.json"),
      ujson.write(ujson.Obj("runId" -> HadoopRunId, "datasetSnapshot" -> SnapshotTag)),
      StandardCharsets.UTF_8
    )
    write(
      decisions.resolve("researcher-decisions/part-00000.jsonl"),
      researcherDecisions.map(Json.encode(_))
    )
    write(decisions.resolve("work-decisions/part-00000.jsonl"), workDecisions.map(Json.encode(_)))
    Files.writeString(
      decisions.resolve("_decision-manifest.json"),
      ujson.write(
        ujson.Obj("policyVersion" -> "er-v3", "input" -> ujson.Obj("runId" -> HadoopRunId))
      ),
      StandardCharsets.UTF_8
    )
    (hadoop, decisions)

  /** A spec over the fixture with three windows (see `PipelineSuite`). */
  def spec(hadoop: JPath, decisions: JPath, out: JPath, nonce: String = "fixture-1"): RunSpec =
    RunSpec(
      specVersion = RunSpec.SpecVersion,
      jobName = "scholarchain-spark-graph",
      nonce = nonce,
      hadoopRunRoot = hadoop.toString,
      decisionRoot = decisions.toString,
      outputRoot = out.resolve("out").toString,
      checkpointDir = out.resolve("ckpt").toString,
      graphPolicyVersion = "graph-v1",
      windows = Vector(
        WindowSpec("all-years", 1900, 2100),
        WindowSpec("w2010-2014", 2010, 2014),
        WindowSpec("w2015-2020", 2015, 2020)
      ),
      shufflePartitions = 2,
      outputPartitions = 2,
      adaptiveExecution = false,
      clusterMaxIterations = 30,
      componentMaxIterations = 30,
      checkpointInterval = 2,
      representativeWorkIdCap = 3,
      maximumTeamWorkIdCap = 5,
      validationSampleSize = 100,
      violationPolicy = "ISOLATE",
      overwrite = false,
      paths = PathSpec(
        maxDepth = 4,
        frontierCap = 100L,
        selectionWindow = "all-years",
        configuredPairs = Vector(BenchmarkPair("openalex:A2", AliceOrcid)),
        sampledPairs = 1,
        crossComponentPairs = 1,
        sameResearcherPairs = 1,
        seed = 7L,
        estimatorSourcesPerComponent = 10,
        estimatorMinComponentSize = 3,
        estimatorMaxComponents = 1,
        estimatorMaxDepth = 10
      ),
      // The semi-synchronous schedule reaches a fixed point (threshold 0); the cap is a safety
      // bound. Its behaviour is tested in GraphAlgorithmsSuite.
      communities = CommunitySpec(maxIterations = 20, minChangeFraction = 0.0, seed = 7L),
      corenessMaxIterations = 20,
      listenerDrainTimeoutMs = 5000,
      // One yearly snapshot: year-2019 holds only doi:10.1000/x9 (Gina, Hank, Hank3).
      temporal = TemporalSpec("all-years", 2019, 2019),
      summaries = SummarySpec(
        windows = Vector("all-years"),
        researcherProfileLimit = 10,
        communityLimit = 5,
        pathLimit = 5,
        workLimit = 3,
        topicLimit = 5,
        listLimit = 2,
        titleMaxCodePoints = 60,
        nameMaxCodePoints = 40,
        maxTextCodePoints = 2000
      )
    )
