package scholarchain.entityresolution.policy

import scholarchain.core.{AuthorMention, MatchCandidate, SourceType}

/**
 * Supplementary match features, set [[Version]], computed by entity resolution at decision time
 * (they are not part of the Hadoop `rft-v2` or `wft-v2` sets, so adding them changes no Hadoop
 * output). An absent value is an absent key, never `0.0`, so the scoring policy can tell "no
 * evidence" from "evidence of no overlap".
 *
 *   - [[BothFirstAuthor]], [[BothLastAuthor]]: author-order evidence for mention pairs.
 *   - [[CitationOverlap]]: citation-neighborhood evidence, only when the caller has citation data.
 *     No dataset in the current contracts supplies citations, so it is absent today.
 *   - [[MinSourceReliability]]: the lower of the two sources' reliability priors.
 *   - [[InternalOrcidConflict]], [[InternalOpenAlexConflict]] (added in `sfx-v2`): whether either
 *     mention by itself carries two or more distinct valid ORCIDs, or two or more distinct OpenAlex
 *     author IDs ([[ExactIdentifiers.internalContradictions]]). They are exact-ID evidence for the
 *     match policy's CONFLICT rule, not score terms. Present only when both mentions were read.
 *   - [[DistinctPositions]] (added in `sfx-v3`): whether the mentions' author positions differ.
 *     Rule evidence for `SAME_WORK_DISTINCT_POSITIONS`, not a score term. Present only when both
 *     mentions were read and both positions are valid (non-negative).
 *
 * `sfx-v2` added the two internal-contradiction indicators; `sfx-v3` adds [[DistinctPositions]].
 * Every earlier feature is unchanged.
 */
object SupplementaryFeatures:
  val Version: String = "sfx-v3"

  val DistinctPositions: String        = "order.distinct_positions"
  val BothFirstAuthor: String          = "order.both_first_author"
  val BothLastAuthor: String           = "order.both_last_author"
  val CitationOverlap: String          = "citation.neighborhood_overlap"
  val MinSourceReliability: String     = "source.min_reliability"
  val InternalOrcidConflict: String    = "id.internal_orcid_conflict"
  val InternalOpenAlexConflict: String = "id.internal_openalex_author_conflict"

  /**
   * Reliability priors of source datasets, part of set `sfx-v3`: ORCID (self-asserted profiles)
   * 0.95, DBLP (curated author disambiguation) 0.90, OpenAlex (automated disambiguation) 0.80,
   * Crossref (publisher-deposited strings) 0.75, ScholarChain-derived 0.50.
   */
  val SourceReliability: Map[SourceType, Double] = Map(
    SourceType.Orcid        -> 0.95,
    SourceType.Dblp         -> 0.90,
    SourceType.OpenAlex     -> 0.80,
    SourceType.Crossref     -> 0.75,
    SourceType.ScholarChain -> 0.50
  )

  private def ind(b: Boolean): Double = if b then 1.0 else 0.0

  def sources(a: SourceType, b: SourceType): Map[String, Double] =
    Map(MinSourceReliability -> math.min(SourceReliability(a), SourceReliability(b)))

  /** Source reliability only: what every candidate supports without its source records. */
  def fromCandidate(c: MatchCandidate): Map[String, Double] = sources(c.leftSource, c.rightSource)

  private def citation(overlap: Option[Double]): Map[String, Double] =
    overlap.fold(Map.empty[String, Double])(v => Map(CitationOverlap -> v))

  /**
   * Supplementary features of a mention pair.
   *
   * @param teamSizeA
   *   author count of the work of `a`, when known
   * @param citationOverlap
   *   citation-neighborhood Jaccard, when citation data exists; `None` leaves the key absent
   */
  def mentions(
      a: AuthorMention,
      teamSizeA: Option[Int],
      b: AuthorMention,
      teamSizeB: Option[Int],
      citationOverlap: Option[Double]
  ): Map[String, Double] =
    if a == null || b == null || a.provenance == null || b.provenance == null then
      citation(citationOverlap)
    else
      val first = Map(BothFirstAuthor -> ind(a.position == 0 && b.position == 0))
      val last  = (teamSizeA, teamSizeB) match
        case (Some(na), Some(nb)) =>
          Map(
            BothLastAuthor ->
              ind(na >= 2 && nb >= 2 && a.position == na - 1 && b.position == nb - 1)
          )
        case _ => Map.empty[String, Double]
      sources(a.provenance.sourceDataset, b.provenance.sourceDataset) ++ first ++ last ++
        citation(citationOverlap) ++ internal(a, b) ++ positions(a, b)

  /** The position indicator of a mention pair; absent when either position is negative. */
  def positions(a: AuthorMention, b: AuthorMention): Map[String, Double] =
    if a.position < 0 || b.position < 0 then Map.empty
    else Map(DistinctPositions -> ind(a.position != b.position))

  /**
   * Internal-contradiction indicators of a mention pair: 1.0 when either mention by itself holds
   * two or more distinct normalized values of the kind, else 0.0.
   */
  def internal(a: AuthorMention, b: AuthorMention): Map[String, Double] =
    val kinds =
      (ExactIdentifiers.internalContradictions(ExactIdentifiers.ofMention(a)) ++
        ExactIdentifiers.internalContradictions(ExactIdentifiers.ofMention(b))).toSet
    Map(
      InternalOrcidConflict    -> ind(kinds.contains(ExactIdKind.Orcid)),
      InternalOpenAlexConflict -> ind(kinds.contains(ExactIdKind.OpenAlexAuthor))
    )

  /** Supplementary features of a work pair. */
  def works(a: SourceType, b: SourceType, citationOverlap: Option[Double]): Map[String, Double] =
    sources(a, b) ++ citation(citationOverlap)
