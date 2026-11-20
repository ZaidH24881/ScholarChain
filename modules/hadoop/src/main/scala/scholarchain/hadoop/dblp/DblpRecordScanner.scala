package scholarchain.hadoop.dblp

import java.io.InputStream

/** One complete DBLP record: the bytes from its start tag through its end tag, as read. */
final case class ScannedRecord(
    offset: Long,
    recordType: String,
    bytes: Array[Byte],
    terminated: Boolean
)

/**
 * A section whose content is never markup (XML 1.0): a comment or a CDATA section. The scanner
 * skips both, so record-like text inside them never starts or cuts a record.
 */
enum SkippedSection(val opener: String, val closer: String, val label: String):
  case Comment extends SkippedSection("<!--", "-->", "XML comment")
  case Cdata   extends SkippedSection("<![CDATA[", "]]>", "CDATA section")

/** A skipped section that begins at byte `at`. */
final case class OpenSection(at: Long, kind: SkippedSection)

/**
 * An XML comment or CDATA section longer than the configured comment window. The task fails instead
 * of guessing where the section ends, so a record inside an overlong section is never emitted.
 */
final class DblpCommentTooLongException(
    openedAt: Long,
    window: Int,
    section: String = SkippedSection.Comment.label
) extends java.io.IOException(
      s"$section opened at byte $openedAt is longer than the comment window of $window bytes " +
        s"(${DblpRecordScanner.CommentWindowKey}); the task fails rather than emit a record from inside it"
    )

/**
 * The bounded look-back could not decide whether a split start lies inside a comment or a CDATA
 * section (see [[SectionLookback.openSectionAt]]). The task fails instead of guessing.
 */
final class DblpSectionLookbackAmbiguousException(start: Long, window: Int)
    extends java.io.IOException(
      s"cannot decide from the $window-byte look-back whether split start $start lies inside an XML " +
        s"comment or CDATA section (${DblpRecordScanner.CommentWindowKey}); the task fails rather than guess"
    )

/**
 * Byte-level scanner that cuts DBLP XML into whole records without parsing the document.
 *
 * Ownership rule (records are never split across mappers): a record belongs to the input split in
 * which its start tag's `<` lies. The scanner of split `[start, end)` reports every record whose
 * start tag begins at an offset `>= start` and `< end`, and reads past `end` as far as needed to
 * finish the last one. The scanner of the next split starts at its own `start` and skips the tail
 * of that record, because the tail holds no record start tag. So every record is read by exactly
 * one split, completely.
 *
 * A start tag is `<` + a record element name (all names in `recordTypes`) + white space or `>`.
 * Outside comments and CDATA sections, DBLP escapes `<` in text, so this pattern occurs only as
 * markup. A record ends at the first `</name>` of its own type, written exactly so: an end tag with
 * white space before its `>` (for example `</article >`, which is well-formed XML) is not seen as
 * the end marker. A record that reaches another record's start tag or the end of the input before
 * its end marker is reported with `terminated = false` and holds every byte read up to that point,
 * so it never swallows the records that follow. The parser judges those bytes as XML: a record
 * closed by an end tag with white space is complete and accepted, and a truncated record is
 * rejected.
 *
 * XML comments and CDATA sections ([[SkippedSection]]) are ignored entirely: outside a record they
 * are skipped, and inside a record they are copied verbatim (the parser drops comments and reads
 * CDATA as literal text), so record-like text in them never starts or cuts a record, even when the
 * section crosses the split end. A split that starts inside such a section is opened with
 * `openSection` (see [[DblpSplitScanner]]) and first skips to the section's end. Every section is
 * at most `commentWindow` bytes long, from its `<` through its `>`; a longer one fails the task
 * with [[DblpCommentTooLongException]]. That bound is what makes the bounded look-back of
 * [[DblpSplitScanner]] exact.
 *
 * Works byte by byte on ASCII markup, so it is correct for ISO-8859-1 (the DBLP dump) and UTF-8.
 *
 * @param in
 *   the input, positioned at `start`
 * @param start
 *   absolute offset of the first byte of `in`
 * @param end
 *   exclusive end of the split; `Long.MaxValue` for an unsplit (for example compressed) input
 * @param commentWindow
 *   the maximum comment or CDATA section length in bytes (job setting
 *   [[DblpRecordScanner.CommentWindowKey]])
 * @param openSection
 *   when the split starts inside a comment or CDATA section: that section, whose opener must end at
 *   `start` (the scanner then starts right after the opener)
 */
final class DblpRecordScanner(
    in: InputStream,
    start: Long,
    end: Long,
    recordTypes: Set[String],
    commentWindow: Int = DblpRecordScanner.DefaultCommentWindow,
    openSection: Option[OpenSection] = None
):
  require(
    openSection.forall(s => s.at + s.kind.opener.length == start),
    s"a scanner opened inside a section starts right after its opener: $openSection, $start"
  )
  private val maxName  = recordTypes.map(_.length).maxOption.getOrElse(0)
  private var pos      = start
  private var pushback = -1
  private var pending: Option[(Long, String, Byte)] = None
  private var finished                              = false
  private var initialSection                        = openSection

  /** Bytes consumed so far (for progress reporting). */
  def position: Long = pos

  private def read(): Int =
    if pushback >= 0 then
      val b = pushback
      pushback = -1
      pos += 1
      b
    else
      val b = in.read()
      if b >= 0 then pos += 1
      b

  private def unread(b: Int): Unit =
    pushback = b
    pos -= 1

  private def isLetter(b: Int): Boolean = b >= 'a' && b <= 'z'
  private def isSpace(b: Int): Boolean  = b == ' ' || b == '\t' || b == '\n' || b == '\r'

  /**
   * After a `<` has been read: read a lower-case element name. Returns the name and the byte after
   * it (or -1 at the end of input). The name is cut at `maxName + 1` letters.
   */
  private def readName(): (String, Int) =
    val sb = new java.lang.StringBuilder()
    var b  = read()
    while b >= 0 && isLetter(b) && sb.length <= maxName do
      sb.append(b.toChar)
      b = read()
    (sb.toString, b)

  private def isStart(name: String, terminator: Int): Boolean =
    recordTypes.contains(name) && (isSpace(terminator) || terminator == '>')

  /**
   * Called right after the opener of a `kind` section that begins at `openedAt` was read: read
   * through its closer, appending every byte to `copy` when given. Returns false when the input
   * ends first. Fails when the section grows beyond `commentWindow` bytes.
   */
  private def skipSection(
      kind: SkippedSection,
      openedAt: Long,
      copy: Option[ByteBuffer]
  ): Boolean =
    val c      = kind.closer.charAt(0).toInt
    var run    = 0
    var result = Option.empty[Boolean]
    while result.isEmpty do
      val b = read()
      if b < 0 then result = Some(false)
      else
        if pos - openedAt > commentWindow then
          throw new DblpCommentTooLongException(openedAt, commentWindow, kind.label)
        copy.foreach(_.add(b.toByte))
        if b == '>' && run >= 2 then result = Some(true)
        else run = if b == c then run + 1 else 0
    result.get

  /**
   * Read the bytes of `rest`. Returns 1 when they all match (they are appended to `copy`), 0 on a
   * mismatch (the mismatching byte is pushed back, the matched ones are appended), and -1 at the
   * end of input.
   */
  private def readLiteral(rest: String, copy: Option[ByteBuffer]): Int =
    var i = 0
    var r = 2
    while r == 2 do
      if i == rest.length then r = 1
      else
        val b = read()
        if b < 0 then r = -1
        else if b != rest.charAt(i) then
          unread(b)
          r = 0
        else
          copy.foreach(_.add(b.toByte))
          i += 1
    r

  /**
   * Called after the `<!` that begins at `at`, with `d1` the byte after it: when they open a
   * comment or CDATA section, read the rest of its opener and skip the section; otherwise push `d1`
   * back. Bytes read are appended to `copy` when given. Returns false when the input ends first.
   */
  private def afterBang(at: Long, d1: Int, copy: Option[ByteBuffer]): Boolean =
    if d1 < 0 then false
    else
      SkippedSection.values.find(_.opener.charAt(2) == d1) match
        case Some(kind) =>
          copy.foreach(_.add(d1.toByte))
          readLiteral(kind.opener.drop(3), copy) match
            case 1 => skipSection(kind, at, copy)
            case 0 => true
            case _ => false
        case None =>
          unread(d1)
          true

  /** Find the next start tag that begins before `end`. */
  private def findStart(): Option[(Long, String, Byte)] =
    pending match
      case Some(p) =>
        pending = None
        if p._1 < end then Some(p) else None
      case None =>
        var result: Option[(Long, String, Byte)] = None
        var done                                 = false
        initialSection.foreach { s =>
          initialSection = None
          if !skipSection(s.kind, s.at, None) then done = true
        }
        while !done do
          val b = read()
          if b < 0 then done = true
          else if b == '<' then
            val at = pos - 1
            if at >= end then done = true
            else
              val next = read()
              if next == '!' then
                if !afterBang(at, read(), None) then done = true
              else
                if next >= 0 then unread(next)
                val (name, term) = readName()
                if isStart(name, term) then
                  result = Some((at, name, term.toByte))
                  done = true
                else if term >= 0 then unread(term)
        result

  /** The next record of this split, or `None` when the split has no more records. */
  def next(): Option[ScannedRecord] =
    if finished then None
    else
      findStart() match
        case None =>
          finished = true
          None
        case Some((offset, name, term)) =>
          val buf = new ByteBuffer()
          buf.add('<'.toByte)
          name.foreach(c => buf.add(c.toByte))
          buf.add(term)
          val endTag     = s"</$name>".getBytes("US-ASCII")
          var terminated = term == '>' && buf.endsWith(endTag)
          var stop       = false
          while !terminated && !stop do
            val b = read()
            if b < 0 then stop = true
            else if b == '<' then
              val at   = pos - 1
              val mark = buf.length
              buf.add('<'.toByte)
              val b2 = read()
              if b2 == '!' then
                // A comment or CDATA section inside the record is copied verbatim; nothing in it is
                // markup, so it never starts another record or ends this one.
                buf.add('!'.toByte)
                if !afterBang(at, read(), Some(buf)) then stop = true
              else
                if b2 >= 0 then unread(b2)
                val (n, t) = readName()
                if isStart(n, t) then
                  // Another record begins before this one ended: report this one as unterminated.
                  buf.truncate(mark)
                  pending = Some((at, n, t.toByte))
                  stop = true
                else
                  n.foreach(c => buf.add(c.toByte))
                  if t >= 0 then
                    buf.add(t.toByte)
                    if t == '>' && buf.endsWith(endTag) then terminated = true
                  else stop = true
            else
              buf.add(b.toByte)
              if b == '>' && buf.endsWith(endTag) then terminated = true
          if !terminated && pending.isEmpty then finished = true
          Some(ScannedRecord(offset, name, buf.toArray, terminated))

object DblpRecordScanner:
  /**
   * Job setting: the comment window in bytes. It bounds the look-back of a split that may start
   * inside a comment or CDATA section, and it is the maximum length of any XML comment or CDATA
   * section in DBLP input (longer ones fail the task). A hadoop-module job setting, not a core
   * configuration contract; set it with `-D scholarchain.hadoop.dblp.comment-window-bytes=<n>` on
   * the job configuration.
   */
  val CommentWindowKey: String = "scholarchain.hadoop.dblp.comment-window-bytes"

  /** Default comment window: 1 MiB. */
  val DefaultCommentWindow: Int = 1 << 20

  /** Smallest and largest accepted comment windows. */
  val MinCommentWindow: Int = 16
  val MaxCommentWindow: Int = 1 << 28

  /** The comment window of a job configuration, range-checked. */
  def commentWindow(conf: org.apache.hadoop.conf.Configuration): Int =
    val w = conf.getInt(CommentWindowKey, DefaultCommentWindow)
    if w < MinCommentWindow || w > MaxCommentWindow then
      throw new IllegalArgumentException(
        s"$CommentWindowKey must be between $MinCommentWindow and $MaxCommentWindow bytes, was $w"
      )
    w

/**
 * Opens the scanner of one split of an uncompressed file, with the bounded section look-back.
 *
 * A split that starts at offset 0 starts outside any section. Any other split reads the window
 * `[max(0, start - commentWindow), min(fileLength, start + commentWindow))` and decides whether
 * `start` lies inside a comment or CDATA section ([[SectionLookback.openSectionAt]]). When it does
 * (including inside the section's opener or closer), the scanner starts right after that section's
 * opener and skips to its end. A section longer than `commentWindow` fails the task whose scanner
 * reads its opener, so the job fails and the reducers, which alone write J01 records, never run.
 *
 * Compressed input is never split, so this path applies only to uncompressed input.
 */
object DblpSplitScanner:
  def open(
      start: Long,
      end: Long,
      fileLength: Long,
      recordTypes: Set[String],
      commentWindow: Int,
      readRange: (Long, Int) => Array[Byte],
      streamAt: Long => InputStream
  ): DblpRecordScanner =
    if start <= 0L then new DblpRecordScanner(streamAt(0L), 0L, end, recordTypes, commentWindow)
    else
      val from   = math.max(0L, start - commentWindow)
      val until  = math.min(fileLength, start + commentWindow)
      val window =
        if until > from then readRange(from, (until - from).toInt) else Array.emptyByteArray
      SectionLookback.openSectionAt(window, from, start, commentWindow) match
        case Some(s) =>
          val after = s.at + s.kind.opener.length
          new DblpRecordScanner(streamAt(after), after, end, recordTypes, commentWindow, Some(s))
        case None =>
          new DblpRecordScanner(streamAt(start), start, end, recordTypes, commentWindow)

/**
 * Finds whether a split start lies inside an XML comment or CDATA section, from the bytes before
 * it.
 */
object SectionLookback:
  private val kinds   = SkippedSection.values.toVector
  private val openers = kinds.map(_.opener.getBytes("US-ASCII"))
  private val closers = kinds.map(_.closer.getBytes("US-ASCII"))

  private enum Outcome:
    case Outside
    case Inside(section: OpenSection)
    case Impossible

  private def at(bytes: Array[Byte], i: Int, pattern: Array[Byte]): Boolean =
    i >= 0 && i + pattern.length <= bytes.length &&
      java.util.Arrays.equals(bytes, i, i + pattern.length, pattern, 0, pattern.length)

  /**
   * The section that contains `start`, if any.
   *
   * The window is read forward from its first byte, once for every state that byte can be in:
   * outside any section, and (when the window does not begin at the file start) inside a comment or
   * a CDATA section opened before the window. A reading is dropped when it needs a section longer
   * than `commentWindow` bytes, which the scanner never allows: a section opened before the window
   * that still holds `start`, or a section that holds `start` and has no closer within
   * `commentWindow` bytes of its opener (unless the input ends first). The true state is one of the
   * readings that remain whenever every section is within the bound (a longer one fails the task
   * that reads its opener). When the remaining readings agree, the answer is exact. When they
   * disagree, the look-back fails with [[DblpSectionLookbackAmbiguousException]] instead of
   * guessing; that needs a section that holds the window start and contains the opener of a section
   * of the other kind.
   *
   * @param window
   *   the bytes `[windowStart, windowStart + window.length)`; `windowStart` is `start -
   *   commentWindow` or the file start, and the window covers up to `start + commentWindow` or the
   *   end of the input
   * @param commentWindow
   *   the section length bound
   * @return
   *   the section when its opener begins before `start` and its closer does not end at or before
   *   `start`; `None` otherwise
   */
  def openSectionAt(
      window: Array[Byte],
      windowStart: Long,
      start: Long,
      commentWindow: Int = DblpRecordScanner.DefaultCommentWindow
  ): Option[OpenSection] =
    val s       = (start - windowStart).toInt
    val initial =
      if windowStart <= 0L then Vector(None)
      else None +: kinds.indices.map(k => Some((k, -1))).toVector
    val outcomes =
      initial.map(trace(window, windowStart, s, commentWindow, _)).filter(_ != Outcome.Impossible)
    outcomes.distinct match
      case Vector(Outcome.Inside(section)) => Some(section)
      case Vector() | Vector(_)            => None
      case _                               =>
        throw new DblpSectionLookbackAmbiguousException(start, commentWindow)

  /**
   * Reads the window from its first byte in state `init`: `None` outside, or the kind index and the
   * opener's index in the window (-1 when opened before the window).
   */
  private def trace(
      w: Array[Byte],
      ws: Long,
      s: Int,
      bound: Int,
      init: Option[(Int, Int)]
  ): Outcome =
    var state  = init
    var i      = 0
    var result = Option.empty[Outcome]
    while result.isEmpty do
      state match
        case None =>
          if i >= s then result = Some(Outcome.Outside)
          else
            val k = openers.indexWhere(o => at(w, i, o))
            if k >= 0 then
              state = Some((k, i))
              i += openers(k).length
            else i += 1
        case Some((k, o)) =>
          val c = closers(k)
          if i + c.length > s then
            result = Some(
              if o < 0 then Outcome.Impossible
              else if closesInBound(w, i, o, c, bound) then
                Outcome.Inside(OpenSection(ws + o, kinds(k)))
              else Outcome.Impossible
            )
          else if at(w, i, c) then
            state = None
            i += c.length
          else i += 1
    result.get

  /**
   * Whether the section opened at window index `o` has its closer `c` at or after `from` and ends
   * within `bound` bytes of its opener, or the input ends before the bound is reached (an unclosed
   * section at the end of the input hides the rest of it).
   */
  private def closesInBound(
      w: Array[Byte],
      from: Int,
      o: Int,
      c: Array[Byte],
      bound: Int
  ): Boolean =
    val last  = math.min(w.length, o.toLong + bound).toInt - c.length
    var j     = from
    var found = false
    while !found && j <= last do
      if at(w, j, c) then found = true
      j += 1
    found || w.length < o.toLong + bound

/** Minimal growable byte buffer with tail comparison. */
private final class ByteBuffer:
  private var data = new Array[Byte](4096)
  private var size = 0

  def length: Int = size

  def add(b: Byte): Unit =
    if size == data.length then data = java.util.Arrays.copyOf(data, data.length * 2)
    data(size) = b
    size += 1

  def truncate(n: Int): Unit = size = n

  def endsWith(tail: Array[Byte]): Boolean =
    size >= tail.length && {
      var i  = 0
      var ok = true
      while ok && i < tail.length do
        ok = data(size - tail.length + i) == tail(i)
        i += 1
      ok
    }

  def toArray: Array[Byte] = java.util.Arrays.copyOf(data, size)
