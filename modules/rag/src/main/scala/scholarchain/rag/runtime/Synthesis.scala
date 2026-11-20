package scholarchain.rag.runtime

import scholarchain.core.*
import scholarchain.rag.context.{ContextCandidate, SemanticContextBuilder}

// ---------------------------------------------------------------------------------------------
// Stage 8, AnswerSynthesisAgent (LLM). Prompt answer-synthesis-v3 and schema
// answer-synthesis-output-v2: typed claims, each with its kind, cited evidence IDs, and the
// structured values it asserts, every quantity with explicit anchors (researcherId,
// otherResearcherId, windowName). The question and every retrieved text sit in delimited
// untrusted blocks; graph facts are given as exact JSON, and the deterministic missing-evidence
// entries with their `missing:<n>` IDs. The output is validated against the schema and typed
// parsing with bounded retries. No chain-of-thought is requested, accepted, or stored.
// ---------------------------------------------------------------------------------------------

final case class ClaimQuantity(
    field: QuantityField,
    researcherId: Option[String],
    otherResearcherId: Option[String],
    windowName: Option[String],
    isChange: Boolean,
    value: BigDecimal
)

final case class ClaimValues(
    researcherIds: Vector[String],
    windowName: Option[String],
    quantities: Vector[ClaimQuantity],
    works: Vector[WorkRef],
    path: Option[Vector[String]],
    communityId: Option[String],
    componentId: Option[String]
):
  def isEmpty: Boolean =
    val ids = researcherIds.isEmpty && path.isEmpty && communityId.isEmpty && componentId.isEmpty
    ids && windowName.isEmpty && quantities.isEmpty && works.isEmpty

object ClaimValues:
  val Empty: ClaimValues =
    ClaimValues(Vector.empty, None, Vector.empty, Vector.empty, None, None, None)

final case class Claim(
    claimId: String,
    kind: ClaimKind,
    text: String,
    evidenceIds: Vector[String],
    values: ClaimValues,
    uncertainty: Option[String]
)

// `ignoredMissingEvidence`: the model's optional free `missingEvidence` strings. They are parsed
// so a model that emits them is not malformed, and are never shown, stored, or verified (M1).
final case class SynthesisOutput(claims: Vector[Claim], ignoredMissingEvidence: Vector[String])

// Typed parsing of a schema-valid synthesis object.
object SynthesisParser:
  private type Fields = collection.Map[String, ujson.Value]

  private type Parsed[A] = Either[String, Vector[A]]

  private val noClaims: Parsed[Claim] = Right(Vector.empty)

  private val noQuantities: Parsed[ClaimQuantity] = Right(Vector.empty)

  private def strs(v: Option[ujson.Value]): Vector[String] =
    v.flatMap(_.arrOpt).toVector.flatten.flatMap(_.strOpt)

  private def optStr(o: Fields, k: String): Option[String] =
    o.get(k).flatMap(_.strOpt).map(_.trim).filter(_.nonEmpty)

  private def arr(o: Fields, k: String): Vector[ujson.Value] =
    o.get(k).flatMap(_.arrOpt).toVector.flatten

  private def quantity(q: ujson.Value): Either[String, ClaimQuantity] =
    val o = q.obj
    // Fixed error text (B04b-7): a value the model chose is never echoed into a retry note.
    QuantityField.fromWire(o("field").str).toRight("a quantity field is not allowlisted").map { f =>
      val change = o.get("isChange").flatMap(_.boolOpt).getOrElse(false)
      val value  = BigDecimal.decimal(o("value").num)
      val r      = optStr(o, "researcherId")
      ClaimQuantity(f, r, optStr(o, "otherResearcherId"), optStr(o, "windowName"), change, value)
    }

  private def addQuantity(acc: Parsed[ClaimQuantity], q: ujson.Value): Parsed[ClaimQuantity] =
    acc.flatMap(v => quantity(q).map(v :+ _))

  private def work(w: ujson.Value): WorkRef =
    WorkRef(w("workId").str, w.obj.get("title").flatMap(_.strOpt))

  private def values(vo: Fields, qs: Vector[ClaimQuantity]): ClaimValues =
    val path = vo.get("path").flatMap(_.arrOpt).map(_.toVector.flatMap(_.strOpt))
    ClaimValues(
      strs(vo.get("researcherIds")).distinct,
      optStr(vo, "windowName"),
      qs,
      arr(vo, "works").map(work),
      path,
      optStr(vo, "communityId"),
      optStr(vo, "componentId")
    )

  private def claim(c: ujson.Value): Either[String, Claim] =
    val o  = c.obj
    val vo = o("values").obj
    for
      kind <- ClaimKind.fromWire(o("kind").str).toRight("a claim kind is not allowlisted")
      qs   <- arr(vo, "quantities").foldLeft(noQuantities)(addQuantity)
    yield
      val ev   = strs(o.get("evidenceIds")).distinct
      val text = o("text").str.trim
      val unc  = optStr(o, "uncertainty")
      Claim(o("claimId").str, kind, text, ev, values(vo, qs), unc)

  private def addClaim(acc: Parsed[Claim], c: ujson.Value): Parsed[Claim] =
    acc.flatMap(v => claim(c).map(v :+ _))

  // `missingEvidence` is optional in v2 and ignored (see [[SynthesisOutput]]).
  def parse(js: ujson.Value): Either[String, SynthesisOutput] =
    val claims = js("claims").arr.toVector.foldLeft(noClaims)(addClaim)
    claims.flatMap { cs =>
      val missing = strs(js.obj.get("missingEvidence"))
      if cs.map(_.claimId).distinct.size != cs.size then Left("claimIds repeat")
      else Right(SynthesisOutput(cs, missing))
    }

// What the synthesizer is given.
final case class SynthesisInput(
    question: String,
    draft: PlanDraft,
    subjects: Vector[Candidate],
    disclosures: Vector[String],
    missing: Vector[String],
    bundle: BuiltBundle
)

final case class SynthesisResult(
    outcome: Either[AbstainReason, SynthesisOutput],
    attempts: Vector[String]
)

trait AnswerSynthesizer:
  def synthesize(in: SynthesisInput): SynthesisResult

object SynthesisPrompt:
  private def window(n: NamedWindow): ujson.Obj =
    ujson.Obj(
      "name"      -> n.name,
      "startYear" -> n.window.startYear.toDouble,
      "endYear"   -> n.window.endYear.toDouble
    )

  private def researcher(c: Candidate): ujson.Obj =
    ujson.Obj("researcherId" -> c.researcherId, "name" -> c.displayName)

  def planJson(in: SynthesisInput): ujson.Obj =
    val d = in.draft
    ujson.Obj(
      "operation"     -> d.operation.wire,
      "window"        -> window(d.window),
      "compareWindow" -> d.compareWindow.fold[ujson.Value](ujson.Null)(window),
      "rankingMetric" -> d.metric.fold[ujson.Value](ujson.Null)(m => ujson.Str(m.wire)),
      "researchers"   -> ujson.Arr.from(in.subjects.map(researcher))
    )

  private def fact(i: EvidenceItem, f: GraphFact): ujson.Obj =
    ujson.Obj(
      "evidenceId"   -> i.evidenceId,
      "evidenceType" -> i.evidenceType.wire,
      "facts"        -> FactJson.of(f)
    )

  def graphFactsJson(b: BuiltBundle): ujson.Arr = ujson.Arr.from(b.graph.map((i, f) => fact(i, f)))

  private def cited(i: EvidenceItem, s: SemanticItem): ContextCandidate =
    val c = s.candidate
    ContextCandidate(c.indexName, c.metadata, c.distance, c.text, Vector(i.evidenceId))

  // The semantic-context-block-v1 of the bundle's semantic items, each citing its bundle item.
  def semanticBlock(b: BuiltBundle, builder: SemanticContextBuilder): Either[String, ujson.Obj] =
    builder.build(b.semantic.map((i, s) => cited(i, s)))

  def user(in: SynthesisInput, block: ujson.Obj): String =
    val notes   = in.disclosures.map(d => "- " + UntrustedText.neutralize(d))
    val plan    = UntrustedText.neutralize(ujson.write(planJson(in)))
    val missing = UntrustedText.neutralize(ujson.write(MissingEntries.json(in.missing)))
    val facts   = UntrustedText.neutralize(ujson.write(graphFactsJson(in.bundle)))
    Vector(
      UntrustedText.questionBlock(in.question),
      "PLAN\n" + plan,
      "DISCLOSURES\n" + notes.mkString("\n"),
      "MISSING_EVIDENCE (deterministic)\n" + missing,
      "GRAPH_FACTS (authoritative)\n" + facts,
      UntrustedText.contextBlock(ujson.write(block))
    ).mkString("\n\n")

  def fieldsText: String = QuantityField.values.map("- " + _.wire).mkString("\n")

final class LlmAnswerSynthesizer(
    llm: BudgetedLlm,
    prompts: PromptSet,
    cfg: RuntimeConfig,
    blocks: SemanticContextBuilder,
    maxClaims: Int
) extends AnswerSynthesizer:
  val system: Either[String, String] = prompts.synthesis.render(
    Map(
      "FIELDS"     -> SynthesisPrompt.fieldsText,
      "WINDOWS"    -> PlanRules.windowsText(cfg),
      "MAX_CLAIMS" -> maxClaims.toString
    )
  )

  def request(
      in: SynthesisInput,
      sys: String,
      previous: Option[String]
  ): Either[String, LlmRequest] =
    SynthesisPrompt.semanticBlock(in.bundle, blocks).map { block =>
      val user = SynthesisPrompt.user(in, block) + previous.fold("")(RetryNote.of)
      LlmRequest("synthesis", sys, user, cfg.llm.synthesisMaxTokens)
    }

  private def validated(text: String): Either[String, SynthesisOutput] =
    for
      js <- ModelJson.parse(text)
      errs = prompts.synthesisSchema.errors(js)
      _   <- Either.cond(errs.isEmpty, (), s"schema: ${errs.take(5).mkString("; ")}")
      out <- SynthesisParser.parse(js)
      _   <- Either.cond(out.claims.size <= maxClaims, (), s"more than $maxClaims claims")
    yield out

  private def malformed(n: Int, e: String): AbstainReason =
    AbstainReason.MalformedModelOutput(ModelStage.Synthesis, s"$n attempts; last: $e")

  private def attempt(in: SynthesisInput, sys: String, errs: Vector[String]) =
    request(in, sys, errs.lastOption).left.map(AbstainReason.RetrievalFailed(_)).flatMap { req =>
      llm.complete(req).left.map(AbstainReason.ofLlm)
    }

  def synthesize(in: SynthesisInput): SynthesisResult =
    @scala.annotation.tailrec
    def go(sys: String, n: Int, errs: Vector[String]): SynthesisResult =
      attempt(in, sys, errs) match
        case Left(why)    => SynthesisResult(Left(why), errs)
        case Right(reply) =>
          validated(reply.text) match
            case Right(out) => SynthesisResult(Right(out), errs)
            case Left(e)    =>
              if n < cfg.llm.maxOutputAttempts then go(sys, n + 1, errs :+ e)
              else SynthesisResult(Left(malformed(n, e)), errs :+ e)
    system match
      case Left(e) =>
        val why = AbstainReason.MalformedModelOutput(ModelStage.Synthesis, e)
        SynthesisResult(Left(why), Vector(e))
      case Right(sys) => go(sys, 1, Vector.empty)

// Gold-template claims (benchmark `--gold-plans`, no LLM): one claim per graph fact with the exact
// stored values, rendered so that every number in the text is a structured value. `extra` appends
// adversarial claims (for example a claim that follows an injection).
final class GoldClaimSynthesizer(cfg: RuntimeConfig, extra: SynthesisInput => Vector[Claim])
    extends AnswerSynthesizer:
  private val decimals = math.max(cfg.verification.minDoubleDecimals, 4)

  private def fmt(f: QuantityField, v: Double): BigDecimal =
    if f.integral || v.isWhole then BigDecimal(v.toLong)
    else BigDecimal(v).setScale(decimals, BigDecimal.RoundingMode.HALF_UP)

  private def quantity(q: FactQuantity): ClaimQuantity =
    val w = q.window.flatMap(cfg.nameOf)
    val v = fmt(q.field, q.value)
    ClaimQuantity(q.field, q.researcherId, q.otherResearcherId, w, q.derived, v)

  private def kindOf(k: FactKind): ClaimKind =
    import FactKind.*
    if k == Identity || k == CoauthorContext then ClaimKind.Identity
    else if Set(Path, NoPath, Edge, NoEdge).contains(k) then ClaimKind.PathHop
    else if k == Community || k == NeighbourCommunity then ClaimKind.Community
    else if k == Bridge then ClaimKind.Bridge
    else if k == Comparison then ClaimKind.Comparison
    else if k == Work then ClaimKind.Publication
    else ClaimKind.MetricValue

  private def phrase(q: ClaimQuantity): String =
    val name   = q.field.wire.toLowerCase.replace('_', ' ')
    val change = if q.isChange then " change" else ""
    s"$name$change is ${q.value.bigDecimal.toPlainString}"

  private def nameOf(f: GraphFact): String =
    f.researcherIds.headOption.map(r => f.names.getOrElse(r, r)).getOrElse(f.entityId)

  private def textOf(who: String, qs: Vector[ClaimQuantity]): String =
    if qs.isEmpty then s"The evidence records a publication of $who."
    else s"For $who: ${qs.map(phrase).mkString("; ")}."

  private def claimOf(item: EvidenceItem, f: GraphFact, i: Int): Option[Claim] =
    val plain  = f.quantities.filterNot(_.derived).take(4)
    val change = f.quantities.filter(_.derived).take(2)
    val qs     = (plain ++ change).map(quantity)
    val isWork = f.kind == FactKind.Work
    val text   = textOf(nameOf(f), qs)
    val ends   = qs.flatMap(q => q.researcherId.toVector ++ q.otherResearcherId)
    val comm   = Set(FactKind.Community, FactKind.NeighbourCommunity).contains(f.kind)
    val values = ClaimValues(
      (f.researcherIds.take(1) ++ ends).distinct,
      None,
      qs,
      if isWork then f.works else Vector.empty,
      None,
      f.communityId.filter(_ => comm),
      f.componentId.filter(_ => f.kind == FactKind.Component)
    )
    val claim = Claim(s"c${i + 1}", kindOf(f.kind), text, Vector(item.evidenceId), values, None)
    Option.when(qs.nonEmpty || isWork)(claim)

  private def semanticClaim(in: SynthesisInput): Option[Claim] =
    in.bundle.semantic.headOption.map { (item, _) =>
      val text = "Retrieved descriptive context is available for this question."
      val note = Some("descriptive context from retrieved text; not authoritative")
      Claim(
        s"c${in.bundle.graph.size + 1}",
        ClaimKind.SemanticDescription,
        text,
        Vector(item.evidenceId),
        ClaimValues.Empty,
        note
      )
    }

  def synthesize(in: SynthesisInput): SynthesisResult =
    val graph  = in.bundle.graph.zipWithIndex.flatMap((x, i) => claimOf(x._1, x._2, i))
    val claims = (graph ++ semanticClaim(in).toVector ++ extra(in)).take(cfg.evidence.maxClaims)
    SynthesisResult(Right(SynthesisOutput(claims, Vector.empty)), Vector.empty)
