package scholarchain.core

// ---------------------------------------------------------------------------------------------
// Phase 7 additions (work order 02, Phase 6 carry-over m4): the scalar attributes a loader may
// use as a DynamoDB key or as S3 Vectors metadata. Neither store can hold a struct (`window`,
// `provenance`) or a map, so a loader works only with the record's own scalar fields and with the
// small, closed set of derived scalars below. The records themselves are unchanged.
// ---------------------------------------------------------------------------------------------

/**
 * Stable scalar key of a [[YearWindow]].
 *
 * Formula: the start year and the end year, each written as exactly four decimal digits
 * (zero-padded), joined by `-`: `YearWindow(1900, 2100)` gives `1900-2100`, `YearWindow(2022,
 * 2022)` gives `2022-2022`, `YearWindow(15, 999)` gives `0015-0999`. In Spark SQL terms:
 * `concat(lpad(startYear, 4, '0'), '-', lpad(endYear, 4, '0'))`. Keys sort lexicographically in
 * (start, end) order.
 *
 * A key exists only for windows with `MinYear <= startYear <= endYear <= MaxYear`; [[parse]] is the
 * exact inverse of [[of]] on those windows and rejects every other string.
 *
 * '''It is a key of the bounds, not of the window name.''' Window-scoped records carry `window`
 * (bounds) and not the configured window name, so a loader can only derive the key from the bounds.
 * Two named windows with equal bounds therefore share one key. `RunSpec` does not yet require
 * distinct window bounds (Phase 6 carry-over m5), so until it does, a run that configures two names
 * for the same bounds would write both windows' rows under the same DynamoDB sort key.
 */
object WindowKey:
  val MinYear: Int = 0
  val MaxYear: Int = 9999

  private val Pattern = "^([0-9]{4})-([0-9]{4})$".r

  private def inRange(y: Int): Boolean = y >= MinYear && y <= MaxYear

  /** Errors of a window that has no key: years outside `[MinYear, MaxYear]`, or start > end. */
  def windowError(w: YearWindow): Option[String] =
    if w == null then Some("window is missing")
    else if !inRange(w.startYear) || !inRange(w.endYear) then
      Some(
        s"window years must be in [$MinYear, $MaxYear] to have a window key, were " +
          s"${w.startYear} and ${w.endYear}"
      )
    else if w.startYear > w.endYear then
      Some(s"window start year ${w.startYear} exceeds end year ${w.endYear}")
    else None

  /** The key of `w`, for example `2015-2026`. */
  def of(w: YearWindow): Either[String, String] =
    windowError(w) match
      case Some(msg) => Left(msg)
      case None      => Right(f"${w.startYear}%04d-${w.endYear}%04d")

  /** The window of a key produced by [[of]]; rejects every string [[of]] cannot produce. */
  def parse(key: String): Either[String, YearWindow] =
    key match
      case null          => Left("window key is missing")
      case Pattern(s, e) =>
        val w = YearWindow(s.toInt, e.toInt)
        windowError(w).fold(Right(w))(msg => Left(s"window key '$key': $msg"))
      case _ => Left(s"window key must be <4-digit start year>-<4-digit end year>, was '$key'")

  def isValid(key: String): Boolean = parse(key).isRight

/**
 * Scalar type of a loadable attribute, so a loader maps it without guessing.
 *
 * | type       | JSON value          | DynamoDB | S3 Vectors metadata |
 * |:-----------|:--------------------|:---------|:--------------------|
 * | `Text`     | string (also enums) | `S`      | string              |
 * | `Integer`  | integral number     | `N`      | number              |
 * | `Decimal`  | number              | `N`      | number              |
 * | `Flag`     | boolean             | `BOOL`   | boolean             |
 * | `TextList` | array of strings    | (none)   | list of strings     |
 *
 * `TextList` is loadable only as S3 Vectors metadata of [[SemanticSummary]].
 */
enum LoadableType(val wire: String, val isScalar: Boolean):
  case Text     extends LoadableType("string", true)
  case Integer  extends LoadableType("integer", true)
  case Decimal  extends LoadableType("decimal", true)
  case Flag     extends LoadableType("boolean", true)
  case TextList extends LoadableType("string-list", false)

/** A loadable attribute value, as a loader writes it. */
enum LoadableValue:
  case TextValue(value: String)
  case IntegerValue(value: Long)
  case DecimalValue(value: Double)
  case FlagValue(value: Boolean)
  case TextListValue(values: Vector[String])

  def loadableType: LoadableType = this match
    case _: TextValue     => LoadableType.Text
    case _: IntegerValue  => LoadableType.Integer
    case _: DecimalValue  => LoadableType.Decimal
    case _: FlagValue     => LoadableType.Flag
    case _: TextListValue => LoadableType.TextList

/**
 * The closed set of derived scalar attributes a loader computes from a record's `window`. No record
 * has a field with one of these names.
 *
 *   - `windowKey` (`Text`): [[WindowKey.of]] of `window`;
 *   - `windowStartYear` (`Integer`): `window.startYear`;
 *   - `windowEndYear` (`Integer`): `window.endYear`.
 *
 * For a record whose window is optional ([[SemanticSummary]]), each is absent when the window is.
 */
enum DerivedAttribute(val attributeName: String, val loadableType: LoadableType):
  case Key       extends DerivedAttribute("windowKey", LoadableType.Text)
  case StartYear extends DerivedAttribute("windowStartYear", LoadableType.Integer)
  case EndYear   extends DerivedAttribute("windowEndYear", LoadableType.Integer)

  /** The value of this attribute for `w`; `Left` when `w` has no [[WindowKey]]. */
  def valueOf(w: YearWindow): Either[String, LoadableValue] =
    WindowKey.of(w).map { key =>
      this match
        case Key       => LoadableValue.TextValue(key)
        case StartYear => LoadableValue.IntegerValue(w.startYear.toLong)
        case EndYear   => LoadableValue.IntegerValue(w.endYear.toLong)
    }

/**
 * One attribute a loader may use.
 *
 * @param name
 *   the record field name (own attribute) or the [[DerivedAttribute.attributeName]]
 * @param loadableType
 *   its type
 * @param optional
 *   true when the value can be absent (an `Option` field, or a derived attribute of an optional
 *   window)
 * @param derived
 *   the derived attribute, when this is not one of the record's own fields
 */
final case class LoadableAttribute(
    name: String,
    loadableType: LoadableType,
    optional: Boolean,
    derived: Option[DerivedAttribute]
):
  /**
   * Whether the attribute can be a DynamoDB partition or sort key: a required `Text` or `Integer`.
   * Lists are never keys; `Flag` is not a DynamoDB key type; `Decimal` is excluded because a
   * floating-point value is not a stable key; optional values are excluded because a key attribute
   * must be present in every item.
   */
  def isKeyEligible: Boolean =
    !optional && (loadableType == LoadableType.Text || loadableType == LoadableType.Integer)

/** How a loader reads the window of a record kind used in `DYNAMODB` or `S3_VECTORS` manifests. */
trait LoadWindow[A]:
  def kind: RecordKind
  def window(a: A): Option[YearWindow]

object LoadWindow:
  private def of[A](k: RecordKind, f: A => Option[YearWindow]): LoadWindow[A] =
    new LoadWindow[A]:
      def kind: RecordKind                 = k
      def window(a: A): Option[YearWindow] = f(a)

  given LoadWindow[CoauthorEdge]        = of(RecordKind.CoauthorEdge, a => Some(a.window))
  given LoadWindow[ResearcherMetrics]   = of(RecordKind.ResearcherMetrics, a => Some(a.window))
  given LoadWindow[ComponentRecord]     = of(RecordKind.Component, a => Some(a.window))
  given LoadWindow[CommunityRecord]     = of(RecordKind.Community, a => Some(a.window))
  given LoadWindow[CommunityMembership] =
    of(RecordKind.CommunityMembership, a => Some(a.window))
  given LoadWindow[ResearcherBridge] = of(RecordKind.ResearcherBridge, a => Some(a.window))
  given LoadWindow[PathResult]       = of(RecordKind.PathResult, a => Some(a.window))
  given LoadWindow[PathHopEvidence]  = of(RecordKind.PathHop, a => Some(a.window))
  given LoadWindow[SemanticSummary]  = of(RecordKind.SemanticSummary, _.window)

/**
 * The loadable attributes of each record kind used in `DYNAMODB` and `S3_VECTORS` manifests: the
 * record's own scalar fields (string, integer, decimal, boolean; enums are strings) by field name,
 * plus the [[DerivedAttribute]]s of its window. For [[SemanticSummary]] (S3 Vectors only), its
 * string-list fields are loadable too. Structs (`window`, `collaborationSpan`, `bridge`,
 * `provenance`), maps (`algorithmParameters`), and every other list are never loadable. A kind not
 * in [[byKind]] has no loadable attributes.
 */
object LoadableAttributes:
  import LoadableType.*

  private def own(name: String, t: LoadableType): LoadableAttribute =
    LoadableAttribute(name, t, optional = false, derived = None)

  private def ownOpt(name: String, t: LoadableType): LoadableAttribute =
    LoadableAttribute(name, t, optional = true, derived = None)

  private def windowAttrs(optional: Boolean): Vector[LoadableAttribute] =
    DerivedAttribute.values.toVector.map(d =>
      LoadableAttribute(d.attributeName, d.loadableType, optional, Some(d))
    )

  private val windowed: Vector[LoadableAttribute] = windowAttrs(optional = false)

  /** Loadable attributes per record kind, own fields in record order, then the derived ones. */
  val byKind: Map[RecordKind, Vector[LoadableAttribute]] = Map(
    RecordKind.CoauthorEdge -> (Vector(
      own("schemaVersion", Text),
      own("edgeId", Text),
      own("researcherA", Text),
      own("researcherB", Text),
      own("jointPublicationCount", Integer),
      own("weight", Decimal)
    ) ++ windowed),
    RecordKind.ResearcherMetrics -> (Vector(
      own("schemaVersion", Text),
      own("researcherId", Text),
      own("publicationCount", Integer),
      own("distinctCoauthorCount", Integer),
      own("totalCoauthorOccurrences", Integer),
      own("averageCoauthorsPerPaper", Decimal),
      own("maximumCoauthorsOnOnePaper", Integer),
      own("weightedDegree", Decimal),
      own("componentId", Text),
      ownOpt("communityId", Text),
      ownOpt("coreness", Integer)
    ) ++ windowed),
    RecordKind.Component -> (Vector(
      own("schemaVersion", Text),
      own("componentId", Text),
      own("componentSize", Integer)
    ) ++ windowed),
    RecordKind.Community -> (Vector(
      own("schemaVersion", Text),
      own("communityId", Text),
      own("communitySize", Integer),
      own("internalEdges", Integer),
      own("internalWeight", Decimal),
      own("degreeSum", Integer),
      own("weightedDegreeSum", Decimal),
      own("algorithm", Text),
      own("iterations", Integer),
      own("converged", Flag)
    ) ++ windowed),
    RecordKind.CommunityMembership -> (Vector(
      own("schemaVersion", Text),
      own("researcherId", Text),
      own("communityId", Text),
      own("communitySize", Integer)
    ) ++ windowed),
    RecordKind.ResearcherBridge -> (Vector(
      own("schemaVersion", Text),
      own("researcherId", Text),
      own("communityId", Text),
      own("degree", Integer),
      own("weightedDegree", Decimal),
      own("crossCommunityDegree", Integer),
      own("crossCommunityWeight", Decimal),
      own("distinctNeighbourCommunities", Integer),
      ownOpt("participationCoefficient", Decimal),
      ownOpt("weightedParticipationCoefficient", Decimal)
    ) ++ windowed),
    RecordKind.PathResult -> (Vector(
      own("schemaVersion", Text),
      own("pathResultId", Text),
      own("pairId", Text),
      own("selectionReason", Text),
      own("sourceResearcherId", Text),
      own("targetResearcherId", Text),
      own("status", Text),
      ownOpt("pathLength", Integer),
      ownOpt("searchDepth", Integer),
      own("maxDepth", Integer),
      own("frontierCap", Integer)
    ) ++ windowed),
    RecordKind.PathHop -> (Vector(
      own("schemaVersion", Text),
      own("pathResultId", Text),
      own("hopIndex", Integer),
      own("fromResearcherId", Text),
      own("toResearcherId", Text),
      own("edgeId", Text),
      own("jointPublicationCount", Integer),
      own("pairWorkPointer", Text)
    ) ++ windowed),
    RecordKind.SemanticSummary -> (Vector(
      own("schemaVersion", Text),
      own("summaryId", Text),
      own("summaryKind", Text),
      own("subjectIds", TextList),
      own("templateVersion", Text),
      own("text", Text),
      own("contentHash", Text),
      own("evidenceIds", TextList)
    ) ++ windowAttrs(optional = true))
  )

  /** The loadable attributes of `kind`; empty when the kind has none. */
  def forKind(kind: RecordKind): Vector[LoadableAttribute] = byKind.getOrElse(kind, Vector.empty)

  /** The loadable attribute `name` of `kind`, if any. */
  def find(kind: RecordKind, name: String): Option[LoadableAttribute] =
    forKind(kind).find(_.name == name)

  /**
   * The derived attribute values of a record, by attribute name: every [[DerivedAttribute]] when
   * the record has a window, none when its (optional) window is absent. `Left` when the window has
   * no [[WindowKey]].
   */
  def derivedValues[A](a: A)(using lw: LoadWindow[A]): Either[String, Map[String, LoadableValue]] =
    lw.window(a) match
      case None    => Right(Map.empty)
      case Some(w) =>
        DerivedAttribute.values.toVector
          .foldLeft[Either[String, Map[String, LoadableValue]]](Right(Map.empty)) { (acc, d) =>
            for
              m <- acc
              v <- d.valueOf(w)
            yield m + (d.attributeName -> v)
          }
