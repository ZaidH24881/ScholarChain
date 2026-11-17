package scholarchain.entityresolution.adjudication

import scholarchain.core.{MatchEntityType, StableHash}
import scholarchain.entityresolution.NameNormalizer

/**
 * The evidence of one side of a candidate pair, as shown to the adjudicator. Every text field is
 * untrusted source data. Field values are bounded by [[AdjudicationRequest.bounded]] when the
 * request is built.
 *
 * @param id
 *   the candidate's left or right ID (author mention ID or work ID)
 * @param identifiers
 *   exact identifiers of this side (`orcid:...`, `openalex:...`, `doi:...`, `arxiv:...`)
 */
final case class EvidenceSide(
    id: String,
    sourceDataset: String,
    sourceRecordId: String,
    name: String,
    title: String,
    year: Option[Int],
    venue: Option[String],
    coauthors: Vector[String],
    identifiers: Vector[String],
    affiliations: Vector[String]
)

/**
 * One adjudication request: the candidate pair and its evidence, immutable. The adjudicator
 * receives a rendering of it and can neither change it nor the source records behind it; its
 * response is validated against [[allowedIds]].
 */
final case class AdjudicationRequest(
    candidateId: String,
    entityType: MatchEntityType,
    left: EvidenceSide,
    right: EvidenceSide,
    features: Map[String, Double],
    score: Double,
    policyVersion: String
):
  /** Every identifier that appears in the input; a response may cite only these. */
  def allowedIds: Set[String] =
    Set(candidateId, left.id, right.id, left.sourceRecordId, right.sourceRecordId) ++
      left.identifiers ++ right.identifiers

  /**
   * Canonical JSON of the request: keys in sorted order, no insignificant whitespace, and `<` and
   * `>` escaped as `<` and `>`, so source text cannot close the prompt's data markers.
   */
  def canonicalJson: String =
    def side(s: EvidenceSide): ujson.Obj =
      ujson.Obj.from(
        Seq(
          "affiliations"   -> ujson.Arr.from(s.affiliations.map(ujson.Str(_))),
          "coauthors"      -> ujson.Arr.from(s.coauthors.map(ujson.Str(_))),
          "id"             -> ujson.Str(s.id),
          "identifiers"    -> ujson.Arr.from(s.identifiers.map(ujson.Str(_))),
          "name"           -> ujson.Str(s.name),
          "sourceDataset"  -> ujson.Str(s.sourceDataset),
          "sourceRecordId" -> ujson.Str(s.sourceRecordId),
          "title"          -> ujson.Str(s.title),
          "venue"          -> s.venue.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
          "year"           -> s.year.fold[ujson.Value](ujson.Null)(y => ujson.Num(y.toDouble))
        )
      )
    val obj = ujson.Obj.from(
      Seq(
        "candidateId" -> ujson.Str(candidateId),
        "entityType"  -> ujson.Str(entityType.wire),
        "features" -> ujson.Obj.from(features.toSeq.sortBy(_._1).map((k, v) => k -> ujson.Num(v))),
        "left"     -> side(left),
        "policyVersion" -> ujson.Str(policyVersion),
        "right"         -> side(right),
        "score"         -> ujson.Num(score)
      )
    )
    ujson.write(obj).replace("<", "\\u003c").replace(">", "\\u003e")

  /** `sha256:<hex>` of [[canonicalJson]]: the input hash of the adjudication cache key. */
  def inputHash: String = StableHash.contentHash(canonicalJson)

  /**
   * This request without DBLP homonym evidence (Phase 5 rulings-20 item 1):
   *   - the trailing DBLP homonym number is removed from both names and from every coauthor name,
   *     with [[NameNormalizer.withoutHomonym]];
   *   - every feature whose key starts with [[AdjudicationRequest.HomonymFeaturePrefix]] is left
   *     out.
   *
   * IDs, source record IDs, identifiers, titles, years, venues, the score, and every other feature
   * are unchanged, so [[allowedIds]] is unchanged. Only the evidence shown to the model changes;
   * the source records and the features used by scoring are never touched.
   */
  def withoutHomonyms: AdjudicationRequest =
    def side(s: EvidenceSide): EvidenceSide =
      s.copy(
        name = NameNormalizer.withoutHomonym(s.name),
        coauthors = s.coauthors.map(NameNormalizer.withoutHomonym)
      )
    copy(
      left = side(left),
      right = side(right),
      features = features.filterNot((k, _) => AdjudicationRequest.isHomonymFeature(k))
    )

object AdjudicationRequest:
  /**
   * Prefix of the homonym-derived features (`name.homonym_both_present`, `name.homonym_conflict`)
   * that prompt versions hiding homonym evidence leave out.
   */
  val HomonymFeaturePrefix: String = "name.homonym_"

  def isHomonymFeature(key: String): Boolean = key.startsWith(HomonymFeaturePrefix)

  /** Bounds on adjudication input, part of prompt version `er-adj-prompt-v1`. */
  val MaxTextCodePoints: Int = 512
  val MaxListEntries: Int    = 20

  private def text(s: String): String =
    val t = Option(s).getOrElse("")
    if t.codePointCount(0, t.length) <= MaxTextCodePoints then t
    else t.substring(0, t.offsetByCodePoints(0, MaxTextCodePoints))

  /** A side with every text cut to [[MaxTextCodePoints]] and every list to [[MaxListEntries]]. */
  def bounded(s: EvidenceSide): EvidenceSide =
    s.copy(
      name = text(s.name),
      title = text(s.title),
      venue = s.venue.map(text),
      coauthors = s.coauthors.take(MaxListEntries).map(text),
      identifiers = s.identifiers.take(MaxListEntries).map(text),
      affiliations = s.affiliations.take(MaxListEntries).map(text)
    )
