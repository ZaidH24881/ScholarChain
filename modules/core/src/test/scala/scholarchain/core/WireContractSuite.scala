package scholarchain.core

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import upickle.default.ReadWriter
import Fixtures.{*, given}

/**
 * Frozen JSON wire examples. Each file under `src/test/resources/wire/` is the exact pretty
 * (two-space) encoding of a representative record. Encoding must reproduce the file byte for byte
 * and decoding the file must reproduce the record. A wire change needs a schema-version bump in
 * `RecordKind` and a new frozen example.
 *
 * On a mismatch the obtained text is written under `target/.../wire-obtained/` for review; it is
 * never copied over the frozen file automatically.
 */
class WireContractSuite extends munit.FunSuite:

  private def golden(name: String): String =
    val in = getClass.getResourceAsStream(s"/wire/$name.json")
    assert(in != null, s"missing frozen wire example wire/$name.json")
    try new String(in.readAllBytes(), StandardCharsets.UTF_8).stripSuffix("\n")
    finally in.close()

  private def saveObtained(name: String, text: String): Path =
    val classes = Paths.get(getClass.getProtectionDomain.getCodeSource.getLocation.toURI)
    val dir     = classes.getParent.resolve("wire-obtained")
    Files.createDirectories(dir)
    Files.writeString(dir.resolve(s"$name.json"), text + "\n")

  private def frozen[A: ReadWriter: Validator](name: String, value: A)(using munit.Location): Unit =
    test(s"wire/$name.json: encoding matches the frozen example exactly") {
      val obtained = Json.encodePretty(value)
      val expected =
        try golden(name)
        catch
          case e: AssertionError =>
            saveObtained(name, obtained)
            throw e
      if obtained != expected then saveObtained(name, obtained)
      assertNoDiff(obtained, expected)
      assertEquals(obtained, expected)
    }
    test(s"wire/$name.json: decoding the frozen example yields the expected value") {
      assertEquals(Json.decode[A](golden(name)), Right(value))
    }
    test(s"wire/$name.json: the frozen example is a valid record") {
      assertEquals(
        Json.decode[A](golden(name)).flatMap(a => Validation.validate(a).left.map(_.toString)),
        Right(value)
      )
    }
    test(s"wire/$name.json: an unsupported schema version is rejected on decode") {
      val bumped =
        golden(name).replaceAll("(\"schemaVersion\": \"[a-z-]+-v)[0-9]+(\\.[0-9]+)?\"", "$199\"")
      assertNotEquals(bumped, golden(name))
      val result = Json.decode[A](bumped)
      assert(result.left.exists(_.contains("unsupported schemaVersion")), result)
    }
    test(s"wire/$name.json: an extra top-level 'reasoning' key is rejected on decode") {
      val extra = golden(name).replaceFirst("^\\{", "{\n  \"reasoning\": \"injected\",")
      assertNotEquals(extra, golden(name))
      val result = Json.decode[A](extra)
      assert(result.left.exists(_.contains("reasoning")), result)
    }

  frozen("work-record", Work)
  frozen("author-mention", Work.authors.head)
  frozen("canonical-researcher", Researcher)
  frozen("authorship-record", Authorship)
  frozen("publication-team", Team)
  frozen("venue", VenueRec)
  frozen("institution", InstitutionRec)
  frozen("topic", TopicRec)
  frozen("graph-node", Node)
  frozen("coauthor-pair-candidate", PairCandidate)
  frozen("coauthor-edge", Edge)
  frozen("researcher-metrics", Metrics)
  frozen("match-decision", Decision)
  frozen("graph-edge", GraphEdgeRec)
  frozen("evidence-item", ChunkEvidence)
  frozen("evidence-bundle", Bundle)
  frozen("query-plan", Plan)
  frozen("answer-claim", Claim)
  frozen("answer-response", Response)
  frozen("run-manifest", Manifest)
  frozen("mention-team", Team3)
  frozen("author-paper", AuthorPaper)
  frozen("mention-pair-candidate", MentionPairRec)
  frozen("match-candidate", MatchCandidateRec)
  frozen("identifier-link", IdentifierLinkRec)
  frozen("reject", RejectRec)
  frozen("work-topic-link", WorkTopicLinkRec)
  // Phase 6 (work order 04): Spark export contracts.
  frozen("canonical-work", ExportFixtures.CanonicalWorkRec)
  frozen("component", ExportFixtures.ComponentRec)
  frozen("community-membership", ExportFixtures.MembershipRec)
  frozen("community", ExportFixtures.CommunityRec)
  frozen("cross-community-edge", ExportFixtures.CrossEdgeRec)
  frozen("researcher-bridge", ExportFixtures.BridgeRec)
  frozen("path-result", ExportFixtures.PathRec)
  frozen("path-hop", ExportFixtures.Hop1)
  frozen("semantic-summary", ExportFixtures.SummaryRec)
  // Repair 03: load-manifest-v2 (fileContentHash, logicalContentHash, logicalHashVersion).
  // Phase 7 (work order 02): load-manifest-v3 (loadable scalar metadata such as windowKey).
  frozen("load-manifest", ExportFixtures.VectorManifestRec)
  // Phase 11 (work order 23, ruling 3): load-manifest-v3.1 adds runId and expectedCounts. The v3
  // example above stays frozen and still decodes.
  frozen("load-manifest-v3.1", ExportFixtures.VectorManifestV31Rec)

  test("the current load-manifest version is v3.1, and v3 stays supported") {
    assertEquals(RecordKind.LoadManifest.current, "load-manifest-v3.1")
    assertEquals(RecordKind.LoadManifest.supported, Set("load-manifest-v3", "load-manifest-v3.1"))
    assertEquals(RecordKind.LoadManifest.family, "load-manifest")
    assert(golden("load-manifest-v3.1").nonEmpty)
  }

  test("a nested record with an unsupported schema version is rejected") {
    val nested = golden("work-record").replace("\"author-mention-v1\"", "\"author-mention-v9\"")
    val result = Json.decode[WorkRecord](nested)
    assert(result.left.exists(_.contains("author-mention-v9")), result)
  }

  test("every top-level record kind has a frozen wire example") {
    val expected = Seq(
      "work-record",
      "author-mention",
      "canonical-researcher",
      "authorship-record",
      "publication-team",
      "coauthor-pair-candidate",
      "coauthor-edge",
      "researcher-metrics",
      "venue",
      "institution",
      "topic",
      "match-decision",
      "graph-node",
      "graph-edge",
      "evidence-item",
      "evidence-bundle",
      "query-plan",
      "answer-claim",
      "answer-response",
      "run-manifest",
      "mention-team",
      "author-paper",
      "mention-pair-candidate",
      "match-candidate",
      "identifier-link",
      "reject",
      "work-topic-link",
      "canonical-work",
      "component",
      "community-membership",
      "community",
      "cross-community-edge",
      "researcher-bridge",
      "path-result",
      "path-hop",
      "semantic-summary",
      "load-manifest"
    )
    assertEquals(expected.size, RecordKind.values.length)
    expected.foreach(n => assert(golden(n).nonEmpty, n))
  }

  test("every record kind has exactly one current version, and it is supported") {
    RecordKind.values.foreach(k => assert(k.isSupported(k.current), k))
    assertEquals(RecordKind.values.map(_.current).distinct.length, RecordKind.values.length)
  }
