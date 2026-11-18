package scholarchain.storage

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

/**
 * Read access to one run's export root (`<runRoot>/export/`). Paths are relative to the root and
 * `/`-separated, as in a load manifest.
 */
trait ExportFiles:
  /** Every file below `relativePrefix`, as relative paths in ordinal order. */
  def listFiles(relativePrefix: String): Either[StorageError, Vector[String]]

  /** The lines of one UTF-8 file, split on `\n`; a final empty segment is dropped. */
  def readLines(relativePath: String): Either[StorageError, Vector[String]]

object ExportFiles:
  def splitLines(text: String): Vector[String] =
    val parts = text.split("\n", -1).toVector
    if parts.lastOption.contains("") then parts.dropRight(1) else parts

  def dirPrefix(p: String): String = if p.endsWith("/") then p else p + "/"

  /** The last path segment of a relative path. */
  def fileName(p: String): String = p.split('/').last

  /**
   * The window named by a data file's Hive partition directories (`windowName=<name>`), checked
   * against the entry's `partitionColumns` and the manifest's windows. `Right(None)` for an
   * unpartitioned entry. Shared by the DynamoDB and S3 Vectors loaders.
   */
  def partitionWindow(
      m: scholarchain.core.LoadManifest,
      e: scholarchain.core.LoadManifestEntry,
      file: String
  ): Either[String, Option[scholarchain.core.YearWindow]] =
    val rest = file.stripPrefix(dirPrefix(e.path))
    val dirs = rest.split('/').toVector.dropRight(1)
    val cols = dirs.map(_.split("=", 2).toVector)
    if cols.map(_.head) != e.partitionColumns || cols.exists(_.size != 2) then
      Left(
        s"partition directories ${dirs.mkString("/")} do not match partitionColumns ${e.partitionColumns.mkString(",")}"
      )
    else
      cols.find(_.head == "windowName") match
        case None                  => Right(None)
        case Some(Vector(_, name)) =>
          m.windows
            .find(_.name == name)
            .map(w => Some(w.window))
            .toRight(s"window '$name' is not in the manifest")
        case Some(_) => Left("malformed partition directory")

/** An export root on the local file system (for example a slice run under `target/`). */
final class LocalExportFiles(root: Path) extends ExportFiles:
  private val base = root.toAbsolutePath.normalize

  private def resolve(relative: String): Either[StorageError, Path] =
    val p = base.resolve(relative).normalize
    if p.startsWith(base) then Right(p)
    else Left(StorageError.Invalid(s"path '$relative' leaves the export root"))

  def listFiles(relativePrefix: String): Either[StorageError, Vector[String]] =
    resolve(relativePrefix).flatMap { dir =>
      if !Files.isDirectory(dir) then Right(Vector.empty)
      else
        try
          val stream = Files.walk(dir)
          try
            Right(
              stream.iterator.asScala
                .filter(Files.isRegularFile(_))
                .map(p => base.relativize(p).iterator.asScala.map(_.toString).mkString("/"))
                .toVector
                .sorted
            )
          finally stream.close()
        catch case NonFatal(e) => Left(StorageError.Invalid(s"cannot list '$relativePrefix': $e"))
    }

  def readLines(relativePath: String): Either[StorageError, Vector[String]] =
    resolve(relativePath).flatMap { p =>
      try Right(ExportFiles.splitLines(new String(Files.readAllBytes(p), StandardCharsets.UTF_8)))
      catch case NonFatal(e) => Left(StorageError.Invalid(s"cannot read '$relativePath': $e"))
    }

/** An export root in S3 (`bucket`, `rootPrefix` ending in `/` or empty), read through the port. */
final class ObjectStoreExportFiles(
    store: ObjectStore,
    bucket: String,
    rootPrefix: String,
    pageSize: Int,
    retrier: Retrier
) extends ExportFiles:

  def listFiles(relativePrefix: String): Either[StorageError, Vector[String]] =
    val prefix = rootPrefix + ExportFiles.dirPrefix(relativePrefix)
    @scala.annotation.tailrec
    def go(token: Option[String], acc: Vector[String]): Either[StorageError, Vector[String]] =
      retrier.run(store.list(bucket, prefix, token, pageSize)) match
        case Left(e)     => Left(e)
        case Right(page) =>
          val keys = acc ++ page.keys.map(_.drop(rootPrefix.length))
          page.next match
            case None    => Right(keys.sorted)
            case Some(t) => go(Some(t), keys)
    go(None, Vector.empty)

  def readLines(relativePath: String): Either[StorageError, Vector[String]] =
    retrier.run(store.get(bucket, rootPrefix + relativePath)).flatMap {
      case None    => Left(StorageError.NotFound(Service.S3, "NoSuchKey", relativePath))
      case Some(o) => Right(ExportFiles.splitLines(new String(o.bytes, StandardCharsets.UTF_8)))
    }
