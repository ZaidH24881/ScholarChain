package scholarchain.services

import TestSupport.*

// GET /v1/evidence/{evidenceId} and GET /v1/explain/{queryId}.
class ExplainEvidenceSuite extends munit.FunSuite:

  private def answered(h: Harness): ujson.Value =
    val r = h.app.handle(request("POST", "/v1/query", Some(queryBody())))
    assertEquals(r.status, 200, r.body)
    json(r)

  test("missing evidence: an unknown evidence ID is a typed 404 EVIDENCE_NOT_FOUND") {
    val h = harness()
    try
      val r = h.app.handle(request("GET", "/v1/evidence/ev:" + "f" * 32))
      assertEquals(r.status, 404)
      assertEquals(errorCode(r), "EVIDENCE_NOT_FOUND")
      assertEquals(json(r)("error")("details")("evidenceId").str, "ev:" + "f" * 32)
      assertEquals(
        errorCode(h.app.handle(request("GET", "/v1/explain/q:" + "0" * 32))),
        "QUERY_NOT_FOUND"
      )
    finally h.close()
  }

  test(
    "evidence: provenance, source record, source URI, graph path or text pointer, supporting values"
  ) {
    val h = harness()
    try
      val ids = answered(h)("evidenceIds").arr.map(_.str).toVector
      val all = ids.map(id => h.app.handle(request("GET", s"/v1/evidence/$id")))
      assert(all.forall(_.status == 200))
      val items  = all.map(json)
      val metric = items.find(_("supporting")("kind").strOpt.contains("METRIC")).get
      assertEquals(metric("context").str, "graph")
      assertEquals(metric("sourceRecord")("runId").str, Fx.Run)
      assertEquals(metric("provenance")("snapshot").str, Fx.Snapshot)
      assert(metric("sourceUri").str.nonEmpty)
      assertEquals(metric("textPointer"), ujson.Null)
      val pubs =
        metric("supporting")("quantities").arr.find(_("field").str == "PUBLICATION_COUNT").get
      assertEquals(pubs("value").num, 5.0)
      assert(items.forall(i => i.obj.contains("graphPath")))
    finally h.close()
  }

  // Keys that the explain record may hold, at any depth (the plan is the core QueryPlan record).
  private val AllowedKeys = Set(
    "apiVersion",
    "queryId",
    "workflowVersion",
    "graphRunId",
    "snapshot",
    "questionHash",
    "plan",
    "stages",
    "stage",
    "latencyMs",
    "promptVersions",
    "plannerPrompt",
    "plannerPromptHash",
    "synthesisPrompt",
    "synthesisPromptHash",
    "schemaVersions",
    "plannerSchema",
    "synthesisSchema",
    "auditSchema",
    "semanticBlockSchema",
    "modelVersions",
    "modelId",
    "configVersion",
    "metricVersions",
    "templates",
    "evidenceIds",
    "scoreComponents",
    "evidenceId",
    "evidenceType",
    "context",
    "score",
    "counters",
    "llmCalls",
    "inputTokens",
    "outputTokens",
    "plannerAttempts",
    "claims",
    "keptClaims",
    "removedClaims",
    "graphFacts",
    "semanticItems",
    "droppedGraphFacts",
    "droppedSemanticItems",
    "estimatedTokens",
    "verification",
    "answerStatus",
    "claimId",
    "kind",
    "status",
    "kept",
    "rules",
    "abstention",
    "code",
    "explanation",
    "auditRef",
    "reasoning",
    // core QueryPlan
    "schemaVersion",
    "operation",
    "window",
    "startYear",
    "endYear",
    "researcherIds",
    "topics",
    "institutions",
    "venues",
    "rankingMetric",
    "parameters",
    "windowName",
    "limit",
    "pathDepth",
    "compareWindow",
    "bounds",
    "graphLimit",
    "vectorLimit",
    "maxPathDepth",
    "provenance",
    "sourceDataset",
    "sourceRecordId",
    "runId",
    "policyVersion",
    "contentHash"
  )

  private def keys(v: ujson.Value): Vector[String] = v match
    case ujson.Obj(o) => o.keys.toVector ++ o.values.toVector.flatMap(keys)
    case ujson.Arr(a) => a.toVector.flatMap(keys)
    case _            => Vector.empty

  private def strings(v: ujson.Value): Vector[String] = v match
    case ujson.Obj(o) => o.values.toVector.flatMap(strings)
    case ujson.Arr(a) => a.toVector.flatMap(strings)
    case ujson.Str(s) => Vector(s)
    case _            => Vector.empty

  test(
    "explain: plan, stages, prompt and model versions, evidence, scores, counters, verification"
  ) {
    val h = harness(workflowOf = r => Some(workflow(r, Llm.adaProfileStub(reasoning = true))))
    try
      val q = answered(h)
      val r = h.app.handle(request("GET", q("links")("explain").str))
      assertEquals(r.status, 200)
      val ex = json(r)
      assertEquals(ex("plan")("operation").str, "RESEARCHER_PROFILE")
      assertEquals(ex("plan")("researcherIds").arr.map(_.str).toVector, Vector(Fx.Ada.id))
      val stages = ex("stages").arr.map(_("stage").str).toVector
      assert(
        Vector("planner", "resolver", "graph", "evidence", "synthesis", "verification").forall(
          stages.contains
        ),
        stages
      )
      assertEquals(ex("promptVersions")("plannerPrompt").str, "query-planner-v1")
      assert(ex("promptVersions")("synthesisPromptHash").str.startsWith("sha256:"))
      assertEquals(ex("modelVersions")("modelId").str, "claude-haiku-5-5")
      assertEquals(ex("evidenceIds"), q("evidenceIds"))
      assertEquals(ex("scoreComponents").arr.size, q("evidenceIds").arr.size)
      assertEquals(ex("counters")("llmCalls").num, 2.0)
      assertEquals(ex("counters")("inputTokens").num, 2000.0)
      assertEquals(ex("counters")("removedClaims").num, 1.0)
      assertEquals(ex("verification")("answerStatus").str, "PARTIALLY_SUPPORTED")
      val statuses =
        ex("verification")("claims").arr.map(c => c("claimId").str -> c("status").str).toMap
      assertEquals(statuses("c1"), "VERIFIED")
    finally h.close()
  }

  test("explain never returns hidden reasoning: allowlisted keys only, and no model text") {
    val stub = Llm.adaProfileStub(reasoning = true)
    val h    = harness(workflowOf = r => Some(workflow(r, stub)))
    try
      val q          = answered(h)
      val ex         = json(h.app.handle(request("GET", q("links")("explain").str)))
      val unexpected = keys(ex).toSet -- AllowedKeys
      assertEquals(unexpected, Set.empty[String])
      val forbidden = Set(
        "thinking",
        "reasoningText",
        "chainOfThought",
        "scratchpad",
        "rationale",
        "text",
        "uncertainty"
      )
      assertEquals(keys(ex).toSet.intersect(forbidden), Set.empty[String])
      // the model's reply contained free text with the marker; it reaches no response
      assert(stub.requests.nonEmpty)
      val texts = strings(ex)
      assert(!texts.exists(_.contains(Llm.ReasoningMarker)), "model free text reached explain")
      assert(!q.toString.contains(Llm.ReasoningMarker), "model free text reached the answer")
      assert(
        !texts.exists(_.contains("Ada Lovelace has 5 publications")),
        "no claim text in explain"
      )
      // every request asked the model to disable thinking
      assert(stub.requests.forall(_.maxTokens > 0))
      assert(
        scholarchain.rag.runtime.MessagesCodec
          .anthropicBody("m", stub.requests.head)
          .contains("\"disabled\"")
      )
    finally h.close()
  }
