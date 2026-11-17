package scholarchain.entityresolution.review

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scholarchain.core.*
import scholarchain.entityresolution.*

/**
 * A small synthetic local run root (J07 export layout) in the system temporary directory.
 *
 * It serves the queue generator and the re-decision path. No gold labels are involved.
 */
object RunRootFixture:

  val RunIdV = "run-0123456789abcdef0123456789abcdef"

  private def withOrcid(w: WorkRecord, pos: Int, orcid: String): WorkRecord =
    w.copy(authors =
      w.authors.map(m =>
        if m.position == pos then m.copy(sourceResearcherIds = Vector(orcid)) else m
      )
    )

  def fixtureWorks: Vector[WorkRecord] =
    Vector(
      withOrcid(
        ErFixtures.work(
          SourceType.Dblp,
          "conf/a/W1",
          "Graph mining at scale",
          Some(2020),
          Some("dblp-venue:conf/a"),
          doi = Some("10.1234/w1"),
          authorNames = Vector("Yi Wang 0001", "Ada Lovelace")
        ),
        0,
        "orcid:0000-0002-1825-0097"
      ),
      withOrcid(
        ErFixtures.work(
          SourceType.Dblp,
          "conf/a/W2",
          "Graph mining at scale",
          Some(2021),
          Some("dblp-venue:conf/a"),
          doi = Some("10.1234/w2"),
          authorNames = Vector("Yi Wang 0001", "Ada Lovelace")
        ),
        0,
        "orcid:0000-0002-1825-0097"
      ),
      ErFixtures.work(
        SourceType.Dblp,
        "conf/b/W3",
        "Protein folding",
        Some(2010),
        Some("dblp-venue:conf/b"),
        authorNames = Vector("Yi Wang 0002", "Bob Smith")
      ),
      ErFixtures.work(
        SourceType.Dblp,
        "conf/b/W4",
        "Protein folding revisited",
        Some(2012),
        None,
        authorNames = Vector("Yan Wang", "Yi Wang", "Carol Jones")
      )
    )

  def candidates(works: Vector[WorkRecord]): Vector[MatchCandidate] =
    val ctxs         = works.flatMap(MentionContext.allFromWork)
    val mentionPairs = for
      a <- ctxs
      b <- ctxs
      if a.mention.mentionId < b.mention.mentionId
      ka     = ResearcherBlocking.keys(a.mention).toSet
      kb     = ResearcherBlocking.keys(b.mention).toSet
      shared = (ka intersect kb).toVector.sorted
      if shared.nonEmpty
    yield
      val f  = ResearcherFeatures.compute(a, b)
      val id = MatchCandidateId
        .derive(
          MatchEntityType.AuthorMention,
          a.mention.mentionId,
          b.mention.mentionId,
          ResearcherFeatures.FeatureSetVersion,
          "hadoop-v1"
        )
        .toOption
        .get
      MatchCandidate(
        RecordKind.MatchCandidate.current,
        id,
        MatchEntityType.AuthorMention,
        a.mention.mentionId,
        b.mention.mentionId,
        SourceType.Dblp,
        SourceType.Dblp,
        shared,
        f,
        ResearcherFeatures.FeatureSetVersion,
        Provenance(
          SourceType.ScholarChain,
          "snap",
          id,
          RunIdV,
          Some("hadoop-v1"),
          None,
          RecordKind.MatchCandidate.current
        )
      )
    val workPairs = for
      a <- works
      b <- works
      if a.workId < b.workId
    yield
      val id = MatchCandidateId
        .derive(
          MatchEntityType.Work,
          a.workId,
          b.workId,
          WorkFeatures.FeatureSetVersion,
          "hadoop-v1"
        )
        .toOption
        .get
      MatchCandidate(
        RecordKind.MatchCandidate.current,
        id,
        MatchEntityType.Work,
        a.workId,
        b.workId,
        a.source,
        b.source,
        Vector("wbk-v2:tlt:x"),
        WorkFeatures.compute(a, b),
        WorkFeatures.FeatureSetVersion,
        Provenance(
          SourceType.ScholarChain,
          "snap",
          id,
          RunIdV,
          Some("hadoop-v1"),
          None,
          RecordKind.MatchCandidate.current
        )
      )
    mentionPairs ++ workPairs

  private def writeLines(dir: Path, lines: Vector[String]): Unit =
    Files.createDirectories(dir)
    Files.write(
      dir.resolve("part-r-00000"),
      (lines.mkString("\n") + "\n").getBytes(StandardCharsets.UTF_8)
    )

  def create(): Path =
    val root  = Files.createTempDirectory("er-review-queue-")
    val works = fixtureWorks
    val cands = candidates(works)
    Files.write(
      root.resolve("_run-manifest.json"),
      s"""{"runId":"$RunIdV","manifestRunId":"$RunIdV","runLabel":"fixture","datasetSnapshot":"snap","hadoop.record-policy-version":"hadoop-v1"}"""
        .getBytes(StandardCharsets.UTF_8)
    )
    writeLines(root.resolve("j07-export/works/source=DBLP"), works.map(Json.encode(_)))
    writeLines(
      root.resolve("j07-export/match-candidates/entity_type=AUTHOR_MENTION"),
      cands.filter(_.entityType == MatchEntityType.AuthorMention).map(Json.encode(_))
    )
    writeLines(
      root.resolve("j07-export/match-candidates/entity_type=WORK"),
      cands.filter(_.entityType == MatchEntityType.Work).map(Json.encode(_))
    )
    root

  def listing(root: Path): Vector[(String, Long)] =
    val s = Files.walk(root)
    try
      s.iterator()
        .asScala
        .filter(Files.isRegularFile(_))
        .map(p => (root.relativize(p).toString, Files.size(p)))
        .toVector
        .sorted
    finally s.close()

  def deleteTree(root: Path): Unit =
    val s = Files.walk(root)
    try s.iterator().asScala.toVector.sortBy(-_.getNameCount).foreach(Files.deleteIfExists)
    finally s.close()
