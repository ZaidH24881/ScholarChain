package scholarchain.storage

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scholarchain.core.*
import scholarchain.storage.local.LocalErDecisions
import Fixtures.*

/**
 * Identity-resolution evidence (work order 03, G1): the ER decision output is verified against the
 * Spark run manifest before it is loaded, and the decisions are read by source key, by identifier
 * on either side, and by canonical researcher.
 */
class IdentitySuite extends munit.FunSuite:
  private val dir = FunFixture[Path](
    _ => Files.createTempDirectory("scholarchain-identity-test"),
    p =>
      val s = Files.walk(p)
      try s.iterator.asScala.toVector.reverse.foreach(Files.deleteIfExists)
      finally s.close()
  )

  private def ok[A](e: Either[StorageError, A]): A = e.fold(x => fail(x.message), identity)

  private def mention(i: Int): String = AuthorMentionId.derive(SourceType.Dblp, s"rec-$i", 0)

  private val List(ma, mb, mc, md, me) = (1 to 5).map(mention).sorted.toList

  private def decision(src: String, tgt: String, outcome: MatchOutcome, c: Double, id: String) =
    Decision.copy(
      sourceId = src,
      targetId = tgt,
      decision = outcome,
      confidence = c,
      provenance = Decision.provenance.copy(sourceRecordId = id)
    )

  private val D1 = decision(ma, mb, MatchOutcome.Accepted, 0.98, "mc:1")
  private val D2 = decision(mc, ma, MatchOutcome.Rejected, 0.10, "mc:2")
  private val D3 = decision(md, me, MatchOutcome.Unresolved, 0.0, "mc:3")

  private val Researcher = CanonicalResearcher(
    RecordKind.CanonicalResearcher.current,
    R1,
    "Ada Lovelace",
    "ada lovelace",
    Vector(R1, "orcid:0000-0002-1825-0097"),
    Vector(mb, ma),
    Vector.empty,
    prov(RecordKind.CanonicalResearcher.current, "canonical/1", RunB)
  )

  private def hex(b: Array[Byte]): String = StableHash.sha256Hex(b)

  private def write(p: Path, s: String): Array[Byte] =
    Files.createDirectories(p.getParent)
    val b = s.getBytes(StandardCharsets.UTF_8)
    Files.write(p, b)
    b

  /** An ER directory and a Spark run root whose run manifest consumed it; returns the run ID. */
  private def layout(root: Path, decisions: Vector[MatchDecision]): (Path, Path, String) =
    val er    = root.resolve("er")
    val run   = root.resolve("run")
    val mHash = hex(write(er.resolve("_decision-manifest.json"), """{"policyVersion":"er-v3"}"""))
    val lines = decisions.map(Json.encode(_) + "\n").mkString
    val dHash = hex(write(er.resolve("researcher-decisions/part-00000.jsonl"), lines))
    write(er.resolve("researcher-decisions/_SUCCESS"), "")
    val inputs = Vector(
      s"decisions:_decision-manifest.json#sha256=$mHash",
      s"decisions:researcher-decisions/part-00000.jsonl#sha256=$dHash",
      "hadoop:_run-manifest.json#sha256=" + "0" * 64
    )
    val rm = runManifest.copy(inputs = inputs)
    val js = ujson.Obj("runId" -> RunId.derive(rm), "manifest" -> ujson.read(Json.encode(rm)))
    write(run.resolve("_run-manifest.json"), ujson.write(js))
    (run, er, RunId.derive(rm))

  private def cache(time: FakeTime = FakeTime(0)) =
    EntityLinkCache(store(), names, dynamo(), time, retrier(time), Some(byTargetIndex))

  private def mismatch[A](e: Either[StorageError, A]): Unit =
    assert(e.left.exists(_.isInstanceOf[StorageError.ErOutputMismatch]), e.toString)

  dir.test("the ER output is loaded only when the Spark run consumed exactly its files") { root =>
    val (run, er, runId) = layout(root, Vector(D1, D2, D3))
    val c                = cache()
    val rep              = ok(LocalErDecisions.load(run, er, runId, c))
    assertEquals(
      (rep.policyVersion, rep.linesRead, rep.written, rep.unchanged),
      ("er-v3", 3L, 3L, 0L)
    )
    assertEquals(rep.byOutcome, Map("ACCEPTED" -> 1L, "REJECTED" -> 1L, "UNRESOLVED" -> 1L))
    assertEquals(rep.files.map(_.relativePath), Vector("researcher-decisions/part-00000.jsonl"))
    // a replay writes nothing
    assertEquals(ok(LocalErDecisions.load(run, er, runId, c)).unchanged, 3L)

    // another run's ID, a changed decision file, an extra file, a changed decision manifest
    mismatch(LocalErDecisions.verify(run, er, RunB))
    val part = er.resolve("researcher-decisions/part-00000.jsonl")
    val orig = Files.readAllBytes(part)
    write(part, Json.encode(D1) + "\n")
    mismatch(LocalErDecisions.load(run, er, runId, cache()))
    Files.write(part, orig)
    write(er.resolve("researcher-decisions/part-00001.jsonl"), Json.encode(D1) + "\n")
    mismatch(LocalErDecisions.verify(run, er, runId))
    Files.delete(er.resolve("researcher-decisions/part-00001.jsonl"))
    write(er.resolve("_decision-manifest.json"), """{"policyVersion":"er-v4"}""")
    mismatch(LocalErDecisions.verify(run, er, runId))
    Files.delete(run.resolve("_run-manifest.json"))
    mismatch(LocalErDecisions.verify(run, er, runId))
  }

  dir.test("decisions by source key, by identifier on either side, and by researcher ID") { root =>
    val (run, er, runId) = layout(root, Vector(D1, D2, D3))
    val c                = cache()
    ok(LocalErDecisions.load(run, er, runId, c))
    val settings = IdentitySettings(maxMentionsPerResearcher = 5, maxDecisionsPerCall = 5)
    val members  = ok(CanonicalResearchers.of(Vector(Researcher), RunB))
    val reads    = IdentityReads(c, Some(members), "er-v3", settings)

    assertEquals(ok(reads.bySourceKey(ma, 5)), Vector(D1))
    // ma is the target of D2: only the by-target index finds it
    assertEquals(ok(c.lookupByTarget(ma, "er-v3", 5)), Vector(D2))
    val both = Vector(D1, D2).sortBy(d => (d.sourceId, d.targetId))
    assertEquals(ok(reads.byIdentifier(ma, 5)), both)

    val ev = ok(reads.forResearcher(R1, 5)).get
    assertEquals(ev.decisions.toSet, Set(D1, D2))
    assertEquals(
      ev.decisions.map(d => (d.decision, d.confidence, d.provenance.policyVersion)).toSet,
      Set(
        (MatchOutcome.Accepted, 0.98, Some("er-v3")),
        (MatchOutcome.Rejected, 0.10, Some("er-v3"))
      )
    )
    assertEquals(ev.sourceIdentifiers, Vector(R1, "orcid:0000-0002-1825-0097"))
    assertEquals(ev.affiliations, Vector.empty) // the run records no institution for R1
    assertEquals((ev.mentionsExamined, ev.complete), (2, true))
    // a bound below the decisions found reports an incomplete answer
    val bounded = ok(reads.forResearcher(R1, 1))
    assertEquals(bounded.map(e => (e.decisions.size, e.complete)), Some((1, false)))
    assertEquals(ok(reads.forResearcher(R2, 5)), None)
    assert(reads.forResearcher(R1, 6).left.exists(_.isInstanceOf[StorageError.Invalid]))
    // without a membership source the read refuses rather than guess
    val bare = IdentityReads(c, None, "er-v3", settings)
    assert(bare.forResearcher(R1, 5).left.exists(_.isInstanceOf[StorageError.Unavailable]))
    // membership records of another run are refused
    assert(CanonicalResearchers.of(Vector(Researcher), RunA).isLeft)
  }
