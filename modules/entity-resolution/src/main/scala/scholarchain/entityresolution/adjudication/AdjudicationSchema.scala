package scholarchain.entityresolution.adjudication

import scala.util.control.NonFatal

/** The three adjudication outcomes of response schema `er-adjudication-response-v1`. */
enum AdjudicationOutcome(val wire: String):
  case Accept  extends AdjudicationOutcome("accept")
  case Reject  extends AdjudicationOutcome("reject")
  case Abstain extends AdjudicationOutcome("abstain")

/** A response that passed [[AdjudicationSchema.parse]]. */
final case class AdjudicationResponse(
    candidateId: String,
    outcome: AdjudicationOutcome,
    citedIds: Vector[String]
)

/**
 * The strict, versioned response schema [[Version]], mirrored by the JSON Schema resource
 * [[ResourcePath]]. [[parse]] enforces it in code:
 *
 *   - the reply is one JSON object of at most [[MaxResponseChars]] characters, with no text around
 *     it;
 *   - its keys are exactly `schemaVersion`, `candidateId`, `outcome`, `citedIds` (an unknown key,
 *     such as `reasoning`, fails);
 *   - `schemaVersion` equals [[Version]]; `candidateId` equals the request's candidate ID;
 *   - `outcome` is `accept`, `reject`, or `abstain`;
 *   - `citedIds` is an array of at most [[MaxCitedIds]] distinct strings, each present in the
 *     request's `allowedIds`: the adjudicator cannot introduce an identifier absent from the
 *     candidate input.
 *
 * Any failure is a `Left`, and [[effectiveOutcome]] turns it into `abstain`, never into accept.
 */
object AdjudicationSchema:
  val Version: String      = "er-adjudication-response-v1"
  val ResourcePath: String =
    "scholarchain/entityresolution/adjudication/response-schema-er-adjudication-response-v1.json"
  val Keys: Set[String]     = Set("schemaVersion", "candidateId", "outcome", "citedIds")
  val MaxResponseChars: Int = 4096
  val MaxCitedIds: Int      = 16

  def parse(raw: String, request: AdjudicationRequest): Either[String, AdjudicationResponse] =
    if raw == null then Left("null response")
    else if raw.length > MaxResponseChars then
      Left(s"response has ${raw.length} characters; the limit is $MaxResponseChars")
    else
      val parsed =
        try Right(ujson.read(raw.trim))
        catch
          case NonFatal(e) => Left(s"response is not one JSON value: ${e.getClass.getSimpleName}")
      parsed.flatMap {
        case obj: ujson.Obj => fields(obj, request)
        case _              => Left("response is not a JSON object")
      }

  private def str(obj: ujson.Obj, key: String): Either[String, String] =
    obj.value.get(key) match
      case Some(ujson.Str(s)) => Right(s)
      case _                  => Left(s"'$key' must be a string")

  private def fields(
      obj: ujson.Obj,
      request: AdjudicationRequest
  ): Either[String, AdjudicationResponse] =
    val keys = obj.value.keySet.toSet
    for
      _ <-
        if keys == Keys then Right(())
        else
          Left(
            s"response keys must be exactly ${Keys.toSeq.sorted.mkString(", ")}; got " +
              keys.toSeq.sorted.mkString(", ")
          )
      version <- str(obj, "schemaVersion")
      _   <- if version == Version then Right(()) else Left(s"unsupported schemaVersion '$version'")
      cid <- str(obj, "candidateId")
      _   <-
        if cid == request.candidateId then Right(())
        else Left(s"candidateId '$cid' is not the requested candidate")
      outcomeText <- str(obj, "outcome")
      outcome     <- AdjudicationOutcome.values
        .find(_.wire == outcomeText)
        .toRight(s"outcome '$outcomeText' is not accept, reject, or abstain")
      cited <- obj.value("citedIds") match
        case ujson.Arr(items) =>
          val strings = items.toVector.collect { case ujson.Str(s) => s }
          if strings.size != items.size then Left("citedIds must hold strings only")
          else Right(strings)
        case _ => Left("citedIds must be an array")
      _ <- if cited.size <= MaxCitedIds then Right(()) else Left(s"more than $MaxCitedIds citedIds")
      _ <- if cited.distinct.size == cited.size then Right(()) else Left("citedIds repeat a value")
      _ <- cited.filterNot(request.allowedIds.contains) match
        case Vector() => Right(())
        case invented =>
          Left(s"citedIds name identifiers absent from the input: ${invented.mkString(", ")}")
    yield AdjudicationResponse(cid, outcome, cited)

  /** The outcome to apply: a valid response's outcome, or `abstain` for any invalid response. */
  def effectiveOutcome(parsed: Either[String, AdjudicationResponse]): AdjudicationOutcome =
    parsed.fold(_ => AdjudicationOutcome.Abstain, _.outcome)
