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
 * An XML comment longer than the configured comment window. The task fails instead of guessing
 * where the comment ends, so a record inside an overlong comment is never emitted.
 */
final class DblpCommentTooLongException(openedAt: Long, window: Int)
    extends java.io.IOException(
      s"XML comment opened at byte $openedAt is longer than the comment window of $window bytes " +
        s"(${DblpRecordScanner.CommentWindowKey}); the task fails rather than emit a record from inside it"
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
 * DBLP escapes `<` in text, so this pattern occurs only as markup. A record ends at the first
 * `</name>` of its own type. A record that reaches another record's start tag or the end of the
 * input before its end tag is reported with `terminated = false`, so the parser rejects it instead
 * of swallowing the records that follow.
 *
 * XML comments are ignored entirely: outside a record they are skipped, and inside a record they
 * are copied verbatim (the parser drops them), so record-like text in a comment never starts or
 * cuts a record, even when the comment crosses the split end. A split that starts inside a comment
 * is opened with `openCommentAt` (see [[DblpSplitScanner]]) and first skips to the comment's end.
 * Every comment is at most `commentWindow` bytes long, from its `<` through its `>`; a longer one
 * fails the task with [[DblpCommentTooLongException]]. That bound is what makes the bounded
 * look-back of [[DblpSplitScanner]] exact.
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
 *   the maximum comment length in bytes (job setting [[DblpRecordScanner.CommentWindowKey]])
 * @param openCommentAt
 *   when the split starts inside a comment: the offset of that comment's `<!--`, which must be
 *   `start - 4` (the scanner then starts right after the opener)
 */
final class DblpRecordScanner(
    in: InputStream,
    start: Long,
    end: Long,
    recordTypes: Set[String],
    commentWindow: Int = DblpRecordScanner.DefaultCommentWindow,
    openCommentAt: Option[Long] = None
):
  require(
    openCommentAt.forall(_ + 4 == start),
    s"a scanner opened inside a comment starts right after its opener: $openCommentAt, $start"
  )
  private val maxName  = recordTypes.map(_.length).maxOption.getOrElse(0)
  private var pos      = start
  private var pushback = -1
  private var pending: Option[(Long, String, Byte)] = None
  private var finished                              = false
  private var initialComment                        = openCommentAt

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
   * Called right after the `<!--` that begins at `openedAt` was read: read through the closing
   * `-->`, appending every byte to `copy` when given. Returns false when the input ends first.
   * Fails when the comment grows beyond `commentWindow` bytes.
   */
  private def skipComment(openedAt: Long, copy: Option[ByteBuffer]): Boolean =
    var dashes = 0
    var result = Option.empty[Boolean]
    while result.isEmpty do
      val b = read()
      if b < 0 then result = Some(false)
      else
        if pos - openedAt > commentWindow then
          throw new DblpCommentTooLongException(openedAt, commentWindow)
        copy.foreach(_.add(b.toByte))
        if b == '>' && dashes >= 2 then result = Some(true)
        else dashes = if b == '-' then dashes + 1 else 0
    result.get

  /** Find the next start tag that begins before `end`. */
  private def findStart(): Option[(Long, String, Byte)] =
    pending match
      case Some(p) =>
        pending = None
        if p._1 < end then Some(p) else None
      case None =>
        var result: Option[(Long, String, Byte)] = None
        var done                                 = false
        initialComment.foreach { o =>
          initialComment = None
          if !skipComment(o, None) then done = true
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
                val d1 = read()
                val d2 = if d1 == '-' then read() else -1
                if d1 == '-' && d2 == '-' then
                  if !skipComment(at, None) then done = true
                else if d2 >= 0 then unread(d2)
                else if d1 >= 0 && d1 != '-' then unread(d1)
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
                // A comment inside the record is copied verbatim; nothing in it is markup.
                buf.add('!'.toByte)
                val d1 = read()
                if d1 == '-' then
                  buf.add('-'.toByte)
                  val d2 = read()
                  if d2 == '-' then
                    buf.add('-'.toByte)
                    if !skipComment(at, Some(buf)) then stop = true
                  else if d2 >= 0 then unread(d2)
                  else stop = true
                else if d1 >= 0 then unread(d1)
                else stop = true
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
   * inside a comment, and it is the maximum length of any XML comment in DBLP input (longer
   * comments fail the task). A hadoop-module job setting, not a core configuration contract; set it
   * with `-D scholarchain.hadoop.dblp.comment-window-bytes=<n>` on the job configuration.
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
 * Opens the scanner of one split of an uncompressed file, with the bounded comment look-back.
 *
 * A split that starts at offset 0 starts outside any comment. Any other split reads the window
 * `[max(0, start - commentWindow), start + 3)` and looks for the nearest comment boundary before
 * `start` ([[CommentLookback.openCommentAt]]). When `start` lies inside a comment (including inside
 * its `<!--` opener or its `-->` closer), the scanner starts right after that comment's opener and
 * skips to its end. When the window holds no boundary, `start` is outside every comment of at most
 * `commentWindow` bytes; a longer comment fails the task whose scanner reads its opener, so the job
 * fails and the reducers, which alone write J01 records, never run.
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
      val until  = math.min(fileLength, start + 3L)
      val window =
        if until > from then readRange(from, (until - from).toInt) else Array.emptyByteArray
      CommentLookback.openCommentAt(window, from, start) match
        case Some(o) =>
          new DblpRecordScanner(streamAt(o + 4), o + 4, end, recordTypes, commentWindow, Some(o))
        case None =>
          new DblpRecordScanner(streamAt(start), start, end, recordTypes, commentWindow)

/** Finds whether a split start lies inside an XML comment, from the bytes before it. */
object CommentLookback:
  private val Opener = "<!--".getBytes("US-ASCII")
  private val Closer = "-->".getBytes("US-ASCII")

  private def at(bytes: Array[Byte], i: Int, pattern: Array[Byte]): Boolean =
    i >= 0 && i + pattern.length <= bytes.length &&
      java.util.Arrays.equals(bytes, i, i + pattern.length, pattern, 0, pattern.length)

  /**
   * The offset of the `<!--` of the comment that contains `start`, if any.
   *
   * @param window
   *   the bytes `[windowStart, windowStart + window.length)`, which must cover up to `start + 3`
   *   when the input is that long, so an opener that straddles `start` is seen
   * @return
   *   the opener when the nearest opener before `start` is not closed by a `-->` that ends at or
   *   before `start`; `None` otherwise, including when the window holds no opener
   */
  def openCommentAt(window: Array[Byte], windowStart: Long, start: Long): Option[Long] =
    val s      = (start - windowStart).toInt
    var opener = -1
    var i      = math.min(s - 1, window.length - Opener.length)
    while opener < 0 && i >= 0 do
      if at(window, i, Opener) then opener = i
      i -= 1
    if opener < 0 then None
    else
      var closed = false
      var j      = opener + Opener.length
      while !closed && j + Closer.length <= s do
        if at(window, j, Closer) then closed = true
        j += 1
      if closed then None else Some(windowStart + opener)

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
