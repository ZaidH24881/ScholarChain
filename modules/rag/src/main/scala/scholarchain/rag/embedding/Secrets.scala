package scholarchain.rag.embedding

/**
 * A provider API key. Read only from the environment variable named by configuration, only when a
 * run executes. It is never logged, printed, stored, or placed in an error: `toString` is redacted,
 * and [[redact]] removes the key from any text before that text leaves an adapter.
 */
final class ApiKey private (value: String):
  override def toString: String = "ApiKey(<redacted>)"

  /** The `Authorization` header value (V9: bearer key). Used only to build a request. */
  private[embedding] def bearer: String = "Bearer " + value

  /** The bare key, for an `x-api-key` header. Used only to build a request. */
  private[rag] def headerValue: String = value

  /** `text` with every occurrence of the key replaced by `<redacted>`. */
  def redact(text: String): String =
    if text == null then "" else text.replace(value, ApiKey.Redacted)

object ApiKey:
  val Redacted: String = "<redacted>"

  /**
   * An obvious placeholder rather than a key (Phase 9 work order 16, item 3(b)): only dots (`...`,
   * `…`), `CHANGE_ME` or `changeme` in any case, or a value wrapped in matching single or double
   * quotes (quotes copied into the shell value).
   */
  def isPlaceholder(v: String): Boolean =
    val dots    = v.forall(c => c == '.' || c == '…')
    val change  = v.equalsIgnoreCase("CHANGE_ME") || v.equalsIgnoreCase("changeme")
    val wrapped = v.length >= 2 && (v.head == '"' || v.head == '\'') && v.last == v.head
    dots || change || wrapped

  /**
   * The key held by the environment variable `name`, read through `env`. A missing or blank value,
   * or an obvious placeholder ([[isPlaceholder]]), is refused before any call, with a message that
   * names the variable, never a value. The Anthropic and Voyage keys both load here.
   */
  def fromEnv(name: String, env: String => Option[String]): Either[String, ApiKey] =
    env(name).map(_.trim).filter(_.nonEmpty) match
      case Some(v) if isPlaceholder(v) =>
        Left(
          s"the environment variable $name holds a placeholder, not a key (only dots, a " +
            "change-me marker, or a value wrapped in quotes); set the real key in your own " +
            "shell, without quotes"
        )
      case Some(v) => Right(new ApiKey(v))
      case None    =>
        Left(
          s"the environment variable $name is not set or is blank; set it in your own shell " +
            "before an --execute run (it is never read from a file)"
        )

  /** For tests in `rag` only: a key from a literal. */
  private[rag] def forTesting(value: String): ApiKey = new ApiKey(value)

/**
 * Refuses an executing run when HTTP or SDK wire logging could be on, because a wire log would
 * print the `Authorization` header. Checks the JVM system properties the JDK HTTP client, JSSE, and
 * the logging back ends read, and whether a JVM options environment variable mentions any of them.
 * Messages name the property or variable, never its value.
 */
object WireLogGuard:
  /** System properties that turn on request, header, or TLS tracing. */
  val Properties: Vector[String] = Vector(
    "jdk.httpclient.HttpClient.log",
    "jdk.internal.httpclient.debug",
    "jdk.internal.httpclient.websocket.debug",
    "jdk.internal.httpclient.hpack.debug",
    "javax.net.debug",
    "sun.net.www.protocol.http.HttpURLConnection.level",
    "org.slf4j.simpleLogger.defaultLogLevel",
    "org.slf4j.simpleLogger.log.software.amazon.awssdk",
    "org.slf4j.simpleLogger.log.software.amazon.awssdk.request",
    "org.slf4j.simpleLogger.log.org.apache.http.wire",
    "logback.configurationFile",
    "logback.debug",
    "log4j.configurationFile",
    "log4j2.configurationFile",
    "java.util.logging.config.file"
  )

  /** Environment variables whose content becomes JVM options. */
  val EnvVars: Vector[String] =
    Vector("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "JAVA_OPTS", "SBT_OPTS")

  /** One message per property or variable that could turn wire logging on. */
  def problems(env: String => Option[String], props: String => Option[String]): Vector[String] =
    val setProps = Properties.filter(p => props(p).exists(_.trim.nonEmpty))
    val envHits  = EnvVars.filter(v => env(v).exists(s => Properties.exists(p => s.contains(p))))
    setProps.map(p => s"system property $p is set") ++
      envHits.map(v => s"environment variable $v sets a wire-logging property")
