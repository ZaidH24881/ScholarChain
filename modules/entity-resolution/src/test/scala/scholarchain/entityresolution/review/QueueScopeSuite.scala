package scholarchain.entityresolution.review

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import scholarchain.core.*
import scholarchain.core.config.AdjudicationProvider
import scholarchain.entityresolution.adjudication.*
import scholarchain.entityresolution.policy.*
import scholarchain.entityresolution.policy.PolicyFixtures.*

/**
 * `--queue` scoping of an adjudication run (rulings-17 item 3).
 *
 * Every queue here is synthetic, in the system temporary directory; no gold file is read.
 *
 * Every transport is an in-memory fake, and the environment is an injected map.
 */
class QueueScopeSuite extends munit.FunSuite:

  private val Model    = "test-model-id-v1"
  private val Env      = Map(TestKeyEnv -> "SENTINEL-not-a-key-q1")
  private val QueueSrc = "review-queue-v4.tsv"
  private val Other    = "mc:" + "0" * 64

  /** Text planted in queue cells; none of it may ever reach a request. */
  private val Planted = Vector("PLANTED-EVIDENCE", "PLANTED-STRATUM", "PLANTED-SPLIT")

  private def cfg = adjudicationCfg(AdjudicationProvider.Anthropic(TestKeyEnv), Model, 10)

  private def bandDecision(i: Int): PolicyDecision =
    val am = MatchEntityType.AuthorMention
    val c  = candidate(am, mentionId(10 + i), mentionId(100 + i), sameFullName)
    MatchPolicy
      .decideScored(c, Map.empty, Score(0.80, 0.0, Vector.empty), Cfg, Ctx)
      .fold(e => fail(e), identity)

  private def side(id: String): EvidenceSide =
    val e = Vector.empty[String]
    EvidenceSide(id, "DBLP", s"conf/x/$id", "Yi Wang", "A title", Some(2020), None, e, e, e)

  private def requestFor(d: PolicyDecision): AdjudicationRequest =
    val c = d.candidate
    val f = Map("name.surname_exact" -> 1.0)
    val s = d.score.value
    val v = Cfg.policyVersion
    AdjudicationRequest(c.candidateId, d.entityType, side(c.leftId), side(c.rightId), f, s, v)

  private def eligibleOf(ds: Vector[PolicyDecision]): AdjudicationRunner.Eligible =
    AdjudicationRunner.Eligible(ds, ds.map(d => d.candidate.candidateId -> requestFor(d)).toMap)

  private def pairIdOf(d: PolicyDecision): String =
    SplitRule.pairId(d.entityType, d.candidate.leftId, d.candidate.rightId)

  /** A full-queue row: every non-ID cell holds planted text; label and notes as given. */
  private def row(pairId: String, candId: String, label: String = "", notes: String = "") =
    val cells = Map(
      "pair_id"               -> pairId,
      "candidate_id"          -> candId,
      "split"                 -> "PLANTED-SPLIT",
      "stratum"               -> "PLANTED-STRATUM",
      ReviewQueue.LabelColumn -> label,
      ReviewQueue.NotesColumn -> notes
    )
    ReviewQueue.Columns.map(c => cells.getOrElse(c, "PLANTED-EVIDENCE"))

  /** Decisions 2 (by candidate ID) and 4 (by pair ID only), plus a row of no decision. */
  private def queueRows(ds: Vector[PolicyDecision]): Vector[Vector[String]] =
    Vector(
      row(pairIdOf(ds(1)), ds(1).candidate.candidateId),
      row(pairIdOf(ds(3)), Other),
      row("erp:unknown", "mc:unknown")
    )

  private def write(name: String, text: String): Path =
    val p = Files.createTempDirectory("er-queue-scope-").resolve(name)
    Files.write(p, text.getBytes(StandardCharsets.UTF_8))
    p

  private def scopeOf(ds: Vector[PolicyDecision]): QueueScope.Scope =
    val p = write(QueueSrc, ReviewQueue.render(queueRows(ds)))
    AdjudicationMain.readScope(Some(p)).fold(e => fail(e), _.get)

  private def after(text: String, marker: String): Vector[String] =
    val starts = marker.r.findAllMatchIn(text).map(_.end).toVector
    starts.map(i => text.substring(i).takeWhile(_ != '"'))

  private def acceptFor(c: ModelCall): String =
    ujson.write(
      ujson.Obj(
        "schemaVersion" -> AdjudicationSchema.Version,
        "candidateId"   -> after(c.user, "\"candidateId\":\"").head,
        "outcome"       -> "accept",
        "citedIds"      -> ujson.Arr.from(after(c.user, "\"id\":\"").distinct.map(ujson.Str(_)))
      )
    )

  /** Fake transport factory: captures every call and accepts with a valid reply. */
  final class Capture extends TransportFactory:
    var calls: Vector[ModelCall] = Vector.empty

    private val transport = new ModelTransport:
      def send(c: ModelCall): Either[TransportFailure, ModelReply] =
        calls :+= c
        Right(ModelReply(Vector(acceptFor(c)), Some("end_turn"), Some(TokenUsage(10, 5))))

    def anthropic(apiKey: String): ModelTransport = transport
    def bedrock(region: String): ModelTransport   = transport

  test("a synthetic queue limits the eligible set, matching by candidate ID or pair ID") {
    val ds    = Vector(1, 2, 3, 4, 5).map(bandDecision)
    val scope = scopeOf(ds)
    val keep  = Set(ds(1), ds(3)).map(_.candidate.candidateId)
    assertEquals(scope.name, s"queue:$QueueSrc")
    assertEquals(QueueScope.candidateIds(scope, ds), keep)
    val in   = AdjudicationMain.scoped(eligibleOf(ds), Some(scope))
    val line = AdjudicationRunner.dryRun(in, AdjudicationCache.Empty, cfg)
    assertEquals(in.scopeLine, s"scope=queue:$QueueSrc in_scope_eligible=2 run_eligible=5")
    assert(line.exists(_.contains(in.scopeLine + " ")), line.toString)
    assert(line.exists(l => l.contains(" eligible=2 ") && l.contains("planned_calls=2 ")))
    val whole = AdjudicationMain.scoped(eligibleOf(ds), None)
    assertEquals(whole.scopeLine, "scope=run in_scope_eligible=5")
  }

  test("a scoped execute calls only the queue's pairs, and no queue cell reaches a request") {
    val ds   = Vector(1, 2, 3, 4, 5).map(bandDecision)
    val in   = AdjudicationMain.scoped(eligibleOf(ds), Some(scopeOf(ds)))
    val f    = Capture()
    val out  = Files.createTempDirectory("er-queue-exec-").resolve("out")
    val line = AdjudicationRunner.execute(out, in, AdjudicationCache.Empty, cfg, Env.get, f)
    assert(line.exists(_.startsWith(s"ADJUDICATION ${in.scopeLine} ")), line.toString)
    assertEquals(f.calls.size, 2)
    val sent = f.calls.flatMap(c => Vector(c.system, c.user)).mkString("\n")
    val keep = Set(ds(1), ds(3)).map(_.candidate.candidateId)
    Planted.foreach(p => assert(!sent.contains(p), p))
    assert(keep.forall(sent.contains), sent)
    assert(ds.map(_.candidate.candidateId).filterNot(keep).forall(id => !sent.contains(id)))
  }

  private def refused(name: String, text: String): String =
    AdjudicationMain.readScope(Some(write(name, text))) match
      case Left(e)  => e
      case Right(s) => fail(s"accepted: $s")

  test("a queue with any label or note is refused, and the cell text is never echoed") {
    val d   = bandDecision(1)
    val pid = pairIdOf(d)
    val cid = d.candidate.candidateId
    val bad = Vector(
      row(pid, cid, label = "LABEL-SENTINEL-same"),
      row(pid, cid, notes = "NOTES-SENTINEL"),
      row(pid, cid, label = " ")
    )
    bad.foreach { r =>
      val e = refused(QueueSrc, ReviewQueue.render(Vector(r)))
      assert(e.contains("non-empty label or notes cell"), e)
      assert(!e.contains("SENTINEL"), e)
    }
  }

  test("labels never reach a request: a labelled queue stops the run before any call") {
    val ds  = Vector(1, 2).map(bandDecision)
    val pid = pairIdOf(ds(0))
    val cid = ds(0).candidate.candidateId
    val p   = write(QueueSrc, ReviewQueue.render(Vector(row(pid, cid, "LABEL-S", "NOTES-S"))))
    val f   = Capture()
    val out = Files.createTempDirectory("er-queue-lab-").resolve("out")
    val res = AdjudicationMain.readScope(Some(p)).flatMap { s =>
      val in = AdjudicationMain.scoped(eligibleOf(ds), s)
      AdjudicationRunner.execute(out, in, AdjudicationCache.Empty, cfg, Env.get, f)
    }
    assert(res.isLeft, res.toString)
    assertEquals((f.calls.size, Files.exists(out)), (0, false))
  }

  test("a labelling copy, a joined-file name, or another header is refused") {
    val d    = bandDecision(1)
    val r    = row(pairIdOf(d), d.candidate.candidateId)
    val good = ReviewQueue.render(Vector(r))
    val copy = ReviewQueue.renderLabeling(Vector(r))
    assert(refused(QueueSrc, copy).contains("full review queue header"))
    val names = Vector("q-v4.labeling.tsv", "q-v4.LABELLED.tsv", "joined-v4.tsv")
    names.foreach(n => assert(refused(n, good).contains("looks like a labelling copy"), n))
    val dropped = good.replaceFirst("\tnotes\n", "\n")
    assert(refused(QueueSrc, dropped).contains("full review queue header"))
    assert(refused(QueueSrc, "pair_id\tcandidate_id\n").contains("full review queue header"))
  }

  test("ragged, empty, duplicate, and malformed queues are refused") {
    val ds   = Vector(1, 2).map(bandDecision)
    val c0   = ds(0).candidate.candidateId
    val r0   = row(pairIdOf(ds(0)), c0)
    val head = ReviewQueue.Columns.mkString("\t")
    assert(refused(QueueSrc, "").contains("empty"))
    assert(refused(QueueSrc, head + "\n").contains("no rows"))
    val ragged = head + "\n" + r0.drop(1).mkString("\t") + "\n"
    assert(refused(QueueSrc, ragged).contains("wrong cell count"))
    val dupPair = Vector(r0, row(pairIdOf(ds(0)), ds(1).candidate.candidateId))
    assert(refused(QueueSrc, ReviewQueue.render(dupPair)).contains("duplicate pair_id"))
    val dupCand = Vector(r0, row(pairIdOf(ds(1)), c0))
    assert(refused(QueueSrc, ReviewQueue.render(dupCand)).contains("duplicate candidate_id"))
    val bad = ReviewQueue.render(Vector(row("not-a-pair", c0)))
    assert(refused(QueueSrc, bad).contains("malformed"))
    val missing = Paths.get(System.getProperty("java.io.tmpdir"), "er-no-such-queue-x.tsv")
    assert(AdjudicationMain.readScope(Some(missing)).left.exists(_.contains("does not exist")))
  }

  test("the queue scope source refers to no join, gold, or metrics code") {
    val rel   = "src/main/scala/scholarchain/entityresolution/review/QueueScope.scala"
    val paths = Vector(Paths.get("modules/entity-resolution").resolve(rel), Paths.get(rel))
    val file  = paths.find(Files.isRegularFile(_)).getOrElse(fail(s"cannot find $rel"))
    val text  = Files.readString(file)
    val bad   = Vector("LabelJoin", "GoldSet", "GoldLabel", "LabeledPair", "Evaluation", "gold/")
    assertEquals(bad.filter(text.contains), Vector.empty)
  }
