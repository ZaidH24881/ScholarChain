package scholarchain.core

import scala.util.control.NonFatal
import upickle.default.{ReadWriter, Reader, Writer, read, readwriter, write, writeJs}

/**
 * JSON wire conventions (uPickle), defined once:
 *   - Field names are the camelCase Scala field names.
 *   - `None` is written as an explicit `null`; a record never omits a field. Decoding requires
 *     every field to be present; a missing `Option` field fails decoding, and `null` decodes to
 *     `None`. Records declare no default values, so nothing is dropped as a default.
 *   - Unknown keys fail decoding. uPickle 4.4.3's default ignores them; every record case class
 *     opts out with `@upickle.implicits.allowUnknownKeys(false)`, so an extra or future field (for
 *     example `reasoning`) is rejected at the top level and inside every nested record.
 *     `Map[String, V]` fields are free-form objects and accept any key.
 *   - Enums are written as their stable upper-case wire strings; unknown strings fail decoding.
 *   - `Map[String, V]` is written as a JSON object with keys in sorted order, so equal maps always
 *     encode to identical text.
 *   - Every top-level record carries `schemaVersion`; decoding an unsupported version fails.
 */
object JsonSupport:

  given sortedStringMap[V](using rw: ReadWriter[V]): ReadWriter[Map[String, V]] =
    readwriter[ujson.Value].bimap[Map[String, V]](
      m => ujson.Obj.from(m.toSeq.sortBy(_._1).map((k, v) => k -> writeJs(v))),
      js => js.obj.iterator.map((k, v) => k -> read[V](v)).toMap
    )

  /** Wrap a derived codec so that decoding rejects unsupported schema versions. */
  def versioned[A <: Versioned](kind: RecordKind, base: ReadWriter[A]): ReadWriter[A] =
    base.bimap[A](
      identity,
      a =>
        if kind.isSupported(a.schemaVersion) then a
        else
          throw upickle.core.Abort(
            s"unsupported schemaVersion '${a.schemaVersion}' for $kind; supported: " +
              kind.supported.toSeq.sorted.mkString(", ")
          )
    )

/** Encode and decode helpers. Decoding never throws; it returns a message on failure. */
object Json:

  /** Compact single-line JSON, suitable for JSON Lines files. */
  def encode[A: Writer](a: A): String = write(a)

  /** Pretty JSON with two-space indentation; the normalized form of the frozen wire examples. */
  def encodePretty[A: Writer](a: A): String = write(a, indent = 2)

  def decode[A: Reader](json: String): Either[String, A] =
    try Right(read[A](json, trace = true))
    catch case NonFatal(e) => Left(describe(e))

  private def describe(e: Throwable): String =
    val causes = Iterator.iterate(e)(_.getCause).takeWhile(_ != null).toSeq
    causes
      .map(c => Option(c.getMessage).getOrElse(c.getClass.getSimpleName))
      .distinct
      .mkString(": ")
