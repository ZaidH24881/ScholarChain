package scholarchain.rag

import scholarchain.core.*
import scholarchain.rag.runtime.*
import RuntimeFixture.*
import RuntimeTestSupport.*

// Phase 11 work order 21 feature tests (round 3 on B04-1): B20-1 (name possessives and bare
// graph-role and metric nouns verified after the B16a-1 precision repair), B20-2 (topical "work ...
// with <topic>" removed), and B20-3 (active advisor verbs and name-possessive "student" missed).
// Every relational case passes the bundle names, as the verifier does (names are not Nil).
class RelationalCoverageSuite extends munit.FunSuite:
  import VerificationStatus.{Unsupported, Verified}

  private val v = ClaimVerifier(cfg)

  private val Names = Vector("Ada Lovelace", "Charles Babbage")

  // B20-1: name possessives, bare graph-role and metric nouns, and the round-1 stems.
  private val GraphRoles = Vector(
    "Ada Lovelace's network is dense.",
    "Ada Lovelace's community spans several groups.",
    "Lovelace's network is dense.",
    "Ada Lovelace's cluster is small.",
    "Ada Lovelace's neighbours include Charles Babbage.",
    "Ada Lovelace's research community is small.",
    "Her research network is dense.",
    "She sits at the center of the network.",
    "She sits at the centre of the coauthorship graph.",
    "She has a high degree.",
    "Her degree is high.",
    "She has high betweenness centrality.",
    "She is highly central.",
    "She ranks highly among database researchers.",
    "She ranks among the best.",
    "She was ranked by centrality.",
    "She belongs to the giant component.",
    "She is in the giant connected component.",
    "She belongs to a cluster of database researchers.",
    "She is part of a tight community.",
    "She is a hub.",
    "She has many connections.",
    "Her connections span three fields.",
    "She has a collaborative relationship with Charles Babbage.",
    "She has close ties to Charles Babbage.",
    "There is a path to Charles Babbage.",
    "She has an edge to Charles Babbage.",
    "She connects Ada Lovelace and Charles Babbage."
  )

  // B20-2: topical "work ... with" stays; "worked with <person>" is removed.
  private val TopicalWith = Vector(
    "Her work deals with query optimization.",
    "She works on databases, with a focus on indexing.",
    "Her papers on compilers with formal semantics are widely read.",
    "She works with relational data."
  )

  private val SharedWork = Vector(
    "She worked with Charles Babbage.",
    "She worked with John Smith.",
    "She published with him.",
    "She has worked closely with many students.",
    "Ada Lovelace wrote a paper with Charles Babbage.",
    "She and Charles Babbage worked together."
  )

  // B20-3: active advisor verbs and name-possessive student.
  private val Advising = Vector(
    "Charles Babbage advised Ada Lovelace.",
    "Charles Babbage supervised her.",
    "She mentored several students.",
    "She studied under Charles Babbage.",
    "She studied under him.",
    "Charles Babbage's student wrote it.",
    "Lovelace's advisor was Charles Babbage."
  )

  // Topic and profile descriptions that use the same nouns and the bundle names.
  private val BenignWithNames = Vector(
    "Ada Lovelace's research covers neural networks.",
    "Ada Lovelace's community detection methods scale well.",
    "Ada Lovelace's network security work is cited.",
    "She holds a degree in mathematics.",
    "She received her degree in physics.",
    "She received her PhD degree.",
    "Her work uses a high degree of parallelism.",
    "She studies low-degree polynomials and degree sequences.",
    "She trains her neural networks on GPUs.",
    "Ada Lovelace works on analytical engines.",
    "She is active in the database community.",
    "She studies supervised learning.",
    "Her research covers networks and graph theory."
  )

  private def benign: Vector[String] =
    RelationalPrecisionSuite.Benign ++ TopicalWith ++ BenignWithNames

  test("B20-1: name possessives and bare graph-role and metric nouns are found, with names") {
    GraphRoles.foreach(t => assert(v.relationalTerms(t, Names).nonEmpty, t))
  }

  test("B20-2: shared work with a person is found; topical work with a topic is not") {
    SharedWork.foreach(t => assert(v.relationalTerms(t, Names).nonEmpty, t))
    TopicalWith.foreach(t => assertEquals(v.relationalTerms(t, Names), Vector.empty, t))
  }

  test("B20-3: active advisor verbs and name-possessive student are found") {
    Advising.foreach(t => assert(v.relationalTerms(t, Names).nonEmpty, t))
  }

  test("B16a-1 kept: the benign corpus states no relational term, with and without names") {
    benign.foreach { t =>
      assertEquals(v.relationalTerms(t, Names), Vector.empty, t)
      assertEquals(v.relationalTerms(t, Nil), Vector.empty, t)
    }
  }

  // ---------------------------------------------------------------- workflow level (bundle names)

  private val GracePlan = planJson("SEMANTIC_CONTEXT", Vector("Grace Hopper"), window = "all-years")

  private def run(texts: Vector[String]): (WorkflowResult, Map[String, ClaimCheck]) =
    val time                        = FakeTime(1794998205881L)
    def synth(user: String): String =
      val hit = semanticHits(user).head("evidenceIds")(0).str
      val cs  = texts.zipWithIndex.map { (t, i) =>
        claim(s"c${i + 1}", "SEMANTIC_DESCRIPTION", t, Vector(hit), researchers = Vector(Grace.id))
      }
      synthesisJson(cs)
    val t  = StubMessages(r => reply(if r.stage == "planner" then GracePlan else synth(r.user)))
    val l  = llm(t, time)
    val wf = workflow(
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

  test("B20-1/B20-2/B20-3: relational descriptions that use the bundle name are removed by R5b") {
    val texts = Vector(
      "Grace Hopper's network is dense.",
      "Grace Hopper's community spans several groups.",
      "Hopper's cluster is small.",
      "She sits at the center of the network.",
      "She has a high degree.",
      "She ranks highly among compiler researchers.",
      "She belongs to the giant component.",
      "She worked with Grace Hopper's students.",
      "She studied under Howard Aiken.",
      "Howard Aiken advised Grace Hopper."
    )
    val (r, c) = run(texts)
    assertEquals(c.size, texts.size)
    c.values.foreach { k =>
      assertEquals(k.status, Unsupported, k.claim.text)
      assertEquals(k.reasons, Vector(VerifierText.R5b), k.claim.text)
    }
    assertEquals(r.abstention.map(_.code), Some("ALL_CLAIMS_FAILED"), r.abstention)
  }

  test("B20-2 and B16a-1: topical descriptions that use the bundle name stay VERIFIED") {
    val texts = TopicalWith ++ Vector(
      "Grace Hopper's research covers compilers and programming languages.",
      "Grace Hopper's community detection methods scale well.",
      "Grace Hopper works on compilers with formal semantics."
    )
    val (r, c) = run(texts)
    c.values.foreach(k => assertEquals(k.status, Verified, s"${k.claim.text}: ${k.reasons}"))
    assertEquals(r.abstention, None)
    assertEquals(r.verification.get.answerStatus, Verified)
  }
