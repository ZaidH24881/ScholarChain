package scholarchain.services

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Duration
import scala.util.control.NonFatal
import scholarchain.core.config.AuthConfig
import scholarchain.rag.embedding.ApiKey
import scholarchain.storage.Clock
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueRequest

// ---------------------------------------------------------------------------------------------
// Authentication: one role-wide API key in the header `services.auth.header-name`. It is the
// authorization model of the course deployment: every holder of the key may call every `/v1`
// route of the role; there are no per-user identities or scopes. In AWS the key comes from
// Secrets Manager (`services.auth.api-key-secret-arn`, cached for `secret-cache-ttl-ms`); locally
// from the environment variable named by `services.auth.api-key-env`. Only the SHA-256 digest of
// the key is held after loading; the comparison is `MessageDigest.isEqual` on two 32-byte
// digests, so neither the key's content nor its length shows in the timing. A missing or wrong
// key gets the same 401 with no hint. The key never reaches a log line, a response, an error, a
// metric, or an audit record.
// ---------------------------------------------------------------------------------------------

// The SHA-256 digest of a key. `toString` is redacted.
final class KeyDigest private (private[services] val bytes: Array[Byte]):
  override def toString: String = "KeyDigest(<redacted>)"

object KeyDigest:
  def of(key: String): KeyDigest =
    val md = MessageDigest.getInstance("SHA-256")
    new KeyDigest(md.digest(key.getBytes(StandardCharsets.UTF_8)))

// Where the expected key comes from. `current` never returns or reports the key itself.
trait ApiKeySource:
  def current(): Either[String, KeyDigest]
  def kind: String

// The key in an environment variable, read once at startup.
final class EnvKeySource private (digest: KeyDigest) extends ApiKeySource:
  def current(): Either[String, KeyDigest] = Right(digest)
  val kind: String                         = "environment"

object EnvKeySource:
  // Refuses a missing, blank, or placeholder value; the message names the variable only.
  def load(name: String, env: String => Option[String]): Either[String, EnvKeySource] =
    env(name).map(_.trim).filter(_.nonEmpty) match
      case None                               => Left(s"the environment variable $name is not set")
      case Some(v) if ApiKey.isPlaceholder(v) =>
        Left(s"the environment variable $name is a placeholder")
      case Some(v) => Right(new EnvKeySource(KeyDigest.of(v)))

// The key in Secrets Manager, read on first use and again after `ttlMillis`. A failed refresh
// keeps the last good digest (a rotation takes effect at the next successful read) and is
// reported once per attempt; with no good digest yet every request is refused.
final class SecretsManagerKeySource(
    arn: String,
    ttlMillis: Long,
    fetch: String => Either[String, String],
    clock: Clock
) extends ApiKeySource:
  private var cached   = Option.empty[KeyDigest]
  private var loadedAt = 0L
  val kind: String     = "secrets-manager"

  def current(): Either[String, KeyDigest] = synchronized {
    val now   = clock.nowMillis()
    val stale = cached.isEmpty || now - loadedAt >= ttlMillis
    if stale then
      val got =
        try fetch(arn)
        catch case NonFatal(e) => Left(e.getClass.getSimpleName)
      got.map(_.trim) match
        case Right(v) if v.nonEmpty =>
          cached = Some(KeyDigest.of(v))
          loadedAt = now
        case _ => ()
    cached.toRight("the API key secret could not be read")
  }

object SecretsManagerFetch:
  // The `GetSecretValue` call over the one SDK HTTP client of the classpath (url-connection),
  // credentials from the default AWS chain. The secret string is the key itself.
  def sdk(region: String, connectMillis: Long, callMillis: Long): String => Either[String, String] =
    lazy val client = SecretsManagerClient
      .builder()
      .region(Region.of(region))
      .httpClient(
        UrlConnectionHttpClient
          .builder()
          .connectionTimeout(Duration.ofMillis(connectMillis))
          .socketTimeout(Duration.ofMillis(callMillis))
          .build()
      )
      .overrideConfiguration(
        ClientOverrideConfiguration.builder().apiCallTimeout(Duration.ofMillis(callMillis)).build()
      )
      .build()
    arn =>
      try
        val req = GetSecretValueRequest.builder().secretId(arn).build()
        Option(client.getSecretValue(req).secretString()).toRight("the secret has no string value")
      catch case NonFatal(e) => Left(e.getClass.getSimpleName)

object ApiKeySources:
  // Secrets Manager when an ARN is configured, else the environment variable. Fails closed: with
  // neither source usable the service does not start.
  def fromConfig(
      auth: AuthConfig,
      env: String => Option[String],
      fetch: => (String => Either[String, String]),
      clock: Clock
  ): Either[String, ApiKeySource] =
    auth.apiKeySecretArn match
      case Some(arn) =>
        val src = SecretsManagerKeySource(arn, auth.secretCacheTtlMs, fetch, clock)
        src.current().map(_ => src).left.map(e => s"no API key: $e")
      case None =>
        EnvKeySource.load(auth.apiKeyEnv, env).left.map(e => s"no API key source is configured: $e")

enum AuthOutcome:
  case Allowed
  case Denied
  case Unavailable

// Checks the API key header. `equal` is the comparison (MessageDigest.isEqual in production);
// tests inject a recording one to prove that only equal-length digests are compared.
final class Authenticator(
    headerName: String,
    source: ApiKeySource,
    equal: (Array[Byte], Array[Byte]) => Boolean = MessageDigest.isEqual
):
  def check(r: ApiRequest): AuthOutcome =
    source.current() match
      case Left(_)         => AuthOutcome.Unavailable
      case Right(expected) =>
        val presented = r.header(headerName).getOrElse("")
        val digest    = KeyDigest.of(presented)
        val ok        = equal(digest.bytes, expected.bytes)
        if ok && presented.nonEmpty then AuthOutcome.Allowed else AuthOutcome.Denied

  def ready: Boolean = source.current().isRight
