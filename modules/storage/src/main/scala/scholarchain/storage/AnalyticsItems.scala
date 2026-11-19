package scholarchain.storage

import scholarchain.core.*
import upickle.default.{ReadWriter, writeJs}

/**
 * Attribute names the storage layer adds to every item it encodes from a core record. None of them
 * is a loadable attribute of any record kind (checked by [[AnalyticsCodec]] and by a test).
 *
 *   - `recordJson` (S): the full core record as compact core JSON (`Json.encode`). A string, not a
 *     map: it decodes back to the exact record with the strict core `ReadWriter`, keeps `null` for
 *     `None`, needs no lossy number mapping, and its UTF-8 length counts directly against the 400
 *     KB item limit (D1), which every item is checked against before it is written.
 *   - `recordHash` (S): `StableHash.contentHash(recordJson)`; a reload compares it to skip
 *     unchanged items.
 *   - `recordRunId` (S): the record's own `provenance.runId`, i.e. the run that '''produced''' the
 *     record (the export's run). It is provenance, not a read scope: an unchanged record keeps it
 *     across loads, so it does not say which run '''loaded''' the item.
 *   - `loadRunId` (S, analytics tables only): the run stamp, i.e. the `provenance.runId` of the
 *     load manifest whose load last wrote or re-stamped the item. A top-level string attribute,
 *     usable in a filter expression or a key condition of a future index; [[AnalyticsReader]]
 *     returns only items whose `loadRunId` is the active run ([[ActiveRunPointers]]).
 *   - `loadManifestId` (S): the load manifest that wrote the item (analytics tables only).
 *   - `itemFormat` (S): `dynamodb-item-v1`.
 */
object ItemAttributes:
  val RecordJson: String     = "recordJson"
  val RecordHash: String     = "recordHash"
  val RecordRunId: String    = "recordRunId"
  val LoadRunId: String      = "loadRunId"
  val LoadManifestId: String = "loadManifestId"
  val ItemFormat: String     = "itemFormat"
  val FormatV1: String       = "dynamodb-item-v1"

  val Reserved: Set[String] =
    Set(RecordJson, RecordHash, RecordRunId, LoadRunId, LoadManifestId, ItemFormat)

  def text(item: Item, name: String): Either[String, String] =
    item.get(name) match
      case Some(AttrValue.S(s)) => Right(s)
      case Some(other)          => Left(s"attribute '$name' must be a string, was $other")
      case None                 => Left(s"attribute '$name' is missing")

  def number(item: Item, name: String): Either[String, Long] =
    item.get(name) match
      case Some(AttrValue.N(n)) =>
        n.toLongOption.toRight(s"attribute '$name' is not an integer: $n")
      case Some(other) => Left(s"attribute '$name' must be a number, was $other")
      case None        => Left(s"attribute '$name' is missing")

  /** Decode `recordJson` strictly and check `recordHash`. */
  def record[A: ReadWriter](item: Item): Either[String, A] =
    for
      json <- text(item, RecordJson)
      hash <- text(item, RecordHash)
      _    <- Either.cond(
        StableHash.contentHash(json) == hash,
        (),
        "recordHash does not match recordJson"
      )
      a <- Json.decode[A](json)
    yield a

/** Why a JSON line was not loaded. */
enum RejectReason(val wire: String):
  /** Not decodable by the strict core codec: malformed JSON, unknown key, missing field. */
  case DecodeFailed extends RejectReason("DECODE_FAILED")

  /** Decoded, but the core validator reports errors. */
  case InvalidRecord extends RejectReason("INVALID_RECORD")
  case MissingKey    extends RejectReason("MISSING_KEY")
  case BlankKey      extends RejectReason("BLANK_KEY")
  case KeyTooLong    extends RejectReason("KEY_TOO_LONG")

  /** The record's window differs from the manifest window named by its partition directory. */
  case PartitionMismatch extends RejectReason("PARTITION_MISMATCH")
  case DuplicateKey      extends RejectReason("DUPLICATE_KEY")
  case ItemTooLarge      extends RejectReason("ITEM_TOO_LARGE")

  /** A loadable attribute has a JSON value of the wrong type. */
  case UnloadableAttribute extends RejectReason("UNLOADABLE_ATTRIBUTE")

/** One rejected line: never written, recorded with its reason and source line reference. */
final case class LoadReject(
    tableName: String,
    file: String,
    line: Long,
    reason: RejectReason,
    detail: String
)

/** An item ready to write, with what the loader needs to compare and verify it. */
final case class PreparedItem(
    key: Item,
    item: Item,
    recordHash: String,
    window: Option[YearWindow],
    row: RowValue
)

/**
 * Encodes and decodes the items of one record kind of the `DYNAMODB` manifest. Item layout:
 *
 *   - every loadable own attribute of the kind ([[LoadableAttributes.forKind]]) present in the
 *     record, as a top-level attribute of its type: `Text` S, `Integer` N, `Decimal` N, `Flag`
 *     BOOL; an absent optional value is left out (never stored as NULL, so a key or filter never
 *     sees a placeholder);
 *   - the derived window attributes `windowKey` (S), `windowStartYear` (N), `windowEndYear` (N);
 *   - for `researcher-metrics` and `researcher-bridges` items, the rank attributes
 *     `rank<Attribute>` (S) of [[RankIndexes]] (Phase 9), the sort keys of the ranking indexes;
 *   - [[ItemAttributes]]: `recordJson`, `recordHash`, `recordRunId`, `loadRunId`, `loadManifestId`,
 *     `itemFormat`.
 *
 * The partition and sort keys are the attributes the manifest entry names, so the table's key
 * schema uses those attribute names (for example `researcherId` + `windowKey`).
 */
final class AnalyticsCodec[A <: Product](val kind: RecordKind)(using
    rw: ReadWriter[A],
    validator: Validator[A],
    lw: LoadWindow[A]
):
  private val attributes = LoadableAttributes.forKind(kind)
  require(
    attributes.forall(a => !ItemAttributes.Reserved.contains(a.name)),
    s"a loadable attribute of ${kind.family} collides with a reserved item attribute"
  )
  require(
    attributes.forall(a => !RankIndexes.attributeNames.contains(a.name)),
    s"a loadable attribute of ${kind.family} collides with a rank attribute"
  )

  def decode(line: String): Either[String, A] = Json.decode[A](line)

  def errors(a: A): Vector[ValidationError] = validator.errors(a, "")

  def window(a: A): Option[YearWindow] = lw.window(a)

  /** Key type of a loadable attribute used as a key (`Text` S, `Integer` N). */
  def keyType(name: String): Either[String, KeyType] =
    LoadableAttributes.find(kind, name) match
      case Some(a) if a.isKeyEligible && a.loadableType == LoadableType.Text    => Right(KeyType.S)
      case Some(a) if a.isKeyEligible && a.loadableType == LoadableType.Integer => Right(KeyType.N)
      case _ => Left(s"'$name' is not a key-eligible attribute of ${kind.family}")

  def keySchema(spec: DynamoDbLoadSpec): Either[String, KeySchema] =
    for
      pt <- keyType(spec.partitionKey)
      st <- spec.sortKey match
        case None    => Right(None)
        case Some(s) => keyType(s).map(t => Some(s -> t))
    yield KeySchema(spec.partitionKey, pt, st)

  /** The loadable attributes of `a` as item attributes. */
  def loadable(a: A): Either[(RejectReason, String), Item] =
    val obj = writeJs(a).obj
    val own = attributes
      .filter(_.derived.isEmpty)
      .foldLeft[Either[(RejectReason, String), Item]](Right(Map.empty)) { (acc, attr) =>
        acc.flatMap { m =>
          val js = obj.getOrElse(attr.name, ujson.Null)
          (attr.loadableType, js) match
            case (_, ujson.Null) if attr.optional  => Right(m)
            case (LoadableType.Text, ujson.Str(s)) => Right(m + (attr.name -> AttrValue.S(s)))
            case (LoadableType.Integer, ujson.Num(d)) if d.isWhole =>
              Right(m + (attr.name -> AttrValue.integer(d.toLong)))
            case (LoadableType.Integer, ujson.Str(s)) if s.toLongOption.nonEmpty =>
              Right(m + (attr.name -> AttrValue.N(s)))
            case (LoadableType.Decimal, ujson.Num(d)) =>
              AttrValue
                .decimal(d)
                .map(v => m + (attr.name -> v))
                .left
                .map(msg => (RejectReason.UnloadableAttribute, s"${attr.name}: $msg"))
            case (LoadableType.Flag, ujson.Bool(b)) => Right(m + (attr.name -> AttrValue.Bool(b)))
            case (t, v)                             =>
              Left(
                (RejectReason.UnloadableAttribute, s"${attr.name} is a ${t.wire} attribute, was $v")
              )
        }
      }
    for
      base    <- own
      derived <- LoadableAttributes
        .derivedValues(a)
        .left
        .map(msg => (RejectReason.InvalidRecord, msg))
    yield base ++ derived.map((k, v) =>
      k -> (v match
        case LoadableValue.TextValue(s)     => AttrValue.S(s)
        case LoadableValue.IntegerValue(n)  => AttrValue.integer(n)
        case LoadableValue.DecimalValue(d)  => AttrValue.decimal(d).getOrElse(AttrValue.Null)
        case LoadableValue.FlagValue(b)     => AttrValue.Bool(b)
        case LoadableValue.TextListValue(v) => AttrValue.L(v.map(AttrValue.S(_))))
    )

  /**
   * Prepare one JSON line: decode, compute and check the key, validate, check the window against
   * the partition directory, build the item, and check its size. Order matters only for which
   * reason a line with several problems gets.
   */
  def prepare(
      line: String,
      spec: DynamoDbLoadSpec,
      schema: KeySchema,
      loadManifestId: String,
      loadRunId: String,
      partitionWindow: Option[YearWindow],
      maxItemBytes: Long
  ): Either[(RejectReason, String), PreparedItem] =
    for
      a     <- decode(line).left.map(msg => (RejectReason.DecodeFailed, msg))
      attrs <- loadable(a)
      _     <- schema.keyErrors(attrs).headOption match
        case None                                    => Right(())
        case Some(msg) if msg.endsWith("is missing") => Left((RejectReason.MissingKey, msg))
        case Some(msg) if msg.contains("is blank")   => Left((RejectReason.BlankKey, msg))
        case Some(msg) if msg.contains("bytes")      => Left((RejectReason.KeyTooLong, msg))
        case Some(msg) => Left((RejectReason.UnloadableAttribute, msg))
      _ <- errors(a) match
        case errs if errs.isEmpty => Right(())
        case errs                 =>
          Left(
            (RejectReason.InvalidRecord, errs.map(e => s"${e.path}: ${e.message}").mkString("; "))
          )
      _ <- partitionWindow match
        case Some(w) if !window(a).contains(w) =>
          Left(
            (
              RejectReason.PartitionMismatch,
              s"record window ${window(a)} differs from partition window $w"
            )
          )
        case _ => Right(())
      rank <- RankIndexes
        .attributes(kind, attrs)
        .left
        .map(msg => (RejectReason.UnloadableAttribute, msg))
      json = Json.encode(a)
      hash = StableHash.contentHash(json)
      item = attrs ++ rank ++ Map(
        ItemAttributes.RecordJson     -> AttrValue.S(json),
        ItemAttributes.RecordHash     -> AttrValue.S(hash),
        ItemAttributes.RecordRunId    -> AttrValue.S(runIdOf(a)),
        ItemAttributes.LoadRunId      -> AttrValue.S(loadRunId),
        ItemAttributes.LoadManifestId -> AttrValue.S(loadManifestId),
        ItemAttributes.ItemFormat     -> AttrValue.S(ItemAttributes.FormatV1)
      )
      size = ItemSize.of(item)
      _ <- Either.cond(
        size <= maxItemBytes,
        (),
        (
          RejectReason.ItemTooLarge,
          s"item of $size bytes exceeds dynamodb.max-item-bytes $maxItemBytes"
        )
      )
    yield PreparedItem(schema.keyOf(item), item, hash, window(a), LogicalRow.fromRecord(a))

  private def runIdOf(a: A): String =
    writeJs(a).obj.get("provenance").flatMap(_.obj.get("runId")).flatMap(_.strOpt).getOrElse("")

  /** The exact core record of an item written by [[prepare]]. */
  def decodeItem(item: Item): Either[String, A] = ItemAttributes.record[A](item)

/** The codecs of the record kinds a `DYNAMODB` manifest may name. */
object AnalyticsCodecs:
  val coauthorEdge: AnalyticsCodec[CoauthorEdge] =
    AnalyticsCodec[CoauthorEdge](RecordKind.CoauthorEdge)
  val researcherMetrics: AnalyticsCodec[ResearcherMetrics] =
    AnalyticsCodec[ResearcherMetrics](RecordKind.ResearcherMetrics)
  val component: AnalyticsCodec[ComponentRecord] =
    AnalyticsCodec[ComponentRecord](RecordKind.Component)
  val community: AnalyticsCodec[CommunityRecord] =
    AnalyticsCodec[CommunityRecord](RecordKind.Community)
  val communityMembership: AnalyticsCodec[CommunityMembership] =
    AnalyticsCodec[CommunityMembership](RecordKind.CommunityMembership)
  val researcherBridge: AnalyticsCodec[ResearcherBridge] =
    AnalyticsCodec[ResearcherBridge](RecordKind.ResearcherBridge)
  val pathResult: AnalyticsCodec[PathResult]   = AnalyticsCodec[PathResult](RecordKind.PathResult)
  val pathHop: AnalyticsCodec[PathHopEvidence] =
    AnalyticsCodec[PathHopEvidence](RecordKind.PathHop)

  val all: Vector[AnalyticsCodec[?]] = Vector(
    coauthorEdge,
    researcherMetrics,
    component,
    community,
    communityMembership,
    researcherBridge,
    pathResult,
    pathHop
  )

  def forFamily(family: String): Option[AnalyticsCodec[?]] = all.find(_.kind.family == family)
