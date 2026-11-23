package scholarchain.rag.runtime.dev

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, LinkOption, Path, Paths, StandardOpenOption}
import java.time.Instant
import java.util.Locale
import scala.annotation.tailrec
import scala.collection.mutable.ArrayBuffer
import scala.util.Try
import scala.util.control.NonFatal
import scholarchain.core.*
import scholarchain.rag.config.RagConfig
import scholarchain.rag.context.{SemanticContextBuilder, SemanticContextLimits}
import scholarchain.rag.embedding.{ApiKey, EmbeddingModelSpec, Utf8UpperBoundEstimator}
import scholarchain.rag.ingest.{Cli, IngestionMain, LocalSettings}
import scholarchain.rag.runtime.*
import scholarchain.rag.schema.JsonSchema
import scholarchain.storage.*
import scholarchain.storage.local.LocalRuntime

// ---------------------------------------------------------------------------------------------
// DEV ONLY (Phase 14 ruling F6, work order 42): a bounded, human-run capture of the RAW model
// output of one question, for diagnosing MALFORMED_MODEL_OUTPUT. The class is compiled into the
// rag jar, so it is also bundled in the services assembly (services depends on rag), but no code
// in `modules/services`, `modules/core`, or `modules/storage` references this package: the
// service has no route, configuration key, or entry point that reaches it, so it is never on in
// the service. The intended entry point is `sbt rag/runMain` from the human's own terminal.
//
// It runs the same ten stages as the service (`CollaborationWorkflow`, the service's prompts,
// schemas, and limits from configuration, query vectors disabled exactly as the service composes
// them), with the provider transport wrapped by [[CapturingTransport]], which keeps each reply's
// raw text, stop reason, and token usage. After the workflow, when `--fallback-config` is given,
// the synthesis input the workflow built is synthesized once more with the fallback config's
// synthesis prompt and schema (for example answer-synthesis-v2), through the same call-limited
// and budgeted client, and verified. Every call is bounded by the run's call limit and USD budget
// (the configured values, lowered by the required `--max-calls` and `--budget-usd`) and by the
// process spend cap; nothing is retried beyond the configured attempts. Whatever the flags or the
// configuration say, the tool never exceeds its own ceiling of 3 calls and $0.05 (work order 44,
// P14-I-3); a flag above the ceiling is refused before any data directory is opened.
//
// An exception inside the workflow or the fallback (work order 44, P14-I-1) does not lose the
// capture: it is caught as `RagWorkflow.run` does, the capture is still written with every raw
// reply recorded before it and the exception's class name only (never its message, which could
// carry request text), and the command exits non-zero.
//
// The capture file holds the raw replies, the request user texts (question and evidence, public
// data), the system prompt hashes, the validator results, and the abstention. It never holds a
// header or the key: the key reaches only `AnthropicMessages`, whose failures are redacted.
// The file and the audit directory must lie outside the working directory and the repository
// root, judged on real paths (links resolved) and case-insensitively; the file and the audit
// directory must not exist yet. This is a diagnostic: no model text is shown to a user.
// ---------------------------------------------------------------------------------------------

// One provider attempt as the capture saw it. `user` is the request user text; the system text
// is recorded only as its content hash (it is a versioned repository prompt).
final case class CapturedCall(
    index: Int,
    phase: String,
    stage: String,
    maxTokens: Int,
    systemHash: String,
    user: String,
    text: Option[String],
    stopReason: Option[String],
    usage: Option[LlmUsage],
    failure: Option[String]
)

// Wraps a provider transport and records every attempt. Mutable state: the call log and the
// phase label, under this object's monitor (the capture tool is single-threaded).
final class CapturingTransport(inner: MessagesTransport) extends MessagesTransport:
  def modelId: String = inner.modelId

  private val log   = ArrayBuffer.empty[CapturedCall]
  private var label = RawCapture.Primary

  def phase(p: String): Unit         = synchronized { label = p }
  def captured: Vector[CapturedCall] = synchronized(log.toVector)

  def send(req: LlmRequest): Either[LlmFailure, LlmReply] =
    val out =
      try inner.send(req)
      catch case NonFatal(e) => Left(LlmFailure.Retryable(0, e.getClass.getSimpleName))
    synchronized {
      log += CapturedCall(
        log.size + 1,
        label,
        req.stage,
        req.maxTokens,
        StableHash.contentHash(req.system),
        req.user,
        out.toOption.map(_.text),
        out.toOption.flatMap(_.stopReason),
        out.toOption.flatMap(_.usage),
        out.left.toOption.map(_.message)
      )
    }
    out

  override def close(): Unit = inner.close()

// The transport of `--dry-run`: no provider call; every attempt fails with a non-billable 400.
final class DryRunTransport(val modelId: String) extends MessagesTransport:
  def send(req: LlmRequest): Either[LlmFailure, LlmReply] =
    Left(LlmFailure.Final(400, "dry run: no provider call was made"))

final class RecordingPlanner(inner: QueryPlanner) extends QueryPlanner:
  @volatile private var seen                = Option.empty[PlannerResult]
  def last: Option[PlannerResult]           = seen
  def plan(question: String): PlannerResult =
    val r = inner.plan(question)
    seen = Some(r)
    r

final class RecordingSynthesizer(inner: AnswerSynthesizer) extends AnswerSynthesizer:
  @volatile private var seen = Option.empty[(SynthesisInput, SynthesisResult)]
  def last: Option[(SynthesisInput, SynthesisResult)] = seen
  def synthesize(in: SynthesisInput): SynthesisResult =
    val r = inner.synthesize(in)
    seen = Some((in, r))
    r

// The checks of `LlmQueryPlanner` and `LlmAnswerSynthesizer` replayed on one raw reply, in the
// same order, with every schema error (the runtime keeps five). `ifExtracted` replays them on the
// text between the first `{` and the last `}`; it is diagnosis only, not what the runtime accepts.
object OutputDiagnosis:
  val Accepted: String = "ACCEPTED"

  private type Step = Either[(String, String, Vector[String]), Unit]

  private def verdict(steps: Step): ujson.Obj = steps match
    case Right(())            => ujson.Obj("verdict" -> Accepted)
    case Left((s, e, schema)) =>
      ujson.Obj(
        "verdict"      -> s,
        "error"        -> e,
        "schemaErrors" -> ujson.Arr.from(schema.map(ujson.Str(_)))
      )

  private def json(text: String): Either[(String, String, Vector[String]), ujson.Value] =
    ModelJson.parse(text).left.map(e => ("JSON", e, Vector.empty))

  private def schemaOk(s: JsonSchema, js: ujson.Value): Step =
    val errs = s.errors(js)
    Either.cond(errs.isEmpty, (), ("SCHEMA", s"${errs.size} schema error(s)", errs))

  def synthesisSteps(text: String, schema: JsonSchema, maxClaims: Int): Step =
    for
      js  <- json(text)
      _   <- schemaOk(schema, js)
      out <- SynthesisParser.parse(js).left.map(e => ("PARSER", e, Vector.empty))
      _   <- Either.cond(
        out.claims.size <= maxClaims,
        (),
        ("CLAIM_LIMIT", s"more than $maxClaims claims", Vector.empty)
      )
    yield ()

  def plannerSteps(text: String, schema: JsonSchema, cfg: RuntimeConfig): Step =
    for
      js <- json(text)
      _  <- schemaOk(schema, js)
      _  <- PlanRules.draft(js, cfg).left.map(e => ("RULES", e, Vector.empty))
    yield ()

  // The text between the first `{` and the last `}`, when that differs from the trimmed reply.
  def extracted(text: String): Option[String] =
    val t = text.trim
    val a = t.indexOf('{')
    val b = t.lastIndexOf('}')
    Option.when(a >= 0 && b > a)(t.substring(a, b + 1)).filter(_ != t)

  def shape(text: String): ujson.Obj =
    val t = text.trim
    ujson.Obj(
      "codePoints"      -> text.codePointCount(0, text.length).toDouble,
      "startsWithBrace" -> t.startsWith("{"),
      "endsWithBrace"   -> t.endsWith("}"),
      "containsFence"   -> text.contains("```"),
      "head"            -> t.take(120),
      "tail"            -> t.takeRight(120)
    )

  def of(text: String, steps: String => Step): ujson.Obj =
    val strict = verdict(steps(text))
    val again  = extracted(text).fold[ujson.Value](ujson.Null)(x => verdict(steps(x)))
    ujson.Obj("shape" -> shape(text), "strict" -> strict, "ifExtracted" -> again)

// Everything one capture needs besides the transport and the client.
final case class CaptureSetup(
    cfg: RuntimeConfig,
    prompts: PromptSet,
    fallback: Option[PromptSet],
    reads: RuntimeReads,
    blocks: SemanticContextBuilder,
    indexName: SummaryKind => String,
    metric: DistanceMetric,
    estimator: TokenEstimator,
    sink: AuditSink,
    clock: Clock,
    mode: String,
    configVersion: String
)

object RawCapture:
  val Format: String   = "raw-model-capture-v1"
  val Primary: String  = "primary"
  val Fallback: String = "fallback"

  // The outcome recorded for a phase that ended in an exception.
  val ExceptionOutcome: String = "EXCEPTION"

  // Only the class name of an exception, never its message (as `RagWorkflow.run` and the provider
  // transports reduce exceptions): a message could carry request text or a header value.
  def exceptionName(e: Throwable): String = e.getClass.getSimpleName

  private def exceptionJson(stage: String, name: String): ujson.Obj =
    ujson.Obj("stage" -> stage, "class" -> name)

  private def strs(v: Vector[String]): ujson.Arr = ujson.Arr.from(v.map(ujson.Str(_)))

  private def optS(s: Option[String]): ujson.Value = s.fold[ujson.Value](ujson.Null)(ujson.Str(_))

  private def usd(b: BigDecimal): String = b.bigDecimal.stripTrailingZeros.toPlainString

  // The fallback prompt set: `base` with the synthesis prompt and schema of `fb`'s configuration.
  def fallbackPrompts(base: PromptSet, promptsDir: Path, fb: RuntimeConfig) =
    for
      p <- PromptTemplate.load(promptsDir, fb.prompts.synthesis)
      s <- JsonSchema.load(promptsDir.resolve(fb.prompts.synthesisSchema))
    yield base.copy(synthesis = p, synthesisSchema = s)

  private def abstention(r: AbstainReason): ujson.Obj =
    ujson.Obj("code" -> r.code, "explanation" -> r.explanation)

  // The replayed checks of one reply; an exception in them costs only that call's diagnosis.
  private def diagnosis(s: CaptureSetup, c: CapturedCall): ujson.Value =
    val schemaOf = if c.phase == Fallback then s.fallback.map(_.synthesisSchema) else None
    val synth    = schemaOf.getOrElse(s.prompts.synthesisSchema)
    val max      = s.cfg.evidence.maxClaims
    try
      c.text.fold[ujson.Value](ujson.Null) { t =>
        if c.stage == "planner" then
          OutputDiagnosis.of(t, OutputDiagnosis.plannerSteps(_, s.prompts.plannerSchema, s.cfg))
        else OutputDiagnosis.of(t, OutputDiagnosis.synthesisSteps(_, synth, max))
      }
    catch case NonFatal(e) => ujson.Obj("exception" -> exceptionName(e))

  private def callJson(s: CaptureSetup, c: CapturedCall): ujson.Obj =
    ujson.Obj(
      "index"            -> c.index.toDouble,
      "phase"            -> c.phase,
      "stage"            -> c.stage,
      "maxTokens"        -> c.maxTokens.toDouble,
      "systemPromptHash" -> c.systemHash,
      "stopReason"       -> optS(c.stopReason),
      "inputTokens"      -> c.usage.fold[ujson.Value](ujson.Null)(u => u.inputTokens.toDouble),
      "outputTokens"     -> c.usage.fold[ujson.Value](ujson.Null)(u => u.outputTokens.toDouble),
      "failure"          -> optS(c.failure),
      "rawText"          -> optS(c.text),
      "diagnosis"        -> diagnosis(s, c),
      "requestUserText"  -> c.user
    )

  // `r` is the workflow's result, or the class name of the exception that ended it.
  private def workflowJson(
      r: Either[String, Either[WorkflowFailure, WorkflowResult]],
      planner: RecordingPlanner,
      synth: RecordingSynthesizer
  ): ujson.Obj =
    val res = r.toOption.flatMap(_.toOption)
    ujson.Obj(
      "exception"       -> optS(r.left.toOption),
      "failure"         -> optS(r.toOption.flatMap(_.left.toOption).map(_.message)),
      "queryId"         -> optS(res.map(_.queryId)),
      "abstention"      -> res.flatMap(_.abstention).fold[ujson.Value](ujson.Null)(abstention),
      "answerStatus"    -> optS(res.flatMap(_.verification).map(_.answerStatus.wire)),
      "evidenceIds"     -> res.fold(0)(_.answer.evidenceIds.size).toDouble,
      "plannerErrors"   -> strs(planner.last.fold(Vector.empty[String])(_.attempts)),
      "synthesisErrors" -> strs(synth.last.fold(Vector.empty[String])(_._2.attempts)),
      "auditRef"        -> optS(res.flatMap(_.auditRef))
    )

  private def checkJson(c: ClaimCheck): ujson.Obj =
    ujson.Obj(
      "claimId" -> c.claim.claimId,
      "kind"    -> c.claim.kind.wire,
      "status"  -> c.status.wire,
      "kept"    -> c.kept,
      "reasons" -> strs(c.reasons)
    )

  // One synthesis of the recorded input with the fallback prompts, then the verifier.
  private def fallbackJson(
      s: CaptureSetup,
      llm: BudgetedLlm,
      transport: CapturingTransport,
      fb: PromptSet,
      in: SynthesisInput
  ): ujson.Obj =
    transport.phase(Fallback)
    val synth = LlmAnswerSynthesizer(llm, fb, s.cfg, s.blocks, s.cfg.evidence.maxClaims)
    val r     = synth.synthesize(in)
    val base  = ujson.Obj(
      "synthesisPrompt" -> fb.synthesis.version,
      "synthesisSchema" -> fb.synthesisSchema.id,
      "errors"          -> strs(r.attempts)
    )
    r.outcome match
      case Left(why) =>
        base("outcome") = why.code
        base("abstention") = abstention(why)
      case Right(out) =>
        val v = ClaimVerifier(s.cfg).verify(out.claims, in.bundle, in.missing)
        base("outcome") = OutputDiagnosis.Accepted
        base("answerStatus") = v.answerStatus.wire
        base("abstainsAfterVerification") = v.abstain
        base("claims") = ujson.Arr.from(v.checks.map(checkJson))
    base

  // The capture of one question. Never throws for a model or storage failure; the result is the
  // capture document, which the caller writes.
  def run(
      s: CaptureSetup,
      transport: CapturingTransport,
      llm: BudgetedLlm,
      limits: (Int, BigDecimal),
      question: String,
      sessionId: String,
      createdAt: String
  ): ujson.Obj =
    val c       = s.cfg
    val planner = RecordingPlanner(LlmQueryPlanner(llm, s.prompts, c))
    val synth   = RecordingSynthesizer(
      LlmAnswerSynthesizer(llm, s.prompts, c, s.blocks, c.evidence.maxClaims)
    )
    val wf = CollaborationWorkflow(
      c,
      s.prompts,
      s.reads,
      planner,
      synth,
      QueryVectorSource.Disabled,
      s.indexName,
      s.metric,
      s.estimator,
      s.sink,
      s.clock,
      s.mode,
      Some(llm.modelId),
      () => llm.records,
      s.configVersion
    )
    transport.phase(Primary)
    // Guarded as `RagWorkflow.run` guards it: an exception keeps the calls already recorded.
    val result: Either[String, Either[WorkflowFailure, WorkflowResult]] =
      try Right(wf.run(question, sessionId, createdAt))
      catch
        case NonFatal(e) => Left(exceptionName(e))
    // After a workflow exception no fallback call is made: the run ends with what it recorded.
    val fallback: Option[ujson.Obj] =
      if result.isLeft then None
      else
        for
          fb      <- s.fallback
          (in, _) <- synth.last
        yield
          try fallbackJson(s, llm, transport, fb, in)
          catch
            case NonFatal(e) =>
              val name = exceptionName(e)
              ujson.Obj("outcome" -> ExceptionOutcome, "exception" -> name)
    val exception = result.left.toOption
      .map(exceptionJson("workflow", _))
      .orElse(
        fallback.flatMap(f => f.value.get("exception")).map(e => exceptionJson(Fallback, e.str))
      )
    val versions = s.prompts.versions.map((k, v) => (k, ujson.Str(v)))
    ujson.Obj(
      "format"       -> Format,
      "exception"    -> exception.getOrElse(ujson.Null),
      "mode"         -> s.mode,
      "createdAt"    -> createdAt,
      "sessionId"    -> sessionId,
      "question"     -> question,
      "modelId"      -> llm.modelId,
      "versions"     -> ujson.Obj.from(versions),
      "queryVectors" -> "disabled (as the service composes them)",
      "limits"       -> ujson.Obj(
        "callLimit"            -> limits._1.toDouble,
        "budgetUsd"            -> usd(limits._2),
        "processCapUsd"        -> usd(c.llm.maxTotalUsdPerProcess),
        "maxOutputAttempts"    -> c.llm.maxOutputAttempts.toDouble,
        "maxTransportAttempts" -> c.llm.maxTransportAttempts.toDouble,
        "plannerMaxTokens"     -> c.llm.plannerMaxTokens.toDouble,
        "synthesisMaxTokens"   -> c.llm.synthesisMaxTokens.toDouble
      ),
      "workflow"      -> workflowJson(result, planner, synth),
      "fallback"      -> fallback.getOrElse(ujson.Null),
      "providerCalls" -> llm.callsUsed.toDouble,
      "spentUsd"      -> usd(llm.spentUsd),
      "calls"         -> ujson.Arr.from(transport.captured.map(callJson(s, _)))
    )

  // The last-resort document when building the capture itself threw: the raw replies without
  // diagnosis, so the paid calls are never lost.
  def minimal(transport: CapturingTransport, llm: BudgetedLlm, name: String): ujson.Obj =
    def raw(c: CapturedCall) = ujson.Obj(
      "index"           -> c.index.toDouble,
      "phase"           -> c.phase,
      "stage"           -> c.stage,
      "stopReason"      -> optS(c.stopReason),
      "failure"         -> optS(c.failure),
      "rawText"         -> optS(c.text),
      "requestUserText" -> c.user
    )
    ujson.Obj(
      "format"        -> Format,
      "exception"     -> exceptionJson("capture", name),
      "workflow"      -> ujson.Null,
      "fallback"      -> ujson.Null,
      "providerCalls" -> llm.callsUsed.toDouble,
      "spentUsd"      -> usd(llm.spentUsd),
      "calls"         -> ujson.Arr.from(transport.captured.map(raw))
    )

// The human-run entry point. From the human's own terminal (never by an agent; it calls the
// provider unless `--dry-run` is given):
//
//   sbt -batch "rag/runMain scholarchain.rag.runtime.dev.RawCaptureMain
//        --run-root <run dir> --store <store dir> --er-decisions <ER dir> --audit <new dir>
//        --question-file <file> --capture <new file> --max-calls N --budget-usd X
//        [--config <hocon>] [--fallback-config <hocon>] [--prompts-dir <dir>] [--dry-run]"
//
// Order of checks: arguments, the tool ceiling, and output paths, wire logging, configuration and
// prompts, then the key (not for --dry-run), all before any data directory is opened (`prepare`).
// Anthropic provider only. Exit codes: 0 capture written; 1 refused or failed before or while
// writing; 3 capture written, but an exception ended the workflow or the fallback.
object RawCaptureMain:
  // The tool's own hard ceiling (work order 44, P14-I-3), whatever the flags or configuration say.
  val MaxCallsCeiling: Int         = 3
  val BudgetCeilingUsd: BigDecimal = BigDecimal("0.05")

  val ExceptionExit: Int = 3

  private val Options = Set(
    "run-root",
    "store",
    "er-decisions",
    "audit",
    "question-file",
    "capture",
    "max-calls",
    "budget-usd",
    "config",
    "fallback-config",
    "prompts-dir"
  )

  private val Flags = Set("dry-run")

  // `exception` is the class name of an exception that ended the workflow or the fallback; the
  // capture was still written.
  final case class Result(line: String, json: ujson.Obj, path: Path, exception: Option[String]):
    def exitCode: Int = if exception.isDefined then ExceptionExit else 0

  // Everything checked and loaded before any data directory is opened.
  final case class Prepared(
      cli: Cli,
      rag: RagConfig,
      cfg: RuntimeConfig,
      prompts: PromptSet,
      fallback: Option[PromptSet],
      key: Option[ApiKey],
      dry: Boolean,
      limits: (Int, BigDecimal),
      audit: Path,
      capture: Path,
      question: String,
      workDir: Path
  )

  def main(args: Array[String]): Unit =
    run(args.toVector, IngestionMain.systemDeps, Paths.get("").toAbsolutePath) match
      case Left(e) =>
        System.err.println(s"raw capture refused or failed: $e")
        sys.exit(1)
      case Right(r) =>
        println(r.line)
        r.exception.foreach { name =>
          System.err.println(
            s"raw capture: an exception ($name) ended the run; the capture ${r.path} holds every " +
              "raw reply recorded before it"
          )
          sys.exit(r.exitCode)
        }

  private def joinErrs(e: Vector[String]): String = e.mkString("; ")

  private def required[A](name: String, v: Option[A]): Either[String, A] =
    v.toRight(s"--$name is required")

  private def callsOf(cli: Cli): Either[String, Int] =
    for
      n <- cli.int("max-calls").flatMap(required("max-calls", _))
      _ <- Either.cond(n >= 1, (), "--max-calls must be at least 1")
      _ <- Either.cond(
        n <= MaxCallsCeiling,
        (),
        s"--max-calls $n exceeds the tool ceiling of $MaxCallsCeiling calls"
      )
    yield n

  // A positive, finite decimal; `Infinity`, `NaN`, and non-numbers are refused, never thrown.
  private def budgetOf(cli: Cli): Either[String, BigDecimal] =
    for
      s <- required("budget-usd", cli.str("budget-usd"))
      b <- Try(BigDecimal(s.trim)).toOption
        .filter(_ > 0)
        .toRight("--budget-usd must be a positive finite number of US dollars")
      _ <- Either.cond(
        b <= BudgetCeilingUsd,
        (),
        s"--budget-usd $s exceeds the tool ceiling of $$${usd(BudgetCeilingUsd)}"
      )
    yield b

  private def usd(b: BigDecimal): String = b.bigDecimal.stripTrailingZeros.toPlainString

  // The run's limits: the lowest of the flag, the configured per-run limit, and the tool ceiling.
  def limitsOf(calls: Int, budget: BigDecimal, cfg: RuntimeConfig): (Int, BigDecimal) =
    (
      Vector(calls, cfg.llm.maxCallsPerRun, MaxCallsCeiling).min,
      Vector(budget, cfg.llm.budgetUsdPerRun, BudgetCeilingUsd).min
    )

  // The real path of `p`: its deepest existing ancestor with every link resolved, followed by the
  // rest of `p`, none of which exists. An existing entry that cannot be resolved (a dangling link)
  // is refused.
  def realOf(p: Path): Either[String, Path] =
    @tailrec def go(cur: Path, rest: List[Path]): Either[String, Path] =
      if Files.exists(cur, LinkOption.NOFOLLOW_LINKS) then
        Try(cur.toRealPath()).toOption
          .map(r => rest.foldLeft(r)(_.resolve(_)))
          .toRight(s"$cur cannot be resolved to a real path")
      else
        Option(cur.getParent) match
          case Some(parent) => go(parent, cur.getFileName :: rest)
          case None         => Right(rest.foldLeft(cur)(_.resolve(_)))
    go(p.toAbsolutePath.normalize, Nil)

  // The repository root: the nearest ancestor of `dir` (itself included) that holds `.git`.
  private def repoRoot(dir: Path): Option[Path] =
    Iterator
      .iterate(Option(dir))(_.flatMap(d => Option(d.getParent)))
      .takeWhile(_.isDefined)
      .flatten
      .find(d => Files.exists(d.resolve(".git"), LinkOption.NOFOLLOW_LINKS))

  private def lower(p: Path): String = p.toString.toLowerCase(Locale.ROOT)

  // Case-insensitive (APFS is), on whole path components.
  private def within(p: Path, root: Path): Boolean =
    val (a, r) = (lower(p), lower(root))
    a == r || a.startsWith(if r.endsWith("/") then r else r + "/")

  // The forbidden roots: the working directory and the repository root, lexical and real.
  private def rootsOf(workDir: Path): Either[String, Vector[Path]] =
    realOf(workDir).map { real =>
      Vector(workDir.toAbsolutePath.normalize, real) ++ repoRoot(real)
    }

  // Absolute and normalized; outside the working directory and the repository root, judged on
  // both the lexical and the real path, case-insensitively.
  def outside(name: String, p: Path, workDir: Path): Either[String, Path] =
    val abs = p.toAbsolutePath.normalize
    for
      roots <- rootsOf(workDir)
      real  <- realOf(abs)
      _     <- Either.cond(
        !roots.exists(r => within(abs, r) || within(real, r)),
        (),
        s"--$name must lie outside the working directory $workDir and the repository " +
          s"(real path $real)"
      )
    yield abs

  private def readQuestion(p: Path): Either[String, String] =
    try
      val q = new String(Files.readAllBytes(p), StandardCharsets.UTF_8).trim
      Either.cond(q.nonEmpty, q, s"$p holds no question")
    catch case NonFatal(e) => Left(s"cannot read $p: ${e.getClass.getSimpleName}")

  private def snapshotOf(runRoot: Path): Either[String, String] =
    val p = runRoot.resolve("export").resolve(LocalRuntime.DynamoDbManifest)
    try
      val text = new String(Files.readAllBytes(p), StandardCharsets.UTF_8)
      Json.decode[LoadManifest](text).map(_.provenance.snapshot).left.map(m => s"$p: $m")
    catch case NonFatal(e) => Left(s"cannot read $p: ${e.getClass.getSimpleName}")

  // Creates the capture file; never overwrites (CREATE_NEW does not follow a link at `path`).
  def writeCapture(path: Path, o: ujson.Obj): Either[String, Path] =
    try
      Option(path.getParent).foreach(Files.createDirectories(_))
      val bytes = ujson.write(o, indent = 2).getBytes(StandardCharsets.UTF_8)
      Files.write(path, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
      Right(path)
    catch case NonFatal(e) => Left(s"cannot write $path: ${e.getClass.getSimpleName}")

  private def blocksOf(rag: RagConfig, metric: DistanceMetric, est: TokenEstimator, p: PromptSet) =
    val sc     = rag.semanticContext
    val limits =
      SemanticContextLimits(
        sc.maxHits,
        sc.tokenBudget,
        sc.maxTextCodePointsPerHit,
        sc.minTextCodePoints
      )
    SemanticContextBuilder(limits, metric, est, p.semanticBlockSchema)

  def run(args: Vector[String], deps: IngestionMain.Deps, workDir: Path): Either[String, Result] =
    prepare(args, deps, workDir).flatMap(execute(_, deps))

  private def absent(name: String, p: Path, what: String): Either[String, Unit] =
    Either.cond(!Files.exists(p, LinkOption.NOFOLLOW_LINKS), (), s"--$name $p exists; $what")

  // Every check that needs no data directory and no provider call, in order.
  def prepare(
      args: Vector[String],
      deps: IngestionMain.Deps,
      workDir: Path
  ): Either[String, Prepared] =
    for
      cli      <- Cli.parse(args, Options, Flags)
      callsArg <- callsOf(cli)
      budget   <- budgetOf(cli)
      capture  <- cli.path("capture").flatMap(outside("capture", _, workDir))
      _        <- absent("capture", capture, "it is never overwritten")
      audit    <- cli.path("audit").flatMap(outside("audit", _, workDir))
      _        <- absent("audit", audit, "give a new audit directory")
      question <- cli.path("question-file").flatMap(readQuestion)
      dry = cli.flags("dry-run")
      _   <- IngestionMain.wireLogCheck(!dry, deps)
      rag <- RagConfig.load(cli.optPath("config")).left.map(joinErrs)
      cfg <- RuntimeConfig.load(cli.optPath("config")).left.map(joinErrs)
      _   <- Either.cond(
        cfg.llm.provider == LlmProviderKind.Anthropic,
        (),
        "the raw capture supports runtime.llm.provider = anthropic only"
      )
      promptsDir = cli.optPath("prompts-dir").getOrElse(Paths.get("prompts"))
      prompts <- PromptSet.load(promptsDir, cfg.prompts)
      fbCfg   <- cli.optPath("fallback-config") match
        case None    => Right(None)
        case Some(f) => RuntimeConfig.load(Some(f)).left.map(joinErrs).map(Some(_))
      fallback <- fbCfg match
        case None    => Right(None)
        case Some(f) => RawCapture.fallbackPrompts(prompts, promptsDir, f).map(Some(_))
      key <-
        if dry then Right(None)
        else ApiKey.fromEnv(cfg.llm.anthropic.apiKeyEnv, deps.env).map(Some(_))
      limits = limitsOf(callsArg, budget, cfg)
    yield Prepared(
      cli,
      rag,
      cfg,
      prompts,
      fallback,
      key,
      dry,
      limits,
      audit,
      capture,
      question,
      workDir
    )

  // The one summary line printed on stdout.
  def lineOf(mode: String, calls: Int, doc: ujson.Obj, path: Path): String =
    def at(o: ujson.Value, k: String): ujson.Value =
      o.objOpt.flatMap(_.get(k)).getOrElse(ujson.Null)
    val ab   = at(doc("workflow"), "abstention")
    val code = if ab.isNull then "none" else ab("code").str
    val fb   = doc("fallback")
    val fbo  = if fb.isNull then "none" else fb("outcome").str
    val ex   = doc("exception")
    val exs  = if ex.isNull then "none" else s"${ex("stage").str}:${ex("class").str}"
    Vector(
      s"RAW-CAPTURE mode=$mode",
      s"provider_calls=$calls",
      s"spent_usd=${doc("spentUsd").str}",
      s"abstention=$code",
      s"fallback=$fbo",
      s"exception=$exs",
      s"capture=$path"
    ).mkString(" ")

  private def execute(p: Prepared, deps: IngestionMain.Deps): Either[String, Result] =
    import p.*
    val l = cfg.llm
    for
      runRoot  <- cli.path("run-root")
      store    <- cli.path("store")
      er       <- cli.path("er-decisions")
      model    <- EmbeddingModelSpec.of(rag)
      vset     <- LocalSettings.vectors(rag.vectors, model).left.map(joinErrs)
      settings <- LocalRuntimeSetup.settings(rag, cfg, model).left.map(joinErrs)
      snapshot <- snapshotOf(runRoot)
      rt       <- LocalRuntime
        .open(runRoot, store, audit, settings, deps.clock, deps.sleeper, Some(er))
        .left
        .map(_.message)
      inner = key match
        case Some(k) =>
          val http = deps.transport(l.connectTimeoutMillis)
          AnthropicMessages(l.anthropic, l.effectiveModelId, k, http, l.requestTimeoutMillis)
        case None => DryRunTransport(l.effectiveModelId)
      transport = CapturingTransport(inner)
      estimator = Utf8UpperBoundEstimator(rag.embedding.perTextOverheadTokens)
      llm       = BudgetedLlm(
        transport,
        LlmPrices(l.inputUsdPerMtok, l.outputUsdPerMtok),
        limits._1,
        limits._2,
        estimator,
        l.maxTransportAttempts,
        l.backoffBaseMillis,
        l.backoffMaxMillis,
        deps.clock,
        deps.sleeper,
        ProcessSpendCap.of(l, ProcessSpendCap.StdErr)
      )
      setup = CaptureSetup(
        cfg,
        prompts,
        fallback,
        LocalRuntimeReads(rt, snapshot),
        blocksOf(rag, vset.distanceMetric, estimator, prompts),
        k => VectorIndexSpecs.forKind(vset, k).indexName,
        vset.distanceMetric,
        estimator,
        LocalRuntimeAudit(rt),
        deps.clock,
        if dry then "dry-run" else "raw-capture",
        s"rag-config-${rag.configVersion}"
      )
      created = Instant.ofEpochMilli(deps.clock.nowMillis()).toString
      doc     =
        try
          try RawCapture.run(setup, transport, llm, limits, question, "raw-capture", created)
          catch
            case NonFatal(e) =>
              RawCapture.minimal(transport, llm, RawCapture.exceptionName(e))
        finally llm.close()
      // checked again at write time: a link may have appeared since `prepare`
      _    <- outside("capture", capture, workDir)
      path <- writeCapture(capture, doc)
    yield
      val ex = doc("exception")
      Result(
        lineOf(setup.mode, llm.callsUsed, doc, path),
        doc,
        path,
        Option.when(!ex.isNull)(ex("class").str)
      )
