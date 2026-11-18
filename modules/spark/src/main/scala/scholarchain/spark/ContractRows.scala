package scholarchain.spark

import org.apache.spark.sql.{DataFrame, Row}
import scholarchain.core.*
import scholarchain.core.Validator.given

/**
 * Converts output rows into the core records they represent, by column name. Used by the bounded
 * driver-side contract validation of every run and by the module tests, so a column that no longer
 * maps 1:1 onto its core field fails loudly.
 */
object ContractRows:

  private def strs(r: Row, f: String): Vector[String] =
    Option(r.getAs[scala.collection.Seq[String]](f)).map(_.toVector).getOrElse(Vector.empty)

  private def optStr(r: Row, f: String): Option[String] = Option(r.getAs[String](f))

  private def optInt(r: Row, f: String): Option[Int] =
    if r.isNullAt(r.fieldIndex(f)) then None else Some(r.getAs[Int](f))

  def provenance(r: Row): Provenance =
    val p = r.getAs[Row]("provenance")
    Provenance(
      SourceType
        .fromWire(p.getAs[String]("sourceDataset"))
        .fold(m => throw new IllegalArgumentException(m), identity),
      p.getAs[String]("snapshot"),
      p.getAs[String]("sourceRecordId"),
      p.getAs[String]("runId"),
      optStr(p, "policyVersion"),
      optStr(p, "contentHash"),
      p.getAs[String]("schemaVersion")
    )

  private def window(r: Row, f: String): YearWindow =
    val w = r.getAs[Row](f)
    YearWindow(w.getAs[Int]("startYear"), w.getAs[Int]("endYear"))

  def researcher(r: Row): CanonicalResearcher =
    CanonicalResearcher(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("researcherId"),
      r.getAs[String]("displayName"),
      r.getAs[String]("normalizedName"),
      strs(r, "externalIds"),
      strs(r, "memberMentionIds"),
      strs(r, "institutionIds"),
      provenance(r)
    )

  def authorship(r: Row): AuthorshipRecord =
    AuthorshipRecord(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("workId"),
      r.getAs[String]("researcherId"),
      r.getAs[String]("mentionId"),
      r.getAs[Int]("position"),
      optInt(r, "year"),
      r.getAs[Double]("resolutionConfidence"),
      provenance(r)
    )

  def team(r: Row): PublicationTeam =
    PublicationTeam(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("workId"),
      optInt(r, "year"),
      strs(r, "researcherIds"),
      r.getAs[Int]("teamSize"),
      provenance(r)
    )

  def edge(r: Row): CoauthorEdge =
    CoauthorEdge(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("edgeId"),
      r.getAs[String]("researcherA"),
      r.getAs[String]("researcherB"),
      window(r, "window"),
      r.getAs[Long]("jointPublicationCount"),
      window(r, "collaborationSpan"),
      r.getAs[Double]("weight"),
      strs(r, "representativeWorkIds"),
      provenance(r)
    )

  def metrics(r: Row): ResearcherMetrics =
    val bridge = Option(r.getAs[Row]("bridge")).map(b =>
      BridgeMetric(b.getAs[String]("name"), b.getAs[Double]("value"))
    )
    ResearcherMetrics(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("researcherId"),
      window(r, "window"),
      r.getAs[Long]("publicationCount"),
      r.getAs[Long]("distinctCoauthorCount"),
      r.getAs[Long]("totalCoauthorOccurrences"),
      r.getAs[Double]("averageCoauthorsPerPaper"),
      r.getAs[Long]("maximumCoauthorsOnOnePaper"),
      strs(r, "maximumTeamWorkIds"),
      r.getAs[Double]("weightedDegree"),
      r.getAs[String]("componentId"),
      optStr(r, "communityId"),
      bridge,
      optInt(r, "coreness"),
      provenance(r)
    )

  def venue(r: Row): Venue =
    Venue(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("venueId"),
      r.getAs[String]("name"),
      optStr(r, "venueType"),
      provenance(r)
    )

  def institution(r: Row): Institution =
    Institution(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("institutionId"),
      r.getAs[String]("name"),
      optStr(r, "countryCode"),
      provenance(r)
    )

  def topic(r: Row): Topic =
    Topic(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("topicId"),
      r.getAs[String]("name"),
      provenance(r)
    )

  private def optWindow(r: Row, f: String): Option[YearWindow] =
    if r.isNullAt(r.fieldIndex(f)) then None else Some(window(r, f))

  private def optLong(r: Row, f: String): Option[Long] =
    if r.isNullAt(r.fieldIndex(f)) then None else Some(r.getAs[Long](f))

  private def optDouble(r: Row, f: String): Option[Double] =
    if r.isNullAt(r.fieldIndex(f)) then None else Some(r.getAs[Double](f))

  private def strMap(r: Row, f: String): Map[String, String] =
    Option(r.getAs[scala.collection.Map[String, String]](f)).map(_.toMap).getOrElse(Map.empty)

  private def wire[A](parse: String => Either[String, A], s: String): A =
    parse(s).fold(m => throw new IllegalArgumentException(m), identity)

  def canonicalWork(r: Row): CanonicalWork =
    CanonicalWork(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("workId"),
      r.getAs[String]("title"),
      r.getAs[String]("normalizedTitle"),
      optInt(r, "year"),
      optStr(r, "venueId"),
      optStr(r, "doi"),
      optStr(r, "arxivId"),
      strs(r, "memberWorkIds"),
      Option(r.getAs[scala.collection.Seq[Row]]("sourceRecords"))
        .map(_.toVector)
        .getOrElse(Vector.empty)
        .map(s =>
          WorkSourceRef(
            wire(SourceType.fromWire, s.getAs[String]("source")),
            s.getAs[String]("sourceRecordId")
          )
        ),
      r.getAs[Int]("sourceRecordCount"),
      r.getAs[Boolean]("yearConflict"),
      provenance(r)
    )

  def component(r: Row): ComponentRecord =
    ComponentRecord(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("componentId"),
      window(r, "window"),
      r.getAs[Long]("componentSize"),
      provenance(r)
    )

  def membership(r: Row): CommunityMembership =
    CommunityMembership(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("researcherId"),
      window(r, "window"),
      r.getAs[String]("communityId"),
      r.getAs[Long]("communitySize"),
      provenance(r)
    )

  def community(r: Row): CommunityRecord =
    CommunityRecord(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("communityId"),
      window(r, "window"),
      r.getAs[Long]("communitySize"),
      r.getAs[Long]("internalEdges"),
      r.getAs[Double]("internalWeight"),
      r.getAs[Long]("degreeSum"),
      r.getAs[Double]("weightedDegreeSum"),
      r.getAs[String]("algorithm"),
      strMap(r, "algorithmParameters"),
      r.getAs[Int]("iterations"),
      r.getAs[Boolean]("converged"),
      provenance(r)
    )

  def crossEdge(r: Row): CrossCommunityEdge =
    CrossCommunityEdge(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("edgeId"),
      r.getAs[String]("researcherA"),
      r.getAs[String]("researcherB"),
      window(r, "window"),
      r.getAs[String]("communityA"),
      r.getAs[String]("communityB"),
      r.getAs[Double]("weight"),
      provenance(r)
    )

  def bridge(r: Row): ResearcherBridge =
    ResearcherBridge(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("researcherId"),
      window(r, "window"),
      r.getAs[String]("communityId"),
      r.getAs[Long]("degree"),
      r.getAs[Double]("weightedDegree"),
      r.getAs[Long]("crossCommunityDegree"),
      r.getAs[Double]("crossCommunityWeight"),
      r.getAs[Long]("distinctNeighbourCommunities"),
      optDouble(r, "participationCoefficient"),
      optDouble(r, "weightedParticipationCoefficient"),
      provenance(r)
    )

  def pathResult(r: Row): PathResult =
    PathResult(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("pathResultId"),
      r.getAs[String]("pairId"),
      r.getAs[String]("selectionReason"),
      r.getAs[String]("sourceResearcherId"),
      r.getAs[String]("targetResearcherId"),
      window(r, "window"),
      wire(PathStatus.fromWire, r.getAs[String]("status")),
      optInt(r, "pathLength"),
      strs(r, "researcherIds"),
      strs(r, "hopEdgeIds"),
      optInt(r, "searchDepth"),
      r.getAs[Int]("maxDepth"),
      r.getAs[Long]("frontierCap"),
      provenance(r)
    )

  def pathHop(r: Row): PathHopEvidence =
    PathHopEvidence(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("pathResultId"),
      r.getAs[Int]("hopIndex"),
      r.getAs[String]("fromResearcherId"),
      r.getAs[String]("toResearcherId"),
      window(r, "window"),
      r.getAs[String]("edgeId"),
      r.getAs[Long]("jointPublicationCount"),
      strs(r, "supportingWorkIds"),
      r.getAs[String]("pairWorkPointer"),
      provenance(r)
    )

  def summary(r: Row): SemanticSummary =
    SemanticSummary(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("summaryId"),
      wire(SummaryKind.fromWire, r.getAs[String]("summaryKind")),
      strs(r, "subjectIds"),
      optWindow(r, "window"),
      r.getAs[String]("templateVersion"),
      r.getAs[String]("text"),
      r.getAs[String]("contentHash"),
      strs(r, "evidenceIds"),
      provenance(r)
    )

  def graphNode(r: Row): GraphNode =
    GraphNode(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("nodeId"),
      wire(NodeType.fromWire, r.getAs[String]("nodeType")),
      r.getAs[String]("label"),
      strMap(r, "properties"),
      provenance(r)
    )

  def graphEdge(r: Row): GraphEdge =
    GraphEdge(
      r.getAs[String]("schemaVersion"),
      r.getAs[String]("edgeId"),
      wire(EdgeType.fromWire, r.getAs[String]("edgeType")),
      r.getAs[String]("fromId"),
      r.getAs[String]("toId"),
      strMap(r, "properties"),
      strs(r, "sourceEvidenceIds"),
      provenance(r)
    )

  /**
   * Validation messages of one row, or the conversion failure itself. The converted record is also
   * encoded with the core JSON codec and decoded again; a record that does not survive the round
   * trip unchanged is reported, so every checked row is decoded by core as well as validated.
   */
  def check[A](r: Row, convert: Row => A)(using
      v: Validator[A],
      rw: upickle.default.ReadWriter[A]
  ): Vector[String] =
    scala.util.Try(convert(r)) match
      case scala.util.Failure(e) => Vector(s"conversion failed: ${e.getMessage}")
      case scala.util.Success(a) =>
        val roundTrip = Json.decode[A](Json.encode(a)) match
          case Left(m)            => Vector(s"core decoding failed: $m")
          case Right(b) if b != a => Vector("core round trip changed the record")
          case Right(_)           => Vector.empty
        roundTrip ++ v.errors(a, "").map(e => s"${e.path}: ${e.message}")

  /** The contract validator of each exported contract record kind, by record family. */
  def byFamily: Map[String, Row => Vector[String]] = Map(
    RecordKind.CanonicalResearcher.family -> (r => check(r, researcher)),
    RecordKind.CanonicalWork.family       -> (r => check(r, canonicalWork)),
    RecordKind.Venue.family               -> (r => check(r, venue)),
    RecordKind.Institution.family         -> (r => check(r, institution)),
    RecordKind.Topic.family               -> (r => check(r, topic)),
    RecordKind.GraphNode.family           -> (r => check(r, graphNode)),
    RecordKind.GraphEdge.family           -> (r => check(r, graphEdge)),
    RecordKind.CoauthorEdge.family        -> (r => check(r, edge)),
    RecordKind.ResearcherMetrics.family   -> (r => check(r, metrics)),
    RecordKind.Community.family           -> (r => check(r, community)),
    RecordKind.CommunityMembership.family -> (r => check(r, membership)),
    RecordKind.CrossCommunityEdge.family  -> (r => check(r, crossEdge)),
    RecordKind.Component.family           -> (r => check(r, component)),
    RecordKind.ResearcherBridge.family    -> (r => check(r, bridge)),
    RecordKind.PathResult.family          -> (r => check(r, pathResult)),
    RecordKind.PathHop.family             -> (r => check(r, pathHop)),
    RecordKind.SemanticSummary.family     -> (r => check(r, summary))
  )

  /**
   * One loader-ready JSON line decoded strictly with the core codec of `A` (every field present,
   * unknown keys rejected), with the record's validation messages; `Left` when decoding fails.
   */
  def decodeLine[A <: Product](line: String)(using
      v: Validator[A],
      rw: upickle.default.ReadWriter[A]
  ): Either[String, (Product, Vector[String])] =
    Json.decode[A](line).map(a => (a, v.errors(a, "").map(e => s"${e.path}: ${e.message}")))

  /**
   * The strict core decoder and validator of one JSON line, by record family, for every kind a
   * `DYNAMODB` or `S3_VECTORS` manifest loads.
   */
  def jsonLineByFamily: Map[String, String => Either[String, (Product, Vector[String])]] = Map(
    RecordKind.CoauthorEdge.family        -> (l => decodeLine[CoauthorEdge](l)),
    RecordKind.ResearcherMetrics.family   -> (l => decodeLine[ResearcherMetrics](l)),
    RecordKind.Component.family           -> (l => decodeLine[ComponentRecord](l)),
    RecordKind.Community.family           -> (l => decodeLine[CommunityRecord](l)),
    RecordKind.CommunityMembership.family -> (l => decodeLine[CommunityMembership](l)),
    RecordKind.ResearcherBridge.family    -> (l => decodeLine[ResearcherBridge](l)),
    RecordKind.PathResult.family          -> (l => decodeLine[PathResult](l)),
    RecordKind.PathHop.family             -> (l => decodeLine[PathHopEvidence](l)),
    RecordKind.SemanticSummary.family     -> (l => decodeLine[SemanticSummary](l))
  )

  /** The contract validator of each contract table, by table name. */
  def validators: Map[String, Row => Vector[String]] = Map(
    "canonical/researchers"       -> (r => check(r, researcher)),
    "canonical/authored"          -> (r => check(r, authorship)),
    "canonical/publication-teams" -> (r => check(r, team)),
    "canonical/venues"            -> (r => check(r, venue)),
    "canonical/institutions"      -> (r => check(r, institution)),
    "canonical/topics"            -> (r => check(r, topic)),
    "graph/coauthor-edges"        -> (r => check(r, edge)),
    "metrics/researcher-metrics"  -> (r => check(r, metrics))
  )

  /**
   * Validate up to `n` rows of `df` (the first `n` by `orderBy`, so the sample is deterministic).
   * Bounded driver collection: at most `n` rows.
   */
  def sample(
      df: DataFrame,
      orderBy: Seq[String],
      n: Int,
      validate: Row => Vector[String]
  ): (Int, Vector[String]) =
    if n <= 0 then (0, Vector.empty)
    else
      val rows =
        df.orderBy(orderBy.map(org.apache.spark.sql.functions.col)*).limit(n).collect().toVector
      (rows.size, rows.flatMap(validate))
