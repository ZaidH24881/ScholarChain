package scholarchain.entityresolution.adjudication

import com.anthropic.bedrock.backends.BedrockMantleBackend
import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.models.messages.{Message, MessageCreateParams}
import java.time.Duration
import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*
import scala.util.control.NonFatal
import software.amazon.awssdk.regions.Region

/**
 * Messages API transport over an Anthropic Java SDK client: one `messages().create` per `send`.
 *
 * The SDK 3.4.0 `MessageCreateParams.Builder` has no `temperature` setter.
 *
 * An error status is a non-billable failure that names the status only.
 *
 * Any other exception is a billable failure that names the exception class, never its message.
 */
final class SdkMessagesTransport(client: AnthropicClient) extends ModelTransport:
  def send(call: ModelCall): Either[TransportFailure, ModelReply] =
    try Right(reply(client.messages().create(params(call))))
    catch
      case e: AnthropicServiceException =>
        Left(TransportFailure(s"provider error status ${e.statusCode()}", billable = false))
      case NonFatal(e) => Left(TransportFailure(ModelAdjudicator.errorOf(e), billable = true))

  private def params(call: ModelCall): MessageCreateParams =
    MessageCreateParams
      .builder()
      .model(call.modelId)
      .maxTokens(call.maxTokens.toLong)
      .system(call.system)
      .addUserMessage(call.user)
      .build()

  private def reply(m: Message): ModelReply =
    val texts = m.content().asScala.toVector.flatMap(_.text().toScala.map(_.text()))
    val stop  = m.stopReason().toScala.map(_.asString())
    val usage = TokenUsage(m.usage().inputTokens(), m.usage().outputTokens())
    ModelReply(texts, stop, Some(usage))

  override def close(): Unit = client.close()

  override def toString: String = "SdkMessagesTransport"

/**
 * The real transports, built with the Anthropic Java SDK on the first call.
 *
 * Every client has a bounded timeout and no SDK retries, so one admitted call is one request.
 *
 * Bedrock: `BedrockMantleBackend` in the configured Region, standard AWS credential chain.
 */
object SdkTransports extends TransportFactory:
  /** Per-request timeout: a code bound, not an operating value; no configuration key exists. */
  val RequestTimeout: Duration = Duration.ofSeconds(60)

  /** SDK retries per call: none, so the call limit and the cost accounting stay exact. */
  val MaxRetries: Int = 0

  def anthropic(apiKey: String): ModelTransport =
    SdkMessagesTransport(bounded(AnthropicOkHttpClient.builder().apiKey(apiKey)))

  def bedrock(region: String): ModelTransport =
    val backend = BedrockMantleBackend.builder().region(Region.of(region)).build()
    SdkMessagesTransport(bounded(AnthropicOkHttpClient.builder().backend(backend)))

  private def bounded(b: AnthropicOkHttpClient.Builder): AnthropicClient =
    b.timeout(RequestTimeout).maxRetries(MaxRetries).build()
