package scholarchain.services

import scholarchain.core.{
  AnswerResponse,
  EvidenceItem,
  Json,
  Provenance,
  QueryOperation,
  YearWindow
}
import scholarchain.rag.runtime.{FactJson, WorkflowResult}

// ---------------------------------------------------------------------------------------------
// JSON views of finished workflow results: the query result, the explain record, and the
// evidence items. Views copy fields from typed rag and core values; they compute nothing.
// ---------------------------------------------------------------------------------------------

// Caller constraints of POST /v1/query, from the rag plan allowlist (windows and operations).
final case class Constraints(windowName: Option[String], operation: Option[QueryOperation]):
  def isEmpty: Boolean = windowName.isEmpty && operation.isEmpty

  def json: ujson.Obj =
    val o = ujson.Obj()
    windowName.foreach(w => o("windowName") = w)
    operation.foreach(op => o("operation") = op.wire)
    o

object Constraints:
  val Empty: Constraints = Constraints(None, None)

object Links:
  def job(jobId: String): String           = s"/v1/jobs/$jobId"
  def jobResult(jobId: String): String     = s"/v1/jobs/$jobId/result"
  def explain(queryId: String): String     = s"/v1/explain/$queryId"
  def evidence(evidenceId: String): String = s"/v1/evidence/$evidenceId"
  def neighbors(nodeId: String): String    = s"/v1/graph/nodes/$nodeId/neighbors"

object QueryViews:
  private def opt(s: Option[String]): ujson.Value = s.fold[ujson.Value](ujson.Null)(ujson.Str(_))

  private def strs(v: Vector[String]): ujson.Arr = ujson.Arr.from(v.map(ujson.Str(_)))

  def answerJson(a: AnswerResponse): ujson.Value = ujson.read(Json.encode(a))

  def provenanceJson(p: Provenance): ujson.Value = ujson.read(Json.encode(p))

  // The caller constraints that the executed plan breaks (empty when there is no plan).
  def violations(
      c: Constraints,
      r: WorkflowResult,
      windows: Vector[(String, YearWindow)]
  ): Vector[String] =
    r.plan.toVector.flatMap { p =>
      val w  = c.windowName.flatMap(n => windows.find(_._1 == n).map(_._2))
      val bw = w.filter(_ != p.window).map(_ => "windowName")
      val bo = c.operation.filter(_ != p.operation).map(_ => "operation")
      bw.toVector ++ bo.toVector
    }

  // Whether the plan the workflow chose meets the caller's constraints (null when no plan).
  def constraintsJson(
      c: Constraints,
      r: WorkflowResult,
      windows: Vector[(String, YearWindow)]
  ): ujson.Value =
    if c.isEmpty then ujson.Null
    else
      val broken                 = violations(c, r, windows)
      val satisfied: ujson.Value =
        if r.plan.isEmpty then ujson.Null else ujson.Bool(broken.isEmpty)
      ujson.Obj("requested" -> c.json, "satisfied" -> satisfied, "violations" -> strs(broken))

  // The abstention code of a run whose plan breaks a caller constraint (rulings-02 item 3).
  val ConstraintNotSatisfied = "CONSTRAINT_NOT_SATISFIED"

  def result(
      r: WorkflowResult,
      jobId: String,
      constraints: Constraints,
      windows: Vector[(String, YearWindow)]
  ): ujson.Obj =
    val broken = violations(constraints, r, windows)
    if broken.nonEmpty then constraintAbstention(r, jobId, constraints, windows, broken)
    else
      val status   = if r.abstention.isDefined then "ABSTAINED" else "ANSWERED"
      val verified =
        r.verification.fold[ujson.Value](ujson.Null)(v => ujson.Str(v.answerStatus.wire))
      val abstention = r.abstention.fold[ujson.Value](ujson.Null) { a =>
        ujson.Obj("code" -> a.code, "explanation" -> a.explanation)
      }
      val ids = r.answer.evidenceIds
      ujson.Obj(
        "apiVersion"         -> "v1",
        "queryId"            -> r.queryId,
        "jobId"              -> jobId,
        "status"             -> status,
        "verificationStatus" -> verified,
        "abstention"         -> abstention,
        "answer"             -> answerJson(r.answer),
        "evidenceIds"        -> strs(ids),
        "constraints"        -> constraintsJson(constraints, r, windows),
        "links"              -> ujson.Obj(
          "job"      -> Links.job(jobId),
          "explain"  -> Links.explain(r.queryId),
          "evidence" -> strs(ids.map(Links.evidence))
        )
      )

  // The result of a run whose executed plan breaks a caller constraint: an abstention with the
  // violations, and no answer, no claims, no evidence IDs, and no answer verification status, so
  // an evidence-backed answer is returned only for what was asked. `executed` discloses that the
  // workflow ran (its cost was spent); the explain record still shows the plan.
  private def constraintAbstention(
      r: WorkflowResult,
      jobId: String,
      constraints: Constraints,
      windows: Vector[(String, YearWindow)],
      broken: Vector[String]
  ): ujson.Obj =
    val explanation =
      s"The workflow ran, but its plan does not meet the requested constraint(s) " +
        s"${broken.mkString(", ")}; no answer is returned for a question constrained differently."
    ujson.Obj(
      "apiVersion"         -> "v1",
      "queryId"            -> r.queryId,
      "jobId"              -> jobId,
      "status"             -> "ABSTAINED",
      "verificationStatus" -> ujson.Null,
      "abstention"         -> ujson.Obj(
        "code"        -> ConstraintNotSatisfied,
        "explanation" -> explanation,
        "violations"  -> strs(broken),
        "executed"    -> true
      ),
      "answer"      -> ujson.Null,
      "evidenceIds" -> ujson.Arr(),
      "constraints" -> constraintsJson(constraints, r, windows),
      "links"       -> ujson.Obj(
        "job"      -> Links.job(jobId),
        "explain"  -> Links.explain(r.queryId),
        "evidence" -> ujson.Arr()
      )
    )

  private def field(o: ujson.Value, k: String): ujson.Value =
    o.objOpt.flatMap(_.get(k)).getOrElse(ujson.Null)

  private def pick(o: ujson.Value, keys: Vector[String]): ujson.Obj =
    ujson.Obj.from(keys.map(k => (k, field(o, k))))

  private def num(v: ujson.Value): Double = v.numOpt.getOrElse(0.0)

  private def scoreOf(kind: String)(i: EvidenceItem): ujson.Obj =
    ujson.Obj(
      "evidenceId"   -> i.evidenceId,
      "evidenceType" -> i.evidenceType.wire,
      "context"      -> kind,
      "score"        -> i.score
    )

  // The explain record: an allowlist of deterministic fields copied from the query-audit-v1
  // record and the typed result. It carries no model text (no claim text, no uncertainty text, no
  // call outcome text) and no question text. The one free-text field is
  // `abstention.explanation`, copied from the rag abstention: rag builds it from fixed templates
  // and validator messages (for example "The query planner output failed validation (2 attempts;
  // last: ...)"), so it can name the failing stage and the validation rule, but it holds no
  // model-chosen text. No field can carry free-form model reasoning; thinking is disabled in every
  // model request (rag `MessagesCodec`).
  def explain(r: WorkflowResult, workflowVersion: String): ujson.Obj =
    val a         = r.audit
    val versions  = field(a, "versions")
    val calls     = field(a, "llmCalls").arrOpt.toVector.flatten
    val latencies = field(a, "latenciesMs").objOpt.toVector.flatMap(_.toVector)
    val stages    = latencies.map((k, v) => ujson.Obj("stage" -> k, "latencyMs" -> v))
    val checks    = r.verification.toVector.flatMap(_.checks)
    val bundle    = r.bundle
    val scores    = bundle.toVector.flatMap { b =>
      b.bundle.graphFacts.map(scoreOf("graph")) ++ b.bundle.semanticContext.map(scoreOf("semantic"))
    }
    val verification = r.verification.fold[ujson.Value](ujson.Null) { v =>
      val claims = checks.map { c =>
        ujson.Obj(
          "claimId"     -> c.claim.claimId,
          "kind"        -> c.claim.kind.wire,
          "status"      -> c.status.wire,
          "kept"        -> c.kept,
          "rules"       -> strs(c.reasons),
          "evidenceIds" -> strs(c.citedKnown)
        )
      }
      ujson.Obj("answerStatus" -> v.answerStatus.wire, "claims" -> ujson.Arr.from(claims))
    }
    val abstention = r.abstention.fold[ujson.Value](ujson.Null) { x =>
      ujson.Obj("code" -> x.code, "explanation" -> x.explanation)
    }
    val counters = ujson.Obj(
      "llmCalls"             -> calls.size.toDouble,
      "inputTokens"          -> calls.map(c => num(field(c, "inputTokens"))).sum,
      "outputTokens"         -> calls.map(c => num(field(c, "outputTokens"))).sum,
      "plannerAttempts"      -> num(field(field(a, "planner"), "attempts")),
      "claims"               -> checks.size.toDouble,
      "keptClaims"           -> checks.count(_.kept).toDouble,
      "removedClaims"        -> checks.count(!_.kept).toDouble,
      "graphFacts"           -> bundle.fold(0)(_.graph.size).toDouble,
      "semanticItems"        -> bundle.fold(0)(_.semantic.size).toDouble,
      "droppedGraphFacts"    -> bundle.fold(0)(_.droppedGraph).toDouble,
      "droppedSemanticItems" -> bundle.fold(0)(_.droppedSemantic).toDouble,
      "estimatedTokens"      -> bundle.fold(0)(_.estimatedTokens).toDouble
    )
    val promptKeys =
      Vector("plannerPrompt", "plannerPromptHash", "synthesisPrompt", "synthesisPromptHash")
    val schemaKeys =
      Vector("plannerSchema", "synthesisSchema", "auditSchema", "semanticBlockSchema")
    ujson.Obj(
      "apiVersion"      -> "v1",
      "queryId"         -> r.queryId,
      "workflowVersion" -> workflowVersion,
      "graphRunId"      -> field(a, "graphRunId"),
      "snapshot"        -> field(a, "snapshot"),
      "questionHash"    -> field(a, "questionHash"),
      "plan"            -> r.plan.fold[ujson.Value](ujson.Null)(p => ujson.read(Json.encode(p))),
      "stages"          -> ujson.Arr.from(stages),
      "promptVersions"  -> pick(versions, promptKeys),
      "schemaVersions"  -> pick(versions, schemaKeys),
      "modelVersions"   -> pick(versions, Vector("modelId", "configVersion")),
      "metricVersions"  -> field(a, "metricVersions"),
      "templates"       -> field(a, "templates"),
      "evidenceIds"     -> strs(r.answer.evidenceIds),
      "scoreComponents" -> ujson.Arr.from(scores),
      "counters"        -> counters,
      "verification"    -> verification,
      "abstention"      -> abstention,
      "auditRef"        -> opt(r.auditRef),
      "reasoning"       -> "not recorded: model thinking is disabled and no reasoning is stored"
    )

  private def sourceRecord(p: Provenance): ujson.Obj =
    ujson.Obj(
      "sourceDataset"  -> p.sourceDataset.wire,
      "snapshot"       -> p.snapshot,
      "sourceRecordId" -> p.sourceRecordId,
      "runId"          -> p.runId
    )

  private def base(i: EvidenceItem, queryId: String, context: String): ujson.Obj =
    ujson.Obj(
      "apiVersion"   -> "v1",
      "evidenceId"   -> i.evidenceId,
      "queryId"      -> queryId,
      "context"      -> context,
      "evidenceType" -> i.evidenceType.wire,
      "entityId"     -> i.entityId,
      "workId"       -> opt(i.workId),
      "sourceUri"    -> i.sourceUri,
      "sourceRecord" -> sourceRecord(i.provenance),
      "provenance"   -> provenanceJson(i.provenance),
      "graphPath"    -> i.graphPath.fold[ujson.Value](ujson.Null)(strs),
      "score"        -> i.score
    )

  // Every evidence item of the result's bundle: graph facts with their exact stored values and a
  // null text pointer; semantic items with the pointer to their text and the bounded text.
  def evidence(r: WorkflowResult): Vector[EvidenceView] =
    r.bundle.toVector.flatMap { b =>
      val graph = b.graph.map { (i, f) =>
        val o = base(i, r.queryId, "graph")
        o("textPointer") = ujson.Null
        o("supporting") = FactJson.of(f)
        EvidenceView(i.evidenceId, r.queryId, o)
      }
      val semantic = b.semantic.map { (i, _) =>
        val o = base(i, r.queryId, "semantic")
        o("textPointer") = ujson.Obj(
          "sourceUri"   -> i.sourceUri,
          "chunkId"     -> opt(i.chunkId),
          "contentHash" -> opt(i.provenance.contentHash)
        )
        o("supporting") = ujson.Obj("text" -> opt(i.text))
        EvidenceView(i.evidenceId, r.queryId, o)
      }
      graph ++ semantic
    }
