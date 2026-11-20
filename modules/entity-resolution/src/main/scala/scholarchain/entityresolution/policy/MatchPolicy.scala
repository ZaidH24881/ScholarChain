package scholarchain.entityresolution.policy

import scholarchain.core.*
import scholarchain.core.config.{EntityResolutionConfig, ScoreBand}
import scholarchain.entityresolution.{ResearcherFeatures as R, WorkFeatures as W}

/**
 * Who decides and when: the run that produced a decision and the caller-supplied decision time
 * (ISO-8601 UTC; the policy never reads a clock).
 */
final case class DecisionContext(runId: String, decidedAt: String)

/**
 * A finding of a deterministic bibliographic rule: `accept` or not, with its rule code.
 *
 * `blocksMerge` (added in `er-v4`) marks a finding that decides nothing by itself and only forbids
 * a merge: it is never an accept, it never makes a CONFLICT with a shared exact identifier, and it
 * turns a probabilistic accept or LLM-band score into an UNRESOLVED decision (see
 * [[MatchPolicy.classify]]). A score in the reject or unresolved band keeps its outcome.
 */
final case class DeterministicFinding(accept: Boolean, rule: String, blocksMerge: Boolean = false)

/**
 * The outcome of [[MatchPolicy.classify]] before it becomes a `MatchDecision`.
 */
final case class Classification(
    outcome: MatchOutcome,
    path: MatchPath,
    rulesFired: Vector[String],
    reasonCodes: Vector[String]
)

/**
 * One policy decision: the core `MatchDecision` plus the typed path, band, and score it was built
 * from. `decision.reasonCodes` starts with `path.reasonCode`.
 */
final case class PolicyDecision(
    decision: MatchDecision,
    candidate: MatchCandidate,
    path: MatchPath,
    band: ScoreBand,
    score: Score,
    exact: ExactIdEvidence
):
  def outcome: MatchOutcome       = decision.decision
  def entityType: MatchEntityType = candidate.entityType

/**
 * The versioned match policy ([[ScoringPolicy.Version]]): exact identifier rules, deterministic
 * bibliographic rules, then the probabilistic score against the configured thresholds. It turns one
 * `MatchCandidate` into one accepted, rejected, unresolved, or conflict decision. LLM adjudication
 * is a separate, bounded step (`adjudication.Adjudication`) over the unresolved decisions in the
 * LLM band.
 *
 * CONFLICT means authoritative identifiers that contradict each other about one entity.
 *
 * Two records whose identifiers of one kind disagree are two entities: the pair is REJECTED.
 *
 * Exact-identifier conflicts never merge (rulings-08 item 3).
 *
 * Order of rules (first match wins), see [[classify]]:
 *
 *   1. One mention holds two ORCIDs or two OpenAlex author IDs: CONFLICT (internal conflict).
 *   2. A shared ID with a disagreeing ID or a deterministic reject finding: CONFLICT.
 *   3. A shared exact identifier alone is ACCEPTED (exact-ID path).
 *   4. Disagreeing IDs, none shared: REJECTED with `<KIND>_DISAGREEMENT`, whatever the band.
 *   5. A deterministic finding decides the pair (deterministic bibliographic path). See
 *      [[deterministic]]: `SAME_WORK_DISTINCT_POSITIONS` needs the same work, the same source
 *      dataset, and known, different author positions (rulings-09 item 1). A merge-blocking finding
 *      (`GENERIC_TITLE_NO_MERGE`, `er-v4`) decides nothing itself: rules 6 and 7 apply, except that
 *      an accept or LLM-band score becomes UNRESOLVED with that rule's code and is never sent to
 *      the LLM.
 *   6. Without usable comparison evidence (no name on either side of a mention pair, for example an
 *      ORCID or OpenAlex profile without a name, or no title on a work pair) the pair is
 *      UNRESOLVED: an absent name is neither a match nor a mismatch.
 *   7. Otherwise the score band from `EntityResolutionConfig.scoreBand` decides (probabilistic
 *      path): accept is ACCEPTED, reject is REJECTED, and the LLM band and the unresolved band are
 *      UNRESOLVED (`LLM_BAND_PENDING` or `SCORE_UNRESOLVED`). A score of exactly the accept
 *      threshold is accepted and never reaches the LLM; a score of exactly the reject threshold is
 *      unresolved.
 *
 * Rules 1 to 4 are on the exact-ID path.
 *
 * Definition of "same work" (rulings-10 item 2):
 *
 *   - a preprint and its published version are the same work;
 *   - a conference paper and its extended journal version are different works.
 *
 * Work decisions and `SAME_WORK_DISTINCT_POSITIONS` are meant to follow this definition.
 *
 * The rules above compare record-level evidence instead. Known gaps:
 *
 *   - a preprint DOI or arXiv ID unlike the published one gives a `*_DISAGREEMENT` REJECT;
 *   - a shared arXiv ID with two different DOIs gives CONFLICT;
 *   - `context.same_work` compares work IDs, so rule 5 treats two versions as two works.
 *
 * Matching behavior is unchanged by this definition.
 *
 * Thresholds come only from the configuration passed in; this object holds no threshold.
 *
 * Policy history: `er-v1` (work order 17) made an identifier disagreement with a score in the
 * accept or LLM band a CONFLICT. `er-v2` (rulings-08 item 3 and rulings-09 items 1 and 2) makes it
 * a REJECT with `<KIND>_DISAGREEMENT`, adds rule 1, and limits `SAME_WORK_DISTINCT_POSITIONS` to
 * one source dataset with known, different positions. Weights and thresholds are unchanged. The
 * interim `er-v1-rules-2` revision label is retired. `er-v3` (Phase 5 rulings-22 item 1) is
 * homonym-free: the DBLP homonym rules `DBLP_HOMONYM_DISTINCT` and `DBLP_PERSON_KEY_EQUAL` never
 * fire, and the homonym features are neither read nor scored nor kept in the decision (see
 * [[PolicyVariant]]). Every other rule, weight, and threshold is unchanged; decisions report
 * `er-v3`. `er-v2` stays reproducible only through the `ErV2` variant, for gold-set measurement.
 *
 * Policy amendment `er-v4`, 2026-11-20 (Phase 11 human rulings 1 and 2; record:
 * `modules/entity-resolution/POLICY-AMENDMENTS.md`):
 *
 *   - Ruling 1 (generic titles). When either work title is a listed generic or boilerplate title
 *     ([[GenericTitles]], list `gtl-v1`: Editorial, Preface, Foreword, Introduction, Guest
 *     Editorial, Front Matter, Erratum, Corrigendum, In Memoriam, Message from the Chairs, and
 *     similar), title evidence never merges the pair. It merges only on DOI equality (rule 3, exact
 *     ID) or on venue + year + source-key agreement (`GENERIC_TITLE_VENUE_YEAR_KEY_EQUAL`: same
 *     venue ID, same year, and the same source record key in one dataset). Otherwise
 *     `GENERIC_TITLE_NO_MERGE` blocks the merge: an accept or LLM-band score is UNRESOLVED, a
 *     reject stays REJECTED. `WORK_TITLE_YEAR_AUTHORS_EQUAL` fires only when the generic-title
 *     indicator is present and 0, so a caller that did not read the work records never gets it.
 *     Page numbers are not in the core `WorkRecord` contract, so page agreement cannot be checked.
 *   - Ruling 2 (weak coauthor evidence). A coauthor shared only by `surname|firstInitial` cannot by
 *     itself push a researcher pair over the threshold: without an independent signal (shared
 *     affiliation, same venue, or shared researcher ID) the coauthor terms add nothing to the score
 *     ([[ScoringPolicy.CoauthorCollisionUncorroborated]], named in `rulesFired`).
 *
 * No weight or threshold changes. `er-v2` reproduction (`ErV2`) applies neither amendment.
 */
object MatchPolicy:

  object Rules:
    val ExactIdShared           = "EXACT_ID_SHARED"
    val ExactIdConflict         = "EXACT_ID_CONFLICT"
    val ExactIdInternalConflict = "EXACT_ID_INTERNAL_CONFLICT"
    val ExactIdDisagreement     = "EXACT_ID_DISAGREEMENT"
    val OrcidDisagreement       = "ORCID_DISAGREEMENT"
    val SameWork                = "SAME_WORK_DISTINCT_POSITIONS"
    val DblpHomonymDistinct     = "DBLP_HOMONYM_DISTINCT"
    val DblpPersonKeyEqual      = "DBLP_PERSON_KEY_EQUAL"
    val WorkBibliographicEqual  = "WORK_TITLE_YEAR_AUTHORS_EQUAL"
    val GenericTitleKeyEqual    = "GENERIC_TITLE_VENUE_YEAR_KEY_EQUAL"
    val GenericTitleNoMerge     = "GENERIC_TITLE_NO_MERGE"
    val EvidenceAbsent          = "COMPARISON_EVIDENCE_ABSENT"
    val LlmBandPending          = "LLM_BAND_PENDING"
    val ScoreUnresolved         = "SCORE_UNRESOLVED"
    val ScoreAccept             = "SCORE_ACCEPT"
    val ScoreReject             = "SCORE_REJECT"

    /**
     * Reason code of a disagreement between two records on identifier kind `kind` (an
     * [[ExactIdKind]] wire string): `ORCID_DISAGREEMENT`, `OPENALEX_AUTHOR_DISAGREEMENT`,
     * `DOI_DISAGREEMENT`, `ARXIV_DISAGREEMENT`.
     */
    def disagreement(kind: String): String = s"${kind}_DISAGREEMENT"

  def bandReason(band: ScoreBand): String = band match
    case ScoreBand.Accept          => "SCORE_BAND_ACCEPT"
    case ScoreBand.LlmAdjudication => "SCORE_BAND_LLM"
    case ScoreBand.Unresolved      => "SCORE_BAND_UNRESOLVED"
    case ScoreBand.Reject          => "SCORE_BAND_REJECT"

  /** The feature set this policy version reads, per entity type. */
  def featureSetVersion(t: MatchEntityType): String = t match
    case MatchEntityType.AuthorMention => R.FeatureSetVersion
    case MatchEntityType.Work          => W.FeatureSetVersion

  private def catalog(t: MatchEntityType): Vector[FeatureSpec] = t match
    case MatchEntityType.AuthorMention => FeatureCatalog.Researcher
    case MatchEntityType.Work          => FeatureCatalog.Work

  /** The configuration must name this code's policy version, so decisions never misreport it. */
  def checkConfig(cfg: EntityResolutionConfig): Either[String, Unit] =
    if cfg == null then Left("missing entity-resolution configuration")
    else if cfg.policyVersion != ScoringPolicy.Version then
      Left(
        s"entity-resolution.policy-version is '${cfg.policyVersion}', but this code implements " +
          s"'${ScoringPolicy.Version}'"
      )
    else Right(())

  private def on(f: Map[String, Double], name: String): Boolean = f.getOrElse(name, 0.0) > 0.0

  /**
   * Whether two author mentions are two distinct author positions of one work within one source
   * dataset (rule `SAME_WORK_DISTINCT_POSITIONS`, rulings-09 item 1). All three must be shown by
   * real values:
   *
   *   - `context.same_work` (the mentions' work IDs are equal);
   *   - one source dataset: `source.same_dataset` (from the mentions' provenance) and equal
   *     candidate sources;
   *   - different positions: the `sfx-v3` indicator `order.distinct_positions` is present and 1.
   *
   * An absent position or dataset is no evidence, so the rule does not fire. Mentions from two
   * datasets of one work (for example an OpenAlex and a Crossref record of one DOI) are never
   * judged by this rule, whatever their positions: author order can differ between sources.
   */
  def sameWorkDistinctPositions(c: MatchCandidate, supplementary: Map[String, Double]): Boolean =
    c.entityType == MatchEntityType.AuthorMention &&
      on(c.features, R.SameWork) &&
      on(c.features, R.SameSourceDataset) &&
      c.leftSource == c.rightSource &&
      supplementary.get(SupplementaryFeatures.DistinctPositions).exists(_ > 0.0)

  // A rule the `variant` disables never fires and the features it treats as absent are not read.
  // The default `Standard` (`er-v4`) disables both DBLP homonym rules; only `ErV2` enables them.
  // Only `Standard` applies the `er-v4` generic-title rule; `ErV2` reproduces `er-v2` exactly.
  /** Deterministic bibliographic rules over the candidate's features, sources, and `sfx-v3`. */
  def deterministic(
      c: MatchCandidate,
      supplementary: Map[String, Double],
      variant: PolicyVariant = PolicyVariant.Standard
  ): Option[DeterministicFinding] =
    val f        = variant.present(c.features)
    val bothDblp = c.leftSource == SourceType.Dblp && c.rightSource == SourceType.Dblp
    val distinct = variant.allows(Rules.DblpHomonymDistinct) && on(f, R.HomonymConflict)
    val personEq = variant.allows(Rules.DblpPersonKeyEqual) && on(f, R.HomonymPresent)
    c.entityType match
      case MatchEntityType.AuthorMention =>
        if sameWorkDistinctPositions(c, supplementary) then
          Some(DeterministicFinding(false, Rules.SameWork))
        else if bothDblp && distinct then
          Some(DeterministicFinding(false, Rules.DblpHomonymDistinct))
        else if bothDblp && personEq && on(f, R.SurnameExact) &&
          f.getOrElse(R.NameTokenJaccard, 0.0) == 1.0
        then Some(DeterministicFinding(true, Rules.DblpPersonKeyEqual))
        else None
      case MatchEntityType.Work =>
        val sameYear = on(f, W.YearPresent) && f.getOrElse(W.YearGap, 1.0) == 0.0
        val titleEq  = on(f, W.TitleExact) && sameYear && on(f, W.FirstAuthorSurname) &&
          f.getOrElse(W.AuthorCountGap, 1.0) == 0.0
        if !variant.genericTitleRule then
          Option.when(titleEq)(DeterministicFinding(true, Rules.WorkBibliographicEqual))
        else
          supplementary.get(SupplementaryFeatures.GenericTitle) match
            case Some(g) if g > 0.0 =>
              val keyEq = supplementary.get(SupplementaryFeatures.SourceKeyEqual).exists(_ > 0.0)
              if on(f, W.SameVenue) && sameYear && keyEq then
                Some(DeterministicFinding(true, Rules.GenericTitleKeyEqual))
              else Some(DeterministicFinding(false, Rules.GenericTitleNoMerge, blocksMerge = true))
            case Some(_) =>
              Option.when(titleEq)(DeterministicFinding(true, Rules.WorkBibliographicEqual))
            // Generic not ruled out: the title rule must not fire (fail closed, ruling 1).
            case None => None

  /** Whether the pair has the comparison evidence the probabilistic path needs. */
  def evidenceUsable(c: MatchCandidate): Boolean = c.entityType match
    case MatchEntityType.AuthorMention => on(c.features, R.NamesPresent)
    case MatchEntityType.Work          => on(c.features, W.TitlesPresent)

  /** The rule order documented on [[MatchPolicy]]. Pure; no threshold is read here. */
  def classify(
      exact: ExactIdEvidence,
      det: Option[DeterministicFinding],
      band: ScoreBand,
      usable: Boolean
  ): Classification =
    import MatchOutcome.*
    val shared   = exact.shared.map(k => s"${Rules.ExactIdShared}:$k")
    val conflict = exact.conflicting.map(k => s"${Rules.ExactIdConflict}:$k")
    val internal = exact.internal.map(k => s"${Rules.ExactIdInternalConflict}:$k")
    val disagree = exact.conflicting.map(k => s"${Rules.ExactIdDisagreement}:$k")
    val detRule  = det.map(_.rule).toVector
    val bandCode = bandReason(band)
    if exact.hasInternal then
      Classification(
        Conflict,
        MatchPath.ExactId,
        internal ++ shared ++ conflict,
        Vector(Rules.ExactIdInternalConflict)
      )
    else if exact.hasShared && (exact.hasConflict || det.exists(d => !d.accept && !d.blocksMerge))
    then
      Classification(
        Conflict,
        MatchPath.ExactId,
        shared ++ conflict ++ detRule,
        Vector(
          Rules.ExactIdShared,
          if exact.hasConflict then Rules.ExactIdConflict else detRule.head
        )
      )
    else if exact.hasShared then
      Classification(Accepted, MatchPath.ExactId, shared, Vector(Rules.ExactIdShared))
    else if exact.hasConflict then
      // A disagreement between two records: strong negative evidence, never a merge. Applied
      // ahead of deterministic findings and score bands; both stay visible for error analysis.
      Classification(
        Rejected,
        MatchPath.ExactId,
        disagree ++ detRule,
        exact.conflicting.map(Rules.disagreement) :+ bandCode
      )
    else
      det match
        case Some(d) if d.blocksMerge =>
          val scored = classify(exact, None, band, usable)
          val merges = scored.outcome == Accepted ||
            scored.reasonCodes.contains(Rules.LlmBandPending)
          if merges then
            Classification(
              Unresolved,
              MatchPath.Probabilistic,
              Vector(d.rule),
              Vector(bandCode, d.rule)
            )
          else scored.copy(rulesFired = scored.rulesFired :+ d.rule)
        case Some(d) =>
          Classification(
            if d.accept then Accepted else Rejected,
            MatchPath.DeterministicBibliographic,
            Vector(d.rule),
            Vector(d.rule)
          )
        case None if !usable =>
          Classification(
            Unresolved,
            MatchPath.Probabilistic,
            Vector.empty,
            Vector(Rules.EvidenceAbsent)
          )
        case None =>
          band match
            case ScoreBand.Accept =>
              Classification(
                Accepted,
                MatchPath.Probabilistic,
                Vector(Rules.ScoreAccept),
                Vector(bandCode)
              )
            case ScoreBand.Reject =>
              Classification(
                Rejected,
                MatchPath.Probabilistic,
                Vector(Rules.ScoreReject),
                Vector(bandCode)
              )
            case ScoreBand.LlmAdjudication =>
              Classification(
                Unresolved,
                MatchPath.Probabilistic,
                Vector.empty,
                Vector(bandCode, Rules.LlmBandPending)
              )
            case ScoreBand.Unresolved =>
              Classification(
                Unresolved,
                MatchPath.Probabilistic,
                Vector.empty,
                Vector(bandCode, Rules.ScoreUnresolved)
              )

  /**
   * Confidence in the stated outcome: 1.0 for exact-ID and deterministic accepts and rejects, the
   * score for a probabilistic accept, `1 - score` for a probabilistic reject, and 0.0 for an
   * unresolved or conflict decision (no identity claim is made).
   */
  def confidence(c: Classification, score: Double): Double =
    c.outcome match
      case MatchOutcome.Unresolved | MatchOutcome.Conflict                                    => 0.0
      case _ if c.path == MatchPath.ExactId || c.path == MatchPath.DeterministicBibliographic => 1.0
      case MatchOutcome.Accepted => score
      case MatchOutcome.Rejected => 1.0 - score

  /** Score-derived entries added to `MatchDecision.features`. */
  val ScoreFeature: String = "policy.score"
  val LogitFeature: String = "policy.logit"

  /**
   * Decide one candidate. `supplementary` holds `sfx-v4` features (absent keys allowed); source
   * reliability is always added from the candidate. Fails, without a decision, when the config
   * names another policy version, the candidate's feature set is not the one this policy reads, or
   * a feature is unknown or out of range.
   */
  def decide(
      candidate: MatchCandidate,
      supplementary: Map[String, Double],
      cfg: EntityResolutionConfig,
      ctx: DecisionContext
  ): Either[String, PolicyDecision] =
    decideAs(candidate, supplementary, cfg, ctx, PolicyVariant.Standard)

  // `PolicyVariant.Standard` (`er-v4`) is `decide` itself. The candidate is validated in full and
  // never changed; a variant only changes which rules may fire, which features are read and
  // scored, and the decision's `policyVersion`. Only the gold-set redecide path selects `ErV2`.
  /** [[decide]] under a named [[PolicyVariant]]. */
  private[entityresolution] def decideAs(
      candidate: MatchCandidate,
      supplementary: Map[String, Double],
      cfg: EntityResolutionConfig,
      ctx: DecisionContext,
      variant: PolicyVariant
  ): Either[String, PolicyDecision] =
    for
      _ <- checkConfig(cfg)
      _ <- Option(candidate).toRight("null candidate").map(_ => ())
      _ <-
        if candidate.featureSetVersion == featureSetVersion(candidate.entityType) then Right(())
        else
          Left(
            s"candidate ${candidate.candidateId} has feature set '${candidate.featureSetVersion}'; " +
              s"policy ${ScoringPolicy.Version} reads '${featureSetVersion(candidate.entityType)}'"
          )
      _ <- FeatureCatalog
        .validate(catalog(candidate.entityType), candidate.features, allowSubset = false)
        .left
        .map(e => s"candidate ${candidate.candidateId}: $e")
      supp = SupplementaryFeatures.fromCandidate(candidate) ++ supplementary
      _ <- FeatureCatalog
        .validate(FeatureCatalog.Supplementary, supp, allowSubset = true)
        .left
        .map(e => s"candidate ${candidate.candidateId}: $e")
      score = variant.score(candidate.entityType, candidate.features, supp)
      decision <- decideScored(candidate, supp, score, cfg, ctx, variant)
    yield decision

  /** Exact-ID evidence of a candidate: its features plus the supplementary indicators. */
  def exactEvidence(c: MatchCandidate, supplementary: Map[String, Double]): ExactIdEvidence =
    ExactIdentifiers.fromFeatures(c.entityType, c.features, supplementary)

  /**
   * Score gates that changed the candidate's score under `variant`: the `er-v4`
   * [[ScoringPolicy.CoauthorCollisionUncorroborated]] gate for a researcher pair (Standard only).
   */
  def gates(c: MatchCandidate, variant: PolicyVariant = PolicyVariant.Standard): Vector[String] =
    val gated = variant == PolicyVariant.Standard &&
      c.entityType == MatchEntityType.AuthorMention &&
      ScoringPolicy.collisionGated(variant.present(c.features))
    if gated then Vector(ScoringPolicy.CoauthorCollisionUncorroborated) else Vector.empty

  /** [[decide]] with a precomputed score; used by [[decide]] and by boundary tests. */
  private[entityresolution] def decideScored(
      candidate: MatchCandidate,
      supplementary: Map[String, Double],
      score: Score,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext,
      variant: PolicyVariant = PolicyVariant.Standard
  ): Either[String, PolicyDecision] =
    for
      _    <- checkConfig(cfg)
      band <- cfg.scoreBand(score.value)
    yield
      val exact    = exactEvidence(candidate, supplementary)
      val det      = deterministic(candidate, supplementary, variant)
      val c        = classify(exact, det, band, evidenceUsable(candidate))
      val features =
        variant.present(candidate.features) ++ supplementary ++
          Map(ScoreFeature -> score.value, LogitFeature -> score.logit)
      val decision = MatchDecision(
        schemaVersion = RecordKind.MatchDecision.current,
        sourceId = candidate.leftId,
        targetId = candidate.rightId,
        features = features,
        rulesFired = (c.rulesFired ++ gates(candidate, variant)).distinct,
        modelVersion = None,
        promptVersion = None,
        decision = c.outcome,
        confidence = confidence(c, score.value),
        reasonCodes = (c.path.reasonCode +: c.reasonCodes).distinct,
        decidedAt = ctx.decidedAt,
        provenance = Provenance(
          sourceDataset = SourceType.ScholarChain,
          snapshot = candidate.provenance.snapshot,
          sourceRecordId = candidate.candidateId,
          runId = ctx.runId,
          policyVersion = Some(variant.recorded(cfg.policyVersion)),
          contentHash = None,
          schemaVersion = RecordKind.MatchDecision.current
        )
      )
      PolicyDecision(decision, candidate, c.path, band, score, exact)
