package scholarchain.rag

import scholarchain.core.*
import scholarchain.rag.runtime.*
import RuntimeFixture.*
import RuntimeTestSupport.*

// Phase 11 work order 17 feature tests: B16a-1 (R5b removed grounded topic and profile
// descriptions, because its stems matched word prefixes and research-area nouns) and B16a-2
// (paraphrased relational statements got past R5b).
object RelationalPrecisionSuite:
  // Grounded topic and profile descriptions: no relation, count, rank, or graph role. Shared with
  // RelationalCoverageSuite (work order 21), which checks them with the bundle names too.
  val Benign: Vector[String] = Vector(
    "She works on neural networks and edge computing.",
    "Her research covers community detection and graph clustering.",
    "He studies pathology image analysis.",
    "She designs ranking functions for web search.",
    "Her research topics include query optimization.",
    "She mostly works on databases.",
    "Most of her work concerns compilers.",
    "She builds top-down parsers on top of Spark.",
    "She works on collaborative filtering and joint embeddings.",
    "Her work spans hardware/software co-design and connected vehicles.",
    "She studies betweenness centrality algorithms and degree sequences.",
    "Her topics include edge detection, component-based software, and network security.",
    "She studies shortest path algorithms and nearest neighbor search.",
    "His work on learning to rank is leading to faster search engines.",
    "Her community detection methods scale to large graphs.",
    "She studies k-core decomposition and network topology."
  )

class RelationalPrecisionSuite extends munit.FunSuite:
  import VerificationStatus.{Unsupported, Verified}
  import RelationalPrecisionSuite.Benign

  private val v = ClaimVerifier(cfg)

  // Relational and graph-role statements (B16a-1 required set) and paraphrases (B16a-2).
  private val Relational = Vector(
    "She coauthored with Charles Babbage.",
    "She is the strongest bridge in the graph.",
    "She ranked first among her peers.",
    "She is the most central researcher.",
    "She is in the same community as Charles Babbage.",
    "She is connected to Charles Babbage.",
    "Her network is dense.",
    "She acts as a bridge between two groups.",
    "She is the top researcher in databases."
  )

  private val Paraphrases = Vector(
    "She co-wrote a survey.",
    "She co-supervised a thesis.",
    "Charles Babbage was her doctoral advisor.",
    "She was advised by Charles Babbage.",
    "She is a close colleague of Charles Babbage.",
    "She and Charles Babbage teamed up.",
    "She worked alongside Charles Babbage.",
    "She is a close associate of Charles Babbage.",
    "Her students work on compilers."
  )

  test("B16a-1: topic and profile descriptions state no relational term") {
    Benign.foreach(t => assertEquals(v.relationalTerms(t, Nil), Vector.empty, t))
  }

  test("B16a-1: relational and graph-role statements are still found") {
    Relational.foreach(t => assert(v.relationalTerms(t, Nil).nonEmpty, t))
  }

  test("B16a-2: co- prefixes, advisor, student, colleague, and teaming paraphrases are found") {
    Paraphrases.foreach(t => assert(v.relationalTerms(t, Nil).nonEmpty, t))
  }

  // ---------------------------------------------------------------- workflow level

  private val GracePlan = planJson("SEMANTIC_CONTEXT", Vector("Grace Hopper"), window = "all-years")

  private def run(synth: String => String): (WorkflowResult, Map[String, ClaimCheck]) =
    val time = FakeTime(1794998205881L)
    val t    = StubMessages(r => reply(if r.stage == "planner" then GracePlan else synth(r.user)))
    val l    = llm(t, time)
    val wf   = workflow(
      Reads(),
      LlmQueryPlanner(l, prompts, cfg),
      LlmAnswerSynthesizer(l, prompts, cfg, blocks, 20),
      Sink(),
      time,
      calls = () => l.records
    )
    val r = wf.answer("What does Grace Hopper work on?", "session-1", "2026-11-20T06:00:00Z")
    val w = r.toOption.get
    (w, w.verification.get.checks.map(c => c.claim.claimId -> c).toMap)

  private def semantic(texts: Vector[String], unc: Option[String] = None)(user: String): String =
    val hit = semanticHits(user).head("evidenceIds")(0).str
    val cs  = texts.zipWithIndex.map { (t, i) =>
      claim(
        s"c${i + 1}",
        "SEMANTIC_DESCRIPTION",
        t,
        Vector(hit),
        researchers = Vector(Grace.id),
        uncertainty = unc
      )
    }
    synthesisJson(cs)

  test("B16a-1: a semantic-only answer of topic descriptions is VERIFIED and does not abstain") {
    val unc    = Some("Her research topics come mostly from her profile text.")
    val (r, c) = run(semantic(Benign, unc))
    assertEquals(c.size, Benign.size)
    c.values.foreach(k => assertEquals(k.status, Verified, s"${k.claim.text}: ${k.reasons}"))
    assertEquals(r.abstention, None)
    assertEquals(r.verification.get.answerStatus, Verified)
  }

  test("B16a-1/B16a-2: relational semantic descriptions, in text or uncertainty, are R5b") {
    val all    = Relational ++ Paraphrases
    val (r, c) = run(semantic(all))
    c.values.foreach { k =>
      assertEquals(k.status, Unsupported, k.claim.text)
      assertEquals(k.reasons, Vector(VerifierText.R5b), k.claim.text)
    }
    assertEquals(r.abstention.map(_.code), Some("ALL_CLAIMS_FAILED"), r.abstention)
    val hidden     = "She studies compilers."
    val (_, inUnc) = run(semantic(Vector(hidden), Some("She co-wrote it with a colleague.")))
    assertEquals(inUnc("c1").status, Unsupported)
    assertEquals(inUnc("c1").reasons, Vector(VerifierText.R5b))
  }
