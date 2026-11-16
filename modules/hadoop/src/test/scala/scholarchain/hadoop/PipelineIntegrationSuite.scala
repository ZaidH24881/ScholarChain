package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path as JPath}
import org.apache.hadoop.fs.Path
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*
import scholarchain.core.*
import scholarchain.core.config.HadoopConfig
import scholarchain.hadoop.TestSupport.*
import scholarchain.hadoop.jobs.JobSpecs
import scholarchain.hadoop.normalize.RecordBuilders

/**
 * Integration tests: the real mappers and reducers run through LocalJobRunner
 * (`mapreduce.framework.name=local`) over the committed samples plus a file of malformed and
 * duplicate records.
 */
class PipelineIntegrationSuite extends munit.FunSuite:
  override val munitTimeout: Duration = 15.minutes

  private val defaults = hadoopConfig()

  /**
   * The committed samples plus one OpenAlex file with a copy, a conflicting copy, and two bad
   * lines.
   */
  private lazy val inputs: PipelineInputs =
    val dir   = tempDir("scholarchain-it-input")
    val first = sampleLines("openalex/works.jsonl").head
    val js    = ujson.read(first)
    // Sorts after the sample's title, so the sample copy is the one kept.
    js("title") = "Zz Conflicting Title For The Same OpenAlex Work"
    val extra = dir.resolve("openalex-extra.jsonl")
    Files.writeString(
      extra,
      Seq(first, ujson.write(js), "{broken json", """{"title":"no id"}""").mkString("", "\n", "\n"),
      StandardCharsets.UTF_8
    )
    val base = LocalRepo.sampleInputs(repoRoot)
    base.copy(openAlexWorks = base.openAlexWorks :+ LocalRepo.hpath(extra))

  /** A run with the given run ID [[RunIdV]] (the label is the ID: `RunIdSource.Given`). */
  private def pipelineRun(out: JPath, h: HadoopConfig): PipelineRun =
    PipelineRun.resolve(
      RunIdV,
      inputs.all.map(_.toString),
      Snapshots,
      LocalRepo.hpath(out),
      Some(repoRoot.toString),
      h,
      identity0
    )

  private def readJson(p: Path): ujson.Value =
    WriteOnce.read(LocalRepo.localConf(tempDir("read-json")), p)

  private def fileBytes(p: Path): Vector[Byte] =
    Files.readAllBytes(java.nio.file.Paths.get(p.toUri.getPath)).toVector

  private def runAll(h: HadoopConfig = defaults): (PipelineReport, JPath) =
    val out = tempDir("scholarchain-it-out")
    (
      HadoopPipeline.run(
        LocalRepo.localConf(tempDir("scholarchain-it-scratch")),
        pipelineRun(out, h),
        inputs
      ),
      out
    )

  private lazy val first  = runAll()
  private lazy val second = runAll()

  private def report                           = first._1
  private def lines(dir: Path): Vector[String] =
    OutputFiles.readLines(LocalRepo.localConf(tempDir("read")), dir)
  private def recordLines(r: PipelineReport, spec: jobs.JobSpec, name: String): Vector[String] =
    lines(r.run.dir(spec, name))

  test("J01: only the configured record types become works; the rest are counted") {
    val j = report.job(JobSpecs.DblpExtract)
    assertEquals(j.pipeline(Counters.Input), 9L)
    assertEquals(j.detail("DBLP_FILTERED_BY_RECORD_TYPE"), 7L)
    assertEquals(j.pipeline(Counters.Accepted), 2L)
    assertEquals(j.pipeline(Counters.Rejected), 0L)
    val works =
      recordLines(report, JobSpecs.DblpExtract, Dirs.Works).map(Codec.decode[WorkRecord](_, "work"))
    assertEquals(
      works.map(_.sourceRecordId).sorted,
      Vector("synthetic/conf/sc/AlphaGD26", "synthetic/journals/sj/AlphaB26")
    )
  }

  test("every job J01 to J07: the exclusive outcomes sum to INPUT_RECORDS") {
    assertEquals(report.jobs.map(_.spec), JobSpecs.All)
    report.jobs.foreach { j =>
      val clue =
        s"${j.spec.name}: " + Counters.Outcome.All.map(n => s"$n=${j.outcome(n)}").mkString(" ")
      assertEquals(j.outcomeTotal, j.pipeline(Counters.Input), clue)
    }
    val j1 = report.job(JobSpecs.DblpExtract)
    assertEquals(j1.outcome(Counters.Outcome.Accepted), 2L)
    assertEquals(j1.outcome(Counters.Outcome.OutOfScope), 7L)
    val j2 = report.job(JobSpecs.SourceNormalize)
    assertEquals(
      Counters.Outcome.All.map(j2.outcome),
      Vector(12L, 1L, 1L, 2L, 0L),
      "J02 ACCEPTED, DUPLICATE, CONFLICT, REJECTED, OUT_OF_SCOPE"
    )
    // The pipeline counters keep their meaning: the conflicting copy is also a rejected record.
    assertEquals(j2.pipeline(Counters.Rejected), 3L)
  }

  test("J01: the record-type filter comes from hadoop.dblp.record-types") {
    val h     = hadoopConfig("""hadoop.dblp.record-types = ["incollection"]""")
    val out   = tempDir("scholarchain-it-types")
    val run   = pipelineRun(out, h)
    val steps = PipelineSteps(LocalRepo.localConf(tempDir("scratch")), run, Some(inputs.dblpDtd))
    val j     = steps.dblpExtract(inputs.dblpXml)
    assertEquals(j.pipeline(Counters.Accepted), 5L)
    assertEquals(j.detail("DBLP_FILTERED_BY_RECORD_TYPE"), 4L)
    val works =
      lines(run.dir(JobSpecs.DblpExtract, Dirs.Works)).map(Codec.decode[WorkRecord](_, "work"))
    assertEquals(works.map(_.authors.size).sorted, Vector(0, 1, 15, 16, 17))
    val links = lines(run.dir(JobSpecs.DblpExtract, Dirs.LinkObservations))
      .map(Codec.decode[IdentifierLink](_, "link"))
    assert(
      links.exists(l =>
        l.derivation == IdentifierDerivation.UrlDerived && l.normalizedValue == "10.1201/b16631-16"
      )
    )
  }

  test(
    "J02: one normalizer per dataset; duplicates, conflicts, and malformed records are counted and rejected"
  ) {
    val j = report.job(JobSpecs.SourceNormalize)
    assertEquals(j.pipeline(Counters.Input), 16L)
    assertEquals(j.pipeline(Counters.Accepted), 12L)
    assertEquals(j.pipeline(Counters.Duplicate), 1L)
    assertEquals(j.pipeline(Counters.Conflict), 1L)
    assertEquals(j.pipeline(Counters.MissingKey), 1L)
    assertEquals(j.pipeline(Counters.Rejected), 3L)
    val rejects = recordLines(report, JobSpecs.SourceNormalize, Dirs.Rejects).map(
      Codec.decode[RejectRecord](_, "reject")
    )
    // Count rejected records, not validation errors: one reject record per REJECTED_RECORDS.
    assertEquals(rejects.size.toLong, j.pipeline(Counters.Rejected))
    assertEquals(
      rejects.map(_.reasonCode).sorted,
      Vector(RejectReason.ConflictingDuplicate, RejectReason.MalformedJson, RejectReason.MissingKey)
    )
    given Validator[RejectRecord] = Validator.rejectRecord(defaults.rejects)
    rejects.foreach(validOrThrow(_))
    assertEquals(
      j.counter(Counters.RejectReasons, s"${Stage.SourceNormalize}.${RejectReason.MalformedJson}"),
      1L
    )
    val works = recordLines(report, JobSpecs.SourceNormalize, Dirs.Works).map(
      Codec.decode[WorkRecord](_, "work")
    )
    assertEquals(
      works.groupBy(_.source).view.mapValues(_.size).toMap,
      Map(SourceType.OpenAlex -> 4, SourceType.Crossref -> 4)
    )
  }

  test(
    "J03: same-record identifier duplicates collapse to one link per il: ID; shared identifiers are join keys"
  ) {
    val j     = report.job(JobSpecs.IdentifierExtract)
    val links = recordLines(report, JobSpecs.IdentifierExtract, Dirs.IdentifierLinks).map(
      Codec.decode[IdentifierLink](_, "link")
    )
    assertEquals(links.map(_.linkId).distinct.size, links.size)
    assert(j.detail("SAME_RECORD_DUPLICATES_COLLAPSED") > 0)
    assertEquals(
      j.pipeline(Counters.Input),
      links.size.toLong + j.detail("SAME_RECORD_DUPLICATES_COLLAPSED")
    )
    val joins = recordLines(report, JobSpecs.IdentifierExtract, Dirs.JoinKeys).map(
      Codec.decode[IdentifierJoinKey](_, "join key")
    )
    val ch29 = joins.find(_.joinKey == "doi:10.1201/9781420011296.ch29").get
    assertEquals(
      ch29.subjects
        .map(_.sourceDataset)
        .distinct
        .sorted(using Ordering.by[SourceType, String](_.wire)),
      Vector(SourceType.Crossref, SourceType.OpenAlex)
    )
    assert(j.detail("JOIN_KEYS_SHARED_BY_SUBJECTS") > 0)
    links.foreach(validOrThrow(_))
  }

  test("J03: collapse is independent of arrival order (duplicates in both orders)") {
    val b  = RecordBuilders(settings())
    val mk = (raw: String) =>
      b.link(
        SourceType.Dblp,
        "conf/x/Y20",
        LinkSubjectType.Work,
        "dblp:conf/x/Y20",
        IdentifierKind.Doi,
        raw,
        raw,
        IdentifierDerivation.SourceField
      ).fold(fail(_), identity)
    val (u, l) = (mk("https://doi.org/10.1234/X"), mk("https://dx.doi.org/10.1234/x"))
    def runOrder(order: Seq[IdentifierLink]): (JobReport, Vector[String]) =
      val in = tempDir("obs")
      Files.writeString(
        in.resolve("part-m-00000"),
        order.map(Codec.encode(_)).mkString("", "\n", "\n"),
        StandardCharsets.UTF_8
      )
      val run   = pipelineRun(tempDir("scholarchain-it-j03"), defaults)
      val steps = PipelineSteps(LocalRepo.localConf(tempDir("scratch")), run, None)
      val j     = steps.identifierExtract(Seq(LocalRepo.hpath(in)))
      (j, lines(run.dir(JobSpecs.IdentifierExtract, Dirs.IdentifierLinks)))
    val (ja, a) = runOrder(Seq(u, l))
    val (jb, c) = runOrder(Seq(l, u))
    assertEquals(a, c)
    assertEquals(a.size, 1)
    assertEquals(Codec.decode[IdentifierLink](a.head, "link").rawValue, "https://doi.org/10.1234/X")
    assertEquals(ja.detail("SAME_RECORD_DUPLICATES_COLLAPSED"), 1L)
    assertEquals(jb.detail("SAME_RECORD_DUPLICATES_COLLAPSED"), 1L)
    assertEquals(ja.pipeline(Counters.Duplicate), 1L)
  }

  test(
    "J04 and J05: bounded candidate blocks and match candidates built with entity-resolution features"
  ) {
    val j4 = report.job(JobSpecs.Blocking)
    assertEquals(j4.pipeline(Counters.OversizeBlocks), 0L)
    val blocks = recordLines(report, JobSpecs.Blocking, Dirs.CandidateBlocks).map(
      Codec.decode[CandidateBlock](_, "block")
    )
    assert(
      blocks.nonEmpty && blocks.forall(b =>
        b.members.size >= 2 && b.members.size <= defaults.blocking.maxBlockSize
      )
    )
    val cands = recordLines(report, JobSpecs.CandidateFeatures, Dirs.MatchCandidates).map(
      Codec.decode[MatchCandidate](_, "candidate")
    )
    assert(cands.nonEmpty)
    cands.foreach(validOrThrow(_))
    assertEquals(cands.map(_.candidateId).distinct.size, cands.size)
    assertEquals(
      report.job(JobSpecs.CandidateFeatures).pipeline(Counters.Accepted),
      cands.size.toLong
    )
    assert(report.stat(StatRecord.MaxBlockBeforeSplit).exists(_.value >= 2))
  }

  test(
    "J06: every team is expanded into n(n-1)/2 pairs that keep work, year, positions, and provenance"
  ) {
    val j     = report.job(JobSpecs.TeamExpansion)
    val works = Seq(JobSpecs.DblpExtract, JobSpecs.SourceNormalize)
      .flatMap(s => recordLines(report, s, Dirs.Works))
      .map(Codec.decode[WorkRecord](_, "work"))
    val expected = works.map(w => MentionTeam.pairCount(w.authors.size)).sum
    assertEquals(j.pipeline(Counters.EmittedPairs), expected)
    assertEquals(j.detail("EXPECTED_PAIRS"), expected)
    assertEquals(j.pipeline(Counters.OversizeTeams), 0L)
    val pairs = recordLines(report, JobSpecs.TeamExpansion, Dirs.MentionPairs).map(
      Codec.decode[MentionPairCandidate](_, "pair")
    )
    assertEquals(pairs.size.toLong, expected)
    pairs.foreach(validOrThrow(_))
    val teams = recordLines(report, JobSpecs.TeamExpansion, Dirs.MentionTeams).map(
      Codec.decode[MentionTeam](_, "team")
    )
    assertEquals(teams.size, works.size)
    assertEquals(report.stat(StatRecord.MaxTeamSize).map(_.value), Some(17L))
    assertEquals(report.stat(StatRecord.MaxPairExpansion).map(_.value), Some(136L))
  }

  test("J07: partitioned export of valid core-contract records") {
    val root = report.run.jobOutput(JobSpecs.Export)
    val fs   = root.getFileSystem(LocalRepo.localConf(tempDir("fs")))
    val dirs = OutputFiles
      .recordDirs(fs, root)
      .map(p => root.toUri.relativize(p.toUri).getPath.stripSuffix("/"))
    assert(
      dirs.contains("works/source=DBLP") && dirs.contains("works/source=OPENALEX") && dirs.contains(
        "works/source=CROSSREF"
      ),
      dirs
    )
    assert(
      dirs.contains("mention-pair-candidates/source=OPENALEX") && dirs.contains(
        "institutions/source=ORCID"
      ),
      dirs
    )
    assert(dirs.contains("match-candidates/entity_type=AUTHOR_MENTION"), dirs)
    val files = OutputFiles.list(fs, new Path(root, "works/source=DBLP"))
    assert(files.forall(!_.getName.endsWith(".deflate")), files)
    assert(
      OutputFiles
        .list(fs, report.run.dir(JobSpecs.DblpExtract, Dirs.Works))
        .forall(_.getName.endsWith(".deflate"))
    )
    def check[A: upickle.default.Reader](d: String)(using Validator[A]): Int =
      val ls = lines(new Path(root, d))
      ls.foreach(l => validOrThrow(Codec.decode[A](l, d)))
      ls.size
    assertEquals(
      Seq("works/source=DBLP", "works/source=OPENALEX", "works/source=CROSSREF")
        .map(check[WorkRecord])
        .sum,
      10
    )
    check[Topic]("topics/source=OPENALEX")
    check[Institution]("institutions/source=ORCID")
    check[AuthorPaperRecord]("author-papers/source=CROSSREF")
  }

  test("determinism: the same input and run ID give identical records in every output directory") {
    val (r1, _)                                          = first
    val (r2, _)                                          = second
    val conf                                             = LocalRepo.localConf(tempDir("fs"))
    val fs                                               = r1.run.runRoot.getFileSystem(conf)
    def logical(root: Path): Map[String, Vector[String]] =
      OutputFiles
        .recordDirs(fs, root)
        .map(d => root.toUri.relativize(d.toUri).getPath -> OutputFiles.readLines(conf, d).sorted)
        .toMap
    val a = logical(r1.run.runRoot)
    val b = logical(r2.run.runRoot)
    assertEquals(a.keySet, b.keySet)
    a.keys.toSeq.sorted.foreach(k => assertEquals(a(k), b(k), k))
    assert(a.keySet.exists(_.startsWith("j07-export/")))
    assertEquals(
      r1.jobs.map(_.counters.filter(_.group.startsWith("scholarchain."))),
      r2.jobs.map(_.counters.filter(_.group.startsWith("scholarchain.")))
    )
  }

  test("output paths hold the run ID and dataset snapshot, and a run never overwrites output") {
    val (r, out) = first
    assert(
      r.run.runRoot.toString.contains(
        s"run_id=$RunIdV/dataset_snapshot=crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13"
      )
    )
    val manifestBefore = fileBytes(RunManifestFile.path(r.run))
    val indexBefore    = fileBytes(RunIndex.path(r.run))
    val e              = intercept[PipelineFailure](
      HadoopPipeline.run(
        LocalRepo.localConf(tempDir("scratch")),
        pipelineRun(out, defaults),
        inputs
      )
    )
    assert(e.getMessage.contains("already exists"), e.getMessage)
    // The rerun leaves the write-once manifest and index entry byte for byte as they were.
    assertEquals(fileBytes(RunManifestFile.path(r.run)), manifestBefore)
    assertEquals(fileBytes(RunIndex.path(r.run)), indexBefore)
  }

  test(
    "run manifest, given run ID: written once with the source, commit, versions, and every hadoop value"
  ) {
    val (r, out) = first
    val js       = readJson(RunManifestFile.path(r.run))
    assertEquals(js("schemaVersion").str, RunManifestFile.SchemaVersion)
    assertEquals(js("runId").str, RunIdV)
    assertEquals(js("runIdSource").str, "given")
    assertEquals(js("runLabel").str, RunIdV)
    assertEquals(js("build.git-commit").str, identity0.build.gitCommit)
    assertEquals(js("build.git-dirty").bool, false)
    assertEquals(js("hadoop.record-policy-version").str, settings().policyVersion)
    val m = upickle.default.read[RunManifest](js("manifest"))
    assertEquals(m, r.run.resolution.manifest)
    assertEquals(m, HadoopPipeline.runManifest(RunIdV, m.inputs, Snapshots, defaults, identity0))
    assertEquals(m.inputs, inputs.all.map(_.toString).sorted)
    assertEquals(m.parameters("build.git-commit"), identity0.build.gitCommit)
    assertEquals(m.parameters("build.git-dirty"), "false")
    PipelineVersions.Components.foreach((k, v) => assertEquals(m.parameters(k), v))
    Seq(
      "hadoop.policy-version",
      "hadoop.dblp.record-types",
      "hadoop.blocking.max-block-size",
      "hadoop.blocking.oversize-policy",
      "hadoop.teams.oversize-team-threshold",
      "hadoop.intermediate-compression-codec",
      "hadoop.rejects.max-excerpt-chars"
    ).foreach(k => assert(m.parameters.contains(k), k))
    defaults.reducers.foreach((k, v) =>
      assertEquals(m.parameters(s"hadoop.reducers.$k"), v.toString)
    )
    Snapshots.foreach((s, d) => assertEquals(m.parameters(s"snapshot.${s.wire}"), d))
    // Given path: the ID is not the manifest's derivation, and the file says so.
    assertNotEquals(js("manifestRunId").str, RunIdV)
    assertEquals(js("manifestRunId").str, RunId.derive(m))
    // The summary records the commit, the policy version, and the run-ID source.
    val s = readJson(RunSummary.path(r.run))
    assertEquals(s("schemaVersion").str, RunSummary.SchemaVersion)
    assertEquals(s("build.git-commit").str, identity0.build.gitCommit)
    assertEquals(s("build.git-dirty").bool, false)
    assertEquals(s("hadoop.record-policy-version").str, settings().policyVersion)
    assertEquals(s("runIdSource").str, "given")
    assertEquals(s("runManifest").str, RunManifestFile.FileName)
    // The index entry for the label names the run ID used.
    assertEquals(
      RunIndex.runIds(LocalRepo.localConf(tempDir("fs")), r.run.outputRoot, RunIdV),
      Vector(RunIdV)
    )
    assertEquals(readJson(RunIndex.path(r.run))("runId").str, RunIdV)
    assert(out.toFile.exists)
  }

  test("run manifest is never overwritten: a run root that already holds one is refused") {
    val out = tempDir("scholarchain-it-manifest")
    val run = pipelineRun(out, defaults)
    val p   = RunManifestFile.path(run)
    val fs  = p.getFileSystem(LocalRepo.localConf(tempDir("fs")))
    fs.mkdirs(p.getParent)
    Files.writeString(
      java.nio.file.Paths.get(p.toUri.getPath),
      "earlier manifest",
      StandardCharsets.UTF_8
    )
    val e = intercept[PipelineFailure](
      HadoopPipeline.run(LocalRepo.localConf(tempDir("scratch")), run, inputs)
    )
    assert(e.getMessage.contains("run manifest") && e.getMessage.contains("already exists"))
    assertEquals(
      Files.readString(java.nio.file.Paths.get(p.toUri.getPath), StandardCharsets.UTF_8),
      "earlier manifest"
    )
    // Refused before any job output or index entry.
    JobSpecs.All.foreach(s => assert(!fs.exists(run.jobOutput(s)), s.name))
    assert(!fs.exists(RunIndex.path(run)))
  }

  test("a run resolution that does not describe the run is refused") {
    val res = HadoopPipeline.resolve("lbl", Nil, Snapshots, defaults, identity0)
    intercept[IllegalArgumentException](
      PipelineRun(
        res,
        Snapshots.updated(SourceType.Dblp, "2030-01-01"),
        new Path("/x"),
        None,
        defaults
      )
    )
    intercept[IllegalArgumentException](
      PipelineRun(res.copy(runId = RunIdV), Snapshots, new Path("/x"), None, defaults)
    )
  }

  test("run index: labels are escaped injectively into one path component") {
    assertEquals(RunIndex.escapeLabel("smoke-2026.11_15"), "smoke-2026.11_15")
    assertEquals(RunIndex.escapeLabel("a b/c~=:"), "a~20b~2Fc~7E~3D~3A")
    assertNotEquals(RunIndex.escapeLabel("a~20"), RunIndex.escapeLabel("a "))
    // U+00E9 (two UTF-8 bytes), built from its code point.
    assertEquals(RunIndex.escapeLabel(new String(Character.toChars(0xe9))), "~C3~A9")
  }

  test(
    "label run through HadoopPipelineMain: RUN_ID on stdout, index entry, derived manifest, and summary commit"
  ) {
    val out                                            = tempDir("scholarchain-it-main")
    val outRoot                                        = LocalRepo.hpath(out)
    val label                                          = "it-main-label-001"
    val in                                             = LocalRepo.sampleInputs(repoRoot)
    def many(flag: String, ps: Seq[Path]): Seq[String] = ps.flatMap(p => Seq(flag, p.toString))
    val args                                           =
      Seq(
        "--run-id",
        label,
        "--output-root",
        outRoot.toString,
        "--dblp-dtd",
        in.dblpDtd.toString
      ) ++
        many("--dblp", in.dblpXml) ++ many("--openalex-works", in.openAlexWorks) ++
        many("--openalex-authors", in.openAlexAuthors) ++ many("--crossref", in.crossrefWorks) ++
        many("--orcid", in.orcidSummaries) ++
        Snapshots.toSeq.flatMap((s, d) => Seq("--snapshot", s"${s.wire}=$d"))
    val buf  = new java.io.ByteArrayOutputStream()
    val code = Console.withOut(new java.io.PrintStream(buf, true, "UTF-8")) {
      org.apache.hadoop.util.ToolRunner.run(
        LocalRepo.localConf(tempDir("scholarchain-it-main-scratch")),
        new HadoopPipelineMain.PipelineTool,
        args.toArray
      )
    }
    assertEquals(code, 0)
    val stdout = buf.toString(StandardCharsets.UTF_8).linesIterator.toVector
    val runId  = stdout
      .collectFirst { case l if l.startsWith("RUN_ID=") => l.stripPrefix("RUN_ID=") }
      .getOrElse(fail(s"no RUN_ID line in:\n${stdout.mkString("\n")}"))
    assert(stdout.contains("RUN_ID_SOURCE=derived"), stdout.take(5))
    assert(RunId.validate(runId).isRight, runId)
    // The ID on stdout is the ID used: the run root, the index entry, and the files agree.
    val conf = LocalRepo.localConf(tempDir("fs"))
    assertEquals(RunIndex.runIds(conf, outRoot, label), Vector(runId))
    val hadoopEnv = scholarchain.core.config.ConfigLoader
      .loadHadoop(sys.env)
      .fold(e => fail(e.toString), h => h)
    val ident = RunIdentity.current()
    val run   = PipelineRun.resolve(
      label,
      in.all.map(_.toString),
      Snapshots,
      outRoot,
      None,
      hadoopEnv,
      ident
    )
    assertEquals(run.runId, runId)
    assertEquals(run.resolution.source, RunIdSource.Derived)
    val fs = outRoot.getFileSystem(conf)
    assert(fs.exists(run.jobOutput(JobSpecs.Export)))
    val js = readJson(RunManifestFile.path(run))
    assertEquals(js("runId").str, runId)
    assertEquals(js("runIdSource").str, "derived")
    assertEquals(js("runLabel").str, label)
    assertEquals(js("manifestRunId").str, runId)
    val m = upickle.default.read[RunManifest](js("manifest"))
    assertEquals(RunId.derive(m), runId)
    assertEquals(m.nonce, label)
    assertEquals(m.parameters("build.git-commit"), ident.build.gitCommit)
    val idx = readJson(RunIndex.path(run))
    assertEquals(idx("runId").str, runId)
    assertEquals(idx("runIdSource").str, "derived")
    assertEquals(idx("build.git-commit").str, ident.build.gitCommit)
    val s = readJson(RunSummary.path(run))
    assertEquals(s("runId").str, runId)
    assertEquals(s("runIdSource").str, "derived")
    assertEquals(s("build.git-commit").str, ident.build.gitCommit)
    assertEquals(s("build.git-dirty").bool, ident.build.gitDirty)
    assertEquals(
      s("hadoop.record-policy-version").str,
      ident.recordPolicyVersion(hadoopEnv.policyVersion)
    )
  }

  test(
    "oversize teams are reported and still fully expanded; oversize blocks are split and counted"
  ) {
    val (r, _) = runAll(
      hadoopConfig("hadoop.teams.oversize-team-threshold = 10\nhadoop.blocking.max-block-size = 2")
    )
    val j6 = r.job(JobSpecs.TeamExpansion)
    assertEquals(j6.pipeline(Counters.OversizeTeams), 4L)
    assertEquals(
      j6.pipeline(Counters.EmittedPairs),
      report.job(JobSpecs.TeamExpansion).pipeline(Counters.EmittedPairs)
    )
    val reports = recordLines(r, JobSpecs.TeamExpansion, Dirs.OversizeTeams).map(
      Codec.decode[OversizeTeamReport](_, "oversize")
    )
    assertEquals(reports.size, 4)
    assert(reports.forall(t => t.emittedPairCount == t.expectedPairCount && t.teamSize > 10))
    val j4 = r.job(JobSpecs.Blocking)
    assert(j4.pipeline(Counters.OversizeBlocks) > 0)
    assert(j4.detail("UNCOMPARED_PAIRS_ACROSS_SUB_BLOCKS") > 0)
    assert(r.stat(StatRecord.MaxBlockAfterSplit).exists(_.value <= 2))
    assert(r.stat(StatRecord.MaxBlockBeforeSplit).exists(_.value > 2))
  }

  test("TRUNCATE is refused before any job runs (UNSUPPORTED_OVERSIZE_POLICY)") {
    val h = hadoopConfig("hadoop.blocking.oversize-policy = TRUNCATE")
    val e = intercept[PipelineFailure](
      PipelineSteps(LocalRepo.localConf(tempDir("scratch")), pipelineRun(tempDir("out"), h), None)
    )
    assert(e.getMessage.contains("UNSUPPORTED_OVERSIZE_POLICY"), e.getMessage)
  }

  private val identity0 = RunIdentity(
    PipelineVersions.CodeVersion,
    BuildIdentity("0123456789abcdef0123456789abcdef01234567", false),
    PipelineVersions.Components
  )

  private def runIdOf(
      label: String = "local-p4-001",
      inputs: Seq[String] = Seq("datasets/samples/x"),
      snapshots: Map[SourceType, String] = Snapshots,
      h: HadoopConfig = defaults,
      identity: RunIdentity = identity0
  ): String = HadoopPipeline.resolveRunId(label, inputs, snapshots, h, identity)

  test("run IDs: a label derives a stable run ID; a valid run ID is used as given") {
    val a = runIdOf()
    assertEquals(a, runIdOf())
    assert(RunId.validate(a).isRight)
    assertNotEquals(a, runIdOf(label = "local-p4-002"))
    // A label that is already a run ID is used unchanged, whatever the manifest would say.
    assertEquals(runIdOf(label = RunIdV, inputs = Nil), RunIdV)
    assertEquals(
      runIdOf(label = RunIdV, identity = identity0.copy(codeVersion = "other-v9")),
      RunIdV
    )
    // Both paths build the full manifest; only the derived path uses its derivation as the ID.
    val derived = HadoopPipeline.resolve(
      "local-p4-001",
      Seq("datasets/samples/x"),
      Snapshots,
      defaults,
      identity0
    )
    assertEquals(derived.source, RunIdSource.Derived)
    assertEquals(derived.runId, a)
    assertEquals(derived.runId, RunId.derive(derived.manifest))
    val asGiven =
      HadoopPipeline.resolve(RunIdV, Seq("datasets/samples/x"), Snapshots, defaults, identity0)
    assertEquals(asGiven.source, RunIdSource.Given)
    assertEquals(asGiven.runId, RunIdV)
    assertEquals(asGiven.manifest.parameters("build.git-commit"), identity0.build.gitCommit)
    assertEquals(asGiven.manifest.nonce, RunIdV)
  }

  test(
    "run IDs: changing the commit, dirty flag, any entity-resolution version, the code version, or the config changes the ID"
  ) {
    val base                                    = runIdOf()
    def changed(clue: String, id: String): Unit = assertNotEquals(id, base, clue)
    changed(
      "git commit",
      runIdOf(identity =
        identity0.copy(build = BuildIdentity("fedcba9876543210fedcba9876543210fedcba98", false))
      )
    )
    changed(
      "git dirty",
      runIdOf(identity = identity0.copy(build = identity0.build.copy(gitDirty = true)))
    )
    changed(
      "code version",
      runIdOf(identity = identity0.copy(codeVersion = "scholarchain-hadoop-pipeline-v99"))
    )
    assertEquals(PipelineVersions.Components.size, 4)
    PipelineVersions.Components.keys.toSeq.sorted.foreach { k =>
      val bumped = identity0.copy(components = identity0.components.updated(k, "zz-v99"))
      changed(k, runIdOf(identity = bumped))
    }
    changed("hadoop.policy-version", runIdOf(h = defaults.copy(policyVersion = "hadoop-v2")))
    changed(
      "hadoop.blocking.max-block-size",
      runIdOf(h = defaults.copy(blocking = defaults.blocking.copy(maxBlockSize = 999)))
    )
    changed("inputs", runIdOf(inputs = Seq("datasets/samples/y")))
    changed("snapshot", runIdOf(snapshots = Snapshots.updated(SourceType.Dblp, "2026-12-01")))
    // The manifest names each of them.
    val m = HadoopPipeline.runManifest("l", Nil, Snapshots, defaults, identity0)
    assertEquals(m.codeVersion, PipelineVersions.CodeVersion)
    assertEquals(m.parameters("build.git-commit"), identity0.build.gitCommit)
    assertEquals(m.parameters("build.git-dirty"), "false")
    assertEquals(
      m.parameters("hadoop.record-policy-version"),
      settings().policyVersion
    )
    PipelineVersions.Components.foreach((k, v) => assertEquals(m.parameters(k), v))
  }

  test("build identity: read from the build resource; malformed values are refused") {
    val b = BuildIdentity.current()
    assert(b.gitCommit == "unknown" || b.gitCommit.matches("[0-9a-f]{40}"), b)
    assert(BuildIdentity.of("ABC", "false").isLeft)
    assert(BuildIdentity.of("0123456789abcdef0123456789abcdef01234567", "maybe").isLeft)
    assertEquals(BuildIdentity.of("unknown", "true"), Right(BuildIdentity("unknown", true)))
    val empty = new ClassLoader(null) {}
    // No resource on an empty loader: falls back to the jar manifest, which a test class
    // directory does not have, so the identity is refused rather than invented.
    intercept[IllegalStateException](BuildIdentity.current(empty))
  }

  test("J02 and J07: OpenAlex work-topic links are emitted, counted, and exported per source") {
    val j2    = report.job(JobSpecs.SourceNormalize)
    val links = recordLines(report, JobSpecs.SourceNormalize, Dirs.WorkTopicLinks)
      .map(Codec.decode[WorkTopicLink](_, "work-topic link"))
    assert(links.nonEmpty)
    assertEquals(j2.detail(jobs.NormalizedRecordReducer.TopicLinksEmitted), links.size.toLong)
    links.foreach(validOrThrow(_))
    assertEquals(links.map(_.linkId).distinct.size, links.size)
    val root     = report.run.jobOutput(JobSpecs.Export)
    val exported = lines(new Path(root, "work-topic-links/source=OPENALEX"))
      .map(Codec.decode[WorkTopicLink](_, "work-topic link"))
    assertEquals(exported.sortBy(_.linkId), links.sortBy(_.linkId))
    // Every topic entity's ID is linked from at least one work.
    val topics =
      lines(new Path(root, "topics/source=OPENALEX")).map(Codec.decode[Topic](_, "topic"))
    assert(topics.map(_.topicId).toSet.subsetOf(exported.map(_.topicId).toSet))
  }

  test("the manifest gives the sample snapshots") {
    assertEquals(LocalRepo.manifestSnapshots(repoRoot), Snapshots)
  }
