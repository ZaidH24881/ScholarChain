package scholarchain.storage.local

import java.nio.ByteBuffer
import java.nio.charset.{CodingErrorAction, StandardCharsets}
import java.nio.file.{
  FileVisitOption,
  FileVisitResult,
  Files,
  LinkOption,
  NoSuchFileException,
  Path,
  SimpleFileVisitor
}
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal
import scholarchain.core.{Json, RunId, RunManifest}
import scholarchain.storage.{DataIndexFault, StorageError}

// ---------------------------------------------------------------------------------------------
// BAKED DATA-INDEX VERIFIER (Phase 14, work order 08; human ruling E1 points 1c and 2;
// `docs/agent-runs/phase-14/prep-interfaces.md` sections 2, 3, and 5).
//
// The approved run is baked into the service image under one data root:
//   data-index.json   the index below (written by package.sh, verified here)
//   run/              the Spark run subset (`_run-manifest.json`, `export/manifests/*.json`, ...)
//   store/            the vector stand-in serving subset
//   er/               the entity-resolution decisions
// Before `LocalRuntime.open` runs, the service checks that the tree is exactly what the index
// names, byte for byte. Nothing is written; no file content ever reaches an error message.
// ---------------------------------------------------------------------------------------------

/** One indexed file: its path relative to the data root (`/`-separated), size, and SHA-256. */
final case class DataIndexEntry(path: String, size: Long, sha256: String)

/**
 * The parsed `data-index.json` (`scholarchain-data-index-v1`). `files` is sorted by `path` and
 * never names `data-index.json` itself.
 */
final case class DataIndex(runId: String, loadManifestSha256: String, files: Vector[DataIndexEntry])

/**
 * A data root that passed verification: the run ID, the three subtrees (real paths), the SHA-256 of
 * the exact index bytes (`dataIndexSha256`), the verified `loadManifestSha256`, and the file count
 * and total bytes of the indexed files.
 */
final case class VerifiedDataRoot(
    dataRoot: Path,
    runId: String,
    runRoot: Path,
    storeRoot: Path,
    erRoot: Path,
    dataIndexSha256: String,
    loadManifestSha256: String,
    fileCount: Int,
    totalBytes: Long
)

/**
 * The data-index format and its recipes (prep-interfaces section 3). package.sh (shell) and this
 * object must agree byte for byte:
 *
 * {{{
 *   data-index.json = {"schemaVersion":"scholarchain-data-index-v1","runId":"<run-id>",
 *                      "loadManifestSha256":"<64 hex>","files":[{"path":"<p>","size":<n>,
 *                      "sha256":"<64 hex>"},...]}  + "\n"
 * }}}
 * on one line, keys in exactly this order, no whitespace, files sorted by `path` in byte order, one
 * final newline (what `jq -c` prints). Every path segment matches `[A-Za-z0-9._=+@%,-]+`, does not
 * start with `-`, and is not `.` or `..`, so no JSON escaping ever applies.
 *
 * `loadManifestSha256` = SHA-256 (lower-case hex) of the text of one line per indexed file whose
 * path is `run/export/manifests/<name>.json` (a direct child, `<name>` not starting with `.`, as
 * the shell glob `*.json` matches in `run/export/manifests`), sorted by path, each line `<sha256>`
 * + two spaces + `<path>` + `\n`: exactly what `shasum -a 256` prints for those files, given as
 * data-root-relative paths, when run in the data root.
 *
 * `dataIndexSha256` = SHA-256 of the exact bytes of `data-index.json`.
 */
object DataIndex:
  val FileName: String      = "data-index.json"
  val SchemaVersion: String = "scholarchain-data-index-v1"

  val RunDir: String               = "run"
  val StoreDir: String             = "store"
  val ErDir: String                = "er"
  val TopDirs: Vector[String]      = Vector(RunDir, StoreDir, ErDir)
  val LoadManifestDir: String      = "run/export/manifests/"
  val RunManifestPath: String      = s"$RunDir/${LocalErDecisions.RunManifestFile}"
  val MaxPathLength: Int           = 1024
  val Keys: Vector[String]         = Vector("schemaVersion", "runId", "loadManifestSha256", "files")
  val EntryKeys: Vector[String]    = Vector("path", "size", "sha256")
  private val MaxExactSize: Double = 9007199254740992.0 // 2^53: every smaller whole double is exact

  private val Hex64 = "^[0-9a-f]{64}$".r

  /** The characters package.sh allows in a path segment (prep-interfaces section 3, addendum). */
  private val SegmentPattern = "^[A-Za-z0-9._=+@%,-]+$".r

  def isSha256Hex(s: String): Boolean = s != null && Hex64.matches(s)

  /** Lower-case hex SHA-256 of `bytes`. */
  def sha256Hex(bytes: Array[Byte]): String =
    java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

  /**
   * A printable, bounded rendering of an untrusted string for an error message: at most 200
   * characters, every character outside printable ASCII as `\\uXXXX`.
   */
  def shown(s: String): String =
    s.take(200).flatMap(c => if c >= ' ' && c <= '~' then c.toString else f"\\u${c.toInt}%04x") +
      (if s.length > 200 then "..." else "")

  /** Why `p` is not a safe indexed path, or `None` when it is. */
  def pathError(p: String): Option[String] =
    lazy val segs = p.split("/", -1).toVector
    if p.isEmpty then Some("the path is empty")
    else if p.length > MaxPathLength then Some(s"the path is longer than $MaxPathLength characters")
    else if p.contains('\\') then Some("the path contains a backslash")
    else if p.exists(c => c < ' ' || c > '~') then
      Some("the path contains a character outside printable ASCII")
    else if p.contains('"') then Some("the path contains a double quote")
    else if p.startsWith("/") then Some("the path is absolute")
    else if segs.exists(_.isEmpty) then Some("the path has an empty segment")
    else if segs.exists(s => s == "." || s == "..") then Some("the path has a '.' or '..' segment")
    else if segs.exists(_.startsWith("-")) then Some("a path segment starts with '-'")
    else if !segs.forall(SegmentPattern.matches) then
      Some("a path segment has a character outside [A-Za-z0-9._=+@%,-]")
    else if p == FileName then Some(s"the path names $FileName itself")
    else if segs.size < 2 || !TopDirs.contains(segs.head) then
      Some(s"the path is outside the data layout (${TopDirs.map(_ + "/").mkString(", ")})")
    else None

  /** Whether `p` is a load manifest the recipe covers (a non-dot `*.json` child of the dir). */
  def isLoadManifest(p: String): Boolean =
    p.startsWith(LoadManifestDir) && {
      val n = p.drop(LoadManifestDir.length)
      !n.contains('/') && !n.startsWith(".") && n.endsWith(".json")
    }

  /** The `shasum -a 256` text the load-manifest recipe hashes. */
  def loadManifestText(files: Seq[DataIndexEntry]): String =
    files
      .filter(f => isLoadManifest(f.path))
      .sortBy(_.path)
      .map(f => s"${f.sha256}  ${f.path}\n")
      .mkString

  /** `loadManifestSha256` of the indexed files (their indexed SHA-256 values). */
  def loadManifestSha256(files: Seq[DataIndexEntry]): String =
    sha256Hex(loadManifestText(files).getBytes(StandardCharsets.UTF_8))

  /**
   * The canonical text of `ix`. Valid only for values that [[parse]] accepts (safe paths, hex
   * hashes, a valid run ID): no escaping is applied.
   */
  def render(ix: DataIndex): String =
    val files = ix.files
      .map(f => s"""{"path":"${f.path}","size":${f.size},"sha256":"${f.sha256}"}""")
      .mkString(",")
    s"""{"schemaVersion":"$SchemaVersion","runId":"${ix.runId}",""" +
      s""""loadManifestSha256":"${ix.loadManifestSha256}","files":[$files]}""" + "\n"

  private def refuse[A](path: String, f: DataIndexFault, d: String): Either[StorageError, A] =
    Left(StorageError.DataIndexRefused(path, f, d))

  private def schema[A](d: String): Either[StorageError, A] =
    refuse(FileName, DataIndexFault.BadSchema, d)

  private def str(v: ujson.Value): Option[String] = v.strOpt

  private def entry(i: Int, v: ujson.Value): Either[StorageError, DataIndexEntry] =
    for
      o <- v.objOpt.toRight(
        StorageError.DataIndexRefused(
          FileName,
          DataIndexFault.BadSchema,
          s"files[$i] is not an object"
        )
      )
      _ <- Either.cond(
        o.keys.toVector == EntryKeys,
        (),
        StorageError.DataIndexRefused(
          FileName,
          DataIndexFault.BadSchema,
          s"files[$i] must have exactly the keys ${EntryKeys.mkString(", ")}, in this order"
        )
      )
      p <- str(o("path")).toRight(
        StorageError.DataIndexRefused(
          FileName,
          DataIndexFault.BadSchema,
          s"files[$i].path is not a string"
        )
      )
      _ <- pathError(p).fold[Either[StorageError, Unit]](Right(()))(r =>
        refuse(shown(p), DataIndexFault.UnsafePath, r)
      )
      size <- o("size").numOpt
        .filter(d => d >= 0 && d < MaxExactSize && d == math.floor(d))
        .map(_.toLong)
        .toRight(
          StorageError
            .DataIndexRefused(p, DataIndexFault.BadSchema, "size is not a whole number of bytes")
        )
      h <- str(o("sha256"))
        .filter(isSha256Hex)
        .toRight(
          StorageError
            .DataIndexRefused(p, DataIndexFault.BadSchema, "sha256 is not 64 lower-case hex")
        )
    yield DataIndexEntry(p, size, h)

  /**
   * Parse the exact bytes of `data-index.json`: strict UTF-8, valid JSON, the v1 schema, safe and
   * strictly sorted paths, and the canonical form ([[render]] gives back the same bytes). Messages
   * name keys and positions, never the file's text.
   */
  def parse(bytes: Array[Byte]): Either[StorageError, DataIndex] =
    val decoder = StandardCharsets.UTF_8
      .newDecoder()
      .onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT)
    for
      text <-
        try Right(decoder.decode(ByteBuffer.wrap(bytes)).toString)
        catch
          case NonFatal(_) =>
            refuse(FileName, DataIndexFault.BadJson, "the index is not valid UTF-8")
      js <-
        try Right(ujson.read(text))
        catch
          case NonFatal(e) =>
            refuse(
              FileName,
              DataIndexFault.BadJson,
              s"the index is not valid JSON (${e.getClass.getSimpleName})"
            )
      o <- js.objOpt.toRight(
        StorageError.DataIndexRefused(
          FileName,
          DataIndexFault.BadSchema,
          "the index is not a JSON object"
        )
      )
      _ <- Either.cond(
        o.keys.toVector == Keys,
        (),
        StorageError.DataIndexRefused(
          FileName,
          DataIndexFault.BadSchema,
          s"the index must have exactly the keys ${Keys.mkString(", ")}, in this order"
        )
      )
      _ <- Either.cond(
        str(o("schemaVersion")).contains(SchemaVersion),
        (),
        StorageError.DataIndexRefused(
          FileName,
          DataIndexFault.BadSchema,
          s"schemaVersion is not $SchemaVersion"
        )
      )
      runId <- str(o("runId"))
        .filter(r => RunId.validate(r).isRight)
        .toRight(
          StorageError
            .DataIndexRefused(FileName, DataIndexFault.BadSchema, "runId is not a valid run ID")
        )
      lms <- str(o("loadManifestSha256"))
        .filter(isSha256Hex)
        .toRight(
          StorageError.DataIndexRefused(
            FileName,
            DataIndexFault.BadSchema,
            "loadManifestSha256 is not 64 lower-case hex"
          )
        )
      arr <- o("files").arrOpt.toRight(
        StorageError.DataIndexRefused(FileName, DataIndexFault.BadSchema, "files is not an array")
      )
      files <- arr.zipWithIndex.foldLeft[Either[StorageError, Vector[DataIndexEntry]]](
        Right(Vector.empty)
      ) { case (acc, (v, i)) =>
        acc.flatMap(fs => entry(i, v).map(fs :+ _))
      }
      _ <- files
        .sliding(2)
        .collectFirst { case Vector(a, b) if a.path.compareTo(b.path) >= 0 => b.path }
        .fold[Either[StorageError, Unit]](Right(()))(p =>
          refuse(
            p,
            DataIndexFault.BadSchema,
            "files are not strictly sorted by path (or a path repeats)"
          )
        )
      ix = DataIndex(runId, lms, files)
      _ <- Either.cond(
        java.util.Arrays.equals(render(ix).getBytes(StandardCharsets.UTF_8), bytes),
        (),
        StorageError.DataIndexRefused(
          FileName,
          DataIndexFault.BadSchema,
          "the index is not in canonical form (one line, no whitespace, one final newline)"
        )
      )
    yield ix

/**
 * Verifies a baked data root against its `data-index.json` (human ruling E1 point 1c). Refuses, as
 * [[StorageError.DataIndexRefused]] naming the failing path and a [[DataIndexFault]]:
 *   - a missing, oversized, non-UTF-8, non-JSON, or non-canonical index, or a bad schema;
 *   - an unsafe indexed path (absolute, `.`/`..` or empty segment, backslash, outside `run/`,
 *     `store/`, `er/`), and any symbolic link or non-regular file on an indexed path (a link is
 *     refused whether it escapes the root or not; the message says which);
 *   - a missing indexed file or a missing `run/`, `store/`, `er/` directory;
 *   - an extra file or link anywhere in the tree (walked without following links; only the
 *     top-level `data-index.json` is exempt);
 *   - a size or SHA-256 mismatch (files are hashed as streams, in 1 MiB reads);
 *   - a `loadManifestSha256` that does not recompute, or an index without a load manifest;
 *   - a `runId` other than the one `run/_run-manifest.json` derives, or than any load manifest's
 *     `provenance.runId`;
 *   - more than `maxFiles` indexed files or `maxTotalBytes` indexed bytes, an index over
 *     `maxIndexBytes`, or a run or load manifest over `maxManifestBytes`.
 *
 * Checks run cheapest first: the index, the bounds, the recipe, the paths and sizes, the tree walk,
 * then the hashes, and last the run IDs (read only from files whose hash has been verified).
 */
final class DataIndexVerifier(
    val maxFiles: Int,
    val maxTotalBytes: Long,
    val maxIndexBytes: Long = DataIndexVerifier.DefaultMaxIndexBytes,
    val maxManifestBytes: Long = DataIndexVerifier.DefaultMaxManifestBytes
):
  import DataIndex.{FileName, shown}
  import DataIndexFault.*

  private def refuse[A](path: String, f: DataIndexFault, d: String): Either[StorageError, A] =
    Left(StorageError.DataIndexRefused(path, f, d))

  private def check(cond: Boolean, path: String, f: DataIndexFault, d: => String) =
    if cond then Right(()) else refuse[Unit](path, f, d)

  private def io[A](path: String, what: String)(f: => A): Either[StorageError, A] =
    try Right(f)
    catch case NonFatal(e) => refuse(path, Io, s"cannot $what (${e.getClass.getSimpleName})")

  private def lstat(p: Path): Option[BasicFileAttributes] =
    try Some(Files.readAttributes(p, classOf[BasicFileAttributes], LinkOption.NOFOLLOW_LINKS))
    catch case _: NoSuchFileException => None

  private def linkNote(root: Path, link: Path): String =
    try
      if link.toRealPath().startsWith(root) then "it resolves inside the data root"
      else "it escapes the data root"
    catch case NonFatal(_) => "it does not resolve"

  def verify(dataRoot: Path): Either[StorageError, VerifiedDataRoot] =
    for
      _ <- Either.cond(
        maxFiles > 0 && maxTotalBytes > 0 && maxIndexBytes > 0 && maxManifestBytes > 0,
        (),
        StorageError.Invalid("the data-index verifier bounds must all be positive")
      )
      root  <- io(".", s"resolve the data root")(dataRoot.toAbsolutePath.normalize.toRealPath())
      _     <- check(Files.isDirectory(root), ".", MissingFile, "the data root is not a directory")
      raw   <- readIndex(root)
      ix    <- DataIndex.parse(raw)
      total <- bounds(ix)
      _     <- check(
        ix.files.exists(f => DataIndex.isLoadManifest(f.path)),
        DataIndex.LoadManifestDir,
        MissingFile,
        s"the index lists no load manifest ${DataIndex.LoadManifestDir}*.json"
      )
      _ <- check(
        DataIndex.loadManifestSha256(ix.files) == ix.loadManifestSha256,
        FileName,
        LoadManifestMismatch,
        s"loadManifestSha256 ${ix.loadManifestSha256} does not recompute from the indexed " +
          s"manifests (${DataIndex.loadManifestSha256(ix.files)})"
      )
      _ <- check(
        ix.files.exists(_.path == DataIndex.RunManifestPath),
        DataIndex.RunManifestPath,
        MissingFile,
        "the index does not list the run manifest"
      )
      dirs <- topDirs(root)
      _    <- entries(root, ix)
      _    <- extras(root, ix.files.iterator.map(_.path).toSet)
      _    <- hashes(root, ix)
      _    <- runIds(root, ix)
    yield VerifiedDataRoot(
      root,
      ix.runId,
      dirs(0),
      dirs(1),
      dirs(2),
      DataIndex.sha256Hex(raw),
      ix.loadManifestSha256,
      ix.files.size,
      total
    )

  private def readIndex(root: Path): Either[StorageError, Array[Byte]] =
    val p = root.resolve(FileName)
    for
      a     <- io(FileName, "stat the index")(lstat(p))
      attrs <- a.toRight(
        StorageError.DataIndexRefused(FileName, MissingFile, "the data root has no index")
      )
      _ <- check(
        !attrs.isSymbolicLink,
        FileName,
        UnsafePath,
        s"the index is a symbolic link (${linkNote(root, p)})"
      )
      _ <- check(attrs.isRegularFile, FileName, UnsafePath, "the index is not a regular file")
      _ <- check(
        attrs.size <= maxIndexBytes,
        FileName,
        OutOfBounds,
        s"the index has ${attrs.size} bytes, more than the bound $maxIndexBytes"
      )
      bytes <- io(FileName, "read the index")(Files.readAllBytes(p))
      _     <- check(
        bytes.length <= maxIndexBytes,
        FileName,
        OutOfBounds,
        "the index grew past its bound"
      )
    yield bytes

  /** The file-count and byte bounds; returns the total indexed bytes. */
  private def bounds(ix: DataIndex): Either[StorageError, Long] =
    for
      _ <- check(
        ix.files.size <= maxFiles,
        FileName,
        OutOfBounds,
        s"the index lists ${ix.files.size} files, more than the bound $maxFiles"
      )
      total <- ix.files.foldLeft[Either[StorageError, Long]](Right(0L))((acc, f) =>
        acc.flatMap(t =>
          if f.size > maxTotalBytes - t then
            refuse(
              f.path,
              OutOfBounds,
              s"the indexed files exceed the bound of $maxTotalBytes bytes"
            )
          else Right(t + f.size)
        )
      )
    yield total

  private def topDirs(root: Path): Either[StorageError, Vector[Path]] =
    DataIndex.TopDirs.foldLeft[Either[StorageError, Vector[Path]]](Right(Vector.empty)) {
      (acc, d) =>
        acc.flatMap { v =>
          val p = root.resolve(d)
          for
            a     <- io(d, s"stat $d")(lstat(p))
            attrs <- a.toRight(
              StorageError.DataIndexRefused(d, MissingFile, s"the data root has no $d/ directory")
            )
            _ <- check(
              !attrs.isSymbolicLink,
              d,
              UnsafePath,
              s"$d is a symbolic link (${linkNote(root, p)})"
            )
            _ <- check(attrs.isDirectory, d, UnsafePath, s"$d is not a directory")
          yield v :+ p
        }
    }

  /**
   * Every indexed path: each component exists, is no link, and the file is regular, of its size.
   */
  private def entries(root: Path, ix: DataIndex): Either[StorageError, Unit] =
    val okDirs = scala.collection.mutable.HashSet.empty[String]
    def one(e: DataIndexEntry): Either[StorageError, Unit] =
      val segs                            = e.path.split('/')
      var out: Either[StorageError, Unit] = Right(())
      var cur                             = root
      var prefix                          = ""
      var i                               = 0
      while out.isRight && i < segs.length do
        val last = i == segs.length - 1
        prefix = if i == 0 then segs(0) else s"$prefix/${segs(i)}"
        cur = cur.resolve(segs(i))
        if last || !okDirs.contains(prefix) then
          out = io(e.path, s"stat $prefix")(lstat(cur)).flatMap[StorageError, Unit] {
            case None =>
              refuse(
                e.path,
                MissingFile,
                if last then "the indexed file does not exist"
                else s"its directory $prefix does not exist"
              )
            case Some(a) if a.isSymbolicLink =>
              refuse(e.path, UnsafePath, s"$prefix is a symbolic link (${linkNote(root, cur)})")
            case Some(a) if !last && !a.isDirectory =>
              refuse(e.path, UnsafePath, s"$prefix is not a directory")
            case Some(_) if !last =>
              okDirs += prefix
              Right(())
            case Some(a) if !a.isRegularFile =>
              refuse(e.path, UnsafePath, "the indexed path is not a regular file")
            case Some(a) if a.size != e.size =>
              refuse(
                e.path,
                SizeMismatch,
                s"the file has ${a.size} bytes; the index says ${e.size}"
              )
            case Some(_) => Right(())
          }
        i += 1
      out
    ix.files.foldLeft[Either[StorageError, Unit]](Right(()))((acc, e) => acc.flatMap(_ => one(e)))

  /** Walk the tree without following links: every file or link must be indexed. */
  private def extras(root: Path, indexed: Set[String]): Either[StorageError, Unit] =
    var found: Option[StorageError] = None
    var seen                        = 0L
    val limit                       = 2L * maxFiles + 64L
    def rel(p: Path): String = root.relativize(p).iterator.asScala.map(_.toString).mkString("/")
    val visitor              = new SimpleFileVisitor[Path]:
      private def counted(p: Path): Boolean =
        seen += 1
        if seen > limit then
          found = Some(
            StorageError.DataIndexRefused(
              shown(rel(p)),
              OutOfBounds,
              s"the data root holds more than $limit entries"
            )
          )
          false
        else true
      override def preVisitDirectory(d: Path, a: BasicFileAttributes): FileVisitResult =
        if counted(d) then FileVisitResult.CONTINUE else FileVisitResult.TERMINATE
      override def visitFile(f: Path, a: BasicFileAttributes): FileVisitResult =
        if !counted(f) then FileVisitResult.TERMINATE
        else
          val r = rel(f)
          if r == FileName || indexed.contains(r) then FileVisitResult.CONTINUE
          else
            found = Some(
              StorageError.DataIndexRefused(
                shown(r),
                ExtraFile,
                if a.isSymbolicLink then "the tree holds a symbolic link the index does not list"
                else "the tree holds a file the index does not list"
              )
            )
            FileVisitResult.TERMINATE
      override def visitFileFailed(f: Path, e: java.io.IOException): FileVisitResult =
        found = Some(
          StorageError.DataIndexRefused(
            shown(rel(f)),
            Io,
            s"cannot visit (${e.getClass.getSimpleName})"
          )
        )
        FileVisitResult.TERMINATE
    for
      _ <- io(".", "walk the data root")(
        Files.walkFileTree(
          root,
          java.util.EnumSet.noneOf(classOf[FileVisitOption]),
          Int.MaxValue,
          visitor
        )
      )
      _ <- found.toLeft(())
    yield ()

  /** Stream-hash every indexed file (1 MiB reads, never a whole file in memory). */
  private def hashes(root: Path, ix: DataIndex): Either[StorageError, Unit] =
    val buf                                                = new Array[Byte](1 << 20)
    def one(e: DataIndexEntry): Either[StorageError, Unit] =
      for
        res <- io(e.path, "hash the file") {
          val md = MessageDigest.getInstance("SHA-256")
          val in = Files.newInputStream(root.resolve(e.path), LinkOption.NOFOLLOW_LINKS)
          var n  = 0L
          try
            var r = in.read(buf)
            while r >= 0 do
              md.update(buf, 0, r)
              n += r
              r = in.read(buf)
          finally in.close()
          (n, java.util.HexFormat.of().formatHex(md.digest()))
        }
        (n, h) = res
        _ <- check(
          n == e.size,
          e.path,
          SizeMismatch,
          s"the file changed while hashing ($n bytes read)"
        )
        _ <- check(h == e.sha256, e.path, Sha256Mismatch, s"sha256 $h; the index says ${e.sha256}")
      yield ()
    ix.files.foldLeft[Either[StorageError, Unit]](Right(()))((acc, e) => acc.flatMap(_ => one(e)))

  private def manifestJson(root: Path, e: DataIndexEntry): Either[StorageError, ujson.Value] =
    for
      _ <- check(
        e.size <= maxManifestBytes,
        e.path,
        OutOfBounds,
        s"the manifest has ${e.size} bytes, more than the bound $maxManifestBytes"
      )
      bytes <- io(e.path, "read the manifest")(Files.readAllBytes(root.resolve(e.path)))
      js    <-
        try Right(ujson.read(bytes))
        catch
          case NonFatal(x) =>
            refuse(
              e.path,
              RunIdMismatch,
              s"the manifest is not valid JSON (${x.getClass.getSimpleName})"
            )
    yield js

  /** The index run ID against `run/_run-manifest.json` and every load manifest. */
  private def runIds(root: Path, ix: DataIndex): Either[StorageError, Unit] =
    val byPath                           = ix.files.iterator.map(f => f.path -> f).toMap
    def found(r: Option[String]): String =
      r.filter(x => RunId.validate(x).isRight).getOrElse("(not a valid run ID)")
    val runManifest =
      for
        js <- manifestJson(root, byPath(DataIndex.RunManifestPath))
        rm <- js.objOpt
          .flatMap(_.get(LocalErDecisions.RunManifestField))
          .toRight(())
          .flatMap(m => Json.decode[RunManifest](ujson.write(m)).left.map(_ => ()))
          .left
          .map(_ =>
            StorageError.DataIndexRefused(
              DataIndex.RunManifestPath,
              RunIdMismatch,
              s"the file has no valid '${LocalErDecisions.RunManifestField}' run manifest"
            )
          )
        derived = RunId.derive(rm)
        _ <- check(
          derived == ix.runId,
          DataIndex.RunManifestPath,
          RunIdMismatch,
          s"the run manifest derives run $derived; the index says ${ix.runId}"
        )
      yield ()
    def load(e: DataIndexEntry): Either[StorageError, Unit] =
      for
        js <- manifestJson(root, e)
        r = js.objOpt
          .flatMap(_.get("provenance"))
          .flatMap(_.objOpt)
          .flatMap(_.get("runId"))
          .flatMap(_.strOpt)
        _ <- check(
          r.contains(ix.runId),
          e.path,
          RunIdMismatch,
          s"the load manifest names run ${found(r)}; the index says ${ix.runId}"
        )
      yield ()
    runManifest.flatMap(_ =>
      ix.files
        .filter(f => DataIndex.isLoadManifest(f.path))
        .foldLeft[Either[StorageError, Unit]](Right(()))((acc, e) => acc.flatMap(_ => load(e)))
    )

object DataIndexVerifier:
  /**
   * The bounds package.sh enforces when it writes the index (Phase 14 addendum to work order 08):
   * at most 200,000 files and 4 GiB. A verifier built for the baked image must allow at least
   * these; the services pass them (or configured values no smaller).
   */
  val PackageMaxFiles: Int       = 200000
  val PackageMaxTotalBytes: Long = 4L << 30

  /** Bound of the index file: 128 MiB (200,000 entries of up to about 600 bytes each). */
  val DefaultMaxIndexBytes: Long = 128L << 20

  /**
   * Bound of one run or load manifest read for its run ID: 16 MiB (the v3 manifests are < 64 KB).
   */
  val DefaultMaxManifestBytes: Long = 16L << 20
