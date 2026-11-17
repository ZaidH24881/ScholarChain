package scholarchain.entityresolution.review

import scholarchain.core.{MatchEntityType, StableHash}

/** Evaluation split of a gold-set row, fixed before any labeling or tuning. */
enum Split(val wire: String):
  case Calibration extends Split("calibration")
  case Test        extends Split("test")

object Split:
  def fromWire(s: String): Either[String, Split] =
    values.find(_.wire == s).toRight(s"unknown split '$s'; expected calibration or test")

/**
 * Stable pair IDs and the calibration/test split rule, version [[Version]].
 *
 * Pair ID: `erp:` + `idHash("scholarchain/er/pair/v1", entityType, min(a, b), max(a, b))`. It
 * depends only on the two record IDs and the entity type, not on any feature-set, policy, or run
 * version, so a pair keeps its ID and its split across re-runs and policy changes.
 *
 * Split (`er-split-v1`): `h = idHash("scholarchain/er/split/v1", pairId)`; the row is `calibration`
 * when the last hex digit of `h` is even and `test` when it is odd. It is a pure function of the
 * pair ID, so it is independent of which other rows are in the queue and of their order.
 *
 * The split is hash-based, not stratified. Over many pair IDs it is close to 50/50, but within one
 * stratum of a few dozen rows the two sides can differ noticeably (queue v3: 33 calibration and 24
 * test rows in `R_PROBABILISTIC_LLM_BAND`). The per-stratum counts are recorded in the queue
 * provenance. Thresholds are tuned on `calibration` rows only; metrics are reported on `test` rows
 * only. The gold loader recomputes [[assign]] from `pair_id` and refuses a row whose `split` cell
 * disagrees.
 */
object SplitRule:
  val Version: String     = "er-split-v1"
  val PairDomain: String  = "scholarchain/er/pair/v1"
  val SplitDomain: String = "scholarchain/er/split/v1"
  val PairPrefix: String  = "erp:"

  def pairId(entityType: MatchEntityType, a: String, b: String): String =
    val (l, r) = if a.compareTo(b) <= 0 then (a, b) else (b, a)
    PairPrefix + StableHash.idHash(PairDomain, entityType.wire, l, r)

  def assign(pairId: String): Split =
    val h = StableHash.idHash(SplitDomain, pairId)
    if Character.digit(h.last, 16) % 2 == 0 then Split.Calibration else Split.Test
