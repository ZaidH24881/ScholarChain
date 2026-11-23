package scholarchain.storage

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scholarchain.storage.local.{DataIndex, DataIndexEntry, DataIndexVerifier}

/**
 * The baked data-index verifier (Phase 14, work order 08; prep-interfaces sections 3 and 5) on a
 * tiny data root written to a temporary directory. The golden test pins the exact bytes of the
 * index and the two recipe values, computed independently with `shasum -a 256` and `jq -c`, so
 * `scripts/package.sh` can be checked against the same values.
 */
class DataIndexVerifierSuite extends munit.FunSuite:

  private val dir = FunFixture[Path](
    _ => Files.createTempDirectory("scholarchain-data-index-test"),
    p =>
      val s = Files.walk(p)
      try s.iterator.asScala.toVector.reverse.foreach(Files.deleteIfExists)
      finally s.close()
  )

  // ---- the golden data root (fixed bytes) ----------------------------------------------------

  private val GoldenRunId = "run-6394382d0df697dbc0d0884225a702c1"
  private val OtherRunId  = "run-" + "0" * 32

  private def loadManifest(target: String, runId: String = GoldenRunId): String =
    s"""{"target":"$target","provenance":{"runId":"$runId"}}""" + "\n"

  /** Path to exact UTF-8 text. `_run-manifest.json` is `Fixtures.runManifest`, spelled out. */
  private val goldenFiles: Vector[(String, String)] = Vector(
    "er/_decision-manifest.json"               -> "{\"decisions\":1}\n",
    "er/researcher-decisions/part-00000.jsonl" -> "{}\n",
    "run/_run-manifest.json"                   ->
      ("""{"manifest":{"schemaVersion":"run-manifest-v1","jobName":"spark-graph",""" +
        """"codeVersion":"abc123","configVersion":1,"inputs":["in"],"parameters":{},""" +
        """"nonce":"nonce-1"}}""" + "\n"),
    "run/export/manifests/.neptune.json.crc"             -> "crc\n",
    "run/export/manifests/dynamodb.json"                 -> loadManifest("DYNAMODB"),
    "run/export/manifests/neptune.json"                  -> loadManifest("NEPTUNE"),
    "run/export/manifests/s3-vectors.json"               -> loadManifest("S3_VECTORS"),
    "run/export/neptune/nodes/researcher/_SUCCESS"       -> "",
    "run/export/neptune/nodes/researcher/part-00000.csv" -> "~id,name\nr1,Ada\n",
    "store/STANDIN.txt"                                  -> "standin\n"
  )

  /** `shasum -a 256` of each golden file (computed outside the JVM). */
  private val goldenSha: Map[String, String] = Map(
    "er/_decision-manifest.json" -> "1eefc427befa004e6a864ce36e856ad86838a12b85bad6ced2193abd462993bc",
    "er/researcher-decisions/part-00000.jsonl" ->
      "ca3d163bab055381827226140568f3bef7eaac187cebd76878e0b63e9e442356",
    "run/_run-manifest.json" -> "287fa6299d62eb9b41d4dbd6fd118a3ab0f9456bd50aeaabc5f5971b368c3473",
    "run/export/manifests/.neptune.json.crc" ->
      "4a3a77c155901bcfea2cd78b92435873d5f7b3b8359e67ad8285dfabfc88119d",
    "run/export/manifests/dynamodb.json" ->
      "34045356115aeb440b60b9c0c5d2a5953500fb99c6cd1a3dbb730a14f49c2d8f",
    "run/export/manifests/neptune.json" ->
      "beae28f35d6b529a0da3c53de2e4b9a552a53d80515ded893534fef4aaaec7a3",
    "run/export/manifests/s3-vectors.json" ->
      "9494fa5c228d1bd16cf3c65438142775fb69342b46459e0ed0bc339af3bbd162",
    "run/export/neptune/nodes/researcher/_SUCCESS" ->
      "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
    "run/export/neptune/nodes/researcher/part-00000.csv" ->
      "78d10d88098a0edb888ed62d0a18bd780620b8d73f40cf553bada07993adff5a",
    "store/STANDIN.txt" -> "65019116c933294c351a8cd3c4546a26af2f93212bf717e5667033dfdb16936d"
  )

  /** The text the load-manifest recipe hashes (`shasum -a 256` of the three manifests). */
  private val GoldenLoadManifestText: String =
    "34045356115aeb440b60b9c0c5d2a5953500fb99c6cd1a3dbb730a14f49c2d8f  run/export/manifests/dynamodb.json\n" +
      "beae28f35d6b529a0da3c53de2e4b9a552a53d80515ded893534fef4aaaec7a3  run/export/manifests/neptune.json\n" +
      "9494fa5c228d1bd16cf3c65438142775fb69342b46459e0ed0bc339af3bbd162  run/export/manifests/s3-vectors.json\n"

  private val GoldenLoadManifestSha256 =
    "397dd5395544df901f44456c729a6324c893d0c3fb8ededeffa33149f6de6d02"

  /** The golden `data-index.json`, byte for byte (also what `jq -c .` prints for it). */
  private val GoldenIndex: String =
    """{"schemaVersion":"scholarchain-data-index-v1","runId":"run-6394382d0df697dbc0d0884225a702c1",""" +
      """"loadManifestSha256":"397dd5395544df901f44456c729a6324c893d0c3fb8ededeffa33149f6de6d02",""" +
      """"files":[""" +
      """{"path":"er/_decision-manifest.json","size":16,"sha256":"1eefc427befa004e6a864ce36e856ad86838a12b85bad6ced2193abd462993bc"},""" +
      """{"path":"er/researcher-decisions/part-00000.jsonl","size":3,"sha256":"ca3d163bab055381827226140568f3bef7eaac187cebd76878e0b63e9e442356"},""" +
      """{"path":"run/_run-manifest.json","size":164,"sha256":"287fa6299d62eb9b41d4dbd6fd118a3ab0f9456bd50aeaabc5f5971b368c3473"},""" +
      """{"path":"run/export/manifests/.neptune.json.crc","size":4,"sha256":"4a3a77c155901bcfea2cd78b92435873d5f7b3b8359e67ad8285dfabfc88119d"},""" +
      """{"path":"run/export/manifests/dynamodb.json","size":84,"sha256":"34045356115aeb440b60b9c0c5d2a5953500fb99c6cd1a3dbb730a14f49c2d8f"},""" +
      """{"path":"run/export/manifests/neptune.json","size":83,"sha256":"beae28f35d6b529a0da3c53de2e4b9a552a53d80515ded893534fef4aaaec7a3"},""" +
      """{"path":"run/export/manifests/s3-vectors.json","size":86,"sha256":"9494fa5c228d1bd16cf3c65438142775fb69342b46459e0ed0bc339af3bbd162"},""" +
      """{"path":"run/export/neptune/nodes/researcher/_SUCCESS","size":0,"sha256":"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"},""" +
      """{"path":"run/export/neptune/nodes/researcher/part-00000.csv","size":16,"sha256":"78d10d88098a0edb888ed62d0a18bd780620b8d73f40cf553bada07993adff5a"},""" +
      """{"path":"store/STANDIN.txt","size":8,"sha256":"65019116c933294c351a8cd3c4546a26af2f93212bf717e5667033dfdb16936d"}""" +
      "]}\n"

  private val GoldenDataIndexSha256 =
    "0f5938c1e1060f7ceb0b481bd2ff726d3aa16c027fd8c5bc7161081e725eac8b"

  // ---- helpers -------------------------------------------------------------------------------

  /** The bounds package.sh enforces (at least 200,000 files and 4 GiB). */
  private val verifier =
    DataIndexVerifier(DataIndexVerifier.PackageMaxFiles, DataIndexVerifier.PackageMaxTotalBytes)

  private def write(root: Path, rel: String, text: String): Unit =
    val p = root.resolve(rel)
    Files.createDirectories(p.getParent)
    Files.write(p, text.getBytes(StandardCharsets.UTF_8))

  private def golden(root: Path): Path =
    val d = root.resolve("data")
    goldenFiles.foreach((p, t) => write(d, p, t))
    write(d, DataIndex.FileName, GoldenIndex)
    d

  /**
   * Rewrite the index of `d` from its current files (the production recipe), as package.sh does.
   */
  private def reindex(d: Path, runId: String = GoldenRunId, lms: Option[String] = None): Unit =
    val s     = Files.walk(d)
    val files =
      try
        s.iterator.asScala
          .filter(p => Files.isRegularFile(p) && p != d.resolve(DataIndex.FileName))
          .map { p =>
            val rel = d.relativize(p).iterator.asScala.map(_.toString).mkString("/")
            DataIndexEntry(rel, Files.size(p), DataIndex.sha256Hex(Files.readAllBytes(p)))
          }
          .toVector
          .sortBy(_.path)
      finally s.close()
    val ix = DataIndex(runId, lms.getOrElse(DataIndex.loadManifestSha256(files)), files)
    write(d, DataIndex.FileName, DataIndex.render(ix))

  /** An index text with raw path strings (for unsafe paths that `render` would never produce). */
  private def rawIndex(paths: Vector[String]): String =
    val fs = paths.map(p => s"""{"path":"$p","size":1,"sha256":"${"a" * 64}"}""").mkString(",")
    s"""{"schemaVersion":"scholarchain-data-index-v1","runId":"$GoldenRunId",""" +
      s""""loadManifestSha256":"${"b" * 64}","files":[$fs]}""" + "\n"

  private def refused(
      e: Either[StorageError, ?],
      fault: DataIndexFault,
      path: String
  ): StorageError.DataIndexRefused =
    e match
      case Left(r: StorageError.DataIndexRefused) =>
        assertEquals(r.fault, fault, r.message)
        assertEquals(r.path, path, r.message)
        r
      case other => fail(s"expected $fault at $path, got $other")

  // ---- golden --------------------------------------------------------------------------------

  dir.test("the golden data root passes and pins the recipe values") { root =>
    val d = golden(root)
    val v = verifier.verify(d).fold(e => fail(e.message), identity)
    assertEquals(v.runId, GoldenRunId)
    assertEquals(v.loadManifestSha256, GoldenLoadManifestSha256)
    assertEquals(v.dataIndexSha256, GoldenDataIndexSha256)
    assertEquals(v.fileCount, 10)
    assertEquals(v.totalBytes, 464L)
    assertEquals(v.runRoot, d.toRealPath().resolve("run"))
    assertEquals(v.storeRoot, d.toRealPath().resolve("store"))
    assertEquals(v.erRoot, d.toRealPath().resolve("er"))
  }

  test("the recipes reproduce the golden bytes computed with shasum and jq") {
    goldenFiles.foreach((p, t) =>
      assertEquals(DataIndex.sha256Hex(t.getBytes(StandardCharsets.UTF_8)), goldenSha(p), p)
    )
    val entries = goldenFiles.map((p, t) =>
      DataIndexEntry(p, t.getBytes(StandardCharsets.UTF_8).length.toLong, goldenSha(p))
    )
    // the dot file next to the manifests is not matched by the shell glob, so not by the recipe
    assertEquals(DataIndex.loadManifestText(entries), GoldenLoadManifestText)
    assertEquals(DataIndex.loadManifestSha256(entries), GoldenLoadManifestSha256)
    assertEquals(
      DataIndex.sha256Hex(GoldenLoadManifestText.getBytes(StandardCharsets.UTF_8)),
      GoldenLoadManifestSha256
    )
    val ix = DataIndex(GoldenRunId, GoldenLoadManifestSha256, entries)
    assertEquals(DataIndex.render(ix), GoldenIndex)
    assertEquals(DataIndex.parse(GoldenIndex.getBytes(StandardCharsets.UTF_8)), Right(ix))
    assertEquals(
      DataIndex.sha256Hex(GoldenIndex.getBytes(StandardCharsets.UTF_8)),
      GoldenDataIndexSha256
    )
  }

  // ---- the package.sh golden (work order 08 round 2; work-order-12-report.md, golden cross-check)

  /**
   * The exact tree `scripts/package.sh --data-index-only` staged for the golden inputs: the golden
   * files without the dot file `run/export/manifests/.neptune.json.crc` (package.sh bakes only
   * non-dot `*.json` there; prep-interfaces section 2, Option A), plus five `{}` files.
   */
  private val packageFiles: Vector[(String, String)] =
    goldenFiles.filterNot(_._1 == "run/export/manifests/.neptune.json.crc") ++ Vector(
      "run/_run-summary.json"                      -> "{}\n",
      "run/export/load/dynamodb/part-00000.json"   -> "{}\n",
      "run/export/load/s3-vectors/part-00000.json" -> "{}\n",
      "store/kv/item.json"                         -> "{}\n",
      "store/vectors/v.json"                       -> "{}\n"
    )

  private val EmptyObjectSha = "ca3d163bab055381827226140568f3bef7eaac187cebd76878e0b63e9e442356"

  /** The 2000-byte `data-index.json` package.sh wrote, byte for byte. */
  private val PackageIndex: String =
    """{"schemaVersion":"scholarchain-data-index-v1","runId":"run-6394382d0df697dbc0d0884225a702c1",""" +
      """"loadManifestSha256":"397dd5395544df901f44456c729a6324c893d0c3fb8ededeffa33149f6de6d02",""" +
      """"files":[""" +
      """{"path":"er/_decision-manifest.json","size":16,"sha256":"1eefc427befa004e6a864ce36e856ad86838a12b85bad6ced2193abd462993bc"},""" +
      s"""{"path":"er/researcher-decisions/part-00000.jsonl","size":3,"sha256":"$EmptyObjectSha"},""" +
      """{"path":"run/_run-manifest.json","size":164,"sha256":"287fa6299d62eb9b41d4dbd6fd118a3ab0f9456bd50aeaabc5f5971b368c3473"},""" +
      s"""{"path":"run/_run-summary.json","size":3,"sha256":"$EmptyObjectSha"},""" +
      s"""{"path":"run/export/load/dynamodb/part-00000.json","size":3,"sha256":"$EmptyObjectSha"},""" +
      s"""{"path":"run/export/load/s3-vectors/part-00000.json","size":3,"sha256":"$EmptyObjectSha"},""" +
      """{"path":"run/export/manifests/dynamodb.json","size":84,"sha256":"34045356115aeb440b60b9c0c5d2a5953500fb99c6cd1a3dbb730a14f49c2d8f"},""" +
      """{"path":"run/export/manifests/neptune.json","size":83,"sha256":"beae28f35d6b529a0da3c53de2e4b9a552a53d80515ded893534fef4aaaec7a3"},""" +
      """{"path":"run/export/manifests/s3-vectors.json","size":86,"sha256":"9494fa5c228d1bd16cf3c65438142775fb69342b46459e0ed0bc339af3bbd162"},""" +
      """{"path":"run/export/neptune/nodes/researcher/_SUCCESS","size":0,"sha256":"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"},""" +
      """{"path":"run/export/neptune/nodes/researcher/part-00000.csv","size":16,"sha256":"78d10d88098a0edb888ed62d0a18bd780620b8d73f40cf553bada07993adff5a"},""" +
      """{"path":"store/STANDIN.txt","size":8,"sha256":"65019116c933294c351a8cd3c4546a26af2f93212bf717e5667033dfdb16936d"},""" +
      s"""{"path":"store/kv/item.json","size":3,"sha256":"$EmptyObjectSha"},""" +
      s"""{"path":"store/vectors/v.json","size":3,"sha256":"$EmptyObjectSha"}""" +
      "]}\n"

  private val PackageDataIndexSha256 =
    "e53e6ecf5cfb254b610416c04449ccd8bf969d939e43647373806fd240b92811"

  dir.test("the exact package.sh-produced tree and index pass with package.sh's values") { root =>
    assertEquals(PackageIndex.getBytes(StandardCharsets.UTF_8).length, 2000)
    val d = root.resolve("package-data")
    packageFiles.foreach((p, t) => write(d, p, t))
    write(d, DataIndex.FileName, PackageIndex)
    val v = verifier.verify(d).fold(e => fail(e.message), identity)
    assertEquals(v.runId, GoldenRunId)
    assertEquals(v.loadManifestSha256, GoldenLoadManifestSha256)
    assertEquals(v.dataIndexSha256, PackageDataIndexSha256)
    assertEquals(v.fileCount, 14)
    assertEquals(v.totalBytes, 475L)
    // and the Scala render of the same entries is the package.sh text, byte for byte
    val ix = DataIndex.parse(PackageIndex.getBytes(StandardCharsets.UTF_8))
    assertEquals(ix.map(DataIndex.render), Right(PackageIndex))
    assertEquals(
      ix.map(i => DataIndex.loadManifestSha256(i.files)),
      Right(GoldenLoadManifestSha256)
    )
  }

  // ---- the index itself ----------------------------------------------------------------------

  dir.test("a missing index is refused") { root =>
    val d = golden(root)
    Files.delete(d.resolve(DataIndex.FileName))
    refused(verifier.verify(d), DataIndexFault.MissingFile, DataIndex.FileName)
  }

  dir.test("an index that is not JSON or not UTF-8 is refused without echoing its content") {
    root =>
      val d = golden(root)
      write(d, DataIndex.FileName, "secret-token-xyz\n")
      val r = refused(verifier.verify(d), DataIndexFault.BadJson, DataIndex.FileName)
      assert(!r.message.contains("secret-token"), r.message)
      Files.write(d.resolve(DataIndex.FileName), Array[Byte](0x7b, 0xff.toByte, 0x7d, 0x0a))
      refused(verifier.verify(d), DataIndexFault.BadJson, DataIndex.FileName)
  }

  dir.test("a wrong schema version, key order, extra key, or non-canonical text is refused") {
    root =>
      val d                       = golden(root)
      def bad(text: String): Unit =
        write(d, DataIndex.FileName, text)
        refused(verifier.verify(d), DataIndexFault.BadSchema, DataIndex.FileName)
      bad(GoldenIndex.replace("scholarchain-data-index-v1", "scholarchain-data-index-v2"))
      bad(
        GoldenIndex.replace(
          s"""{"schemaVersion":"scholarchain-data-index-v1","runId":"$GoldenRunId",""",
          s"""{"runId":"$GoldenRunId","schemaVersion":"scholarchain-data-index-v1","""
        )
      )
      bad(GoldenIndex.replace("\"files\":[", "\"extra\":1,\"files\":["))
      bad(GoldenIndex.stripSuffix("\n"))
      bad(GoldenIndex + "\n")
      bad(GoldenIndex.replace(",\"files\"", ", \"files\""))
      bad(GoldenIndex.replace("\"size\":16,", "\"size\":16.0,"))
      bad(GoldenIndex.replace("\"runId\":\"run-6394", "\"runId\":\"RUN-6394"))
  }

  dir.test("files out of order or repeated are refused") { root =>
    val d = golden(root)
    // swap the first two entries
    val swapped = GoldenIndex.replace(
      """{"path":"er/_decision-manifest.json","size":16,"sha256":"1eefc427befa004e6a864ce36e856ad86838a12b85bad6ced2193abd462993bc"},{"path":"er/researcher-decisions/part-00000.jsonl","size":3,"sha256":"ca3d163bab055381827226140568f3bef7eaac187cebd76878e0b63e9e442356"}""",
      """{"path":"er/researcher-decisions/part-00000.jsonl","size":3,"sha256":"ca3d163bab055381827226140568f3bef7eaac187cebd76878e0b63e9e442356"},{"path":"er/_decision-manifest.json","size":16,"sha256":"1eefc427befa004e6a864ce36e856ad86838a12b85bad6ced2193abd462993bc"}"""
    )
    assert(swapped != GoldenIndex)
    write(d, DataIndex.FileName, swapped)
    refused(verifier.verify(d), DataIndexFault.BadSchema, "er/_decision-manifest.json")
  }

  // ---- unsafe paths --------------------------------------------------------------------------

  dir.test("absolute, dot, backslash, empty-segment, and out-of-layout paths are refused") { root =>
    val d                                        = golden(root)
    def unsafe(raw: String, shown: String): Unit =
      write(d, DataIndex.FileName, rawIndex(Vector(raw)))
      val r = refused(verifier.verify(d), DataIndexFault.UnsafePath, shown)
      assert(r.detail.startsWith("the path") || r.detail.startsWith("a path segment"), r.detail)
    unsafe("/etc/passwd", "/etc/passwd")
    unsafe("run/../../etc/passwd", "run/../../etc/passwd")
    unsafe("run/./x", "run/./x")
    unsafe("run/export\\\\x", "run/export\\x")
    unsafe("run//x", "run//x")
    unsafe("other/x", "other/x")
    unsafe("run", "run")
    unsafe("data-index.json", "data-index.json")
    unsafe("run/x\\u0007y", "run/x\\u0007y")
    unsafe("run/a b", "run/a b")
    unsafe("run/-rf", "run/-rf")
    unsafe("run/x;y", "run/x;y")
    unsafe("run/caf\\u00e9", "run/caf\\u00e9")
  }

  dir.test("a symbolic link escaping the root is refused, for a file and for a directory") { root =>
    val d       = golden(root)
    val outside = root.resolve("outside")
    write(outside, "STANDIN.txt", "standin\n")
    Files.delete(d.resolve("store/STANDIN.txt"))
    Files.createSymbolicLink(d.resolve("store/STANDIN.txt"), outside.resolve("STANDIN.txt"))
    val r = refused(verifier.verify(d), DataIndexFault.UnsafePath, "store/STANDIN.txt")
    assert(r.detail.contains("escapes the data root"), r.detail)

    val d2    = golden(root.resolve("second"))
    val nodes = d2.resolve("run/export/neptune/nodes")
    Files.move(nodes, outside.resolve("nodes"))
    Files.createSymbolicLink(nodes, outside.resolve("nodes"))
    val r2 = refused(
      verifier.verify(d2),
      DataIndexFault.UnsafePath,
      "run/export/neptune/nodes/researcher/_SUCCESS"
    )
    assert(r2.detail.contains("run/export/neptune/nodes is a symbolic link"), r2.detail)
  }

  dir.test("a symbolic link inside the root is refused too") { root =>
    val d = golden(root)
    Files.move(d.resolve("store/STANDIN.txt"), d.resolve("er/STANDIN.txt"))
    Files.createSymbolicLink(d.resolve("store/STANDIN.txt"), d.resolve("er/STANDIN.txt"))
    val r = refused(verifier.verify(d), DataIndexFault.UnsafePath, "store/STANDIN.txt")
    assert(r.detail.contains("inside the data root"), r.detail)
  }

  // ---- missing and extra files ---------------------------------------------------------------

  dir.test("a missing indexed file or a missing top directory is refused") { root =>
    val d = golden(root)
    Files.delete(d.resolve("er/researcher-decisions/part-00000.jsonl"))
    refused(
      verifier.verify(d),
      DataIndexFault.MissingFile,
      "er/researcher-decisions/part-00000.jsonl"
    )

    val d2 = golden(root.resolve("second"))
    Files.delete(d2.resolve("store/STANDIN.txt"))
    Files.delete(d2.resolve("store"))
    reindex(d2)
    refused(verifier.verify(d2), DataIndexFault.MissingFile, "store")
  }

  dir.test("an index without the run manifest or without a load manifest is refused") { root =>
    val d = golden(root)
    Files.delete(d.resolve("run/_run-manifest.json"))
    reindex(d)
    refused(verifier.verify(d), DataIndexFault.MissingFile, DataIndex.RunManifestPath)

    val d2 = golden(root.resolve("second"))
    Seq("dynamodb", "neptune", "s3-vectors").foreach(n =>
      Files.delete(d2.resolve(s"run/export/manifests/$n.json"))
    )
    reindex(d2)
    refused(verifier.verify(d2), DataIndexFault.MissingFile, DataIndex.LoadManifestDir)
  }

  dir.test("an extra file, link, or nested data-index.json is refused") { root =>
    val d = golden(root)
    write(d, "store/extra.txt", "x")
    refused(verifier.verify(d), DataIndexFault.ExtraFile, "store/extra.txt")

    val d2 = golden(root.resolve("second"))
    Files.createSymbolicLink(d2.resolve("er/link"), d2.resolve("store"))
    val r = refused(verifier.verify(d2), DataIndexFault.ExtraFile, "er/link")
    assert(r.detail.contains("symbolic link"), r.detail)

    val d3 = golden(root.resolve("third"))
    write(d3, "run/data-index.json", GoldenIndex)
    refused(verifier.verify(d3), DataIndexFault.ExtraFile, "run/data-index.json")

    val d4 = golden(root.resolve("fourth"))
    write(d4, "stray.txt", "x")
    refused(verifier.verify(d4), DataIndexFault.ExtraFile, "stray.txt")
  }

  // ---- sizes and hashes ----------------------------------------------------------------------

  dir.test("a size mismatch is refused") { root =>
    val d = golden(root)
    write(d, "run/export/neptune/nodes/researcher/part-00000.csv", "~id,name\nr1,Adam\n")
    refused(
      verifier.verify(d),
      DataIndexFault.SizeMismatch,
      "run/export/neptune/nodes/researcher/part-00000.csv"
    )
  }

  dir.test("a sha256 mismatch of the same size is refused without echoing content") { root =>
    val d = golden(root)
    write(d, "run/export/neptune/nodes/researcher/part-00000.csv", "~id,name\nr1,Bob\n")
    val r = refused(
      verifier.verify(d),
      DataIndexFault.Sha256Mismatch,
      "run/export/neptune/nodes/researcher/part-00000.csv"
    )
    assert(!r.message.contains("Bob") && !r.message.contains("Ada"), r.message)
  }

  // ---- recipe and run ID ---------------------------------------------------------------------

  dir.test("a loadManifestSha256 that does not recompute is refused") { root =>
    val d = golden(root)
    write(d, DataIndex.FileName, GoldenIndex.replace(GoldenLoadManifestSha256, "0" * 64))
    refused(verifier.verify(d), DataIndexFault.LoadManifestMismatch, DataIndex.FileName)

    // a changed manifest with its per-file entry updated but the pinned value kept
    val d2 = golden(root.resolve("second"))
    write(d2, "run/export/manifests/dynamodb.json", loadManifest("DYNAMODB_X"))
    reindex(d2, lms = Some(GoldenLoadManifestSha256))
    refused(verifier.verify(d2), DataIndexFault.LoadManifestMismatch, DataIndex.FileName)
  }

  dir.test("a runId that differs from the run manifest or a load manifest is refused") { root =>
    val d = golden(root)
    reindex(d, runId = OtherRunId)
    val r = refused(verifier.verify(d), DataIndexFault.RunIdMismatch, DataIndex.RunManifestPath)
    assert(r.detail.contains(GoldenRunId) && r.detail.contains(OtherRunId), r.detail)

    val d2 = golden(root.resolve("second"))
    write(d2, "run/export/manifests/neptune.json", loadManifest("NEPTUNE", OtherRunId))
    reindex(d2)
    refused(verifier.verify(d2), DataIndexFault.RunIdMismatch, "run/export/manifests/neptune.json")

    val d3 = golden(root.resolve("third"))
    write(d3, "run/export/manifests/s3-vectors.json", "{\"provenance\":{}}\n")
    reindex(d3)
    val r3 =
      refused(
        verifier.verify(d3),
        DataIndexFault.RunIdMismatch,
        "run/export/manifests/s3-vectors.json"
      )
    assert(r3.detail.contains("not a valid run ID"), r3.detail)
  }

  // ---- bounds --------------------------------------------------------------------------------

  dir.test("file-count, byte, index-size, and manifest-size bounds are enforced") { root =>
    val d = golden(root)
    refused(
      DataIndexVerifier(9, 1L << 20).verify(d),
      DataIndexFault.OutOfBounds,
      DataIndex.FileName
    )
    assert(DataIndexVerifier(10, 464L).verify(d).isRight)
    refused(DataIndexVerifier(10, 463L).verify(d), DataIndexFault.OutOfBounds, "store/STANDIN.txt")
    refused(
      DataIndexVerifier(10, 464L, maxIndexBytes = 100L).verify(d),
      DataIndexFault.OutOfBounds,
      DataIndex.FileName
    )
    refused(
      DataIndexVerifier(10, 464L, maxManifestBytes = 100L).verify(d),
      DataIndexFault.OutOfBounds,
      DataIndex.RunManifestPath
    )
    assert(DataIndexVerifier(0, 1L).verify(d).left.exists(_.isInstanceOf[StorageError.Invalid]))
    assert(DataIndexVerifier.PackageMaxFiles >= 200000)
    assert(DataIndexVerifier.PackageMaxTotalBytes >= (4L << 30))
  }
