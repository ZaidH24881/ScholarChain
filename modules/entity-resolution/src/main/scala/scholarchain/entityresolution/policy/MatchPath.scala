package scholarchain.entityresolution.policy

/**
 * How a match decision was reached. The core `MatchDecision` record has no match-path field, so the
 * path is carried on every decision as the reason code [[MatchPath.reasonCode]]
 * (`MATCH_PATH_<wire>`), always the first reason code. [[MatchPath.fromReasonCodes]] reads it back.
 *
 *   - `EXACT_ID`: an authoritative identifier (DOI, arXiv ID, ORCID, OpenAlex ID, repository URL)
 *     is shared or disagrees.
 *   - `DETERMINISTIC_BIBLIOGRAPHIC`: a bibliographic rule with no score, for example two author
 *     positions of one work, or two DBLP mentions with the same disambiguated DBLP person name.
 *   - `PROBABILISTIC`: the scoring policy's score and the configured thresholds.
 *   - `LLM_ADJUDICATED`: a pair from the bounded LLM band, decided or abstained by the adjudicator.
 */
enum MatchPath(val wire: String):
  case ExactId                    extends MatchPath("EXACT_ID")
  case DeterministicBibliographic extends MatchPath("DETERMINISTIC_BIBLIOGRAPHIC")
  case Probabilistic              extends MatchPath("PROBABILISTIC")
  case LlmAdjudicated             extends MatchPath("LLM_ADJUDICATED")

  def reasonCode: String = s"${MatchPath.ReasonPrefix}$wire"

object MatchPath:
  val ReasonPrefix: String = "MATCH_PATH_"

  def fromWire(s: String): Either[String, MatchPath] =
    values
      .find(_.wire == s)
      .toRight(s"unknown match path '$s'; expected one of ${values.map(_.wire).mkString(", ")}")

  /** The match path recorded in a decision's reason codes, if exactly one is present. */
  def fromReasonCodes(codes: Seq[String]): Option[MatchPath] =
    val found = codes.filter(_.startsWith(ReasonPrefix)).flatMap { c =>
      fromWire(c.drop(ReasonPrefix.length)).toOption
    }
    if found.size == 1 then found.headOption else None
