package scholarchain.core.config

/**
 * Which read path the query service serves from (`services.runtime.serving-backend`, Phase 14,
 * `docs/agent-runs/phase-14/prep-interfaces.md` section 4; human ruling E1 point 1d).
 *
 *   - `image-standin` (the dev default): the approved run baked into the image under
 *     `services.runtime.image-standin.data-root`, verified at startup against its data index.
 *   - `aws`: the AWS-backed read path (D1 Track 2, Phase 15). Until it exists the services report a
 *     typed "not implemented until Track 2" and stay unready; core only names the value.
 */
enum ServingBackend(val wire: String):
  case ImageStandin extends ServingBackend("image-standin")
  case Aws          extends ServingBackend("aws")

object ServingBackend:
  /** Accepted values of `services.runtime.serving-backend`, in documentation order. */
  val WireValues: Vector[String] = values.toVector.map(_.wire)

  def fromWire(s: String): Either[String, ServingBackend] =
    values.find(_.wire == s).toRight(s"must be one of ${WireValues.mkString(", ")}, was '$s'")

/**
 * `services.runtime.image-standin.*`.
 *
 * @param dataRoot
 *   absolute directory of the baked, read-only data (`data-index.json`, `run/`, `store/`, `er/`)
 * @param auditRoot
 *   absolute, writable directory for audit records; never equal to, inside, or above `dataRoot`
 * @param maxFiles
 *   `services.runtime.image-standin.max-files`: the most files the data index and the data tree may
 *   hold, a positive Int (default 200000)
 * @param maxTotalBytes
 *   `services.runtime.image-standin.max-total-bytes`: the most bytes, summed over every indexed
 *   file, a positive Long (default 4294967296, 4 GiB)
 */
final case class ImageStandinConfig(
    dataRoot: String,
    auditRoot: String,
    maxFiles: Int,
    maxTotalBytes: Long
)

/**
 * The serving configuration (`services.runtime.*`), loaded by `ConfigLoader.loadServing` and
 * validated by `ConfigLoader.loadRuntime` too. Every key has a packaged default and is additive in
 * `config-version = 1`; no existing key changed name, meaning, or shape.
 *
 * @param backend
 *   `services.runtime.serving-backend`
 * @param imageStandin
 *   `services.runtime.image-standin.*`
 * @param promptsDir
 *   `services.runtime.prompts-dir`: the prompts directory. The packaged default is the relative
 *   local path `prompts`; the image sets `SCHOLARCHAIN_PROMPTS_DIR=/opt/scholarchain/prompts`.
 */
final case class ServingConfig(
    backend: ServingBackend,
    imageStandin: ImageStandinConfig,
    promptsDir: String
)

/**
 * Rules for the serving section. Paths are not secret, so values are shown in messages.
 *
 *   - Every path is normalized: no empty, `.`, or `..` segment, no trailing `/`, no control
 *     character.
 *   - `data-root` and `audit-root` are always absolute and never `/` alone.
 *   - A path set from its environment variable must be absolute (`prompts-dir` may be relative only
 *     when it comes from a file, as the packaged local default does).
 *   - `audit-root` is not equal to, inside, or above `data-root`, so the read-only data tree and
 *     the writable audit tree never overlap.
 */
object ServingConfigValidation:
  val BackendPath: String    = "services.runtime.serving-backend"
  val DataRootPath: String   = "services.runtime.image-standin.data-root"
  val AuditRootPath: String  = "services.runtime.image-standin.audit-root"
  val PromptsDirPath: String = "services.runtime.prompts-dir"
  // Phase 14 repair round 1, finding P14-1-7: bounds of the baked data tree.
  val MaxFilesPath: String      = "services.runtime.image-standin.max-files"
  val MaxTotalBytesPath: String = "services.runtime.image-standin.max-total-bytes"

  /**
   * @param fromEnv
   *   the configuration paths whose value came from an environment variable
   */
  def errors(c: ServingConfig, fromEnv: Set[String]): Vector[ConfigError] =
    val b                                                      = Vector.newBuilder[ConfigError]
    def req(cond: Boolean, path: String, msg: => String): Unit =
      if !cond then b += ConfigError(path, msg)

    def path(value: String, key: String, alwaysAbsolute: Boolean): Unit =
      val absolute       = value.startsWith("/")
      val mustBeAbsolute = alwaysAbsolute || fromEnv.contains(key)
      val reason         =
        if alwaysAbsolute then "it is a container path"
        else "it is set from an environment variable"
      if mustBeAbsolute && !absolute then
        b += ConfigError(key, s"'$key' must be an absolute path because $reason, was '$value'")
      else if alwaysAbsolute && value == "/" then
        b += ConfigError(key, s"'$key' must not be the file-system root '/'")
      else
        req(
          normalized(value),
          key,
          s"'$key' must be a normalized path (no empty, '.', or '..' segment, no trailing '/', " +
            s"no control character), was '$value'"
        )

    path(c.imageStandin.dataRoot, DataRootPath, alwaysAbsolute = true)
    path(c.imageStandin.auditRoot, AuditRootPath, alwaysAbsolute = true)
    path(c.promptsDir, PromptsDirPath, alwaysAbsolute = false)

    // Both bounds must be positive; a non-positive bound would refuse every data tree.
    req(
      c.imageStandin.maxFiles >= 1,
      MaxFilesPath,
      s"'$MaxFilesPath' must be >= 1 (a positive whole number), was ${c.imageStandin.maxFiles}"
    )
    req(
      c.imageStandin.maxTotalBytes >= 1L,
      MaxTotalBytesPath,
      s"'$MaxTotalBytesPath' must be >= 1 (a positive whole number of bytes), was " +
        s"${c.imageStandin.maxTotalBytes}"
    )

    val data  = c.imageStandin.dataRoot
    val audit = c.imageStandin.auditRoot
    req(
      !(within(audit, data) || within(data, audit)),
      AuditRootPath,
      s"'$AuditRootPath' ('$audit') must not be equal to, inside, or above '$DataRootPath' " +
        s"('$data'): the data tree is read-only and the audit tree is writable"
    )
    b.result()

  private def normalized(p: String): Boolean =
    if p.isEmpty || p.exists(ch => ch < ' ' || ch == '\u007f') then false
    else
      val body = if p.startsWith("/") then p.drop(1) else p
      body.nonEmpty && body.split("/", -1).forall(s => s.nonEmpty && s != "." && s != "..")

  /** `inner` equals `outer` or lies below it, compared by whole segments. */
  private def within(inner: String, outer: String): Boolean =
    inner == outer || inner.startsWith(outer.stripSuffix("/") + "/")
