package scholarchain.entityresolution.adjudication

import java.nio.charset.StandardCharsets
import scholarchain.core.config.AdjudicationBudget

/**
 * Worst-case cost model of adjudication calls, version [[CostModel.Version]].
 *
 * Input tokens: `ceil(utf8Bytes(system + user) / BytesPerToken) + RequestOverheadTokens`.
 *
 * Two bytes a token is conservative: English averages about 3.5 characters a token.
 *
 * A non-ASCII character takes 2 to 4 bytes, so it counts as 1 to 2 tokens.
 *
 * Output tokens: always `cost.max-output-tokens`, which is also each call's `max_tokens`.
 *
 * One call's worst case is `AdjudicationBudget.callCostUsd(inputTokens, maxOutputTokens)`.
 */
object CostModel:
  val Version: String             = "er-adj-cost-v1"
  val BytesPerToken: Long         = 2L
  val RequestOverheadTokens: Long = 32L

  /** Estimated input tokens of a rendered prompt. */
  def inputTokens(p: RenderedPrompt): Long =
    val bytes = utf8(p.system) + utf8(p.user)
    (bytes + BytesPerToken - 1) / BytesPerToken + RequestOverheadTokens

  private def utf8(s: String): Long = s.getBytes(StandardCharsets.UTF_8).length.toLong

  /** The worst-case cost of one call with prompt `p`. */
  def worstCaseCallUsd(b: AdjudicationBudget, p: RenderedPrompt): Either[String, BigDecimal] =
    b.callCostUsd(inputTokens(p), b.maxOutputTokens.toLong)

  /**
   * The run estimate from the input tokens of each eligible pair that is not cached.
   *
   *   - calls = min(pairs not in the cache, `llm-max-calls`);
   *   - per-call cost = the worst case at the largest input-token count among those pairs;
   *   - estimate = calls * per-call cost.
   *
   * The result is (calls, largest input tokens, per-call USD, estimate USD).
   */
  def estimate(
      tokens: Vector[Long],
      maxCalls: Int,
      b: AdjudicationBudget
  ): Either[String, (Int, Long, BigDecimal, BigDecimal)] =
    val calls     = math.min(tokens.size, math.max(maxCalls, 0))
    val maxTokens = tokens.maxOption.getOrElse(0L)
    val perCall   = b.callCostUsd(maxTokens, b.maxOutputTokens.toLong)
    perCall.map(c => (calls, maxTokens, c, c * calls))

  /** A US-dollar amount as plain decimal text. */
  def plain(x: BigDecimal): String = x.bigDecimal.toPlainString

/** Pre-run worst-case estimate of one adjudication run; see [[CostModel]]. */
final case class CostEstimate(
    eligible: Int,
    cacheHits: Int,
    noRequest: Int,
    uncached: Int,
    plannedCalls: Int,
    maxInputTokensPerCall: Long,
    maxOutputTokensPerCall: Int,
    perCallUsd: BigDecimal,
    estimateUsd: BigDecimal,
    maxRunUsd: BigDecimal
):
  def withinBudget: Boolean = estimateUsd <= maxRunUsd

  def toJson: ujson.Value = ujson.Obj(
    "costModelVersion"       -> CostModel.Version,
    "bytesPerToken"          -> ujson.Num(CostModel.BytesPerToken.toDouble),
    "requestOverheadTokens"  -> ujson.Num(CostModel.RequestOverheadTokens.toDouble),
    "eligible"               -> ujson.Num(eligible),
    "cacheHits"              -> ujson.Num(cacheHits),
    "noRequest"              -> ujson.Num(noRequest),
    "uncached"               -> ujson.Num(uncached),
    "plannedCalls"           -> ujson.Num(plannedCalls),
    "maxInputTokensPerCall"  -> ujson.Num(maxInputTokensPerCall.toDouble),
    "maxOutputTokensPerCall" -> ujson.Num(maxOutputTokensPerCall),
    "perCallUsd"             -> CostModel.plain(perCallUsd),
    "estimateUsd"            -> CostModel.plain(estimateUsd),
    "maxRunUsd"              -> CostModel.plain(maxRunUsd),
    "withinBudget"           -> ujson.Bool(withinBudget)
  )

  /** One line for the dry run. */
  def render: String = Vector(
    s"eligible=$eligible",
    s"cache_hits=$cacheHits",
    s"no_request=$noRequest",
    s"uncached=$uncached",
    s"planned_calls=$plannedCalls",
    s"max_input_tokens_per_call=$maxInputTokensPerCall",
    s"max_output_tokens_per_call=$maxOutputTokensPerCall",
    s"per_call_usd=${CostModel.plain(perCallUsd)}",
    s"estimate_usd=${CostModel.plain(estimateUsd)}",
    s"max_run_usd=${CostModel.plain(maxRunUsd)}",
    s"within_budget=$withinBudget"
  ).mkString(" ")
