package scholarchain.entityresolution.review.decisions

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*
import scholarchain.core.*
import scholarchain.core.config.EntityResolutionConfig
import scholarchain.entityresolution.{ResearcherFeatures as R, WorkFeatures as W}
import scholarchain.entityresolution.adjudication.{Adjudication, AdjudicationPrompt}
import scholarchain.entityresolution.evaluation.{AdjudicationExpectation, AdjudicationReuse}
import scholarchain.entityresolution.policy.{
  DecisionContext,
  MatchPath,
  MatchPolicy,
  PolicyFixtures
}
import scholarchain.entityresolution.review.{AdjudicationMain, ExportReader, ReviewQueueMain}
import scholarchain.entityresolution.review.RunRootFixture

/**
 * SYNTHETIC FIXTURE CANDIDATES AND ADJUDICATION DECISIONS.
 *
 * Every candidate's features and every adjudication decision here are invented to exercise the
 * slice-wide decision export. None is a human label or a real model reply. The run root is written
 * to the system temporary directory and removed after each test.
 */
class DecisionExportSuite extends munit.FunSuite:

  import MatchOutcome.*
  import MatchPath.*

  private def ok[A](e: Either[String, A]): A = e.fold(x => fail(x), identity)

  // A band that covers every usable score, so every probabilistic pair is LLM-eligible. The exact
  // and evidence rules still decide first.
  private val Wide = EntityResolutionConfig("er-v3", 0.999999, 0.0, 0.000001, 0.999999, 0, None)

  private val RunId   = RunRootFixture.RunIdV
  private val Model   = "model-synthetic-1"
  private val From    = "er-v2"
  private val Scope   = "scope:synthetic"
  private val Prompt  = AdjudicationPrompt.V2.version
  private val Expect  = AdjudicationExpectation(Scope, Model, From, Prompt)
  private val At      = DecisionExport.DefaultDecidedAt
  private val works   = RunRootFixture.fixtureWorks
  private val mention = works.flatMap(_.authors).map(_.mentionId)

  private def researcher(a: Int, b: Int, f: Map[String, Double]): MatchCandidate =
    PolicyFixtures.candidate(MatchEntityType.AuthorMention, mention(a), mention(b), f)

  private def workPair(a: Int, b: Int, f: Map[String, Double]): MatchCandidate =
    PolicyFixtures.candidate(MatchEntityType.Work, works(a).workId, works(b).workId, f)

  // Usable name evidence of moderate strength: under `Wide` the score falls in the LLM band.
  private val named = PolicyFixtures.researcherFeatures(
    R.NamesPresent      -> 1.0,
    R.SurnameExact      -> 1.0,
    R.FirstInitialMatch -> 1.0
  )

  // One candidate per case; the names are used in the assertions.
  private val exactAccept =
    researcher(
      0,
      2,
      PolicyFixtures.researcherFeatures(R.NamesPresent -> 1.0, R.SharedResearcherIds -> 1.0)
    )
  private val conflict = researcher(
    0,
    4,
    PolicyFixtures.researcherFeatures(
      R.NamesPresent        -> 1.0,
      R.SharedResearcherIds -> 1.0,
      R.OrcidConflict       -> 1.0
    )
  )
  private val exactReject =
    researcher(
      1,
      3,
      PolicyFixtures.researcherFeatures(R.NamesPresent -> 1.0, R.OrcidConflict -> 1.0)
    )
  private val noEvidence = researcher(1, 5, PolicyFixtures.researcherFeatures())
  private val llmAccept  = researcher(2, 4, named)
  private val llmReject  = researcher(3, 5, named)
  private val llmAbstain = researcher(4, 6, named)
  private val llmNone    = researcher(6, 7, named)
  private val workExact  = workPair(0, 1, PolicyFixtures.workFeatures(W.DoiEqual -> 1.0))
  private val workAbsent = workPair(2, 3, PolicyFixtures.workFeatures())

  private val researchers =
    Vector(
      exactAccept,
      conflict,
      exactReject,
      noEvidence,
      llmAccept,
      llmReject,
      llmAbstain,
      llmNone
    )
  private val workCands = Vector(workExact, workAbsent)

  private def writeLines(file: Path, lines: Vector[String]): Unit =
    Files.createDirectories(file.getParent)
    Files.write(file, (lines.mkString("\n") + "\n").getBytes(StandardCharsets.UTF_8))

  /** A run root; `split` writes the researcher candidates reversed over two part files. */
  private def runRoot(split: Boolean = false): Path =
    val root = Files.createTempDirectory("er-decision-export-")
    Files.write(
      root.resolve("_run-manifest.json"),
      s"""{"runId":"$RunId","manifestRunId":"$RunId","runLabel":"fixture","datasetSnapshot":"snap","hadoop.record-policy-version":"hadoop-v1"}"""
        .getBytes(StandardCharsets.UTF_8)
    )
    val exp = root.resolve("j07-export")
    writeLines(exp.resolve("works/source=DBLP/part-r-00000"), works.map(Json.encode(_)))
    val rdir = exp.resolve("match-candidates/entity_type=AUTHOR_MENTION")
    val rs   = researchers.map(Json.encode(_))
    if split then
      val rev = rs.reverse
      writeLines(rdir.resolve("part-r-00000"), rev.take(3))
      writeLines(rdir.resolve("part-r-00001"), rev.drop(3))
    else writeLines(rdir.resolve("part-r-00000"), rs)
    writeLines(
      exp.resolve("match-candidates/entity_type=WORK/part-r-00000"),
      workCands.map(Json.encode(_))
    )
    root

  private val Ctx = DecisionContext(RunId, At)

  /** The reuse hash of `c`, computed as the evaluation's reuse targets compute it. */
  private def reuseHashOf(root: Path, c: MatchCandidate): String =
    val inputs = ok(ReviewQueueMain.loadInputs(ExportReader(root)))
    val d      = ok(MatchPolicy.decide(c, ReviewQueueMain.supplementary(c, inputs), Wide, Ctx))
    assert(Adjudication.eligible(d), s"${c.candidateId} must be LLM-eligible")
    val req = ok(AdjudicationMain.requestOf(d, c, inputs, Wide)).get
    AdjudicationReuse.reuseHash(AdjudicationPrompt.V2, req, From)

  private def v2(
      c: MatchCandidate,
      outcome: MatchOutcome,
      last: String,
      hash: String
  ): MatchDecision =
    MatchDecision(
      "match-decision-v1",
      c.leftId,
      c.rightId,
      Map.empty,
      Vector.empty,
      Some(Model),
      Some(Prompt),
      outcome,
      0.5,
      Vector(LlmAdjudicated.reasonCode, "SCORE_BAND_LLM", "LLM_BAND_PENDING", last),
      "2026-11-15T00:00:00Z",
      Provenance(
        SourceType.ScholarChain,
        "synthetic-snapshot",
        c.candidateId,
        "run-00000000000000000000000000000000",
        Some(From),
        Some(hash),
        "match-decision-v1"
      )
    )

  private val Summary = ujson.Obj(
    "modelId"       -> Model,
    "promptVersion" -> Prompt,
    "policyVersion" -> From,
    "scope"         -> Scope
  )

  /** Accept for `llmAccept`, reject for `llmReject`, abstain for `llmAbstain`, and one ignored. */
  private def source(
      root: Path,
      dir: Path,
      wrongHash: Boolean = false
  ): DecisionExport.AdjudicationSource =
    import Adjudication.Reasons
    val acceptHash = if wrongHash then "sha256:other-evidence" else reuseHashOf(root, llmAccept)
    val ds         = Vector(
      v2(llmAccept, Accepted, Reasons.Accepted, acceptHash),
      v2(llmReject, Rejected, Reasons.Rejected, reuseHashOf(root, llmReject)),
      v2(llmAbstain, Unresolved, Reasons.Abstained, reuseHashOf(root, llmAbstain)),
      // Not eligible under the configured policy (exact-ID accept): counted and ignored.
      v2(exactAccept, Rejected, Reasons.Rejected, "sha256:ignored")
    )
    val decisions = dir.resolve("adjudication-decisions.jsonl")
    val summary   = dir.resolve("adjudication-summary.json")
    writeLines(decisions, ds.map(Json.encode(_)))
    Files.write(summary, ujson.write(Summary).getBytes(StandardCharsets.UTF_8))
    DecisionExport.AdjudicationSource(decisions, summary, Expect)

  private def withRoots[A](split: Boolean = false)(f: (Path, Path) => A): A =
    val root = runRoot(split)
    val dir  = Files.createTempDirectory("er-decision-export-out-")
    try f(root, dir)
    finally
      RunRootFixture.deleteTree(root)
      RunRootFixture.deleteTree(dir)

  private def built(root: Path, src: Option[DecisionExport.AdjudicationSource]) =
    ok(DecisionExport.build(root, Wide, At, src))

  private def decoded(b: DecisionExport.Built): Map[String, MatchDecision] =
    b.rows.map { r =>
      r.candidateId -> ok(Json.decode[MatchDecision](new String(r.json, StandardCharsets.UTF_8)))
    }.toMap

  private def outcomeAndPath(d: MatchDecision): (MatchOutcome, Option[MatchPath]) =
    (d.decision, MatchPath.fromReasonCodes(d.reasonCodes))

  test("every outcome and path; reused verdicts applied; a no-decision LLM pair stays UNRESOLVED") {
    withRoots() { (root, dir) =>
      val src                   = source(root, dir)
      val b                     = built(root, Some(src))
      val ds                    = decoded(b)
      def at(c: MatchCandidate) = outcomeAndPath(ds(c.candidateId))

      assertEquals(at(exactAccept), (Accepted, Some(ExactId)))
      assertEquals(at(conflict), (Conflict, Some(ExactId)))
      assertEquals(at(exactReject), (Rejected, Some(ExactId)))
      assertEquals(at(noEvidence), (Unresolved, Some(Probabilistic)))
      assertEquals(at(llmAccept), (Accepted, Some(LlmAdjudicated)))
      assertEquals(at(llmReject), (Rejected, Some(LlmAdjudicated)))
      assertEquals(at(llmAbstain), (Unresolved, Some(LlmAdjudicated)))
      assertEquals(at(llmNone), (Unresolved, Some(Probabilistic)))
      assertEquals(at(workExact), (Accepted, Some(ExactId)))
      assertEquals(at(workAbsent), (Unresolved, Some(Probabilistic)))

      // The match path is the first reason code of every decision.
      ds.values.foreach(d =>
        assert(d.reasonCodes.head.startsWith(MatchPath.ReasonPrefix), d.toString)
      )

      // The pair without a reusable decision: unresolved, pending, flagged, no model or hash.
      val none = ds(llmNone.candidateId)
      assert(none.reasonCodes.contains(MatchPolicy.Rules.LlmBandPending), none.reasonCodes.toString)
      assert(none.reasonCodes.contains(DecisionExport.Reasons.NoReusableDecision))
      assertEquals(
        (none.modelVersion, none.promptVersion, none.provenance.contentHash),
        (None, None, None)
      )
      assertEquals(none.confidence, 0.0)

      // The reused decision: model, prompt, input hash, source policy and file hash recorded.
      val acc     = ds(llmAccept.candidateId)
      val fileSha = StableHash.contentHash(Files.readAllBytes(src.decisions))
      assertEquals(acc.modelVersion, Some(Model))
      assertEquals(acc.promptVersion, Some(Prompt))
      assertEquals(acc.provenance.contentHash, Some(reuseHashOf(root, llmAccept)))
      assert(acc.reasonCodes.contains(Adjudication.Reasons.Accepted))
      assert(acc.reasonCodes.contains(s"LLM_REUSED_FROM_POLICY:$From"), acc.reasonCodes.toString)
      assert(acc.reasonCodes.contains(s"ADJUDICATION_SOURCE:$fileSha"), acc.reasonCodes.toString)
      assertEquals(acc.reasonCodes.count(_.startsWith(MatchPath.ReasonPrefix)), 1)
      // IDs are the candidate's; confidence follows the adjudicator mapping.
      assertEquals((acc.sourceId, acc.targetId), (llmAccept.leftId, llmAccept.rightId))
      val score = acc.features(MatchPolicy.ScoreFeature)
      assertEqualsDouble(acc.confidence, score, 1e-12)
      assertEqualsDouble(ds(llmReject.candidateId).confidence, 1.0 - score, 1e-12)
      assertEquals(ds(llmAbstain.candidateId).confidence, 0.0)
      assert(ds(llmAbstain.candidateId).reasonCodes.contains(Adjudication.Reasons.Abstained))

      // The ignored decision for an ineligible pair changes nothing.
      val ea = ds(exactAccept.candidateId)
      assertEquals((ea.modelVersion, ea.provenance.contentHash), (None, None))

      // Provenance of every decision: input run, candidate snapshot, er-v3, candidate ID.
      ds.foreach { (id, d) =>
        assertEquals(d.provenance.runId, RunId)
        assertEquals(d.provenance.policyVersion, Some("er-v3"))
        assertEquals(d.provenance.sourceRecordId, id)
        assertEquals(d.provenance.snapshot, "crossref-2026-11-12_dblp-2026-11-01")
        assertEquals(d.decidedAt, At)
        assert(Validation.validate(d).isRight, d.toString)
      }

      val c = b.reuse.get.counts
      assertEquals(
        (c.reused, c.accept, c.reject, c.abstain, c.noDecision, c.ineligibleIgnored),
        (3, 1, 1, 1, 1, 1)
      )
      assertEquals((c.evidenceMismatch, c.keyMismatch, c.failed), (0, 0, 0))
    }
  }

  test("a decision whose evidence hash differs is not reused and the pair stays UNRESOLVED") {
    withRoots() { (root, dir) =>
      val b  = built(root, Some(source(root, dir, wrongHash = true)))
      val ds = decoded(b)
      assertEquals(outcomeAndPath(ds(llmAccept.candidateId)), (Unresolved, Some(Probabilistic)))
      assert(
        ds(llmAccept.candidateId).reasonCodes.contains(DecisionExport.Reasons.NoReusableDecision)
      )
      assertEquals(b.reuse.get.counts.evidenceMismatch, 1)
      assertEquals(b.reuse.get.counts.reused, 2)
    }
  }

  test("without an adjudication source every eligible pair stays UNRESOLVED with LLM_DISABLED") {
    withRoots() { (root, _) =>
      val b  = built(root, None)
      val ds = decoded(b)
      Vector(llmAccept, llmReject, llmAbstain, llmNone).foreach { c =>
        val d = ds(c.candidateId)
        assertEquals(outcomeAndPath(d), (Unresolved, Some(Probabilistic)), c.candidateId)
        assert(d.reasonCodes.contains(Adjudication.Reasons.Disabled), d.reasonCodes.toString)
      }
      assertEquals(b.reuse, None)
      assertEquals(b.rows.count(_.eligible), 4)
    }
  }

  test("a source whose summary names another policy is refused") {
    withRoots() { (root, dir) =>
      val src = source(root, dir)
      val bad = src.copy(expected = Expect.copy(policyVersion = "er-v3"))
      val r   = DecisionExport.build(root, Wide, At, Some(bad))
      assert(r.left.exists(_.contains("policyVersion")), r.toString)
    }
  }

  private def files(dir: Path): Vector[(String, Vector[Byte])] =
    val s = Files.walk(dir)
    try
      s.iterator()
        .asScala
        .filter(Files.isRegularFile(_))
        .map(p => dir.relativize(p).toString -> Files.readAllBytes(p).toVector)
        .toVector
        .sortBy(_._1)
    finally s.close()

  private def exportTo(root: Path, out: Path, src: Option[DecisionExport.AdjudicationSource]) =
    val b = built(root, src)
    (b, DecisionExport.write(out, b, Wide, "fixture-run-root", At))

  test("sorted by candidate ID, independent of input order, byte-identical on re-run") {
    withRoots() { (root, dir) =>
      val src = source(root, dir)
      val o1  = dir.resolve("out1")
      val o2  = dir.resolve("out2")
      exportTo(root, o1, Some(src))
      exportTo(root, o2, Some(src))
      val f1 = files(o1)
      assertEquals(
        f1.map(_._1),
        Vector(
          "_decision-manifest.json",
          "_decision-summary.json",
          "researcher-decisions/part-00000.jsonl",
          "work-decisions/part-00000.jsonl"
        )
      )
      assertEquals(f1, files(o2))

      val text = Files.readString(o1.resolve("researcher-decisions/part-00000.jsonl"))
      val ids  = text
        .split("\n")
        .toVector
        .map(l => ok(Json.decode[MatchDecision](l)).provenance.sourceRecordId)
      assertEquals(ids, researchers.map(_.candidateId).sorted)
      assert(ids != researchers.map(_.candidateId), "fixture order must differ from sorted order")

      // The same candidates in another file layout and order give the same decision files.
      withRoots(split = true) { (root2, dir2) =>
        val o3 = dir2.resolve("out")
        exportTo(root2, o3, Some(source(root2, dir2)))
        def decisionsOnly(fs: Vector[(String, Vector[Byte])]) = fs.filterNot(_._1.startsWith("_"))
        assertEquals(decisionsOnly(files(o3)), decisionsOnly(f1))
      }
    }
  }

  test("the manifest records input, adjudication source, and output hashes; the summary counts") {
    withRoots() { (root, dir) =>
      val src          = source(root, dir)
      val out          = dir.resolve("out")
      val (b, _)       = exportTo(root, out, Some(src))
      val m            = ujson.read(Files.readAllBytes(out.resolve(DecisionExport.ManifestFile)))
      def sha(p: Path) = StableHash.contentHash(Files.readAllBytes(p))

      assertEquals(m("policyVersion").str, "er-v3")
      assertEquals(m("input")("runId").str, RunId)
      assertEquals(m("input")("runRoot").str, "fixture-run-root")
      assertEquals(m("input")("runManifestSha256").str, sha(root.resolve("_run-manifest.json")))
      val inFiles = m("input")("files").arr.map(f => f("path").str -> f("sha256").str).toVector
      assertEquals(
        inFiles.map(_._1),
        Vector(
          "_run-manifest.json",
          "j07-export/match-candidates/entity_type=AUTHOR_MENTION/part-r-00000",
          "j07-export/match-candidates/entity_type=WORK/part-r-00000",
          "j07-export/works/source=DBLP/part-r-00000"
        )
      )
      inFiles.foreach((p, h) => assertEquals(h, sha(root.resolve(p)), p))

      val adj = m("adjudication")
      assertEquals(adj("decisionsSha256").str, sha(src.decisions))
      assertEquals(adj("summarySha256").str, sha(src.summary))
      assertEquals(adj("decisionsPolicyVersion").str, From)
      assertEquals(adj("modelCalls").num, 0.0)

      val outs = m("outputs").arr.toVector
      assertEquals(
        outs.map(_("path").str),
        Vector("researcher-decisions/part-00000.jsonl", "work-decisions/part-00000.jsonl")
      )
      outs.foreach(o => assertEquals(o("sha256").str, sha(out.resolve(o("path").str))))
      assertEquals(outs.map(_("records").num.toInt), Vector(8, 2))
      assertEquals(m("thresholds")("acceptThreshold").num, Wide.acceptThreshold)

      val s    = ujson.read(Files.readAllBytes(out.resolve(DecisionExport.SummaryFile)))
      val grid = s("byEntityOutcomePath").arr.toVector
      assertEquals(grid.size, 2 * 4 * 4)
      def cell(t: String, o: String, p: String) =
        grid
          .find(g => g("entityType").str == t && g("outcome").str == o && g("matchPath").str == p)
          .get("count")
          .num
          .toInt
      assertEquals(cell("AUTHOR_MENTION", "ACCEPTED", "LLM_ADJUDICATED"), 1)
      assertEquals(cell("AUTHOR_MENTION", "UNRESOLVED", "PROBABILISTIC"), 2)
      assertEquals(cell("AUTHOR_MENTION", "CONFLICT", "EXACT_ID"), 1)
      assertEquals(cell("WORK", "ACCEPTED", "EXACT_ID"), 1)
      assertEquals(grid.map(_("count").num.toInt).sum, 10)
      assertEquals(s("unresolved")("AUTHOR_MENTION").num.toInt, 3)
      assertEquals(s("llmBand")("eligible")("AUTHOR_MENTION").num.toInt, 4)
      assertEquals(s("llmBand")("unresolvedPending")("AUTHOR_MENTION").num.toInt, 1)
      assertEquals(s("reuse")("reused").num.toInt, 3)
      assertEquals(s("reuse")("ineligibleIgnored").num.toInt, 1)
      assertEquals(b.rows.size, 10)
    }
  }

  test("refusals: output root inside the run root, and an incomplete adjudication flag set") {
    withRoots() { (root, _) =>
      val in = DecisionExport.checkOutRoot(root, root.resolve("out"))
      assert(in.left.exists(_.contains("inside the run root")), in.toString)
      assert(
        DecisionExport.checkOutRoot(root, root.resolveSibling(s"${root.getFileName}-out")).isRight
      )
    }
    val base = Vector("--run-root", "/r", "--out-dir", "/o")
    val part = DecisionExportMain.parseArgs(base ++ Vector("--adjudication", "/d.jsonl"))
    assert(part.left.exists(_.contains("--adjudication-summary")), part.toString)
    val full = ok(
      DecisionExportMain.parseArgs(
        base ++ Vector(
          "--adjudication",
          "/d.jsonl",
          "--adjudication-summary",
          "/s.json",
          "--adjudication-model",
          Model,
          "--adjudication-scope",
          Scope,
          "--adjudication-prompt-version",
          Prompt,
          "--adjudication-reuse-policy",
          From
        )
      )
    )
    assertEquals(full.source.map(_.expected), Some(Expect))
    assertEquals(full.decidedAt, DecisionExport.DefaultDecidedAt)
  }

  // The export reads no human review input: its sources name no review or label artifact.
  private val Forbidden = Vector(
    "GoldSet",
    "GoldLabel",
    "LabeledPair",
    "SplitRule",
    "Split.",
    "QueueScope",
    "QueueRow",
    "LabelJoin",
    "SamplingDesign",
    "Evaluation.",
    "ReviewQueue.",
    "Stratum",
    "gold",
    ".tsv",
    "labelled"
  )

  test("the export sources reference no review queue, label, or split code") {
    val rel = "src/main/scala/scholarchain/entityresolution/review/decisions"
    val dir = Vector(Paths.get(s"modules/entity-resolution/$rel"), Paths.get(rel))
      .find(Files.isDirectory(_))
    val found = dir.getOrElse(fail("cannot find the decision export sources"))
    val s     = Files.list(found)
    val srcs  = try s.iterator().asScala.toVector.sortBy(_.toString)
    finally s.close()
    assertEquals(
      srcs.map(_.getFileName.toString),
      Vector("DecisionExport.scala", "DecisionExportMain.scala")
    )
    val hits = srcs.flatMap { p =>
      val text = Files.readString(p)
      Forbidden.filter(text.contains).map(f => s"${p.getFileName}: $f")
    }
    assertEquals(hits, Vector.empty)
    // The guard sees a planted reference.
    assert(Forbidden.exists("val g: GoldSet = ???".contains))
  }
