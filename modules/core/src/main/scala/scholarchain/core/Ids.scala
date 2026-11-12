package scholarchain.core

import java.util.Locale

/**
 * Stable identifier formulas. Every function here is pure and deterministic: no clock, no
 * randomness, no environment. Hashed IDs use [[StableHash.idHash]] (SHA-256 over a length-prefixed
 * UTF-8 encoding, first 32 hex characters). Every ID type has a `validate` function that returns
 * the value unchanged or an error message.
 *
 * Records store IDs as plain strings so Hadoop and Spark can read them through Java and DataFrame
 * APIs; `Validation` checks every ID field with these functions.
 */
private[core] object IdSupport:
  val HashPart: String = s"[0-9a-f]{${StableHash.IdHexLength}}"

  def hashedValidator(prefix: String, kind: String): String => Either[String, String] =
    val pattern = s"^${java.util.regex.Pattern.quote(prefix)}$HashPart$$".r
    s =>
      if pattern.matches(s) then Right(s)
      else Left(s"malformed $kind '$s': expected $prefix<${StableHash.IdHexLength} lower-case hex>")

/** DOI normalization: trim, strip a resolver or `doi:` prefix, lower-case (Locale.ROOT). */
object Doi:
  private val Prefixes =
    Seq("https://doi.org/", "http://doi.org/", "https://dx.doi.org/", "http://dx.doi.org/", "doi:")
  private val Pattern = "^10\\.[0-9]{4,9}/\\S+$".r

  def normalize(raw: String): Either[String, String] =
    val trimmed = raw.trim
    val lower   = trimmed.toLowerCase(Locale.ROOT)
    val bare    = Prefixes.find(lower.startsWith).fold(lower)(p => lower.drop(p.length))
    if Pattern.matches(bare) then Right(bare)
    else Left(s"malformed DOI '$raw': expected 10.<registrant>/<suffix>")

/**
 * arXiv identifier normalization: trim, strip `arXiv:` or an `arxiv.org/abs/` URL, strip a trailing
 * version (`v2`). New-style IDs are `YYMM.NNNNN`; old-style IDs keep their case
 * (`math.GT/0309136`).
 */
object ArxivId:
  private val Prefixes = Seq("https://arxiv.org/abs/", "http://arxiv.org/abs/", "arxiv:")
  private val NewStyle = "^[0-9]{4}\\.[0-9]{4,5}$".r
  private val OldStyle = "^[a-z][a-z-]*(\\.[A-Z]{2})?/[0-9]{7}$".r
  private val Version  = "v[0-9]+$".r

  def normalize(raw: String): Either[String, String] =
    val trimmed = raw.trim
    val bare    = Prefixes
      .find(p => trimmed.toLowerCase(Locale.ROOT).startsWith(p))
      .fold(trimmed)(p => trimmed.drop(p.length))
    val unversioned = Version.replaceFirstIn(bare, "")
    if NewStyle.matches(unversioned) || OldStyle.matches(unversioned) then Right(unversioned)
    else Left(s"malformed arXiv ID '$raw'")

/** ORCID iD: `0000-0000-0000-000X` with the ISO 7064 Mod 11-2 check character. */
object Orcid:
  private val Prefixes = Seq("https://orcid.org/", "http://orcid.org/", "orcid:")
  private val Pattern  = "^[0-9]{4}-[0-9]{4}-[0-9]{4}-[0-9]{3}[0-9X]$".r

  /** ISO 7064 Mod 11-2 check character over the first 15 digits. */
  def checkCharacter(first15Digits: String): Char =
    val total  = first15Digits.foldLeft(0)((acc, c) => (acc + (c - '0')) * 2)
    val result = (12 - total % 11) % 11
    if result == 10 then 'X' else ('0' + result).toChar

  def normalize(raw: String): Either[String, String] =
    val trimmed = raw.trim
    val bare    = Prefixes
      .find(p => trimmed.toLowerCase(Locale.ROOT).startsWith(p))
      .fold(trimmed)(p => trimmed.drop(p.length))
      .toUpperCase(Locale.ROOT)
    if !Pattern.matches(bare) then Left(s"malformed ORCID '$raw': expected 0000-0000-0000-000X")
    else
      val digits = bare.filter(_ != '-')
      val check  = checkCharacter(digits.take(15))
      if digits.last == check then Right(bare)
      else Left(s"ORCID '$raw' fails the ISO 7064 Mod 11-2 checksum (expected check '$check')")

/** OpenAlex IDs: `A<digits>` for authors, `W<digits>` for works; URL form is accepted. */
object OpenAlexId:
  private val Prefixes = Seq("https://openalex.org/", "http://openalex.org/", "openalex:")

  def normalize(raw: String, kind: Char): Either[String, String] =
    val trimmed = raw.trim
    val bare    = Prefixes
      .find(p => trimmed.toLowerCase(Locale.ROOT).startsWith(p))
      .fold(trimmed)(p => trimmed.drop(p.length))
    val upper = bare.headOption.map(_.toUpper).fold("")(h => s"$h${bare.drop(1)}")
    if upper.nonEmpty && upper.head == kind && upper.length > 1 && upper.drop(1).forall(_.isDigit)
    then Right(upper)
    else Left(s"malformed OpenAlex ID '$raw': expected $kind<digits>")

/**
 * Generic namespaced ID used for venues, institutions, topics, components, communities, and graph
 * nodes: `<namespace>:<value>`, where the namespace is lower-case `[a-z0-9-]+` and the value is
 * non-empty with no whitespace. Examples: `ror:02mhbdp94`, `openalex:T123`, `dblp-venue:conf/icse`.
 */
object NamespacedId:
  private val Pattern = "^[a-z0-9][a-z0-9-]*:\\S+$".r

  def validate(s: String): Either[String, String] =
    if Pattern.matches(s) then Right(s)
    else Left(s"malformed namespaced ID '$s': expected <namespace>:<value> with no whitespace")

/**
 * Work ID: namespace plus the authoritative source ID.
 *
 * Precedence: `doi:<normalized DOI>` when a DOI is available, else `arxiv:<normalized arXiv ID>`,
 * else the source-native ID: `dblp:<DBLP key>` or `openalex:W<digits>`. Crossref, ORCID, and
 * ScholarChain-derived records have no source-native work ID and need a DOI.
 */
object WorkId:
  private val Dblp     = "^dblp:[a-z]+(/[^\\s/]+)+$".r
  private val OpenAlex = "^openalex:W[0-9]+$".r

  def derive(
      source: SourceType,
      sourceRecordId: String,
      doi: Option[String],
      arxivId: Option[String]
  ): Either[String, String] =
    (doi, arxivId) match
      case (Some(d), _)    => Doi.normalize(d).map(n => s"doi:$n")
      case (None, Some(a)) => ArxivId.normalize(a).map(n => s"arxiv:$n")
      case (None, None)    => sourceNative(source, sourceRecordId)

  private def sourceNative(source: SourceType, id: String): Either[String, String] =
    source match
      case SourceType.Dblp     => validate(s"dblp:${id.trim}")
      case SourceType.OpenAlex => OpenAlexId.normalize(id, 'W').map(w => s"openalex:$w")
      case other               =>
        Left(s"a ${other.wire} record has no source-native work ID; a DOI is required")

  def validate(s: String): Either[String, String] =
    if s.startsWith("doi:") then
      Doi.normalize(s.drop(4)).flatMap { n =>
        if s"doi:$n" == s then Right(s)
        else Left(s"work ID '$s' is not normalized; expected doi:$n")
      }
    else if s.startsWith("arxiv:") then
      ArxivId.normalize(s.drop(6)).flatMap { n =>
        if s"arxiv:$n" == s then Right(s)
        else Left(s"work ID '$s' is not normalized; expected arxiv:$n")
      }
    else if Dblp.matches(s) || OpenAlex.matches(s) then Right(s)
    else Left(s"malformed work ID '$s': expected doi:, arxiv:, dblp:, or openalex:W form")

/**
 * Author mention ID: `am:` + idHash("scholarchain/author-mention/v1", source, recordId, position).
 */
object AuthorMentionId:
  val Prefix: String = "am:"
  val Domain: String = "scholarchain/author-mention/v1"

  def derive(source: SourceType, sourceRecordId: String, position: Int): String =
    Prefix + StableHash.idHash(Domain, source.wire, sourceRecordId, position.toString)

  val validate: String => Either[String, String] =
    IdSupport.hashedValidator(Prefix, "author mention ID")

/**
 * Researcher ID: the canonical external identifier when validated, otherwise a versioned
 * ScholarChain identity ID.
 *
 * Precedence: `orcid:<ORCID iD>` (checksum-validated), then `openalex:A<digits>`, then
 * `sc:r:v1:<32 hex>` where the hash is `idHash("scholarchain/researcher/v1", anchorMentionId)` and
 * `anchorMentionId` is the smallest member author-mention ID of the resolved cluster (ordinal
 * string order).
 *
 * ScholarChain ID grammar: `sc:r:v<version>:<32 lower-case hex>` where `<version>` is a positive
 * decimal integer with no leading zero (`[1-9][0-9]*`) and must be in
 * [[SupportedIdentityVersions]]. `v01`, `v0`, and any non-canonical spelling are malformed; a
 * well-formed but unsupported version (for example `v2` or `v99999999999`) is rejected as
 * unsupported. The version is compared as text, never parsed to a number, so no length can make
 * validation throw.
 */
object ResearcherId:
  val IdentityVersion: Int                = 1
  val SupportedIdentityVersions: Set[Int] = Set(1)
  val ScholarChainPrefix: String          = s"sc:r:v$IdentityVersion:"
  val ScholarChainNamespace: String       = "sc:r:"
  val Domain: String                      = s"scholarchain/researcher/v$IdentityVersion"
  private val SupportedVersionText        = SupportedIdentityVersions.map(_.toString)
  private val ScPattern                   = s"^sc:r:v([1-9][0-9]*):${IdSupport.HashPart}$$".r
  private val OpenAlexPattern             = "^openalex:A[0-9]+$".r

  /** True for any ID in the ScholarChain researcher namespace, well-formed or not. */
  def isScholarChain(s: String): Boolean = s != null && s.startsWith(ScholarChainNamespace)

  def orcid(raw: String): Either[String, String] = Orcid.normalize(raw).map(o => s"orcid:$o")

  def openAlex(raw: String): Either[String, String] =
    OpenAlexId.normalize(raw, 'A').map(a => s"openalex:$a")

  def scholarChain(memberMentionIds: Iterable[String]): Either[String, String] =
    if memberMentionIds.isEmpty then Left("a ScholarChain researcher ID needs at least one mention")
    else
      val anchor = memberMentionIds.min
      AuthorMentionId.validate(anchor).map(a => ScholarChainPrefix + StableHash.idHash(Domain, a))

  /** Apply the precedence: validated ORCID, else validated OpenAlex author, else ScholarChain. */
  def canonical(
      validatedOrcid: Option[String],
      validatedOpenAlexAuthor: Option[String],
      memberMentionIds: Iterable[String]
  ): Either[String, String] =
    validatedOrcid
      .map(orcid)
      .orElse(validatedOpenAlexAuthor.map(openAlex))
      .getOrElse(scholarChain(memberMentionIds))

  def validate(s: String): Either[String, String] =
    if s.startsWith("orcid:") then
      orcid(s.drop(6)).flatMap(n =>
        if n == s then Right(s) else Left(s"researcher ID '$s' is not normalized")
      )
    else if OpenAlexPattern.matches(s) then Right(s)
    else
      s match
        case ScPattern(v) if SupportedVersionText.contains(v) => Right(s)
        case ScPattern(v) => Left(s"unsupported ScholarChain identity version v$v in '$s'")
        case _            =>
          Left(
            s"malformed researcher ID '$s': expected orcid:, openalex:A, or " +
              s"sc:r:v<version>:<${StableHash.IdHexLength} hex> form with a canonical version"
          )

/**
 * Canonical undirected researcher pair. Ordering rule: `a < b` in ordinal `String.compareTo` order
 * on the full namespaced researcher ID. Researcher IDs are ASCII, so this equals byte order and
 * code-point order. A self-pair is rejected.
 */
final case class ResearcherPair private (a: String, b: String)

object ResearcherPair:
  def of(x: String, y: String): Either[String, ResearcherPair] =
    for
      vx <- ResearcherId.validate(x)
      vy <- ResearcherId.validate(y)
      _  <-
        if vx == vy then Left(s"self-pair: researcher '$vx' cannot pair with itself") else Right(())
    yield if vx.compareTo(vy) < 0 then ResearcherPair(vx, vy) else ResearcherPair(vy, vx)

  /** Accept only a pair already stored in canonical order. */
  def ordered(a: String, b: String): Either[String, ResearcherPair] =
    if a == b then Left(s"self-pair: researcher '$a' cannot pair with itself")
    else if a.compareTo(b) > 0 then
      Left(s"undirected pair not canonically ordered: '$a' must sort before '$b'")
    else of(a, b)

/**
 * Coauthor edge ID: `ce:` + idHash("scholarchain/coauthor-edge/v1", a, b, windowStart, windowEnd,
 * policyVersion) with `(a, b)` the canonical pair. Independent of the argument order.
 */
object CoauthorEdgeId:
  val Prefix: String = "ce:"
  val Domain: String = "scholarchain/coauthor-edge/v1"

  def derive(
      x: String,
      y: String,
      window: YearWindow,
      policyVersion: String
  ): Either[String, String] =
    ResearcherPair.of(x, y).map { p =>
      Prefix + StableHash.idHash(
        Domain,
        p.a,
        p.b,
        window.startYear.toString,
        window.endYear.toString,
        policyVersion
      )
    }

  val validate: String => Either[String, String] =
    IdSupport.hashedValidator(Prefix, "coauthor edge ID")

/**
 * Graph edge ID: `ge:` + idHash("scholarchain/graph-edge/v1", edgeType, from, to, policyVersion,
 * <evidence count>, evidence...) where the endpoints are put in canonical order for undirected edge
 * types and the source evidence IDs are de-duplicated and sorted.
 */
object GraphEdgeId:
  val Prefix: String = "ge:"
  val Domain: String = "scholarchain/graph-edge/v1"

  def derive(
      edgeType: EdgeType,
      fromId: String,
      toId: String,
      policyVersion: String,
      sourceEvidenceIds: Seq[String]
  ): Either[String, String] =
    if fromId == toId && edgeType.undirected then
      Left(s"self-pair: ${edgeType.wire} edge cannot connect '$fromId' to itself")
    else
      val (f, t) =
        if edgeType.undirected && fromId.compareTo(toId) > 0 then (toId, fromId)
        else (fromId, toId)
      val evidence = sourceEvidenceIds.distinct.sorted
      val parts    = Seq(edgeType.wire, f, t, policyVersion, evidence.size.toString) ++ evidence
      Right(Prefix + StableHash.idHash(Domain, parts*))

  val validate: String => Either[String, String] =
    IdSupport.hashedValidator(Prefix, "graph edge ID")

/**
 * Evidence ID (also used for text-chunk and profile IDs, distinguished by document type): `ev:` +
 * idHash("scholarchain/evidence/v1", entityId, sourceVersion, documentType, ordinal, contentHash).
 */
object EvidenceId:
  val Prefix: String = "ev:"
  val Domain: String = "scholarchain/evidence/v1"

  def derive(
      entityId: String,
      sourceVersion: String,
      documentType: String,
      ordinal: Int,
      contentHash: String
  ): String =
    Prefix + StableHash.idHash(
      Domain,
      entityId,
      sourceVersion,
      documentType,
      ordinal.toString,
      contentHash
    )

  val validate: String => Either[String, String] = IdSupport.hashedValidator(Prefix, "evidence ID")

/**
 * Evidence bundle ID: `eb:` + idHash("scholarchain/evidence-bundle/v1", queryId, sorted IDs...).
 */
object EvidenceBundleId:
  val Prefix: String = "eb:"
  val Domain: String = "scholarchain/evidence-bundle/v1"

  def derive(queryId: String, evidenceIds: Seq[String]): String =
    val ids = evidenceIds.distinct.sorted
    Prefix + StableHash.idHash(Domain, (Seq(queryId, ids.size.toString) ++ ids)*)

  val validate: String => Either[String, String] =
    IdSupport.hashedValidator(Prefix, "evidence bundle ID")

/**
 * Run ID: `run-` + idHash("scholarchain/run/v1", canonical run-manifest parts).
 *
 * Derived from the immutable run-manifest content, never from a clock. Identical manifests give the
 * same run ID, so re-submitting the same manifest is idempotent; a deliberately distinct run of the
 * same inputs sets a different caller-supplied `nonce` in the manifest. The separator is `-`, not
 * `:`, because run IDs appear in S3 partition paths (`run_id=...`) where a colon breaks Hadoop
 * `Path` parsing.
 */
object RunId:
  val Prefix: String = "run-"
  val Domain: String = "scholarchain/run/v1"

  def derive(manifest: RunManifest): String =
    val params = manifest.parameters.toSeq.sortBy(_._1).flatMap((k, v) => Seq(k, v))
    val inputs = manifest.inputs.sorted
    val parts  =
      Seq(
        manifest.schemaVersion,
        manifest.jobName,
        manifest.codeVersion,
        manifest.configVersion.toString,
        manifest.nonce,
        inputs.size.toString
      ) ++ inputs ++ Seq(manifest.parameters.size.toString) ++ params
    Prefix + StableHash.idHash(Domain, parts*)

  val validate: String => Either[String, String] = IdSupport.hashedValidator(Prefix, "run ID")
