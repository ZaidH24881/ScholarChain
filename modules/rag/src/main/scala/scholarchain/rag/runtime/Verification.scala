package scholarchain.rag.runtime

import scholarchain.core.*

// ---------------------------------------------------------------------------------------------
// Stage 9, ClaimVerificationAgent (deterministic code; no LLM verifies anything). Every claim is
// checked against the evidence bundle and the deterministic missing-evidence entries by typed
// value, with this rule table, applied in order (Phase 9 work order 06 repairs M1 and M2; work
// order 08 F1 and F2; work order 10 F5; work order 12 F7, subject closure):
//
//   R1  MISSING_EVIDENCE claim: kept (PARTIALLY_SUPPORTED, excluded from the answer status) only
//       when it cites at least one ID, every cited ID is a deterministic missing-evidence entry
//       (`missing:<n>`, [[MissingEntries]]), and it carries no structured value; its shown text
//       is then the cited entries' deterministic text, never the model's. Otherwise UNSUPPORTED.
//   R2  no cited evidence ID                                              -> UNSUPPORTED
//   R3  a cited ID that is not in the bundle                              -> UNSUPPORTED
//   R4  graph-fact kind citing no graph fact whose kind fits the claim kind
//       ([[ClaimKind.factKinds]]; semantic items never fit)               -> UNSUPPORTED
//   R5  SEMANTIC_DESCRIPTION asserting a quantity or a number             -> UNSUPPORTED
//   R5a SEMANTIC_DESCRIPTION citing no semantic context item (only graph facts or missing
//       entries; Phase 11 B04-1)                                          -> UNSUPPORTED
//   R5b SEMANTIC_DESCRIPTION whose text or uncertainty asserts a graph or relational fact: a
//       coauthorship, collaboration, co- verb, advisor, student, or colleague relation, a shared
//       work, a connection, path, edge, or hop, a community, component, k-core, or bridge role,
//       a rank, or a superlative ("strongest", "most central", "top"), found on the
//       [[NameFold.fold]] text by [[RelationalTerms]] (Phase 11 B04-1; precision repair B16a-1
//       and B16a-2: whole words, and graph-role nouns only in relational constructions, so
//       research areas such as "neural networks" or "community detection" are not assertions;
//       coverage repair B20-1 to B20-3: bundle-name possessives such as "Ada Lovelace's network",
//       definite, location, membership, and metric frames, rank as a verb, and shared-work and
//       advisor verbs only before a person reference).
//       The kind carries no checkable graph value, so no cited graph fact can back such a
//       statement; it must be made with a graph-fact kind.                -> UNSUPPORTED
//       The rule is a lexical, fail-closed backstop: a descriptive sentence that uses one of the
//       relational constructions is removed too, never verified; a paraphrase outside the list is
//       not caught.
//   R6  graph-fact kind with no checkable value (quantities, works, path, community or component
//       ID; also researcher IDs for IDENTITY and the window for TIME_WINDOW) -> UNSUPPORTED
//   R7  the text names a researcher of the bundle who is not among the claim's researcher IDs
//       (full display names, compared case- and accent-insensitively by [[NameFold.fold]])
//                                                                          -> UNSUPPORTED
//   R8  any structured value that differs from the cited fitting facts    -> CONFLICTING
//   R9  a number in the text or the uncertainty that is not one of its values -> UNSUPPORTED
//   R10 any value that is unanchored or not found in the cited fitting facts -> UNSUPPORTED.
//       Anchors (M2): a researcher-scoped quantity names its `researcherId`, a pair quantity also
//       its `otherResearcherId`, and both are among the claim's `researcherIds`; a community- or
//       component-scoped quantity needs the claim's `communityId` or `componentId` and is
//       compared only with facts of that ID; a quantity of a windowed fact names its window.
//       Quantity window (rulings-08 item 2, work order 14; F8): a quantity's own `windowName` is
//       a checked value ([[QuantityPart.WindowName]], tie FACT_WINDOW, [[quantityWindowTied]]):
//       on a fact quantity with a window it must be that window; on a derived comparison delta
//       it must be null or one of the COMPARISON fact's two compared windows, carried typed in
//       [[GraphFact.comparedWindows]] (never parsed from `detail`); on any other fact quantity
//       with no window (an IDENTITY MENTION_COUNT) it must be null. A quantity whose window is so
//       rejected is not found, and the years of a rejected window are not allowed numbers (R9).
//       Every field of [[ClaimValues]] ([[CheckedValue]]) and of [[ClaimQuantity]]
//       ([[QuantityPart]]) has one declared tie; a test compares those declarations with the
//       case classes' field names, so a new field with no tie fails.
//       Subject closure (rulings-07 item 2, work order 12; replaces the per-kind rules of work
//       orders 08 and 10). Every value type has exactly one declared tie ([[CheckedValue]]); there
//       is no "any claim researcher" fallback for any claim kind. Each cited fact has exactly one
//       tie mode ([[TieMode.of]]): (b) PAIRWISE for EDGE, NO_EDGE, PATH, and NO_PATH, whose
//       subjects are all their researchers; (a) SINGLE_SUBJECT for every other kind, whose subject
//       is its first researcher.
//         ANCHORED (mode a, named anchor): researcherIds (each ID is the subject of a cited
//                      fitting fact, or an end of a cited pairwise fact) and quantities (the M2
//                      anchors above; a researcher-scoped field is compared only with a
//                      single-subject fact whose subject is its researcherId, a pair field only
//                      with a pairwise fact that has both its ends, a community- or
//                      component-scoped field only with facts of the claim's ID, itself tied)
//         CLOSURE      a value from a single-subject source fact matches only when EVERY
//                      researcher of the claim's `researcherIds` is the subject of such a source
//                      fact carrying it ([[ClaimVerifier.holdsForAll]], mode a); a value from a
//                      pairwise source fact matches only when every end of that fact is in the
//                      claim's `researcherIds` ([[ClaimVerifier.closed]], mode b). A claim with
//                      no researcherIds holds nothing. Values: windowName, communityId,
//                      componentId, works
//         PAIRWISE     mode (b) only: path (or an empty path against a NO_PATH fact)
//       Source fact kinds per value: communityId from COMMUNITY, BRIDGE, METRIC, or RANKED_METRIC
//       facts, and from a NEIGHBOUR_COMMUNITY fact only when the claim states a
//       LINKS_INTO_COMMUNITY quantity whose researcherId is that fact's subject (a membership
//       claim carries none); componentId from COMPONENT, METRIC, or RANKED_METRIC facts; works of
//       a TEAM_SIZE claim from the maximumTeamWorkIds of METRIC or RANKED_METRIC facts (titles also
//       from WORK facts), of a PUBLICATION claim from WORK facts, and of any other kind from its
//       fitting facts; windowName from any fitting fact; a work's title from tied facts only. So
//       a work on Wen's METRIC fact never verifies for [Ada, Wen], whatever the claim kind, and an
//       edge work verifies only for a claim that lists both ends of the edge.
//       A value found only on another cited fact (the other subject's, a neighbour community the
//       claim does not state links into, a pairwise fact with an end outside researcherIds, or
//       one not held by every claim researcher) is not found -> UNSUPPORTED, never CONFLICTING.
//   R11 a value that matches only at fewer decimals -> PARTIALLY_SUPPORTED when another value
//       matched exactly, otherwise UNSUPPORTED
//   R12 otherwise                                                         -> VERIFIED
//
// Exact rules per value type: researcher IDs, community and component IDs, work IDs, and paths
// (or their reverse; an empty path asserts that no path was found, and matches a cited NO_PATH
// fact) are compared as exact strings with the cited facts; titles case- and space-insensitively;
// windows by configured name to the cited facts' year bounds; integral quantities exactly; a
// non-integral stored value matches when the claimed number equals the stored value rounded
// half-up to max(claimed decimals, `verification.min-double-decimals`). A change (`isChange`) is
// compared to the derived delta of the two cited metric rows. Numbers in text are found after
// removing identifiers and the bundle's researcher names; years of a stated window count (the
// claim's window, and a quantity's own window only when it is tied, see R10).
//
// Answer status (claims of R1's kept kind excluded): no kept claim (VERIFIED or
// PARTIALLY_SUPPORTED) -> the workflow abstains, with CONFLICTING if any claim conflicts else
// UNSUPPORTED; all VERIFIED -> VERIFIED; otherwise PARTIALLY_SUPPORTED. UNSUPPORTED and
// CONFLICTING claims are REMOVED: their text never reaches the summary, and in
// `AnswerResponse.claims` it is replaced by a fixed marker ([[RemovedClaim]]), with fixed
// uncertainty text, so unverified content is not spread; PARTIALLY_SUPPORTED claims stay, FLAGGED.
// ---------------------------------------------------------------------------------------------

final case class ClaimCheck(
    claim: Claim,
    status: VerificationStatus,
    reasons: Vector[String],
    citedKnown: Vector[String]
):
  def kept: Boolean =
    status == VerificationStatus.Verified || status == VerificationStatus.PartiallySupported

final case class VerificationResult(
    checks: Vector[ClaimCheck],
    answerStatus: VerificationStatus,
    abstain: Boolean
)

// The outcome of comparing one structured value with the cited evidence.
enum ValueOutcome:
  case Match, Conflict, NotFound, Imprecise

// The two tie modes of rulings-07 item 2. Every fact kind has exactly one; the match below lists
// every kind without a wildcard, so a new kind without a mode is a non-exhaustive match warning
// at compile time and a MatchError in the test that checks every kind.
enum TieMode(val wire: String):
  case SingleSubject extends TieMode("SINGLE_SUBJECT")
  case Pairwise      extends TieMode("PAIRWISE")

object TieMode:
  def of(k: FactKind): TieMode =
    import FactKind.*
    k match
      case Edge | NoEdge | Path | NoPath                                   => Pairwise
      case Identity | Metric | Comparison | Bridge | Component | Community => SingleSubject
      case RankedMetric | NeighbourCommunity | Work | CoauthorContext      => SingleSubject

// How a checked value is tied to the claim's researchers (see the header): ANCHORED by a named
// researcher, pair, or scoped ID (mode a); CLOSURE by its source fact's mode (a: held by every
// claim researcher; b: on a pairwise fact whose ends are all claim researchers); PAIRWISE, mode b
// only.
enum Tie:
  case Anchored, Closure, PairwiseOnly

// Every value type the verifier checks, each with exactly one declared tie (rulings-07 item 2).
// The tie is a constructor argument, so a value type without one does not compile, and
// [[ClaimVerifier]] checks exactly these values, in this order.
enum CheckedValue(val wire: String, val tie: Tie):
  case ResearcherIds extends CheckedValue("researcherIds", Tie.Anchored)
  case WindowName    extends CheckedValue("windowName", Tie.Closure)
  case Quantity      extends CheckedValue("quantities", Tie.Anchored)
  case Work          extends CheckedValue("works", Tie.Closure)
  case Path          extends CheckedValue("path", Tie.PairwiseOnly)
  case CommunityId   extends CheckedValue("communityId", Tie.Closure)
  case ComponentId   extends CheckedValue("componentId", Tie.Closure)

// How one field of a claim quantity is tied (rulings-08 items 2 and 3): SELECTS picks the fact
// quantity compared (same field; `isChange` equals `derived`); ANCHORED is the M2 anchor;
// FACT_WINDOW is [[ClaimVerifier.quantityWindowTied]]; COMPARED is [[ClaimVerifier.valueMatch]].
enum QuantityTie:
  case Selects, Anchored, FactWindow, Compared

// Every field of [[ClaimQuantity]], each with exactly one declared tie. A test compares these
// names with the case class's field names (as [[CheckedValue]] with [[ClaimValues]]).
enum QuantityPart(val wire: String, val tie: QuantityTie):
  case Field             extends QuantityPart("field", QuantityTie.Selects)
  case ResearcherId      extends QuantityPart("researcherId", QuantityTie.Anchored)
  case OtherResearcherId extends QuantityPart("otherResearcherId", QuantityTie.Anchored)
  case WindowName        extends QuantityPart("windowName", QuantityTie.FactWindow)
  case IsChange          extends QuantityPart("isChange", QuantityTie.Selects)
  case Value             extends QuantityPart("value", QuantityTie.Compared)

// The deterministic missing-evidence entries of one question (stage outputs only, never model
// text), each with the ID a MISSING_EVIDENCE claim cites: `missing:1`, `missing:2`, ...
object MissingEntries:
  val Prefix: String = "missing:"

  def ids(missing: Vector[String]): Vector[String] = missing.indices.toVector.map(i => idOf(i))

  def idOf(i: Int): String = s"$Prefix${i + 1}"

  private def entry(m: String, i: Int): ujson.Obj = ujson.Obj("missingId" -> idOf(i), "text" -> m)

  def json(missing: Vector[String]): ujson.Arr = ujson.Arr.from(missing.zipWithIndex.map(entry))

  // The deterministic text of the cited entries, in entry order.
  def textOf(cited: Vector[String], missing: Vector[String]): Vector[String] =
    missing.zipWithIndex.collect { case (m, i) if cited.contains(idOf(i)) => m }

// The fixed text that replaces a removed claim in `AnswerResponse.claims` (rulings-04 item 4).
object RemovedClaim:
  val Text: String = "[removed: this claim failed deterministic verification]"

  def uncertainty(s: VerificationStatus): String =
    s"Removed by claim verification (${s.wire}); its content is not shown."

object VerifierText:
  val R1Kept: String = "R1: restates deterministic missing-evidence entries"
  val R1: String     = "R1: a missing-evidence claim must cite only missing-evidence entries"
  val R2: String     = "R2: cites no evidence"
  val R3: String     = "R3: cites evidence not in the bundle"
  val R4: String     = "R4: cites no graph fact of a kind that fits the claim kind"
  val R5: String     = "R5: numbers from retrieved text are not authoritative"
  val R5a: String    = "R5a: a semantic description must cite a semantic context item"
  val R5b: String    = "R5b: a semantic description states a graph or relational fact; " +
    "graph facts need a graph-fact claim"
  val R6: String           = "R6: no checkable structured value"
  val R7: String           = "R7: names a researcher who is not among its researcherIds"
  val NoAnchor: String     = "is not anchored"
  val NotHeld: String      = "is not on a cited fact of each of its researchers"
  val NotClosed: String    = "is not on a cited pairwise fact whose ends are all its researchers"
  val WindowUntied: String = "names a window that the cited quantity does not carry"

final class ClaimVerifier(cfg: RuntimeConfig):
  import ValueOutcome.*
  import VerificationStatus.*
  import VerifierText.*

  private type Out = (ValueOutcome, String)

  private val IdToken = "[A-Za-z][A-Za-z0-9.+-]*:[^\\s,;()\"]+".r

  private val Grouped = "(?<![A-Za-z0-9])[0-9]{1,3}(?:,[0-9]{3})+(?:\\.[0-9]+)?"

  private val Plain = "(?<![A-Za-z0-9.])[0-9]+(?:\\.[0-9]+)?"

  private val Number = s"$Grouped|$Plain".r

  private val ok: Out = (Match, "")

  // The graph or relational phrases a text asserts (R5b), found by [[RelationalTerms.find]] on its
  // [[NameFold.fold]] form with the given (bundle researcher) names removed first, so a name such
  // as "Ada Most" is not read as a term. Whole words and relational constructions only (B16a-1).
  def relationalTerms(text: String, names: Iterable[String]): Vector[String] =
    RelationalTerms.find(text, names)

  // Numbers in `text` after identifiers and the given names are removed.
  def numbersIn(text: String, names: Iterable[String]): Vector[BigDecimal] =
    val ordered = names.toVector.filter(_.nonEmpty).sortBy(-_.length)
    val noNames = ordered.foldLeft(text)((t, n) => t.replace(n, " "))
    val noIds   = IdToken.replaceAllIn(noNames, " ")
    Number.findAllIn(noIds).toVector.map(s => BigDecimal(s.replace(",", "")))

  private def decimals(b: BigDecimal): Int = math.max(0, b.bigDecimal.stripTrailingZeros.scale)

  private def rounded(actual: Double, n: Int): BigDecimal =
    BigDecimal(actual).setScale(n, BigDecimal.RoundingMode.HALF_UP)

  // A JSON number loses trailing zeros (1.50 arrives as 1.5), so the claim is compared at
  // max(its decimals, the minimum); a match only at fewer decimals is imprecise.
  def valueMatch(field: QuantityField, claimed: BigDecimal, actual: Double): ValueOutcome =
    val d        = decimals(claimed)
    val integral = field.integral || actual.isWhole
    val enough   = math.max(d, cfg.verification.minDoubleDecimals)
    if integral && claimed.compare(BigDecimal(actual)) == 0 then Match
    else if integral then Conflict
    else if rounded(actual, enough).compare(claimed) == 0 then Match
    else if rounded(actual, d).compare(claimed) == 0 then Imprecise
    else Conflict

  private def windowOf(name: String): Option[YearWindow] = cfg.window(name).map(_.window)

  private def endsOf(q: ClaimQuantity): Set[String] =
    Set(q.researcherId, q.otherResearcherId).flatten

  // Why a quantity is not anchored (R10), if it is not: see the anchor rules in the header.
  def anchorProblem(q: ClaimQuantity, v: ClaimValues): Option[String] =
    val f       = q.field
    val outside = !endsOf(q).subsetOf(v.researcherIds.toSet)
    if f.researcherScoped && q.researcherId.isEmpty then Some("names no researcherId")
    else if f.pair && q.otherResearcherId.isEmpty then Some("names no otherResearcherId")
    else if outside then Some("names a researcher that is not in researcherIds")
    else if f.communityScoped && v.communityId.isEmpty then Some("needs the claim's communityId")
    else if f.componentScoped && v.componentId.isEmpty then Some("needs the claim's componentId")
    else None

  // The cited fitting facts a quantity may be compared with (community and component scope).
  private def scoped(q: ClaimQuantity, v: ClaimValues, facts: Vector[GraphFact]) =
    if q.field.communityScoped then facts.filter(_.communityId == v.communityId)
    else if q.field.componentScoped then facts.filter(_.componentId == v.componentId)
    else facts

  private def sameEnds(q: ClaimQuantity, fq: FactQuantity): Boolean =
    endsOf(q) == Set(fq.researcherId, fq.otherResearcherId).flatten

  // A quantity is compared only with facts whose subject is its anchor (rulings-07 item 2, M2): a
  // pair field with a pairwise fact that has both its ends; another researcher-scoped field with
  // a single-subject fact whose subject is its researcherId; an unscoped field (community or
  // component size) with the facts of the claim's scoped ID ([[scoped]]), whose tie is checked
  // as that ID's.
  def onAnchor(q: ClaimQuantity, f: GraphFact): Boolean =
    if q.field.pair then pairwise(f) && endsOf(q).subsetOf(f.researcherIds.toSet)
    else if q.field.researcherScoped then !pairwise(f) && subjectsOf(f) == q.researcherId.toVector
    else true

  // The fact quantities, with their facts, that a claim quantity may be compared with: on a cited
  // fitting fact of its anchor ([[scoped]], [[onAnchor]]), of the same field, derivation, and ends.
  private def sameOnAnchor(
      q: ClaimQuantity,
      v: ClaimValues,
      facts: Vector[GraphFact]
  ): Vector[(GraphFact, FactQuantity)] =
    for
      f  <- scoped(q, v, facts).filter(onAnchor(q, _))
      fq <- f.quantities
      if fq.field == q.field && fq.derived == q.isChange && sameEnds(q, fq)
    yield (f, fq)

  // The FACT_WINDOW tie of a quantity's own windowName (rulings-08 item 2, F8). No quantity window:
  // nothing to tie. A fact quantity with a window: that window. A derived comparison delta: one of
  // the fact's two typed compared windows. Any other fact quantity with no window: none may be
  // named. An unconfigured name ties nothing.
  def quantityWindowTied(q: ClaimQuantity, f: GraphFact, fq: FactQuantity): Boolean =
    q.windowName.map(windowOf) match
      case None          => true
      case Some(None)    => false
      case Some(Some(w)) =>
        if fq.window.isDefined then fq.window.contains(w)
        else if fq.derived then f.comparedWindows.exists((a, b) => a == w || b == w)
        else false

  private def quantity(q: ClaimQuantity, v: ClaimValues, facts: Vector[GraphFact]): Out =
    val name     = q.windowName.orElse(v.windowName)
    val label    = s"${q.field.wire} ${q.value}"
    val same     = sameOnAnchor(q, v, facts)
    val windowed = same.exists((_, fq) => !fq.derived && fq.window.isDefined)
    val w        = name.map(windowOf)
    val problem  = anchorProblem(q, v)
    val ws       = w.flatten
    val cands    = same.collect {
      case (f, fq) if fq.window.forall(ws.contains) && quantityWindowTied(q, f, fq) => fq
    }
    val noWindow = same.nonEmpty && same.forall(_._2.window.isEmpty)
    val untied   = q.windowName.isDefined && noWindow && cands.isEmpty
    val outs     = cands.map(fq => valueMatch(q.field, q.value, fq.value))
    val found    = cands.map(_.value).distinct.mkString(", ")
    if problem.isDefined then (NotFound, s"$label $NoAnchor: it ${problem.get}")
    else if name.isEmpty && windowed then (NotFound, s"$label $NoAnchor: it names no window")
    else if w.exists(_.isEmpty) then (NotFound, s"$label: its window is not configured")
    else if untied then (NotFound, s"$label $WindowUntied")
    else if cands.isEmpty then (NotFound, s"$label is not in the cited evidence")
    else if outs.contains(Match) then ok
    else if outs.contains(Imprecise) then (Imprecise, s"$label has too few decimals")
    else (Conflict, s"$label differs from the evidence ($found)")

  private def norm(s: String): String =
    s.toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ").trim

  private def semIds(s: SemanticItem): Vector[String] =
    s.candidate.metadata.subjectIds ++ s.candidate.metadata.researcherIds

  // ANCHORED: each researcher ID is its own anchor; it must be the subject of a cited fitting fact
  // (an end of a pairwise one). A NEIGHBOUR_COMMUNITY fact's coauthors are not its subjects.
  private def idsOut(c: Claim, facts: Vector[GraphFact], sem: Vector[SemanticItem]) =
    val v     = c.values
    val known = facts.flatMap(subjectsOf).toSet ++ sem.flatMap(semIds)
    val qIds  = v.quantities.flatMap(q => q.researcherId.toVector ++ q.otherResearcherId)
    val ids   = (v.researcherIds ++ qIds ++ v.path.toVector.flatten).distinct
    ids.map(i => if known.contains(i) then ok else (NotFound, s"researcher $i is not cited"))

  // CLOSURE: the window must be held by every claim researcher (single-subject facts) or sit on a
  // closed pairwise fact. A window on the cited facts that is not so held is not found.
  private def windowOut(n: String, v: ClaimValues, facts: Vector[GraphFact]): Out =
    val own = facts.filter(relevant(_, v)).flatMap(_.window)
    windowOf(n) match
      case None    => (NotFound, "the window is not configured")
      case Some(w) =>
        if tied(v, facts, w)(_.window) then ok
        else if facts.flatMap(_.window).contains(w) then (NotFound, s"window $n $NotHeld")
        else if own.nonEmpty then (Conflict, s"window $n differs from the cited evidence")
        else (NotFound, s"window $n is not in the cited evidence")

  // The researchers a fact is about (F1 of review 07): every end of an edge, no-edge, path, or
  // no-path fact; otherwise its subject, the first of its researchers. A NEIGHBOUR_COMMUNITY fact's
  // subject is the researcher whose links lead into that community (its other researchers are the
  // coauthors behind the links), and a WORK fact's subject is the researcher whose works were read.
  def subjectsOf(f: GraphFact): Vector[String] =
    if pairwise(f) then f.researcherIds else f.researcherIds.take(1)

  private def pairwise(f: GraphFact): Boolean = TieMode.of(f.kind) == TieMode.Pairwise

  private val Members =
    Set(FactKind.Community, FactKind.Bridge, FactKind.Metric, FactKind.RankedMetric)

  private val Components = Set(FactKind.Component, FactKind.Metric, FactKind.RankedMetric)

  private val Metrics = Set(FactKind.Metric, FactKind.RankedMetric)

  private def about(f: GraphFact, v: ClaimValues): Boolean =
    subjectsOf(f).exists(v.researcherIds.contains)

  // The researchers whose links into the claim's community the claim states: a claim is about a
  // neighbour community exactly when it carries a LINKS_INTO_COMMUNITY quantity of its subject.
  private def linkSubjects(v: ClaimValues): Set[String] =
    val links = v.quantities.filter(_.field == QuantityField.LinksIntoCommunity)
    links.flatMap(_.researcherId).toSet

  // A single-valued value holds for the claim (F5 of review 09, rulings-06 item 2) only when every
  // researcher of the claim's `researcherIds` is the subject of a source fact that carries it. A
  // claim with no researcherIds holds nothing (fail-safe).
  def holdsForAll[A](v: ClaimValues, sources: Vector[GraphFact], x: A)(
      valuesOf: GraphFact => Iterable[A]
  ): Boolean =
    def has(r: String) =
      sources.exists(f => subjectsOf(f).contains(r) && valuesOf(f).exists(_ == x))
    v.researcherIds.nonEmpty && v.researcherIds.forall(has)

  // Mode (b): a pairwise fact every end of which is in the claim's `researcherIds`.
  def closed(f: GraphFact, v: ClaimValues): Boolean =
    pairwise(f) && f.researcherIds.nonEmpty && f.researcherIds.forall(v.researcherIds.contains)

  // CLOSURE (rulings-07 item 2): a value holds for the claim when it is held, through
  // [[holdsForAll]], by every claim researcher on the single-subject sources (mode a), or when it
  // sits on a closed pairwise source (mode b). The mode is the source fact's, never the claim
  // kind's.
  def tied[A](v: ClaimValues, sources: Vector[GraphFact], x: A)(
      valuesOf: GraphFact => Iterable[A]
  ): Boolean =
    val (pairs, singles) = sources.partition(pairwise)
    val a                = holdsForAll(v, singles, x)(valuesOf)
    a || pairs.exists(f => closed(f, v) && valuesOf(f).exists(_ == x))

  // A cited fact tied to the claim at all: a single-subject fact about a claim researcher, or a
  // closed pairwise fact.
  private def relevant(f: GraphFact, v: ClaimValues): Boolean =
    if pairwise(f) then closed(f, v) else about(f, v)

  // The cited fitting facts whose communityId the claim's communityId may match (F1): the
  // membership-bearing COMMUNITY, BRIDGE, METRIC, or RANKED_METRIC facts of a claim researcher,
  // and a NEIGHBOUR_COMMUNITY fact only when the claim states its subject's links into it.
  def communitySources(v: ClaimValues, facts: Vector[GraphFact]): Vector[GraphFact] =
    val links              = linkSubjects(v)
    def near(f: GraphFact) =
      f.kind == FactKind.NeighbourCommunity && subjectsOf(f).exists(links.contains)
    facts.filter(f => about(f, v) && (Members.contains(f.kind) || near(f)))

  // The cited fitting facts whose componentId the claim's componentId may match (F1).
  def componentSources(v: ClaimValues, facts: Vector[GraphFact]): Vector[GraphFact] =
    facts.filter(f => Components.contains(f.kind) && about(f, v))

  // The fact kinds whose works a claim's work may match (F1): the maximum-team works of METRIC or
  // RANKED_METRIC facts for TEAM_SIZE, WORK facts for PUBLICATION, otherwise every fitting kind.
  // This only selects source kinds; the tie is always [[tied]], by the source fact's mode.
  def workKinds(k: ClaimKind): Set[FactKind] =
    if k == ClaimKind.TeamSize then Metrics
    else if k == ClaimKind.Publication then Set(FactKind.Work)
    else ClaimKind.factKinds(k)

  // The cited facts a claim's work may match, and the works whose titles count: titles come only
  // from tied facts (sources or WORK facts that are about a claim researcher or closed).
  def workSources(c: Claim, facts: Vector[GraphFact]): (Vector[GraphFact], Vector[WorkRef]) =
    val kinds   = workKinds(c.kind)
    val sources = facts.filter(f => kinds.contains(f.kind))
    val titled  = facts.filter(f => kinds.contains(f.kind) || f.kind == FactKind.Work)
    (sources, titled.filter(relevant(_, c.values)).flatMap(_.works))

  private def workIds(f: GraphFact): Vector[String] = f.works.map(_.workId)

  private def workOut(wr: WorkRef, c: Claim, facts: Vector[GraphFact]): Out =
    val (sources, titled) = workSources(c, facts)
    val found             = tied(c.values, sources, wr.workId)(workIds)
    val elsewhere         = facts.flatMap(_.works).exists(_.workId == wr.workId)
    val titles            = titled.filter(_.workId == wr.workId).flatMap(_.title)
    val same              = wr.title.forall(t => titles.exists(x => norm(x) == norm(t)))
    val kind              = c.kind.wire
    val untied            =
      s"work ${wr.workId} is not a $kind work of each of its researchers and $NotClosed"
    if !found && elsewhere then (NotFound, untied)
    else if !found then (NotFound, "a work is not in the cited evidence")
    else if same then ok
    else if titles.nonEmpty then (Conflict, s"title of ${wr.workId} differs from the evidence")
    else (NotFound, s"no title of ${wr.workId} in the cited evidence")

  // PAIRWISE only (mode b): the path must be on a cited pairwise fact (a PATH, or an EDGE as a
  // one-hop path; an empty path on a NO_PATH fact) whose ends are all claim researchers.
  private def pathOut(p: Vector[String], v: ClaimValues, facts: Vector[GraphFact]): Out =
    val own     = facts.filter(closed(_, v))
    val paths   = own.flatMap(_.path)
    val hasPath = own.exists(_.kind == FactKind.Path)
    val noPath  = own.exists(_.kind == FactKind.NoPath)
    val search  = Set(FactKind.Path, FactKind.NoPath)
    val other   = facts.exists(f => !closed(f, v) && (search(f.kind) || f.path.isDefined))
    if p.isEmpty then
      if noPath then ok
      else if hasPath then (Conflict, "a path exists in the cited evidence")
      else if other then (NotFound, s"the path search $NotClosed")
      else (NotFound, "no cited path search")
    else if paths.exists(x => x == p || x.reverse == p) then ok
    else if hasPath then (Conflict, "the path differs from the cited path")
    else if other then (NotFound, s"the path $NotClosed")
    else (NotFound, "no cited path")

  // `held`: the value sits on a source fact of every claim researcher (F1, F5); `own`: the IDs of
  // the source facts of any claim researcher; `all`: of every cited fitting fact. An ID found
  // elsewhere but not held for every claim researcher (another subject's, a neighbour community
  // the claim does not state links into, or one shared by only some of the claim's researchers)
  // is not found, so the claim is UNSUPPORTED, not CONFLICTING.
  private def idOut(
      label: String,
      x: String,
      held: Boolean,
      own: Vector[String],
      all: Vector[String]
  ): Out =
    if held then ok
    else if all.contains(x) then (NotFound, s"$label $x $NotHeld")
    else if own.nonEmpty then (Conflict, s"$label $x differs from the evidence")
    else (NotFound, s"$label is not in the cited evidence")

  private def idValue(label: String, x: String, v: ClaimValues, sources: Vector[GraphFact])(
      all: Vector[String],
      valueOf: GraphFact => Option[String]
  ): Out =
    val held = tied(v, sources, x)(valueOf(_).toVector)
    idOut(label, x, held, sources.flatMap(valueOf), all)

  // The outcomes of one value type; the match lists every [[CheckedValue]] without a wildcard.
  private def outsOf(
      cv: CheckedValue,
      c: Claim,
      facts: Vector[GraphFact],
      sem: Vector[SemanticItem]
  ) =
    val v = c.values
    cv match
      case CheckedValue.ResearcherIds => idsOut(c, facts, sem)
      case CheckedValue.WindowName    => v.windowName.toVector.map(windowOut(_, v, facts))
      case CheckedValue.Quantity      => v.quantities.map(quantity(_, v, facts))
      case CheckedValue.Work          => v.works.map(workOut(_, c, facts))
      case CheckedValue.Path          => v.path.toVector.map(pathOut(_, v, facts))
      case CheckedValue.CommunityId   =>
        val src = communitySources(v, facts)
        val all = facts.flatMap(_.communityId)
        v.communityId.toVector.map(idValue("community", _, v, src)(all, _.communityId))
      case CheckedValue.ComponentId =>
        val src = componentSources(v, facts)
        val all = facts.flatMap(_.componentId)
        v.componentId.toVector.map(idValue("component", _, v, src)(all, _.componentId))

  private def checkValues(c: Claim, facts: Vector[GraphFact], sem: Vector[SemanticItem]) =
    CheckedValue.values.toVector.flatMap(outsOf(_, c, facts, sem))

  // A value the verifier can compare with the cited facts (R6).
  def checkable(c: Claim): Boolean =
    val v      = c.values
    val ids    = v.communityId.isDefined || v.componentId.isDefined || v.path.isDefined
    val always = v.quantities.nonEmpty || v.works.nonEmpty || ids
    val who    = c.kind == ClaimKind.Identity && v.researcherIds.nonEmpty
    val window = c.kind == ClaimKind.TimeWindow && v.windowName.isDefined
    always || who || window

  // Bundle researcher names in `text` whose researcher is not among the claim's IDs (R7). Text and
  // names are compared after [[NameFold.fold]] (case, accents, and punctuation folded, F2 of review
  // 07), as substrings of the folded text; the folded names are returned. Longer names are matched
  // first, so "Wen Chen 0001" is never read as "Wen Chen".
  def foreignNames(c: Claim, b: BuiltBundle): Vector[String] =
    val v      = c.values
    val qIds   = v.quantities.flatMap(q => q.researcherId.toVector ++ q.otherResearcherId)
    val own    = (v.researcherIds ++ qIds ++ v.path.toVector.flatten).toSet
    val folded = b.graph.flatMap(_._2.names.toVector).map((id, n) => (id, NameFold.fold(n)))
    val byName = folded.groupMap(_._2)(_._1)
    val names  = byName.keys.toVector.filter(_.nonEmpty).sortBy(n => (-n.length, n))
    val start  = (NameFold.fold(c.text), Vector.empty[String])
    def step(acc: (String, Vector[String]), n: String): (String, Vector[String]) =
      val (t, bad) = acc
      if !t.contains(n) then acc
      else if byName(n).exists(own.contains) then (t.replace(n, " "), bad)
      else (t.replace(n, " "), bad :+ n)
    names.foldLeft(start)(step)._2

  // The numbers the text may state: the quantities' values, the years of the claim's window, and
  // the years of a quantity's own window only when that window is tied ([[quantityWindowTied]]
  // on a fact quantity it may be compared with); a rejected quantity window adds no years (F8).
  def allowedNumbers(v: ClaimValues, facts: Vector[GraphFact]): Vector[BigDecimal] =
    def tiedWindow(q: ClaimQuantity): Boolean =
      sameOnAnchor(q, v, facts).exists((f, fq) => quantityWindowTied(q, f, fq))
    val own     = v.quantities.filter(tiedWindow).flatMap(_.windowName)
    val names   = v.windowName.toVector ++ own
    val windows = names.flatMap(windowOf)
    val years   = windows.flatMap(w => Vector(BigDecimal(w.startYear), BigDecimal(w.endYear)))
    v.quantities.map(_.value) ++ years

  private def missingEvidence(c: Claim, missing: Vector[String]): (VerificationStatus, String) =
    val ids  = MissingEntries.ids(missing).toSet
    val good = c.evidenceIds.nonEmpty && c.evidenceIds.forall(ids.contains) && c.values.isEmpty
    if good then (PartiallySupported, R1Kept) else (Unsupported, R1)

  private def fromValues(outs: Vector[Out], free: Vector[BigDecimal]) =
    val conflicts = outs.filter(_._1 == Conflict).map("R8: " + _._2)
    val missing   = outs.filter(_._1 == NotFound).map("R10: " + _._2)
    val imprecise = outs.filter(_._1 == Imprecise).map("R11: " + _._2)
    val matched   = outs.exists(_._1 == Match)
    val r9        = s"R9: ${free.size} number(s) in the text are not structured values"
    if conflicts.nonEmpty then (Conflicting, conflicts)
    else if free.nonEmpty then (Unsupported, Vector(r9))
    else if missing.nonEmpty then (Unsupported, missing)
    else if imprecise.nonEmpty then (if matched then PartiallySupported else Unsupported, imprecise)
    else (Verified, Vector.empty)

  def check(c: Claim, b: BuiltBundle, missing: Vector[String]): ClaimCheck =
    val ids     = b.ids.toSet
    val known   = c.evidenceIds.filter(ids.contains)
    val unknown = c.evidenceIds.filterNot(ids.contains)
    val fits    = ClaimKind.factKinds(c.kind)
    val facts   = known.flatMap(b.factOf.get).filter(f => fits.contains(f.kind))
    val sem     = if c.kind.graphFact then Vector.empty else known.flatMap(b.semanticOf.get)
    val names   = b.graph.flatMap(_._2.names.values).distinct
    val said    = c.text + c.uncertainty.fold("")(" " + _)
    val nums    = numbersIn(said, names)
    val semKind = c.kind == ClaimKind.SemanticDescription
    val semNums = semKind && (c.values.quantities.nonEmpty || nums.nonEmpty)
    val semNone = semKind && sem.isEmpty
    val semRel  = semKind && relationalTerms(said, names).nonEmpty

    def done(s: VerificationStatus, rs: Vector[String]) = ClaimCheck(c, s, rs, known)

    if c.kind == ClaimKind.MissingEvidence then
      val (s, why) = missingEvidence(c, missing)
      done(s, Vector(why))
    else if c.evidenceIds.isEmpty then done(Unsupported, Vector(R2))
    else if unknown.nonEmpty then done(Unsupported, Vector(R3))
    else if c.kind.graphFact && facts.isEmpty then done(Unsupported, Vector(R4))
    else if semNums then done(Unsupported, Vector(R5))
    else if semNone then done(Unsupported, Vector(R5a))
    else if semRel then done(Unsupported, Vector(R5b))
    else if c.kind.graphFact && !checkable(c) then done(Unsupported, Vector(R6))
    else if foreignNames(c, b).nonEmpty then done(Unsupported, Vector(R7))
    else
      val outs    = checkValues(c, facts, sem)
      val allowed = allowedNumbers(c.values, facts)
      val free    = nums.filterNot(n => allowed.exists(_.compare(n) == 0))
      val res     = fromValues(outs, free)
      done(res._1, res._2)

  def verify(claims: Vector[Claim], b: BuiltBundle, missing: Vector[String]): VerificationResult =
    val checks     = claims.map(check(_, b, missing))
    val considered = checks.filterNot(_.claim.kind == ClaimKind.MissingEvidence)
    val kept       = considered.filter(_.kept)
    val conflict   = considered.exists(_.status == Conflicting)
    val failed     = if conflict then Conflicting else Unsupported
    val allOk      = considered.forall(_.status == Verified)
    if kept.isEmpty then VerificationResult(checks, failed, true)
    else if allOk then VerificationResult(checks, Verified, false)
    else VerificationResult(checks, PartiallySupported, false)
