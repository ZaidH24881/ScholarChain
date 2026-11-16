package scholarchain.entityresolution

import scholarchain.core.{AuthorMention, StableHash, WorkRecord}

/**
 * Researcher blocking keys over author mentions, key set [[KeySetVersion]].
 *
 * Families (rendered `rbk-v2:<family>:<value>`). `rbk-v2` differs from `rbk-v1` only in that
 * [[TextFold.fold]] and [[NameNormalizer.parse]] remove Unicode format characters (`Cf`) instead of
 * treating them as separators.
 *
 * | Family | Value                                   | Emitted when                      |                                        |                             |                                       |
 * |:-------|:----------------------------------------|:----------------------------------|:---------------------------------------|:----------------------------|:--------------------------------------|
 * | `sfi`  | `surname                                | firstInitial`                     | the name has a surname                 |                             |                                       |
 * | `sin`  | `surname                                | initials` (first 4 initials)      | the name has 2 or more given initials  |                             |                                       |
 * | `tok`  | sorted distinct name tokens joined by ` | `                                 | the name has 2 or more distinct tokens |                             |                                       |
 * | `xid`  | a source researcher ID (`orcid:...`)    | per distinct source researcher ID |                                        |                             |                                       |
 * | `aff`  | `surname                                | firstInitial                      | affiliationId`                         | per distinct affiliation ID |                                       |
 * | `coa`  | `surname                                | firstInitial                      | coSurname                              | coInitial`                  | per distinct coauthor name, same work |
 *
 *   - `sfi` is the primary recall key. `sin` and `tok` are tighter or order-tolerant variants
 *     (`tok` matches `Zhang Wei` with `Wei Zhang`).
 *   - `xid` is the exact-identifier path. It carries no name, so mentions with the same ORCID meet
 *     even when their names fold differently.
 *   - `aff` and `coa` are context keys. They let same-person mentions meet in a small block when
 *     their `sfi` block is a common name that must be split.
 *   - The source dataset is deliberately not part of any key, so cross-source pairs share blocks.
 *     The producing job reads each member's source from its provenance.
 *
 * Bounds (part of the key-set definition, not tunable at run time): `xid`, `aff`, and `coa` each
 * emit at most [[MaxContextKeysPerFamily]] keys per mention. When more candidates exist, the ones
 * with the smallest `StableHash.idHash(ContextSelectionDomain, value)` are kept, so the choice is
 * deterministic, independent of input order, and not biased towards alphabetically early names. A
 * mention therefore has at most `3 + 3 * MaxContextKeysPerFamily` keys.
 *
 * The name is parsed from `rawName`; when that yields no surname, `normalizedName` is tried. A
 * mention with neither has only `xid` keys (possibly none).
 */
object ResearcherBlocking:
  val KeySetVersion: String        = "rbk-v2"
  val MaxInitials: Int             = 4
  val MaxContextKeysPerFamily: Int = 8

  /**
   * Hash domain for bounded context-key selection. It keeps its `rbk-v1` label on purpose: `rbk-v2`
   * changed only text folding (format characters removed), not the selection rule, and a new label
   * would reshuffle which context keys are kept for no definitional reason.
   */
  val ContextSelectionDomain: String = "scholarchain/er/rbk-v1/context-selection"

  /** The key families of this key set, by stable code. */
  enum Family(val code: String):
    case SurnameFirstInitial extends Family("sfi")
    case SurnameInitials     extends Family("sin")
    case NameTokens          extends Family("tok")
    case ExternalId          extends Family("xid")
    case Affiliation         extends Family("aff")
    case Coauthor            extends Family("coa")

  val FamilyCodes: Vector[String] = Family.values.toVector.map(_.code)

  /** The parsed name of a mention: `rawName` first, then `normalizedName`. */
  def nameOf(mention: AuthorMention): ParsedName =
    if mention == null then ParsedName.Empty
    else
      val raw = NameNormalizer.parse(mention.rawName)
      if raw.isEmpty then NameNormalizer.parse(mention.normalizedName) else raw

  private def key(f: Family, value: String): BlockingKey =
    BlockingKey.of(KeySetVersion, f.code, value)

  private[entityresolution] def select(values: Iterable[String]): Vector[String] =
    values.iterator
      .filter(v => v != null && v.trim.nonEmpty)
      .map(_.trim)
      .toVector
      .distinct
      .map(v => (StableHash.idHash(ContextSelectionDomain, v), v))
      .sorted
      .take(MaxContextKeysPerFamily)
      .map(_._2)

  /** Name keys (`sfi`, `sin`, `tok`) of one parsed name. */
  def nameKeys(name: ParsedName): Vector[BlockingKey] =
    if name == null || name.isEmpty then Vector.empty
    else
      val sfi = Vector(key(Family.SurnameFirstInitial, name.surnameInitialKey))
      val ini = name.givenTokens.take(MaxInitials).map(TextFold.initial).mkString
      val sin =
        if name.givenTokens.size >= 2 then
          Vector(key(Family.SurnameInitials, s"${name.surname}|$ini"))
        else Vector.empty
      val distinct = name.tokens.distinct.sorted
      val tok      =
        if distinct.size >= 2 then Vector(key(Family.NameTokens, distinct.mkString("|")))
        else Vector.empty
      sfi ++ sin ++ tok

  /** Keys of one mention without coauthor context: `sfi`, `sin`, `tok`, `xid`, `aff`. */
  def keys(mention: AuthorMention): Vector[String] =
    BlockingKey.canonical(mentionKeys(mention))

  /**
   * Keys of one mention with coauthor context. `coauthors` are the other mentions of the same work;
   * the mention itself (same `mentionId`) is ignored if present, and the order of `coauthors` never
   * changes the result.
   */
  def keys(mention: AuthorMention, coauthors: Seq[AuthorMention]): Vector[String] =
    if mention == null then Vector.empty
    else BlockingKey.canonical(mentionKeys(mention) ++ coauthorKeys(mention, coauthors))

  /** Keys of every author mention of a work, with coauthor context, by mention ID. */
  def keysByMention(work: WorkRecord): Map[String, Vector[String]] =
    if work == null then Map.empty
    else work.authors.map(m => m.mentionId -> keys(m, work.authors)).toMap

  private def mentionKeys(mention: AuthorMention): Vector[BlockingKey] =
    if mention == null then Vector.empty
    else
      val name = nameOf(mention)
      val xid  = select(Option(mention.sourceResearcherIds).getOrElse(Vector.empty))
        .map(key(Family.ExternalId, _))
      val aff =
        if name.isEmpty then Vector.empty
        else
          select(Option(mention.affiliationIds).getOrElse(Vector.empty))
            .map(a => key(Family.Affiliation, s"${name.surnameInitialKey}|$a"))
      nameKeys(name) ++ xid ++ aff

  private def coauthorKeys(
      mention: AuthorMention,
      coauthors: Seq[AuthorMention]
  ): Vector[BlockingKey] =
    val name = nameOf(mention)
    if name.isEmpty || coauthors == null then Vector.empty
    else
      val others = coauthors.iterator
        .filter(c => c != null && c.mentionId != mention.mentionId)
        .map(nameOf)
        .filterNot(_.isEmpty)
        .map(_.surnameInitialKey)
        .toVector
      select(others).map(c => key(Family.Coauthor, s"${name.surnameInitialKey}|$c"))
