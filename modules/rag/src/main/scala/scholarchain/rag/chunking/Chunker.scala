package scholarchain.rag.chunking

import scholarchain.core.StableHash
import scholarchain.rag.config.ChunkingConfig
import scholarchain.storage.TokenEstimator

/** The license decision for one text, from the dataset manifest's license records. */
enum TextLicense:
  case Permitted(dataset: String, licenseId: String)
  case NotPermitted(reason: String)

/** One unit to chunk: its vector key, its text, and the license decision for the text. */
final case class ChunkSource(unitKey: String, text: String, license: TextLicense)

/** One chunk: exact substring `[start, end)` (UTF-16 offsets) of the unit text. */
final case class Chunk(
    chunkId: String,
    unitKey: String,
    index: Int,
    count: Int,
    start: Int,
    end: Int,
    text: String,
    contentHash: String,
    estimatedTokens: Int,
    policyVersion: String
)

enum ChunkRefusal(val wire: String):
  /** Long text whose license does not permit embedding: never embedded. */
  case LicenseNotPermitted(reason: String) extends ChunkRefusal("LICENSE_NOT_PERMITTED")

  /** More chunks than `chunking.max-chunks-per-unit`: refused, never truncated. */
  case TooManyChunks(needed: Int, limit: Int) extends ChunkRefusal("TOO_MANY_CHUNKS")

  case EmptyText extends ChunkRefusal("EMPTY_TEXT")

/**
 * Chunking policy `chunking-v1` (`prompts/chunking/chunking-policy-v1.md`): license gate first,
 * then paragraph, sentence, white-space, and code-point splitting, greedy packing under
 * `max-tokens-per-chunk` estimated tokens, whole-segment overlap of at most `overlap-tokens`, exact
 * substrings, chunk IDs from the unit key and index, a content hash per chunk, and a configured
 * chunk-count bound. Pure and deterministic.
 */
final class Chunker(cfg: ChunkingConfig, estimator: TokenEstimator):
  require(cfg.overlapTokens >= 0 && cfg.overlapTokens < cfg.maxTokensPerChunk, "overlap bound")

  private def tokens(s: String): Int = estimator.estimateTokens(s)

  def chunk(src: ChunkSource): Either[ChunkRefusal, Vector[Chunk]] =
    val text = Option(src.text).getOrElse("")
    if text.trim.isEmpty then Left(ChunkRefusal.EmptyText)
    else
      src.license match
        case TextLicense.NotPermitted(why) => Left(ChunkRefusal.LicenseNotPermitted(why))
        case _: TextLicense.Permitted      =>
          val ranges = pack(text)
          if ranges.size > cfg.maxChunksPerUnit then
            Left(ChunkRefusal.TooManyChunks(ranges.size, cfg.maxChunksPerUnit))
          else
            val n = ranges.size
            Right(ranges.zipWithIndex.map { case ((s, e), i) =>
              val t = text.substring(s, e)
              Chunk(
                Chunker.chunkId(src.unitKey, i + 1, n),
                src.unitKey,
                i + 1,
                n,
                s,
                e,
                t,
                StableHash.contentHash(t),
                tokens(t),
                cfg.policyVersion
              )
            })

  /** The `[start, end)` ranges of the chunks. */
  private def pack(text: String): Vector[(Int, Int)] =
    if tokens(text) <= cfg.maxTokensPerChunk then Vector((0, text.length))
    else
      val segs   = segments(text, 0, text.length, 0)
      val out    = Vector.newBuilder[(Int, Int)]
      var i      = 0
      var startI = 0
      while i < segs.size do
        // grow [startI, j) greedily from at least one new segment (i)
        var j = math.max(i, startI) + 1
        while j < segs.size && fits(text, segs(startI)._1, segs(j)._2) do j += 1
        out += ((segs(startI)._1, segs(j - 1)._2))
        i = j
        if i < segs.size then
          // overlap: trailing whole segments of this chunk within overlap-tokens, leaving room
          var k = j
          while k - 1 > startI &&
            tokens(text.substring(segs(k - 1)._1, segs(j - 1)._2)) <= cfg.overlapTokens &&
            fits(text, segs(k - 1)._1, segs(j)._2)
          do k -= 1
          startI = k
      out.result()

  private def fits(text: String, s: Int, e: Int): Boolean =
    tokens(text.substring(s, e)) <= cfg.maxTokensPerChunk

  /**
   * Segments of `[s, e)` no larger than one chunk, at the coarsest level that works: paragraphs
   * (level 0), sentences (1), white space (2), then code points (3).
   */
  private def segments(text: String, s: Int, e: Int, level: Int): Vector[(Int, Int)] =
    if fits(text, s, e) then Vector((s, e))
    else if level >= 3 then codePointCut(text, s, e)
    else
      val cuts = boundaries(text, s, e, level)
      if cuts.isEmpty then segments(text, s, e, level + 1)
      else
        val bounds = (s +: cuts :+ e).distinct
        bounds.sliding(2).toVector.flatMap {
          case Vector(a, b) if b > a => segments(text, a, b, level + 1)
          case _                     => Vector.empty
        }

  /** Split offsets strictly inside `(s, e)`: after a blank line, a sentence end, or white space. */
  private def boundaries(text: String, s: Int, e: Int, level: Int): Vector[Int] =
    val sub = text.substring(s, e)
    val re  = level match
      case 0 => Chunker.Paragraph
      case 1 => Chunker.Sentence
      case _ => Chunker.Space
    re.findAllMatchIn(sub).map(m => s + m.end).filter(o => o > s && o < e).toVector

  /** Largest code-point-aligned pieces that fit, never splitting a surrogate pair. */
  private def codePointCut(text: String, s: Int, e: Int): Vector[(Int, Int)] =
    val out = Vector.newBuilder[(Int, Int)]
    var a   = s
    while a < e do
      var b    = a
      var next = a + Character.charCount(text.codePointAt(a))
      while next <= e && fits(text, a, next) do
        b = next
        if next < e then next = next + Character.charCount(text.codePointAt(next)) else next = e + 1
      if b == a then b = a + Character.charCount(text.codePointAt(a)) // one code point always goes
      out += ((a, b))
      a = b
    out.result()

object Chunker:
  private val Paragraph = "\\n[ \\t]*\\n\\s*".r
  private val Sentence  = "[.!?][\"')\\]]*\\s+".r
  private val Space     = "\\s+".r

  /** The unit key for a single chunk; `<unit key>#c<index, 4 digits>` otherwise. */
  def chunkId(unitKey: String, index: Int, count: Int): String =
    if count == 1 then unitKey else f"$unitKey#c$index%04d"
