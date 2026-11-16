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

// ---------------------------------------------------------------------------------------------
// Phase 4 additions: identifier normalizers for the selected datasets and pipeline-record IDs.
// ---------------------------------------------------------------------------------------------

private[core] object PrefixSupport:
  /** One character of white space: ASCII white space or any Unicode space separator (`\p{Z}`). */
  val Space: String = "[\\s\\p{Z}]"

  private val Edges = s"^$Space+|$Space+$$".r

  /**
   * Trim ASCII white space (`\s`: space, tab, line feed, vertical tab, form feed, carriage return)
   * and Unicode space separators (`\p{Z}`, for example U+00A0 and U+3000) at both ends.
   *
   * This is deliberately stricter than `String.trim`, which strips every character at or below
   * U+0020. Other control characters, such as U+0001 or U+001F, are not stripped, so they stay in
   * the value and the normalizer rejects it as malformed instead of silently accepting a corrupted
   * input (`docs/agent-runs/phase-04/rulings-05.md` item 3).
   */
  def trimAll(raw: String): String = Edges.replaceAllIn(raw, "")

  /** Trim, then strip the first case-insensitively matching prefix. */
  def strip(raw: String, prefixes: Seq[String]): String =
    val trimmed = trimAll(raw)
    prefixes
      .find(p => trimmed.toLowerCase(Locale.ROOT).startsWith(p))
      .fold(trimmed)(p => trimmed.drop(p.length))

  /**
   * Trim, then strip a leading case-insensitive label (a regular expression such as `issn`)
   * followed by a colon (with optional spaces around it) or by at least one space. A label run into
   * the value without a separator (`ISSN00280836`) is left in place, so the value stays malformed.
   */
  def stripLabel(raw: String, label: String): String =
    val re = s"(?i)^(?:$label)(?:$Space*:$Space*|$Space+)".r
    re.replaceFirstIn(trimAll(raw), "")

/**
 * DBLP record key (the `key` attribute), for example `conf/sigmod/Name21` or `homepages/g/MingGu2`:
 * a lower-case first segment followed by one or more slash-separated segments without whitespace.
 * Normalization trims only; the key is otherwise opaque and case-sensitive. The work ID of a DBLP
 * record without DOI or arXiv ID is `dblp:<key>`.
 */
object DblpKey:
  private val Pattern = "^[a-z]+(/[^\\s/]+)+$".r

  def normalize(raw: String): Either[String, String] =
    val trimmed = raw.trim
    if Pattern.matches(trimmed) then Right(trimmed)
    else Left(s"malformed DBLP key '$raw': expected <type>/<segment>[/<segment>...]")

/**
 * A DBLP person name as written in an `author` element. DBLP gives each distinct name string,
 * including its optional four-digit homonym number (`Ming Gu 0002`), exactly one person profile, so
 * the full string is an exact identifier inside DBLP. It is not evidence of identity across
 * datasets.
 *
 * Normalization: Unicode NFC; every run of white space, including U+00A0 and the other Unicode
 * space separators (`\p{Z}`), becomes one ASCII space; the ends are trimmed. A blank name, or one
 * that still contains a control character (`\p{Cc}`, for example U+0000), is malformed. This
 * includes leading or trailing control characters other than ASCII white space, such as U+0001 or
 * U+001F: unlike `String.trim`, the trim does not strip them, so the name is rejected
 * (`docs/agent-runs/phase-04/rulings-05.md` item 3).
 *
 * @param key
 *   the identifier value: Unicode NFC, trimmed, runs of whitespace collapsed to one space, homonym
 *   number kept
 * @param baseName
 *   `key` without the homonym number, for name-similarity features only
 * @param homonym
 *   the four-digit homonym number, when present
 */
final case class DblpPersonName(key: String, baseName: String, homonym: Option[String])

object DblpPersonName:
  private val Homonym = "^(.*\\S) ([0-9]{4})$".r
  private val Runs    = s"${PrefixSupport.Space}+".r
  private val Control = "\\p{Cc}".r

  def normalize(raw: String): Either[String, DblpPersonName] =
    val collapsed = PrefixSupport.trimAll(
      Runs.replaceAllIn(java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFC), " ")
    )
    if collapsed.isEmpty then Left("blank DBLP person name")
    else if Control.findFirstIn(collapsed).nonEmpty then
      Left(s"DBLP person name '$raw' contains a control character")
    else
      collapsed match
        case Homonym(base, n) => Right(DblpPersonName(collapsed, base, Some(n)))
        case _                => Right(DblpPersonName(collapsed, collapsed, None))

/**
 * ROR ID: `0` + six Crockford base-32 characters + a two-digit checksum, where the checksum is
 * `98 - (N * 100 mod 97)` and `N` is the base-32 value of the first seven characters (ISO 7064 MOD
 * 97-10). Resolver URLs (with or without the `https://` or `http://` scheme, with or without
 * `www.`) and a `ror:` prefix are stripped; the result is lower case.
 */
object Ror:
  private val Alphabet = "0123456789abcdefghjkmnpqrstvwxyz"
  private val Prefixes = Seq(
    "https://ror.org/",
    "http://ror.org/",
    "https://www.ror.org/",
    "http://www.ror.org/",
    "www.ror.org/",
    "ror.org/",
    "ror:"
  )
  private val Pattern = "^0[0-9a-hjkmnp-tv-z]{6}[0-9]{2}$".r

  def checksum(first7: String): String =
    val n = first7.foldLeft(BigInt(0))((acc, c) => acc * 32 + Alphabet.indexOf(c))
    f"${(98 - (n * 100 % 97)).toInt}%02d"

  def normalize(raw: String): Either[String, String] =
    val bare = PrefixSupport.strip(raw, Prefixes).toLowerCase(Locale.ROOT)
    if !Pattern.matches(bare) then Left(s"malformed ROR ID '$raw': expected 0<6 base-32><2 digits>")
    else
      val expected = checksum(bare.take(7))
      if bare.drop(7) == expected then Right(bare)
      else Left(s"ROR ID '$raw' fails its MOD 97-10 checksum (expected '$expected')")

/** GRID ID, for example `grid.38142.3c`: trimmed and lower case. */
object Grid:
  private val Pattern = "^grid\\.[0-9]+\\.[0-9a-f]+$".r

  def normalize(raw: String): Either[String, String] =
    val bare = raw.trim.toLowerCase(Locale.ROOT)
    if Pattern.matches(bare) then Right(bare)
    else Left(s"malformed GRID ID '$raw': expected grid.<digits>.<hex>")

/**
 * Ringgold ID: a positive decimal integer without leading zeros (a `ringgold:` prefix is stripped).
 */
object Ringgold:
  private val Pattern = "^[1-9][0-9]{0,9}$".r

  def normalize(raw: String): Either[String, String] =
    val bare = PrefixSupport.strip(raw, Seq("ringgold:"))
    if Pattern.matches(bare) then Right(bare)
    else Left(s"malformed Ringgold ID '$raw': expected a positive integer")

/**
 * ISSN: `NNNN-NNNC` where `C` is the MOD 11 check character over the first seven digits with
 * weights 8 to 2 (`X` for 10). Accepts the unhyphenated form and an `ISSN` label followed by a
 * colon or by spaces (`issn:0028-0836`, `ISSN 0028-0836`, `ISSN: 0028-0836`); the result is
 * hyphenated and upper case.
 */
object Issn:
  private val Pattern = "^[0-9]{7}[0-9X]$".r

  def checkCharacter(first7Digits: String): Char =
    val total = first7Digits.zip(8 to 2 by -1).map((c, w) => (c - '0') * w).sum
    val check = (11 - total % 11) % 11
    if check == 10 then 'X' else ('0' + check).toChar

  def normalize(raw: String): Either[String, String] =
    val bare = PrefixSupport.stripLabel(raw, "issn").toUpperCase(Locale.ROOT).replace("-", "")
    if !Pattern.matches(bare) then Left(s"malformed ISSN '$raw': expected NNNN-NNNC")
    else
      val expected = checkCharacter(bare.take(7))
      if bare.last == expected then Right(s"${bare.take(4)}-${bare.drop(4)}")
      else Left(s"ISSN '$raw' fails its MOD 11 check (expected check '$expected')")

/**
 * ISBN, normalized to the 13-digit form without separators. Hyphens, spaces (including Unicode
 * space separators), and an `ISBN`, `ISBN-10`, or `ISBN-13` label followed by a colon or by spaces
 * (`isbn:978...`, `ISBN 978...`, `ISBN-13: 978...`) are removed. An ISBN-10 (MOD 11 check, `X`
 * allowed) is converted to `978` + its first nine digits + the ISBN-13 check digit; an ISBN-13 must
 * start with 978 or 979 and pass the alternating 1-3 weighted MOD 10 check.
 */
object Isbn:
  private val Ten      = "^[0-9]{9}[0-9X]$".r
  private val Thirteen = "^97[89][0-9]{10}$".r

  def check13(first12Digits: String): Char =
    val total =
      first12Digits.zipWithIndex.map((c, i) => (c - '0') * (if i % 2 == 0 then 1 else 3)).sum
    ('0' + (10 - total % 10) % 10).toChar

  def check10(first9Digits: String): Char =
    val total = first9Digits.zipWithIndex.map((c, i) => (c - '0') * (10 - i)).sum
    val check = (11 - total % 11) % 11
    if check == 10 then 'X' else ('0' + check).toChar

  def normalize(raw: String): Either[String, String] =
    val bare =
      PrefixSupport
        .stripLabel(raw, "isbn(?:-?1[03])?")
        .toUpperCase(Locale.ROOT)
        .replaceAll("[\\s\\p{Z}-]", "")
    if Ten.matches(bare) then
      if bare.last != check10(bare.take(9)) then Left(s"ISBN-10 '$raw' fails its MOD 11 check")
      else
        val body = "978" + bare.take(9)
        Right(body + check13(body))
    else if Thirteen.matches(bare) then
      if bare.last == check13(bare.take(12)) then Right(bare)
      else Left(s"ISBN-13 '$raw' fails its MOD 10 check")
    else Left(s"malformed ISBN '$raw': expected an ISBN-10 or ISBN-13")

/**
 * One normalizer per [[IdentifierKind]]. Every normalizer is idempotent: normalizing a normalized
 * value returns it unchanged. Normalized forms: DOI `10.x/y` (lower case), arXiv `2101.00001`,
 * ORCID `0000-0002-1825-0097`, OpenAlex `W123` / `A123` / `I123`, DBLP key as written, DBLP person
 * name per [[DblpPersonName]], ROR `03vek6s52`, GRID `grid.1.2`, Ringgold `1234`, ISSN `0028-0836`,
 * ISBN 13 digits.
 */
object IdentifierNormalizer:
  def normalize(kind: IdentifierKind, raw: String): Either[String, String] =
    if raw == null then Left(s"null ${kind.wire} value")
    else
      kind match
        case IdentifierKind.Doi                 => Doi.normalize(raw)
        case IdentifierKind.Arxiv               => ArxivId.normalize(raw)
        case IdentifierKind.Orcid               => Orcid.normalize(raw)
        case IdentifierKind.OpenAlexWork        => OpenAlexId.normalize(raw, 'W')
        case IdentifierKind.OpenAlexAuthor      => OpenAlexId.normalize(raw, 'A')
        case IdentifierKind.OpenAlexInstitution => OpenAlexId.normalize(raw, 'I')
        case IdentifierKind.DblpKey             => DblpKey.normalize(raw)
        case IdentifierKind.DblpPerson          => DblpPersonName.normalize(raw).map(_.key)
        case IdentifierKind.Ror                 => Ror.normalize(raw)
        case IdentifierKind.Grid                => Grid.normalize(raw)
        case IdentifierKind.Ringgold            => Ringgold.normalize(raw)
        case IdentifierKind.Issn                => Issn.normalize(raw)
        case IdentifierKind.Isbn                => Isbn.normalize(raw)

  /**
   * Exact-match join key: `<kind.namespace>:<normalized value>`, a valid [[NamespacedId]] for every
   * normalized value. A normalized DBLP person name is the only normalized form that contains
   * spaces, so for `DBLP_PERSON` the value is escaped: `%` becomes `%25`, then every space becomes
   * `%20` (`Ming Gu 0002` gives `dblp-person:Ming%20Gu%200002`). The escape is injective, so
   * distinct names never share a join key.
   */
  def joinKey(kind: IdentifierKind, normalizedValue: String): String =
    kind match
      case IdentifierKind.DblpPerson =>
        s"${kind.namespace}:${normalizedValue.replace("%", "%25").replace(" ", "%20")}"
      case _ => s"${kind.namespace}:$normalizedValue"

/**
 * Canonical unordered pair of author mention IDs. Ordering rule: `a < b` in ordinal
 * `String.compareTo` order on the full `am:` ID (ASCII, so byte order). A self-pair is rejected.
 * Note that the order follows the mention IDs, not the author positions.
 */
final case class MentionPair private (a: String, b: String)

object MentionPair:
  def of(x: String, y: String): Either[String, MentionPair] =
    for
      vx <- AuthorMentionId.validate(x)
      vy <- AuthorMentionId.validate(y)
      _ <- if vx == vy then Left(s"self-pair: mention '$vx' cannot pair with itself") else Right(())
    yield if vx.compareTo(vy) < 0 then MentionPair(vx, vy) else MentionPair(vy, vx)

  /** Accept only a pair already stored in canonical order. */
  def ordered(a: String, b: String): Either[String, MentionPair] =
    if a == b then Left(s"self-pair: mention '$a' cannot pair with itself")
    else if a.compareTo(b) > 0 then
      Left(s"undirected pair not canonically ordered: '$a' must sort before '$b'")
    else of(a, b)

/**
 * Match candidate ID: `mc:` + idHash("scholarchain/match-candidate/v1", entityType, left, right,
 * featureSetVersion, policyVersion) with `(left, right)` in ordinal order. Independent of argument
 * order and of the blocks the pair was found in, so one candidate per pair and version exists.
 */
object MatchCandidateId:
  val Prefix: String = "mc:"
  val Domain: String = "scholarchain/match-candidate/v1"

  def subjectValidator(t: MatchEntityType): String => Either[String, String] =
    t match
      case MatchEntityType.AuthorMention => AuthorMentionId.validate
      case MatchEntityType.Work          => WorkId.validate

  def derive(
      entityType: MatchEntityType,
      x: String,
      y: String,
      featureSetVersion: String,
      policyVersion: String
  ): Either[String, String] =
    val v = subjectValidator(entityType)
    for
      vx <- v(x)
      vy <- v(y)
      _  <- if vx == vy then Left(s"self-pair: '$vx' cannot be matched with itself") else Right(())
    yield
      val (l, r) = if vx.compareTo(vy) < 0 then (vx, vy) else (vy, vx)
      Prefix + StableHash.idHash(Domain, entityType.wire, l, r, featureSetVersion, policyVersion)

  val validate: String => Either[String, String] =
    IdSupport.hashedValidator(Prefix, "match candidate ID")

/**
 * Identifier link ID: `il:` + idHash("scholarchain/identifier-link/v1", subjectType, subjectId,
 * kind, normalizedValue, sourceDataset, sourceRecordId, derivation), where `sourceDataset` and
 * `sourceRecordId` are the link's `provenance.sourceDataset` (wire string) and
 * `provenance.sourceRecordId`, and `derivation` is the [[IdentifierDerivation]] wire string.
 *
 * Every distinct observation gets its own ID: the same identifier on the same subject from two
 * datasets, from two source records of one dataset, or found once in a source field and once in a
 * URL gives distinct links. Duplicates and conflicts are therefore counted, never collapsed into
 * one overwritten link (`docs/agent-runs/phase-04/rulings-04.md` item 1).
 *
 * `rawValue` is deliberately not hashed (`docs/agent-runs/phase-04/rulings-05.md` item 2).
 * Same-record observations that share subject type, subject ID, identifier kind, normalized value,
 * source dataset, source record ID, and derivation are one link by design, even when their
 * `rawValue`s differ: for example, two `ee` URLs of one DBLP record that resolve to the same DOI
 * (`https://doi.org/10.1234/X` and `https://dx.doi.org/10.1234/x`) collapse to one link ID. The
 * Hadoop job that emits links counts such duplicates with a counter and keeps the lexicographically
 * smallest (ordinal `String.compareTo`) `rawValue`, so the emitted link never depends on input or
 * write order.
 */
object IdentifierLinkId:
  val Prefix: String = "il:"
  val Domain: String = "scholarchain/identifier-link/v1"

  def subjectValidator(t: LinkSubjectType): String => Either[String, String] =
    t match
      case LinkSubjectType.Work              => WorkId.validate
      case LinkSubjectType.AuthorMention     => AuthorMentionId.validate
      case LinkSubjectType.ResearcherProfile => ResearcherId.validate
      case LinkSubjectType.Institution       => NamespacedId.validate
      case LinkSubjectType.Venue             => NamespacedId.validate

  def derive(
      subjectType: LinkSubjectType,
      subjectId: String,
      kind: IdentifierKind,
      normalizedValue: String,
      sourceDataset: SourceType,
      sourceRecordId: String,
      derivation: IdentifierDerivation
  ): String =
    Prefix + StableHash.idHash(
      Domain,
      subjectType.wire,
      subjectId,
      kind.wire,
      normalizedValue,
      sourceDataset.wire,
      sourceRecordId,
      derivation.wire
    )

  val validate: String => Either[String, String] =
    IdSupport.hashedValidator(Prefix, "identifier link ID")

/**
 * Reject record ID and locator.
 *
 * Locator: the source record ID when one is available, else `<inputPath>@<byteOffset>`. The locator
 * is also the reject's `provenance.sourceRecordId`.
 *
 * ID: `rj:` + idHash("scholarchain/reject/v1", stage, sourceDataset, snapshot, runId, inputPath,
 * opt(byteOffset), locator, reasonCode), where `opt(None) = "0"` and `opt(Some(n)) = "1", n` (two
 * parts, `n` in ASCII decimal), as in [[WorkContentHash]]. The input path and the optional offset
 * are always hashed, so the same source record ID rejected in two input files, or at two offsets of
 * one file, gets two reject IDs. Deterministic, so a re-run of the same manifest over the same
 * input yields the same reject IDs.
 */
object RejectId:
  val Prefix: String = "rj:"
  val Domain: String = "scholarchain/reject/v1"

  def locator(
      inputPath: String,
      sourceRecordId: Option[String],
      byteOffset: Option[Long]
  ): Either[String, String] =
    (sourceRecordId, byteOffset) match
      case (Some(id), _)     => Right(id)
      case (None, Some(off)) => Right(s"$inputPath@$off")
      case (None, None)      => Left("a reject needs a source record ID or a byte offset")

  def derive(
      stage: String,
      sourceDataset: SourceType,
      snapshot: String,
      runId: String,
      inputPath: String,
      byteOffset: Option[Long],
      locator: String,
      reasonCode: String
  ): String =
    val offsetParts = byteOffset.fold(Seq("0"))(n => Seq("1", n.toString))
    val parts       =
      Seq(stage, sourceDataset.wire, snapshot, runId, inputPath) ++ offsetParts ++
        Seq(locator, reasonCode)
    Prefix + StableHash.idHash(Domain, parts*)

  val validate: String => Either[String, String] = IdSupport.hashedValidator(Prefix, "reject ID")

/**
 * Work-topic link ID: `wt:` + idHash("scholarchain/work-topic-link/v1", workId, topicId,
 * sourceDataset, sourceRecordId), where `sourceDataset` (wire string) and `sourceRecordId` are the
 * link's `provenance.sourceDataset` and `provenance.sourceRecordId`.
 *
 * Every distinct observation gets its own ID: the same work and topic seen on two source records,
 * or in two datasets, gives two links, so a merge never overwrites one observation with another.
 * `score` is deliberately not hashed: it is an attribute of the observation, not part of its
 * identity. Two assignments of one topic on one source record share one link ID; the producing job
 * counts such duplicates and keeps one deterministically (its choice of score is part of its policy
 * version). The snapshot is not hashed either, as for [[IdentifierLinkId]].
 */
object WorkTopicLinkId:
  val Prefix: String = "wt:"
  val Domain: String = "scholarchain/work-topic-link/v1"

  def derive(
      workId: String,
      topicId: String,
      sourceDataset: SourceType,
      sourceRecordId: String
  ): String =
    Prefix + StableHash.idHash(Domain, workId, topicId, sourceDataset.wire, sourceRecordId)

  val validate: String => Either[String, String] =
    IdSupport.hashedValidator(Prefix, "work-topic link ID")

/**
 * Policy-version contract for Hadoop pipeline records (rulings-10 item 2).
 *
 * A '''token''' is `<family>-v<n>`: the family is lower-case `[a-z][a-z0-9]*(-[a-z0-9]+)*` and `n`
 * is a positive decimal integer with no leading zero. Examples: `hadoop-v1`, `rbk-v2`, `rft-v2`.
 *
 * A '''record policy version''' is `<base>` or `<base>+<component>+...+<component>`:
 *   - `base` is the Hadoop pipeline policy token, the value of the configuration key
 *     `hadoop.policy-version` (`SCHOLARCHAIN_HADOOP_POLICY_VERSION`). It names the pipeline's own
 *     logic and is bumped when that logic changes;
 *   - each `component` is the version token of a code-owned function set the record depends on, for
 *     example an entity-resolution blocking-key set or feature set. Components come from the code
 *     that owns them, never from a literal in the producing job;
 *   - components are distinct by family (at most one version per family, and none with the base's
 *     family) and stored in ordinal (`String.compareTo`) order, so equal inputs always give one
 *     string.
 *
 * Example: `compose("hadoop-v2", Seq("wbk-v2", "rbk-v2", "rft-v2"))` gives
 * `hadoop-v2+rbk-v2+rft-v2+wbk-v2`. A bare token such as `hadoop-v1` is a valid record policy
 * version with no components. Core keeps the packaged default `hadoop.policy-version =
 * "hadoop-v1"`; making records reflect the real versions is the producing job's use of [[compose]].
 */
object PolicyVersion:
  val Separator: String = "+"

  private val Token = "^([a-z][a-z0-9]*(?:-[a-z0-9]+)*)-v([1-9][0-9]*)$".r

  /** The family of a token (`rbk` for `rbk-v2`), or an error for a malformed token. */
  def family(token: String): Either[String, String] =
    val error = s"malformed policy version token '$token': expected <family>-v<n>"
    if token == null then Left(error)
    else
      token match
        case Token(fam, _) => Right(fam)
        case _             => Left(error)

  def validateToken(token: String): Either[String, String] = family(token).map(_ => token)

  /** Build the record policy version from the pipeline base token and the component tokens. */
  def compose(base: String, components: Seq[String]): Either[String, String] =
    val families = (base +: components).map(family)
    families.collectFirst { case Left(msg) => msg } match
      case Some(msg) => Left(msg)
      case None      =>
        uniqueFamilies(families.collect { case Right(f) => f }.toVector)
          .map(_ => (base +: components.sorted).mkString(Separator))

  /** The base token and the component tokens of a valid record policy version. */
  def parse(s: String): Either[String, (String, Vector[String])] =
    if s == null then Left("null policy version")
    else
      val parts = s.split(java.util.regex.Pattern.quote(Separator), -1).toVector
      for
        composed <- compose(parts.head, parts.tail)
        _        <-
          if composed == s then Right(())
          else Left(s"policy version '$s' is not in canonical order; expected '$composed'")
      yield (parts.head, parts.tail)

  /** A well-formed record policy version in canonical order. */
  def validate(s: String): Either[String, String] = parse(s).map(_ => s)

  private def uniqueFamilies(families: Vector[String]): Either[String, Unit] =
    val repeated = families.diff(families.distinct).distinct
    if repeated.isEmpty then Right(())
    else Left(s"policy version names family ${repeated.mkString(", ")} more than once")
