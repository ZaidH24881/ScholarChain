package scholarchain.entityresolution.policy

import scholarchain.core.MatchEntityType
import scholarchain.entityresolution.ResearcherFeatures as R
import MatchPolicy.Rules

// The match policy a decision is made under (Phase 5 rulings-22 item 1).
//
// - `Standard` is policy `er-v3` (`ScoringPolicy.Version`), the default and the only policy of
//   every production path (queue generation, adjudication runs, the scoring defaults). It is
//   homonym-free: the rules `DBLP_HOMONYM_DISTINCT` and `DBLP_PERSON_KEY_EQUAL` never fire, and
//   the features `name.homonym_both_present` and `name.homonym_conflict` are absent: no rule reads
//   them, they add no score term (not a term of value 0), and they are left out of the decision's
//   feature map. Hadoop still computes them as part of `rft-v2`; `er-v3` ignores them at decision
//   time, so the feature set and every blocking key set are unchanged.
// - `ErV2` reproduces policy `er-v2` exactly: both homonym rules, both homonym features, and the
//   `name.homonym_conflict` weight. It is a gold-set measurement aid only, so the frozen `er-v2`
//   queue columns and the leakage finding stay reproducible. Only the gold-set redecide path may
//   select it.
//
// Everything else is the same under both: thresholds, every other weight, bias, bands, and every
// other rule. Decisions carry `version` as their `policyVersion`. The candidate itself is never
// changed, and the configuration must name `er-v3` under both.
//
// The work order 43 ablation `er-v2-ablate-homonym` is retired: its rules, features, and weights
// are exactly those of `er-v3`, so an `er-v3` redecide reproduces it under the `er-v3` label.
enum PolicyVariant:
  case Standard, ErV2

  /** The command-line name of the variant; `Standard` has none and is the default. */
  def suffix: Option[String] = this match
    case Standard => None
    case ErV2     => Some(ScoringPolicy.ErV2Version)

  /** Deterministic rules that never fire under this variant. */
  def disabledRules: Set[String] = this match
    case Standard => Set(Rules.DblpHomonymDistinct, Rules.DblpPersonKeyEqual)
    case ErV2     => Set.empty

  /** Features this variant treats as absent: never read by a rule and never scored. */
  def absentFeatures: Set[String] = this match
    case Standard => Set(R.HomonymPresent, R.HomonymConflict)
    case ErV2     => Set.empty

  /** The policy version this variant's decisions carry. */
  def version: String = this match
    case Standard => ScoringPolicy.Version
    case ErV2     => ScoringPolicy.ErV2Version

  /** The policy version of a decision when the configuration names `configured`. */
  def recorded(configured: String): String = if this == Standard then configured else version

  /** Whether deterministic rule `rule` may fire under this variant. */
  def allows(rule: String): Boolean = !disabledRules.contains(rule)

  /** `features` without the features this variant treats as absent. */
  def present(features: Map[String, Double]): Map[String, Double] =
    if absentFeatures.isEmpty then features else features -- absentFeatures

  /** The score under this variant; the candidate's features are passed unfiltered. */
  def score(
      entityType: MatchEntityType,
      features: Map[String, Double],
      supplementary: Map[String, Double]
  ): Score = this match
    case Standard => ScoringPolicy.score(entityType, present(features), supplementary)
    case ErV2     => ScoringPolicy.scoreErV2(entityType, features, supplementary)

object PolicyVariant:
  /** The command-line name of [[ErV2]]. */
  val ErV2Name: String = ErV2.suffix.getOrElse("")

  /** The variant with command-line name `name`; `Standard` has no name and is the default. */
  def byName(name: String): Either[String, PolicyVariant] =
    values.find(_.suffix.contains(name)).toRight(s"unknown policy variant '$name'")
