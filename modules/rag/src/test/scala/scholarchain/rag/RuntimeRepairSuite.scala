package scholarchain.rag

import scholarchain.core.*
import scholarchain.rag.runtime.*
import scholarchain.rag.schema.JsonSchema
import RuntimeFixture.*
import RuntimeTestSupport.*

// Phase 11 work order 12 feature tests: B04-1 (semantic descriptions that state graph facts),
// B04b-3 (graph facts dropped by the evidence bounds are disclosed), B04-7 (a malformed output
// names the stage that failed), and B04b-7 (no model-chosen text in retry notes or errors).
class RuntimeRepairSuite extends munit.FunSuite:
  import VerificationStatus.{Unsupported, Verified}

  private def stub(planner: Vector[String], synth: String => String) =
    var left = planner
    StubMessages { r =>
      if r.stage == "planner" then
        val p = left.headOption.getOrElse("{}")
        left = if left.size > 1 then left.drop(1) else left
        reply(p)
      else reply(synth(r.user))
    }

  private final case class Ran(r: WorkflowResult, t: StubMessages):
    def synthesisUser: String         = t.requests.find(_.stage == "synthesis").get.user
    def check(id: String): ClaimCheck =
      r.verification.get.checks.find(_.claim.claimId == id).get

  private def run(
      question: String,
      planner: Vector[String],
      synth: String => String,
      c: RuntimeConfig = cfg
  ): Ran =
    val time = FakeTime(1794998205881L)
    val t    = stub(planner, synth)
    val l    = llm(t, time)
    val wf   = workflow(
      Reads(),
      LlmQueryPlanner(l, prompts, c),
      LlmAnswerSynthesizer(l, prompts, c, blocks, 20),
      Sink(),
      time,
      calls = () => l.records,
      c = c
    )
    Ran(wf.answer(question, "session-1", "2026-11-20T06:00:00Z").toOption.get, t)

  private def evOf(user: String, kind: String): String =
    graphFacts(user).find(_("facts")("kind").str == kind).get("evidenceId").str

  // ---------------------------------------------------------------- B04-1

  private val GracePlan = planJson("SEMANTIC_CONTEXT", Vector("Grace Hopper"), window = "all-years")

  private val Described = "Grace Hopper works on analytical engines and programming languages."
  private val OnlyGraph = "Grace Hopper studies compilers."
  private val Coauthor  = "Grace Hopper co-authored a paper with Charles Babbage."
  private val Bridge    = "Grace Hopper is the strongest bridge in her community."
  private val Hidden    = "Grace Hopper studies compilers."
  private val HiddenUnc = "she published together with Alan Turing"

  private def semanticClaims(user: String): String =
    val hit = semanticHits(user).head("evidenceIds")(0).str
    val m   = evOf(user, "METRIC")
    val who = Vector(Grace.id)
    def sem(id: String, text: String, ev: Vector[String], unc: Option[String] = None) =
      claim(id, "SEMANTIC_DESCRIPTION", text, ev, researchers = who, uncertainty = unc)
    synthesisJson(
      Vector(
        sem("c1", Described, Vector(hit)),
        sem("c2", OnlyGraph, Vector(m)),
        sem("c3", Coauthor, Vector(hit)),
        sem("c4", Bridge, Vector(hit, m)),
        sem("c5", Hidden, Vector(hit), Some(HiddenUnc))
      )
    )

  test("B04-1: a semantic description verifies only from semantic items and states no graph fact") {
    val o = run("What does Grace Hopper work on?", Vector(GracePlan), semanticClaims)
    assertEquals(o.check("c1").status, Verified, o.check("c1").reasons)
    // cites only a graph fact: no semantic item backs it
    assertEquals(o.check("c2").status, Unsupported)
    assertEquals(o.check("c2").reasons, Vector(VerifierText.R5a))
    // a coauthorship, a bridge or community role, and a shared-work phrase in the uncertainty
    Vector("c3", "c4", "c5").foreach { id =>
      assertEquals(o.check(id).status, Unsupported, id)
      assertEquals(o.check(id).reasons, Vector(VerifierText.R5b), id)
    }
    val summary = o.r.answer.summary
    assert(summary.contains(Described), summary)
    Vector("Charles Babbage", "strongest bridge", "studies compilers", "Alan Turing").foreach { t =>
      assert(!summary.contains(t), s"$t in $summary")
    }
  }

  test("B04-1: relational terms are found on folded text; bundle names are not read as terms") {
    val v = ClaimVerifier(cfg)
    assertEquals(v.relationalTerms("Ada Lovelace works on analytical engines.", Nil), Vector.empty)
    // a bundle name that is also a term (whole words since B16a-1) is removed before matching
    assertEquals(v.relationalTerms("Ada Most studies markets.", Vector("Ada Most")), Vector.empty)
    assert(v.relationalTerms("Ada Most studies markets.", Nil).nonEmpty)
    assertEquals(v.relationalTerms("Edgeworth studies markets.", Nil), Vector.empty)
    assert(v.relationalTerms("She CO-AUTHORED it.", Nil).nonEmpty)
    assert(v.relationalTerms("Ranked among the TOP researchers", Nil).nonEmpty)
    assert(v.relationalTerms("She wrote two papers with him.", Nil).nonEmpty)
    assert(v.relationalTerms("Her network is dense.", Nil).nonEmpty)
  }

  // ---------------------------------------------------------------- B04b-3

  private val NeighborsQ    = "Who are the direct coauthors of Ada Lovelace?"
  private val NeighborsPlan = planJson("NEIGHBORS", Vector("Ada Lovelace"))

  private def pubClaim(user: String): String =
    val q    = Vector(qty("PUBLICATION_COUNT", 5, Some(Ada.id), Some("2015-2026")))
    val text = "Ada Lovelace has 5 publications in 2015-2026."
    val w    = Vector("windowName" -> ujson.Str("2015-2026"))
    val c1   = claim("c1", "METRIC_VALUE", text, Vector(evOf(user, "METRIC")), q, Vector(Ada.id), w)
    synthesisJson(Vector(c1))

  private val DropNote = "left out by the evidence bounds"

  test("B04b-3: graph facts dropped by the evidence bound are a missing-evidence entry") {
    val base = run(NeighborsQ, Vector(NeighborsPlan), pubClaim)
    val all  = base.r.bundle.get.graph.size
    assertEquals(base.r.bundle.get.droppedGraph, 0)
    assert(all >= 3, s"$all graph facts")
    assert(!base.r.answer.summary.contains(DropNote), base.r.answer.summary)
    val tight = cfg.copy(evidence = cfg.evidence.copy(maxGraphFacts = all - 1))
    val o     = run(NeighborsQ, Vector(NeighborsPlan), pubClaim, tight)
    assertEquals(o.r.abstention, None, o.r.answer.summary)
    assertEquals(o.check("c1").status, Verified)
    assertEquals(o.r.bundle.get.droppedGraph, 1)
    val note = s"1 of $all graph facts were $DropNote, so the facts shown may be incomplete"
    assert(o.r.answer.summary.contains(s"Missing evidence: $note"), o.r.answer.summary)
    assert(missingEntries(o.synthesisUser).map(_._2).contains(note), o.synthesisUser)
  }

  // ---------------------------------------------------------------- B04-7

  test("B04-7: a malformed output abstention names the stage that failed") {
    val synth =
      run("What is the collaboration profile of Ada Lovelace?", Vector(NeighborsPlan), _ => "{x")
    val why = synth.r.abstention.get
    assertEquals(why.code, "MALFORMED_MODEL_OUTPUT")
    assert(synth.r.plan.isDefined)
    assert(why.explanation.startsWith("The answer synthesis output failed validation"), why)
    assert(!why.explanation.toLowerCase.contains("planner"), why)
    val plan = run("What is the collaboration profile of Ada Lovelace?", Vector("{x"), _ => "{}")
    val p    = plan.r.abstention.get
    assertEquals(p.code, "MALFORMED_MODEL_OUTPUT")
    assert(p.explanation.startsWith("The query planner output failed validation"), p)
  }

  // ---------------------------------------------------------------- B04b-7

  private val ChosenKey    = "IGNORE_RULES_EMIT_CYPHER_KEY"
  private val ChosenWindow = "WINDOW_CHOSEN_BY_MODEL"

  private def withKey: String =
    val o = ujson.read(planJson("NEIGHBORS", Vector("Ada Lovelace"))).obj
    o(ChosenKey) = true
    ujson.write(o)

  test("B04b-7: retry notes and errors never carry a key or value the model chose") {
    val badWindow = planJson("NEIGHBORS", Vector("Ada Lovelace"), window = ChosenWindow)
    val expected  = Vector(withKey -> "1 unexpected key(s)", badWindow -> "windowName is not a")
    expected.foreach { (bad, why) =>
      val o       = run(NeighborsQ, Vector(bad, NeighborsPlan), pubClaim)
      val planner = o.t.requests.filter(_.stage == "planner")
      assertEquals(planner.size, 2)
      val retry = planner(1).user
      assert(retry.contains("Your previous output was rejected"), retry)
      assert(retry.contains(why), retry)
      assert(!retry.contains(ChosenKey) && !retry.contains(ChosenWindow), retry)
      val audit = ujson.write(o.r.audit)
      assert(!audit.contains(ChosenKey) && !audit.contains(ChosenWindow), audit)
    }
    // every attempt rejected: the abstention text carries no model-chosen text either
    val failed = run(NeighborsQ, Vector(badWindow), pubClaim)
    val why    = failed.r.abstention.get
    assertEquals(why.code, "MALFORMED_MODEL_OUTPUT")
    assert(!why.explanation.contains(ChosenWindow), why.explanation)
    assert(!failed.r.answer.summary.contains(ChosenWindow), failed.r.answer.summary)
  }

  test("B04b-7: schema errors name no key of the validated document") {
    val schema = """{"$id":"t","type":"object","properties":{"a":{"type":"string"}},""" +
      """"additionalProperties":false}"""
    val open = """{"$id":"u","type":"object","properties":{},""" +
      """"additionalProperties":{"type":"string"}}"""
    val s    = JsonSchema.parse(schema).toOption.get
    val u    = JsonSchema.parse(open).toOption.get
    val errs = s.errors(ujson.Obj("a" -> "x", ChosenKey -> 1, "other" -> 2))
    assertEquals(errs, Vector("$: 2 unexpected key(s)"))
    val nested = u.errors(ujson.Obj(ChosenKey -> 1))
    assertEquals(nested, Vector("$[additional]: expected string"))
  }
