package scholarchain.tests.adversarial

import java.nio.charset.{CharacterCodingException, CodingErrorAction, StandardCharsets}
import java.nio.ByteBuffer
import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*

/**
 * Work order 21 (rulings-10 item 5): every file under the `tests` tree is free of literal Unicode
 * format characters (general category Cf, for example bidi controls and zero-width characters) and
 * of hard-coded blocking-key and feature-set version literals. Tests that need such characters
 * build them from code points; tests that need versions use the published constants.
 */
class TestSourceHygieneSuite extends munit.FunSuite:

  private def isRepoRoot(p: Path): Boolean =
    Files.isRegularFile(p.resolve("build.sbt")) && Files.isDirectory(p.resolve("tests"))

  /** The repository root: the nearest ancestor of the working directory holding `build.sbt`. */
  private lazy val repoRoot: Path =
    Iterator
      .iterate(Paths.get(System.getProperty("user.dir")).toAbsolutePath.normalize)(_.getParent)
      .takeWhile(_ != null)
      .find(isRepoRoot)
      .getOrElse(fail("repository root with build.sbt and tests/ not found"))

  private val skippedDirs = Set("target", ".bsp", ".bloop", ".metals", ".scala-build")

  /** Every regular file under `tests/`, excluding build output directories. */
  private lazy val testFiles: Vector[Path] =
    val root   = repoRoot.resolve("tests")
    val stream = Files.walk(root)
    try
      stream.iterator.asScala
        .filter(Files.isRegularFile(_))
        .filterNot(p => root.relativize(p).iterator.asScala.exists(s => skippedDirs(s.toString)))
        .toVector
        .sortBy(_.toString)
    finally stream.close()

  /** The file decoded as strict UTF-8, or None when it is not valid UTF-8 text. */
  private def utf8(p: Path): Option[String] =
    val decoder = StandardCharsets.UTF_8
      .newDecoder()
      .onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT)
    try Some(decoder.decode(ByteBuffer.wrap(Files.readAllBytes(p))).toString)
    catch case _: CharacterCodingException => None

  private def rel(p: Path): String = repoRoot.relativize(p).toString

  private def str(codePoints: Int*): String =
    codePoints.map(c => new String(Character.toChars(c))).mkString

  /** (1-based line, code point) of every Cf character in `text`. */
  private def formatChars(text: String): Vector[(Int, Int)] =
    for
      (line, n) <- text.linesIterator.zipWithIndex.toVector
      cp        <- line.codePoints().toArray.toVector
      if Character.getType(cp) == Character.FORMAT
    yield (n + 1, cp)

  test("the scan sees this suite and the Unicode suite (guards against an empty walk)") {
    val names = testFiles.map(_.getFileName.toString).toSet
    assert(names.contains("TestSourceHygieneSuite.scala"), testFiles.map(rel))
    assert(names.contains("UnicodeAdversarialSuite.scala"), testFiles.map(rel))
  }

  test("the format-character detector flags bidi, zero-width, and BOM code points (control)") {
    val bad  = Seq(0x202b, 0x202c, 0x202e, 0x2067, 0x2069, 0x200b, 0x200e, 0xfeff)
    val text = "clean line\n" + bad.map(c => s"x${str(c)}y").mkString("\n")
    assertEquals(formatChars(text), bad.zipWithIndex.map((c, i) => (i + 2, c)).toVector)
    // Non-Cf look-alikes: no-break space, ideographic space, combining acute, Hebrew mem.
    assertEquals(formatChars(s"Wei${str(0x00a0, 0x3000, 0x0301, 0x05de)}Wang"), Vector.empty)
  }

  test("B05-12. the strict UTF-8 decoder refuses malformed bytes (control)") {
    val dir                                 = Files.createTempDirectory("scholarchain-adv-utf8")
    def bytes(name: String, bs: Int*): Path =
      Files.write(dir.resolve(name), bs.map(_.toByte).toArray)
    // a truncated two-byte sequence, an overlong slash, an encoded surrogate, and a Latin-1 'e'
    val bad = Vector(
      bytes("truncated.scala", 0x61, 0xc3, 0x28),
      bytes("overlong.scala", 0xc0, 0xaf),
      bytes("surrogate.scala", 0xed, 0xa0, 0x80),
      bytes("latin1.scala", 0x63, 0x61, 0x66, 0xe9)
    )
    assertEquals(bad.map(utf8), Vector.fill(4)(None))
    assertEquals(utf8(bytes("good.scala", 0x63, 0x61, 0x66, 0xc3, 0xa9)), Some("caf" + str(0xe9)))
  }

  test("B05-12. every file under tests/ is valid UTF-8 (a file that is not fails, never skipped)") {
    val bad = testFiles.filter(p => utf8(p).isEmpty).map(rel)
    assert(bad.isEmpty, s"files under tests/ that are not valid UTF-8:\n${bad.mkString("\n")}")
  }

  test("no file under tests/ contains a literal Unicode format character (category Cf)") {
    val hits = for
      p       <- testFiles
      text    <- utf8(p).toVector
      (n, cp) <- formatChars(text)
    yield f"${rel(p)}:$n: U+$cp%04X"
    assert(hits.isEmpty, s"literal format characters found:\n${hits.mkString("\n")}")
  }

  test("no file under tests/ hard-codes a blocking-key or feature-set version literal") {
    // Built by concatenation so this suite does not contain the literals it forbids.
    val forbidden = Seq("rbk", "wbk", "rft", "wft").map(_ + "-v1")
    val hits      = for
      p         <- testFiles
      text      <- utf8(p).toVector
      (line, n) <- text.linesIterator.zipWithIndex.toVector
      lit       <- forbidden
      if line.contains(lit)
    yield s"${rel(p)}:${n + 1}: $lit"
    assert(
      hits.isEmpty,
      s"version literals found (use the published constants):\n${hits.mkString("\n")}"
    )
  }

  test("no file under tests/ hard-codes a superseded hadoop record-format version literal") {
    // Work order 23: the hadoop pipeline moved to v2 record formats (work-order-22 report). Built by
    // concatenation so this suite does not contain the literals it forbids.
    val forbidden = Seq("pair-observation", "source-envelope").map(_ + "-v1")
    val hits      = for
      p         <- testFiles
      text      <- utf8(p).toVector
      (line, n) <- text.linesIterator.zipWithIndex.toVector
      lit       <- forbidden
      if line.contains(lit)
    yield s"${rel(p)}:${n + 1}: $lit"
    assert(
      hits.isEmpty,
      s"superseded record-format literals found:\n${hits.mkString("\n")}"
    )
  }
