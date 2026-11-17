package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path as JPath}
import java.security.MessageDigest
import scala.concurrent.duration.*
import scholarchain.core.*
import scholarchain.core.config.ConfigLoader
import scholarchain.hadoop.LocalBoundedPipeline.{Options, Plan}
import scholarchain.hadoop.TestSupport.*
import scholarchain.hadoop.jobs.JobSpecs

/**
 * Phase 5 work order 16: the local bounded pipeline's `--dblp-input` and `--config-file` options.
 *
 * The run test uses a small ISO-8859-1 fixture written to the system temporary directory.
 */
class LocalBoundedPipelineSuite extends munit.FunSuite:
  override val munitTimeout: Duration = 15.minutes

  private val Lbp   = LocalBoundedPipeline
  private val Label = "lbp-suite-001"
  private val Dtd   = "dblp-2023-06-28.dtd"

  private val aUml   = new String(Character.toChars(0xe4))
  private val eAcute = new String(Character.toChars(0xe9))

  /** Four records: two in scope, one with a malformed year, one filtered by record type. */
  private def fixtureXml(doctype: String = Dtd, extraTitle: String = ""): String =
    s"""<?xml version="1.0" encoding="ISO-8859-1"?>
       |<!DOCTYPE dblp SYSTEM "$doctype">
       |<dblp>
       |<inproceedings mdate="2026-11-01" key="conf/fixture/ExtA26">
       |<author>M&auml;rta Fixture</author>
       |<author>Ren${eAcute} Example</author>
       |<title>External Fixture Paper One.$extraTitle</title>
       |<year>2026</year>
       |<booktitle>FIXTURE</booktitle>
       |</inproceedings>
       |<article mdate="2026-11-01" key="journals/fixture/ExtB26">
       |<author>Solo Fixture</author>
       |<title>External Fixture Article Two.</title>
       |<year>2026</year>
       |<journal>Fixture J.</journal>
       |</article>
       |<article mdate="2026-11-01" key="journals/fixture/ExtBad26">
       |<author>Bad Year</author>
       |<title>Malformed Year Record.</title>
       |<year>20x6</year>
       |<journal>Fixture J.</journal>
       |</article>
       |<incollection mdate="2026-11-01" key="reference/fixture/ExtC26">
       |<author>Coll Fixture</author>
       |<title>Filtered By Record Type.</title>
       |<year>2026</year>
       |</incollection>
       |</dblp>
       |""".stripMargin

  private def fixtureFile(xml: String = fixtureXml(), name: String = "fixture-slice.xml"): JPath =
    val f = tempDir("lbp-ext").resolve(name)
    Files.write(f, xml.getBytes(StandardCharsets.ISO_8859_1))
    f

  private def confFile(hocon: String, name: String = "override.conf"): JPath =
    val f = tempDir("lbp-conf").resolve(name)
    Files.writeString(f, hocon, StandardCharsets.UTF_8)
    f

  private def hex(bytes: Array[Byte]): String =
    java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

  private def planOf(
      o: Options,
      out: JPath = tempDir("lbp-out"),
      env: Map[String, String] = Map.empty
  ): Either[String, Plan] = Lbp.plan(o, env, repoRoot, out, TestIdentity)

  private def planned(o: Options, env: Map[String, String] = Map.empty): Plan =
    planOf(o, env = env).fold(e => fail(e), identity)

  private def refused(o: Options): String = planOf(o).left.getOrElse(fail(s"accepted $o"))

  private def recordTypes(p: Plan): String =
    p.run.resolution.manifest.parameters("hadoop.dblp.record-types")

  private def withDblp(path: JPath): Options = Options(Label, Some(path.toString), None)

  test("parseArgs: --run-id alone, with --dblp-input, and with --config-file in any order") {
    val args = List("--dblp-input", "/data/s.xml", "--run-id", "x", "--config-file", "/c")
    assertEquals(Lbp.parseArgs(List("--run-id", "x")), Right(Options("x", None, None)))
    assertEquals(
      Lbp.parseArgs(List("--run-id", "x", "--dblp-input", "/data/s.xml")),
      Right(Options("x", Some("/data/s.xml"), None))
    )
    assertEquals(Lbp.parseArgs(args), Right(Options("x", Some("/data/s.xml"), Some("/c"))))
  }

  test("parseArgs: missing values, unknown or repeated arguments, and no --run-id are refused") {
    def err(args: String*): String =
      Lbp.parseArgs(args.toList).left.getOrElse(fail(s"accepted $args"))
    val noValue = err("--run-id", "x", "--dblp-input", "--config-file", "c")
    assert(noValue.contains("--dblp-input needs a value"), noValue)
    assert(err("--run-id", "x", "--dblp-input").contains("--dblp-input needs a value"))
    assert(err("--run-id", "x", "--dblp-input", "  ").contains("--dblp-input needs a value"))
    assert(err("--run-id").contains("--run-id needs a value"))
    assert(err("--run-id", "x", "--dblp", "f").contains("unknown argument '--dblp'"))
    assert(err("--run-id", "x", "extra").contains("unknown argument 'extra'"))
    assert(err("--run-id", "x", "--run-id", "y").contains("more than once"))
    assert(err("--dblp-input", "f").contains("--run-id <label> is required"))
    assert(err().contains("--run-id <label> is required"))
  }

  test("input checks refuse a repository file, a missing file, and a directory") {
    val inRepo  = sample("dblp/dblp-2026-11-01-excerpt.xml")
    val missing = tempDir("lbp-missing").resolve("absent.xml")
    val dir     = refused(withDblp(tempDir("lbp-dir")))
    assert(refused(withDblp(inRepo)).contains("inside the repository"))
    assert(refused(withDblp(missing)).contains("does not exist"))
    assert(dir.contains("not a regular file"), dir)
    val confInRepo = refused(Options(Label, None, Some(repoRoot.resolve("build.sbt").toString)))
    assert(confInRepo.contains("--config-file") && confInRepo.contains("inside the repository"))
    assert(refused(Options(Label, None, Some(missing.toString))).contains("does not exist"))
  }

  test("--dblp-input refuses a file whose DOCTYPE names another DTD or that has none") {
    val other = refused(withDblp(fixtureFile(fixtureXml(doctype = "dblp-2019-11-22.dtd"))))
    val none  = refused(withDblp(fixtureFile("<?xml version=\"1.0\"?>\n<dblp>\n</dblp>\n")))
    assert(other.contains("names DTD 'dblp-2019-11-22.dtd'"), other)
    assert(none.contains("no <!DOCTYPE dblp"), none)
  }

  test("sha256 is the digest of the file's bytes and refuses a file over the bound") {
    val f     = fixtureFile()
    val bytes = Files.readAllBytes(f)
    assertEquals(Lbp.sha256(f), Right(hex(bytes)))
    assertEquals(Lbp.sha256(f, maxBytes = bytes.length.toLong), Right(hex(bytes)))
    assert(Lbp.sha256(f, maxBytes = bytes.length.toLong - 1).left.exists(_.contains("larger")))
  }

  test("without options the inputs and recorded inputs are the repository samples, as before") {
    val p       = planned(Options(Label, None, None))
    val rootStr = repoRoot.toAbsolutePath.normalize().toString
    val samples = LocalRepo.sampleInputs(repoRoot)
    assertEquals(p.inputs, samples)
    assertEquals(p.dblpInput, None)
    assertEquals(p.configFile, None)
    assertEquals(
      p.run.resolution.manifest.inputs,
      samples.all.map(_.toUri.getPath.stripPrefix(rootStr + "/")).sorted
    )
    assert(p.run.resolution.manifest.inputs.exists(_.startsWith("datasets/samples/dblp/")))
  }

  test("--dblp-input is recorded by name and sha256; the run ID follows the content") {
    val f       = fixtureFile()
    val p       = planned(withDblp(f))
    val ins     = p.run.resolution.manifest.inputs
    val samples = LocalRepo.sampleInputs(repoRoot)
    val token   = s"external:dblp/fixture-slice.xml#sha256=${hex(Files.readAllBytes(f))}"
    assert(ins.contains(token), ins)
    assert(!ins.exists(i => i.startsWith("datasets/samples/dblp/") && i.endsWith(".xml")), ins)
    assert(ins.contains(s"datasets/samples/dblp/$Dtd"), ins)
    assert(!ins.exists(_.contains(f.getParent.getFileName.toString)), ins)
    assertEquals(p.inputs.dblpXml, Vector(LocalRepo.hpath(f.toRealPath())))
    assertEquals(p.inputs.copy(dblpXml = samples.dblpXml), samples)
    // The default run, the same content elsewhere, and changed content.
    val default = planned(Options(Label, None, None)).run.runId
    val moved   = planned(withDblp(fixtureFile())).run.runId
    val changed = planned(withDblp(fixtureFile(fixtureXml(extraTitle = " Revised")))).run.runId
    assertNotEquals(p.run.runId, default)
    assertEquals(moved, p.run.runId)
    assertNotEquals(changed, p.run.runId)
  }

  test("--dblp-input run: J01 mentions, entities, and rejects come only from the external file") {
    val f       = fixtureFile()
    val out     = tempDir("lbp-run-out")
    val p       = planOf(withDblp(f), out).fold(e => fail(e), identity)
    val report  = Lbp.execute(p, out)
    val j1      = report.job(JobSpecs.DblpExtract)
    val conf    = LocalRepo.localConf(tempDir("lbp-read"))
    val realStr = f.toRealPath().toString
    assertEquals(j1.inputs, Vector(LocalRepo.hpath(f.toRealPath()).toString))
    assertEquals(j1.pipeline(Counters.Input), 4L)
    assertEquals(j1.detail("DBLP_FILTERED_BY_RECORD_TYPE"), 1L)
    assertEquals(j1.pipeline(Counters.Accepted), 2L)
    assertEquals(j1.pipeline(Counters.Rejected), 1L)
    val mentions = OutputFiles
      .readLines(conf, p.run.dir(JobSpecs.DblpExtract, Dirs.Mentions))
      .map(Codec.decode[AuthorMention](_, "mention"))
    val keys = mentions.map(_.provenance.sourceRecordId)
    assertEquals(keys.distinct.sorted, Vector("conf/fixture/ExtA26", "journals/fixture/ExtB26"))
    assert(mentions.forall(_.provenance.sourceDataset == SourceType.Dblp))
    // Nothing from datasets/samples/dblp, whose keys start with reference/ or synthetic/.
    assert(!keys.exists(k => k.startsWith("reference/") || k.startsWith("synthetic/")), keys)
    // ISO-8859-1 bytes and the DTD entity &auml; decode as in the committed excerpt.
    val names = Vector(s"M${aUml}rta Fixture", s"Ren$eAcute Example", "Solo Fixture")
    assertEquals(mentions.map(_.rawName).sorted, names.sorted)
    val rejects = OutputFiles
      .readLines(conf, p.run.dir(JobSpecs.DblpExtract, Dirs.Rejects))
      .map(Codec.decode[RejectRecord](_, "reject"))
    assertEquals(rejects.map(_.reasonCode), Vector(RejectReason.MalformedYear))
    assertEquals(rejects.map(_.sourceRecordId), Vector(Some("journals/fixture/ExtBad26")))
    // Accepted for local runs only (rulings-07 item 2): the reject names the absolute path.
    assert(rejects.head.inputPath.contains(realStr), rejects.head.inputPath)
    // The manifest written beside the output records the external input, not its path.
    val js = WriteOnce.read(conf, RunManifestFile.path(p.run))
    val m  = upickle.default.read[RunManifest](js("manifest"))
    assertEquals(js("runId").str, p.run.runId)
    assert(m.inputs.contains(p.dblpInput.get.recorded("dblp")), m.inputs)
    assert(!m.inputs.exists(_.contains(realStr)), m.inputs)
  }

  test("--config-file: the record-type override is in the manifest and changes the run ID") {
    val three = Vector("article", "inproceedings", "incollection")
    val c     = confFile("hadoop.dblp.record-types = " + three.mkString("[\"", "\", \"", "\"]"))
    val f     = fixtureFile()
    val base  = planned(withDblp(f))
    val over  = planned(Options(Label, Some(f.toString), Some(c.toString)))
    assertEquals(recordTypes(base), "article,inproceedings")
    assertEquals(recordTypes(over), "article,inproceedings,incollection")
    assertEquals(over.run.hadoop.dblpRecordTypes, three)
    assertEquals(over.configFile, Some(c.toRealPath()))
    assertNotEquals(over.run.runId, base.run.runId)
    // SCHOLARCHAIN_CONFIG_FILE in the environment applies without the flag; the flag wins.
    val articleOnly = confFile("hadoop.dblp.record-types = [\"article\"]\n", "env.conf")
    val env         = Map(ConfigLoader.ConfigFileEnv -> articleOnly.toString)
    val viaEnv      = planned(Options(Label, None, None), env)
    val flagWins    = planned(Options(Label, None, Some(c.toString)), env)
    assertEquals(recordTypes(viaEnv), "article")
    assertEquals(recordTypes(flagWins), "article,inproceedings,incollection")
    // A configuration error is reported, not thrown.
    val badConf = confFile("hadoop.dblp.record-types = [\"no\"]\n", "bad.conf")
    val bad     = refused(Options(Label, None, Some(badConf.toString)))
    assert(bad.contains("unknown DBLP record type 'no'"), bad)
  }
