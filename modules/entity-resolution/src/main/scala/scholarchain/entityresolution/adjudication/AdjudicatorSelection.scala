package scholarchain.entityresolution.adjudication

import scholarchain.core.config.{AdjudicationBudget, AdjudicationProvider, EntityResolutionConfig}

/**
 * Builds provider transports. [[SdkTransports]] is the real one; tests use a fake.
 *
 * The API key is passed in as a value only when the first call is made.
 */
trait TransportFactory:
  def anthropic(apiKey: String): ModelTransport
  def bedrock(region: String): ModelTransport

/**
 * Selects the adjudicator from `entity-resolution.adjudication-provider`.
 *
 *   - `none`, or `llm-max-calls = 0`: no adjudicator; eligible pairs stay `LLM_DISABLED`.
 *   - `anthropic`: the Anthropic API, keyed from the variable named by `anthropic.api-key-env`.
 *   - `bedrock`: Amazon Bedrock in `bedrock.region`, with the standard AWS credential chain.
 *
 * A provider adjudicator needs `adjudication-model-id` and the cost keys.
 *
 * It is wrapped in a [[LimitedAdjudicator]], so the limits hold for any caller.
 *
 * Nothing is built and no variable is read here: the transport is built on the first call.
 *
 * `env` is the environment lookup; the key's value goes straight to the factory, never stored.
 */
object AdjudicatorSelection:
  def select(
      cfg: EntityResolutionConfig,
      env: String => Option[String],
      factory: TransportFactory
  ): Either[String, Option[Adjudicator]] =
    val provider = cfg.adjudication.provider
    if provider == AdjudicationProvider.Disabled || cfg.llmMaxCalls <= 0 then Right(None)
    else build(cfg, provider, env, factory).map(Some(_))

  private def build(
      cfg: EntityResolutionConfig,
      provider: AdjudicationProvider,
      env: String => Option[String],
      factory: TransportFactory
  ): Either[String, Adjudicator] =
    for
      model  <- cfg.adjudicationModelId.toRight(s"$ModelKey is required for $provider")
      budget <- cfg.adjudication.budget.toRight(s"$CostKeys is required for $provider")
    yield limited(cfg, model, budget, transport(provider, env, factory))

  private val ModelKey = "entity-resolution.adjudication-model-id"
  private val CostKeys = "entity-resolution.cost.*"

  private def limited(
      cfg: EntityResolutionConfig,
      model: String,
      budget: AdjudicationBudget,
      transport: ModelTransport
  ): Adjudicator =
    val inner = ModelAdjudicator(model, budget.maxOutputTokens, transport)
    LimitedAdjudicator(inner, cfg.llmMaxCalls, Some(budget))

  private def transport(
      provider: AdjudicationProvider,
      env: String => Option[String],
      factory: TransportFactory
  ): ModelTransport =
    provider match
      case AdjudicationProvider.Anthropic(name) => LazyTransport(() => keyed(name, env, factory))
      case AdjudicationProvider.Bedrock(r)      => LazyTransport(() => Right(factory.bedrock(r)))
      case AdjudicationProvider.Disabled        => LazyTransport(() => Left(missing("provider")))

  private def keyed(
      name: String,
      env: String => Option[String],
      factory: TransportFactory
  ): Either[TransportFailure, ModelTransport] =
    env(name).filter(_.nonEmpty) match
      case Some(key) => Right(factory.anthropic(key))
      case None      => Left(missing(s"environment variable $name"))

  private def missing(what: String): TransportFailure =
    TransportFailure(s"$what is not set", billable = false)
