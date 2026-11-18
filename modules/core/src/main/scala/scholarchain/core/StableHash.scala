package scholarchain.core

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Deterministic hashing for stable IDs and content hashes.
 *
 * Encoding (unambiguous, so `("a|b", "c")` and `("a", "b|c")` cannot collide):
 * {{{
 *   encode(parts) = <n> "#" ( <len_i> ":" <utf8(part_i)> )*   for i in 1..n
 * }}}
 * where `n` is the number of parts and `len_i` is the UTF-8 byte length of part `i`, both in ASCII
 * decimal. The first part is always a domain tag such as `scholarchain/coauthor-edge/v1`, so IDs of
 * different kinds never share a preimage. Example: `("a|b", "c")` encodes as `2#3:a|b1:c` and
 * `("a", "b|c")` as `2#1:a3:b|c`.
 *
 * Digest: SHA-256 over the encoded bytes, rendered as lower-case hex. Stable IDs use the first
 * [[IdHexLength]] hex characters (128 bits); content hashes use all 64.
 */
object StableHash:

  /** Hex length of the hash part of every hashed stable ID: 32 hex characters (128 bits). */
  val IdHexLength: Int = 32

  /** Hex length of a full SHA-256 digest. */
  val FullHexLength: Int = 64

  /** Prefix of every content hash. */
  val ContentHashPrefix: String = "sha256:"

  private val ContentHashPattern = "^sha256:[0-9a-f]{64}$".r

  def encode(parts: Seq[String]): Array[Byte] =
    val out                    = new java.io.ByteArrayOutputStream()
    def ascii(s: String): Unit = out.write(s.getBytes(StandardCharsets.US_ASCII))
    ascii(s"${parts.size}#")
    parts.foreach { p =>
      val bytes = p.getBytes(StandardCharsets.UTF_8)
      ascii(s"${bytes.length}:")
      out.write(bytes)
    }
    out.toByteArray

  def sha256Hex(bytes: Array[Byte]): String =
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    digest.map(b => f"${b & 0xff}%02x").mkString

  /** The hash part of a stable ID: first 32 hex chars of SHA-256 over `encode(domain +: parts)`. */
  def idHash(domain: String, parts: String*): String =
    sha256Hex(encode(domain +: parts)).take(IdHexLength)

  /** Content hash of UTF-8 text: `sha256:<64 hex>` over the raw UTF-8 bytes (no length prefix). */
  def contentHash(text: String): String =
    contentHash(text.getBytes(StandardCharsets.UTF_8))

  /**
   * Content hash of raw bytes exactly as read, for example the input bytes of a rejected record,
   * which may not be valid UTF-8: `sha256:<64 hex>` over the bytes (no length prefix, no decoding).
   * For valid UTF-8 text, `contentHash(text) == contentHash(text.getBytes(UTF_8))`.
   */
  def contentHash(bytes: Array[Byte]): String =
    ContentHashPrefix + sha256Hex(bytes)

  def isContentHash(s: String): Boolean = s != null && ContentHashPattern.matches(s)

/**
 * Content hash of a [[WorkRecord]], version 1: what `provenance.contentHash` covers for a work.
 *
 * {{{
 *   workContentHash(w) = "sha256:" + hex(SHA-256(encode(parts)))
 *   parts = [ "scholarchain/work-content/v1",
 *             w.source (wire string), w.sourceRecordId, w.title,
 *             opt(w.year as ASCII decimal), opt(w.doi), opt(w.arxivId),
 *             <author count as ASCII decimal>, w.authors(0).rawName, ..., w.authors(n-1).rawName ]
 *   opt(None)    = "0"
 *   opt(Some(v)) = "1", v          (two parts, so an absent value never equals any present value)
 * }}}
 *
 * `encode` is the length-prefixed [[StableHash.encode]]. The hash covers the stored field values
 * (the DOI and arXiv ID in their normalized form, the raw title, and the raw author names in
 * position order), so core can always recompute it from the record and validation rejects a work
 * whose hash differs. It does not cover the raw source bytes, `normalizedTitle`, `venueId`, or
 * `abstractTextRef`; abstract text is hashed where it is stored.
 */
object WorkContentHash:
  val Domain: String = "scholarchain/work-content/v1"

  private def opt(v: Option[String]): Seq[String] = v.fold(Seq("0"))(x => Seq("1", x))

  def parts(w: WorkRecord): Seq[String] =
    Seq(Domain, w.source.wire, w.sourceRecordId, w.title) ++
      opt(w.year.map(_.toString)) ++ opt(w.doi) ++ opt(w.arxivId) ++
      Seq(w.authors.size.toString) ++ w.authors.map(_.rawName)

  def compute(w: WorkRecord): String =
    StableHash.ContentHashPrefix + StableHash.sha256Hex(StableHash.encode(parts(w)))
