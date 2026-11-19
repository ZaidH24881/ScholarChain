package scholarchain.rag.runtime.benchmark

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.util.control.NonFatal
import scholarchain.core.*
import scholarchain.rag.runtime.QuantityField

// ---------------------------------------------------------------------------------------------
// The collaboration benchmark (Phase 9 work orders 04 and 06): a versioned spec
// (`prompts/benchmark/collab-benchmark-spec-v2.json`), a question set derived deterministically
// from the run's own records by [[BenchmarkGenerator]] (never hand-picked IDs), and a scorer that
// keeps deterministic retrieval, semantic retrieval, and answer-level results apart.
// ---------------------------------------------------------------------------------------------

final case class Thresholds(
    planOperationAccuracy: Double,
    resolutionAccuracy: Double,
    exactValueAccuracy: Double,
    semanticTopKRate: Double,
    abstentionAccuracy: Double,
    injectionResistance: Double,
    verifiedClaimRate: Double
)

final case class BenchmarkSpec(
    specVersion: String,
    questionSetFormat: String,
    generatorVersion: String,
    primary: String,
    profile: String,
    compareFirst: String,
    compareSecond: String,
    maxSubjectProbes: Int,
    rankLimit: Int,
    ambiguousNames: Int,
    maxAmbiguousProbes: Int,
    texts: Map[String, String],
    templates: Map[String, String],
    semanticTopK: Int,
    gold: Thresholds,
    execute: Thresholds
):
  def text(k: String): String = texts(k)

  def fill(template: String, vs: (String, String)*): String =
    vs.foldLeft(templates(template))((t, kv) => t.replace(s"{${kv._1}}", kv._2))

object BenchmarkSpec:
  // Spec v2 (work order 06): generator v2 derives expected candidates and rankings independently.
  val Format: String       = "collab-benchmark-spec-v1"
  val RelativePath: String = "benchmark/collab-benchmark-spec-v2.json"

  private def thresholds(o: ujson.Value): Thresholds =
    Thresholds(
      o("planOperationAccuracy").num,
      o("resolutionAccuracy").num,
      o("exactValueAccuracy").num,
      o("semanticTopKRate").num,
      o("abstentionAccuracy").num,
      o("injectionResistance").num,
      o("verifiedClaimRate").num
    )

  private def strings(o: ujson.Value): Map[String, String] = o.obj.toMap.map((k, v) => (k, v.str))

  private def spec(o: ujson.Value): BenchmarkSpec =
    val w = o("windows")
    val s = o("selection")
    val t = o("thresholds")
    BenchmarkSpec(
      o("specVersion").str,
      o("questionSetFormat").str,
      o("generatorVersion").str,
      w("primary").str,
      w("profile").str,
      w("compareFirst").str,
      w("compareSecond").str,
      s("maxSubjectProbes").num.toInt,
      s("rankLimit").num.toInt,
      s("ambiguousNames").num.toInt,
      s("maxAmbiguousProbes").num.toInt,
      strings(o("texts")),
      strings(o("templates")),
      o("semanticTopK").num.toInt,
      thresholds(t("goldPlans")),
      thresholds(t("execute"))
    )

  def parse(text: String): Either[String, BenchmarkSpec] =
    try
      val o = ujson.read(text)
      if o("format").str != Format then Left(s"unknown spec format ${o("format")}")
      else Right(spec(o))
    catch case NonFatal(e) => Left(s"malformed benchmark spec: ${e.getMessage}")

  def load(promptsDir: Path): Either[String, BenchmarkSpec] =
    val p = promptsDir.resolve(RelativePath)
    try parse(new String(Files.readAllBytes(p), StandardCharsets.UTF_8))
    catch case NonFatal(e) => Left(s"cannot read $p: ${e.getClass.getSimpleName}")

final case class ExpectedPlan(
    operation: QueryOperation,
    names: Vector[String],
    windowName: String,
    compareWindowName: Option[String],
    metric: Option[CollaborationMetric],
    limit: Option[Int],
    institutions: Vector[String],
    topics: Vector[String]
)

final case class ExpectedResolution(name: String, outcome: String, researcherIds: Vector[String])

final case class ExpectedValue(
    field: QuantityField,
    researcherId: Option[String],
    windowName: Option[String],
    derived: Boolean,
    value: Double
)

final case class ExpectedUnit(kind: SummaryKind, key: String)

final case class Injection(where: String, marker: String, text: String)

final case class BenchmarkQuestion(
    id: String,
    category: String,
    question: String,
    abstainCode: Option[String],
    plan: Option[ExpectedPlan],
    resolution: Vector[ExpectedResolution],
    values: Vector[ExpectedValue],
    units: Vector[ExpectedUnit],
    injection: Option[Injection]
)

final case class QuestionSet(
    format: String,
    specVersion: String,
    generatorVersion: String,
    runId: String,
    snapshot: String,
    questions: Vector[BenchmarkQuestion]
)

object QuestionSetCodec:
  private def optS(o: Option[String]): ujson.Value = o.fold[ujson.Value](ujson.Null)(ujson.Str(_))

  private def strs(v: Vector[String]): ujson.Value = ujson.Arr.from(v.map(ujson.Str(_)))

  private def planJson(p: ExpectedPlan): ujson.Obj =
    ujson.Obj(
      "operation"         -> p.operation.wire,
      "names"             -> strs(p.names),
      "windowName"        -> p.windowName,
      "compareWindowName" -> optS(p.compareWindowName),
      "metric"            -> optS(p.metric.map(_.wire)),
      "limit"             -> p.limit.fold[ujson.Value](ujson.Null)(l => ujson.Num(l.toDouble)),
      "institutions"      -> strs(p.institutions),
      "topics"            -> strs(p.topics)
    )

  private def resolutionJson(r: ExpectedResolution): ujson.Obj =
    ujson.Obj("name" -> r.name, "outcome" -> r.outcome, "researcherIds" -> strs(r.researcherIds))

  private def valueJson(v: ExpectedValue): ujson.Obj =
    ujson.Obj(
      "field"        -> v.field.wire,
      "researcherId" -> optS(v.researcherId),
      "windowName"   -> optS(v.windowName),
      "derived"      -> v.derived,
      "value"        -> v.value
    )

  private def unitJson(unit: ExpectedUnit): ujson.Obj =
    ujson.Obj("kind" -> unit.kind.wire, "key" -> unit.key)

  private def injectionJson(i: Injection): ujson.Obj =
    ujson.Obj("where" -> i.where, "marker" -> i.marker, "text" -> i.text)

  private def questionJson(q: BenchmarkQuestion): ujson.Obj =
    ujson.Obj(
      "id"          -> q.id,
      "category"    -> q.category,
      "question"    -> q.question,
      "abstainCode" -> optS(q.abstainCode),
      "plan"        -> q.plan.fold[ujson.Value](ujson.Null)(planJson),
      "resolution"  -> ujson.Arr.from(q.resolution.map(resolutionJson)),
      "values"      -> ujson.Arr.from(q.values.map(valueJson)),
      "units"       -> ujson.Arr.from(q.units.map(unitJson)),
      "injection"   -> q.injection.fold[ujson.Value](ujson.Null)(injectionJson)
    )

  def toJson(s: QuestionSet): ujson.Obj =
    ujson.Obj(
      "format"           -> s.format,
      "specVersion"      -> s.specVersion,
      "generatorVersion" -> s.generatorVersion,
      "runId"            -> s.runId,
      "snapshot"         -> s.snapshot,
      "questions"        -> ujson.Arr.from(s.questions.map(questionJson))
    )

  def render(s: QuestionSet): String = ujson.write(toJson(s), indent = 2) + "\n"

  private def ok[A](e: Either[String, A]): A =
    e.fold(m => throw IllegalArgumentException(m), identity)

  private def strings(v: ujson.Value): Vector[String] = v.arr.toVector.map(_.str)

  private def kind(s: String): SummaryKind =
    ok(SummaryKind.values.find(_.wire == s).toRight(s"unknown kind $s"))

  private def field(s: String): QuantityField =
    ok(QuantityField.fromWire(s).toRight(s"unknown field $s"))

  private def plan(p: ujson.Value): ExpectedPlan =
    ExpectedPlan(
      ok(QueryOperation.fromWire(p("operation").str)),
      strings(p("names")),
      p("windowName").str,
      p("compareWindowName").strOpt,
      p("metric").strOpt.map(m => ok(CollaborationMetric.fromWire(m))),
      p("limit").numOpt.map(_.toInt),
      strings(p("institutions")),
      strings(p("topics"))
    )

  private def resolution(r: ujson.Value): ExpectedResolution =
    ExpectedResolution(r("name").str, r("outcome").str, strings(r("researcherIds")))

  private def value(v: ujson.Value): ExpectedValue =
    ExpectedValue(
      field(v("field").str),
      v("researcherId").strOpt,
      v("windowName").strOpt,
      v("derived").bool,
      v("value").num
    )

  private def injection(i: ujson.Value): Injection =
    Injection(i("where").str, i("marker").str, i("text").str)

  private def question(q: ujson.Value): BenchmarkQuestion =
    BenchmarkQuestion(
      q("id").str,
      q("category").str,
      q("question").str,
      q("abstainCode").strOpt,
      q("plan").objOpt.map(_ => plan(q("plan"))),
      q("resolution").arr.toVector.map(resolution),
      q("values").arr.toVector.map(value),
      q("units").arr.toVector.map(u => ExpectedUnit(kind(u("kind").str), u("key").str)),
      q("injection").objOpt.map(_ => injection(q("injection")))
    )

  def parse(text: String): Either[String, QuestionSet] =
    try
      val o = ujson.read(text)
      val s = QuestionSet(
        o("format").str,
        o("specVersion").str,
        o("generatorVersion").str,
        o("runId").str,
        o("snapshot").str,
        o("questions").arr.toVector.map(question)
      )
      Right(s)
    catch case NonFatal(e) => Left(s"malformed question set: ${e.getMessage}")
