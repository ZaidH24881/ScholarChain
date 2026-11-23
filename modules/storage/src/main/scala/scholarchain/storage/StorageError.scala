package scholarchain.storage

/**
 * Why a baked data root failed its data-index verification ([[StorageError.DataIndexRefused]]). The
 * wire strings are stable: the services log them in the one startup line.
 */
enum DataIndexFault(val wire: String):
  /** The index file is missing, unreadable, over its byte bound, or not valid UTF-8 JSON. */
  case BadJson extends DataIndexFault("BAD_JSON")

  /** The JSON is not `scholarchain-data-index-v1` in its canonical form. */
  case BadSchema extends DataIndexFault("BAD_SCHEMA")

  /**
   * An indexed path is absolute, has a `.`, `..`, or empty segment, a backslash, leaves the data
   * layout, or runs through a symbolic link or a non-regular file.
   */
  case UnsafePath extends DataIndexFault("UNSAFE_PATH")

  /** An indexed file or a required directory does not exist. */
  case MissingFile extends DataIndexFault("MISSING_FILE")

  /** The tree holds a file (or link) the index does not list. */
  case ExtraFile extends DataIndexFault("EXTRA_FILE")

  /** A file's size differs from the index. */
  case SizeMismatch extends DataIndexFault("SIZE_MISMATCH")

  /** A file's SHA-256 differs from the index. */
  case Sha256Mismatch extends DataIndexFault("SHA256_MISMATCH")

  /** `loadManifestSha256` does not recompute from the indexed manifests. */
  case LoadManifestMismatch extends DataIndexFault("LOAD_MANIFEST_MISMATCH")

  /** The index `runId` differs from the run manifests. */
  case RunIdMismatch extends DataIndexFault("RUN_ID_MISMATCH")

  /** The index lists more files or bytes than the verifier's bounds allow. */
  case OutOfBounds extends DataIndexFault("OUT_OF_BOUNDS")

  /** A file-system call failed while verifying. */
  case Io extends DataIndexFault("IO")

/** The AWS service a storage error came from. */
enum Service(val wire: String):
  case S3        extends Service("s3")
  case DynamoDb  extends Service("dynamodb")
  case Neptune   extends Service("neptune")
  case S3Vectors extends Service("s3vectors")

  /** The embedding port; its provider adapters are rag-engineer's (Phase 8, work order 05). */
  case Embedding extends Service("embedding")

/**
 * Every failure a storage port or component reports. Ports never throw: adapters translate SDK
 * exceptions into these values, and fakes produce them directly.
 *
 * '''Retryable''' ([[retryable]]): throttling, server errors (5xx), timeouts, the S3 `409 Conflict`
 * on `PutObject` (G1: "a `PutObject` may be retried after 409"), and DynamoDB unprocessed batch
 * items. Everything else is final: validation, access, not-found, an S3 precondition failure (412)
 * and a DynamoDB condition failure are outcomes the caller decides on, never retried blindly.
 */
enum StorageError:
  case Throttled(service: Service, code: String, detail: String)
  case ServerError(service: Service, status: Int, code: String, detail: String)
  case Timeout(service: Service, detail: String)

  /** S3 `409 Conflict` on `PutObject` (a concurrent delete, G1); retryable. */
  case TransientConflict(service: Service, detail: String)

  /** DynamoDB `UnprocessedItems` or `UnprocessedKeys` left after a batch call; retryable. */
  case Unprocessed(table: String, count: Int)

  /** S3 `412 Precondition Failed`: `If-None-Match: *` found an existing object (G1). */
  case PreconditionFailed(bucket: String, key: String)

  /** DynamoDB `ConditionalCheckFailedException`. */
  case ConditionFailed(table: String, detail: String)
  case ValidationFailed(service: Service, code: String, detail: String)
  case AccessDenied(service: Service, code: String, detail: String)
  case NotFound(service: Service, code: String, detail: String)
  case ItemTooLarge(table: String, bytes: Long, limit: Long)
  case Unexpected(service: Service, status: Int, code: String, detail: String)

  /** The retry policy gave up; `last` is the last retryable cause. */
  case RetriesExhausted(last: StorageError, attempts: Int, reason: String)

  /** A replay with different content: reported, never overwritten. */
  case Conflict(what: String, detail: String)

  /** A local precondition failed before any call (bad key, bad record, bad settings). */
  case Invalid(detail: String)

  /**
   * A run-scoped read found no active-run pointer for `target` ([[ActiveRunPointers]]). Reads fail
   * closed: they never fall back to the rows of all runs. Final, not retryable.
   */
  case NoActiveRun(target: String)

  /**
   * A vector read returned a vector embedded by another model (provider, model ID, version, or
   * dimension) than the configured one the query vector came from (Phase 8, work order 07). Vectors
   * of different models are never comparable, so the read fails closed. Final.
   */
  case EmbeddingModelMismatch(what: String, expected: String, found: String)

  /**
   * A ranking read was asked for a metric that has no order (`COMPONENT`, `COMMUNITY`: identifiers,
   * not values) or that another read ranks (Phase 9, work order 03). Final.
   */
  case NotRankable(metric: String, detail: String)

  /**
   * The entity-resolution decision output offered to the runtime is not the one the Spark run
   * consumed (its run manifest names other inputs, or the files changed since). Final: identity
   * evidence of another ER output would not match the graph.
   */
  case ErOutputMismatch(detail: String)

  /** The runtime has no source for `what` (an input was not loaded or does not exist). Final. */
  case Unavailable(what: String, detail: String)

  /**
   * A caller-supplied bound of a bounded read is outside the range the storage configuration allows
   * (Phase 10, work order 05): `parameter` names the argument (for example `depth`), `detail` the
   * allowed range or set. Refused before any read. Final.
   */
  case OutOfBounds(parameter: String, detail: String)

  /**
   * A run-scoped read found an active run whose store is not COMPLETE for it (Phase 11, human
   * rulings 3 and 4): a load of another run is in flight or failed part-way, or the active run's
   * own load never reached its expected count. The store's rows may be partly rewritten, so the
   * read fails closed and returns no data. `activeRunId` is the pointer's run (when there is one),
   * `loadRunId` and `status` the store's recorded load state ([[LoadStates]]; `None` when no state
   * was ever recorded). Final; the services map it to 503 with code [[failClosedCode]].
   */
  case RunNotComplete(
      target: String,
      activeRunId: Option[String],
      loadRunId: Option[String],
      status: Option[String]
  )

  /**
   * A composed read would combine stores that serve different runs, or the agreed run changed while
   * the read ran (Phase 11, human ruling 3). Nothing is returned. Final; 503.
   */
  case RunMismatch(detail: String)

  /**
   * The baked data root does not match its data index (Phase 14, human ruling E1 point 1c;
   * `local.DataIndexVerifier`). `path` is the failing path relative to the data root (or the index
   * file itself), `fault` the kind of failure, and `detail` the reason. Neither ever carries file
   * content. Final; the services stay unready (503).
   */
  case DataIndexRefused(path: String, fault: DataIndexFault, detail: String)

  def retryable: Boolean = this match
    case _: Throttled | _: ServerError | _: Timeout | _: TransientConflict | _: Unprocessed => true
    case _                                                                                  => false

  def message: String = this match
    case Throttled(s, c, d)              => s"${s.wire} throttled ($c): $d"
    case ServerError(s, st, c, d)        => s"${s.wire} server error $st ($c): $d"
    case Timeout(s, d)                   => s"${s.wire} timeout: $d"
    case TransientConflict(s, d)         => s"${s.wire} 409 conflict: $d"
    case Unprocessed(t, n)               => s"dynamodb table $t left $n unprocessed request(s)"
    case PreconditionFailed(b, k)        => s"s3 412: object s3://$b/$k already exists"
    case ConditionFailed(t, d)           => s"dynamodb condition failed on $t: $d"
    case ValidationFailed(s, c, d)       => s"${s.wire} validation error ($c): $d"
    case AccessDenied(s, c, d)           => s"${s.wire} access denied ($c): $d"
    case NotFound(s, c, d)               => s"${s.wire} not found ($c): $d"
    case ItemTooLarge(t, b, l)           => s"item of $b bytes exceeds the $l-byte limit of $t"
    case Unexpected(s, st, c, d)         => s"${s.wire} unexpected error $st ($c): $d"
    case RetriesExhausted(last, n, r)    => s"gave up after $n attempt(s) ($r): ${last.message}"
    case Conflict(what, d)               => s"conflict on $what: $d"
    case Invalid(d)                      => d
    case NoActiveRun(t)                  => s"no active run for $t; run-scoped reads fail closed"
    case EmbeddingModelMismatch(w, e, f) =>
      s"$w was embedded by $f, not by the configured $e; vector reads fail closed"
    case NotRankable(m, d)   => s"metric $m is not rankable: $d"
    case ErOutputMismatch(d) => s"the entity-resolution output does not match the Spark run: $d"
    case Unavailable(w, d)   => s"$w is unavailable: $d"
    case OutOfBounds(p, d)   => s"$p is out of bounds: $d"
    case RunNotComplete(t, a, l, s) =>
      s"$t is not COMPLETE for the active run ${a.getOrElse("(none)")}: its load state is " +
        s"${s.getOrElse("(none)")} for run ${l.getOrElse("(none)")}; reads fail closed"
    case RunMismatch(d) => s"stores do not serve one agreed COMPLETE run: $d; reads fail closed"
    case DataIndexRefused(p, f, d) => s"data index refused $p (${f.wire}): $d"

  /**
   * The stable code of a fail-closed serving error (Phase 11, ruling 4), for the services to return
   * with HTTP 503: `NO_ACTIVE_RUN`, `RUN_NOT_COMPLETE`, or `RUN_MISMATCH`. `None` for every other
   * error.
   */
  def failClosedCode: Option[String] = this match
    case _: NoActiveRun    => Some(StorageError.NoActiveRunCode)
    case _: RunNotComplete => Some(StorageError.RunNotCompleteCode)
    case _: RunMismatch    => Some(StorageError.RunMismatchCode)
    case _                 => None

object StorageError:
  val NoActiveRunCode: String    = "NO_ACTIVE_RUN"
  val RunNotCompleteCode: String = "RUN_NOT_COMPLETE"
  val RunMismatchCode: String    = "RUN_MISMATCH"

/**
 * Error classification per service, from `docs/agent-runs/phase-07/service-limits.md` and the work
 * order. Pure functions of the HTTP status and error code, so they are tested without the SDK.
 */
object ErrorClassifier:
  import StorageError.*

  /**
   * S3 general purpose buckets. `412` is [[PreconditionFailed]] (G1). `409` is retryable only on
   * `PutObject` (G1); on other operations it is final. `429`, `503 SlowDown`, and other 5xx are
   * retryable; `408` is a timeout.
   */
  def s3(
      status: Int,
      code: String,
      detail: String,
      bucket: String,
      key: String,
      isPut: Boolean
  ): StorageError =
    val c = Option(code).getOrElse("")
    status match
      case 412                      => PreconditionFailed(bucket, key)
      case 409 if isPut             => TransientConflict(Service.S3, detail)
      case 429                      => Throttled(Service.S3, c, detail)
      case 503 if c == "SlowDown"   => Throttled(Service.S3, c, detail)
      case 408                      => Timeout(Service.S3, detail)
      case s if s >= 500 && s < 600 => ServerError(Service.S3, s, c, detail)
      case 403                      => AccessDenied(Service.S3, c, detail)
      case 404                      => NotFound(Service.S3, c, detail)
      case 400                      => ValidationFailed(Service.S3, c, detail)
      case s                        => Unexpected(Service.S3, s, c, detail)

  private val DynamoThrottle = Set(
    "ProvisionedThroughputExceeded",
    "Throttling",
    "ThrottlingException",
    "RequestLimitExceeded"
  )

  private val DynamoAccess =
    Set("AccessDenied", "UnrecognizedClient", "MissingAuthenticationToken", "InvalidSignature")

  /** The code without a trailing `Exception` (the SDK reports both spellings). */
  def normalizeCode(code: String): String =
    Option(code).getOrElse("").stripSuffix("Exception")

  /**
   * DynamoDB. Retryable: `ProvisionedThroughputExceeded`, `ThrottlingException`,
   * `RequestLimitExceeded`, `InternalServerError`, and every 5xx. `ConditionalCheckFailed` is
   * [[ConditionFailed]]. Validation, access, and not-found codes are final.
   */
  def dynamoDb(status: Int, code: String, detail: String, table: String): StorageError =
    val c = normalizeCode(code)
    if DynamoThrottle.contains(c) || DynamoThrottle.contains(code) then
      Throttled(Service.DynamoDb, c, detail)
    else if c == "InternalServerError" then ServerError(Service.DynamoDb, status, c, detail)
    else if c == "ConditionalCheckFailed" then ConditionFailed(table, detail)
    else if c == "ResourceNotFound" then NotFound(Service.DynamoDb, c, detail)
    else if DynamoAccess.contains(c) then AccessDenied(Service.DynamoDb, c, detail)
    else if c == "Validation" || c == "Serialization" then
      ValidationFailed(Service.DynamoDb, c, detail)
    else if status >= 500 && status < 600 then ServerError(Service.DynamoDb, status, c, detail)
    else if status == 403 then AccessDenied(Service.DynamoDb, c, detail)
    else if status == 400 then ValidationFailed(Service.DynamoDb, c, detail)
    else Unexpected(Service.DynamoDb, status, c, detail)

  /**
   * S3 Vectors, from the `PutVectors` error table (S3 in `service-limits.md`). Retryable:
   * `TooManyRequestsException` 429, `ServiceUnavailableException` 503 (also returned when a batch
   * exceeds resource capacity), `RequestTimeoutException` 408, `InternalServerException` 500, and
   * every other 5xx. Final: `ValidationException` 400 (the detail carries its `fieldList`),
   * `AccessDeniedException` 403, `NotFoundException` 404, `ServiceQuotaExceededException` 402, and
   * the `Kms*` 400 errors.
   */
  def s3Vectors(status: Int, code: String, detail: String): StorageError =
    val c = normalizeCode(code)
    if status == 429 || c == "TooManyRequests" then Throttled(Service.S3Vectors, c, detail)
    else if status == 408 || c == "RequestTimeout" then Timeout(Service.S3Vectors, detail)
    else if status >= 500 && status < 600 then ServerError(Service.S3Vectors, status, c, detail)
    else if status == 403 || c == "AccessDenied" then AccessDenied(Service.S3Vectors, c, detail)
    else if status == 404 || c == "NotFound" then NotFound(Service.S3Vectors, c, detail)
    else if status == 400 then ValidationFailed(Service.S3Vectors, c, detail)
    else Unexpected(Service.S3Vectors, status, c, detail)

  /**
   * An embedding provider (Phase 8; facts V6 of `docs/agent-runs/phase-08/embedding-provider-
   * facts.md`: 4XX client errors with a JSON `detail`, 5XX server errors, 429 on rate limit). For
   * the provider adapters (rag-engineer). Retryable: 429 (throttled), 408 (timeout), and every 5xx.
   * Final: 401 and 403 (access), 404, 400 and 422 and other 4XX (validation, for example an
   * over-long text under `truncation=false`), and anything else. `detail` must never carry the API
   * key.
   */
  def embedding(status: Int, code: String, detail: String): StorageError =
    val c = Option(code).getOrElse("")
    status match
      case 429                      => Throttled(Service.Embedding, c, detail)
      case 408                      => Timeout(Service.Embedding, detail)
      case s if s >= 500 && s < 600 => ServerError(Service.Embedding, s, c, detail)
      case 401 | 403                => AccessDenied(Service.Embedding, c, detail)
      case 404                      => NotFound(Service.Embedding, c, detail)
      case s if s >= 400 && s < 500 => ValidationFailed(Service.Embedding, c, detail)
      case s                        => Unexpected(Service.Embedding, s, c, detail)

  /**
   * Neptune data API (`neptunedata`). The error codes are not in `service-limits.md`, so the
   * classification is by HTTP status plus the two throttling codes the SDK models: 429,
   * `ThrottlingException`, and `TooManyRequestsException` are throttling; 408 is a timeout; other
   * 5xx are server errors. `TimeLimitExceededException` (a query that ran out of its time budget,
   * N4) is '''final''': retrying the same query would spend the same budget again, so the runtime
   * bound stays one query timeout. Everything else (bad request, malformed query, access denied,
   * unknown load ID) is final.
   */
  def neptune(status: Int, code: String, detail: String): StorageError =
    val c = normalizeCode(code)
    if c == "TimeLimitExceeded" then Unexpected(Service.Neptune, status, c, detail)
    else if status == 429 || c == "Throttling" || c == "TooManyRequests" then
      Throttled(Service.Neptune, c, detail)
    else if status == 408 then Timeout(Service.Neptune, detail)
    else if status >= 500 && status < 600 then ServerError(Service.Neptune, status, c, detail)
    else if status == 403 then AccessDenied(Service.Neptune, c, detail)
    else if status == 404 then NotFound(Service.Neptune, c, detail)
    else if status == 400 then ValidationFailed(Service.Neptune, c, detail)
    else Unexpected(Service.Neptune, status, c, detail)
