package scholarchain.rag

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import scholarchain.core.*
import scholarchain.rag.templates.TemplateRegistry
import RagTestSupport.*

class TemplateRegistrySuite extends munit.FunSuite:

  private val registry = ok(TemplateRegistry.load(promptsDir))

  private def realUnits: Vector[SemanticSummary] =
    resource("fixtures/phase8-units.jsonl")
      .split("\n")
      .toVector
      .filter(_.nonEmpty)
      .map(l => ok(Json.decode[SemanticSummary](l)))

  test("the registry maps every summary kind and template version to its index") {
    assertEquals(registry.registryVersion, "semantic-templates-v1")
    assertEquals(
      registry.entries.map(e => (e.summaryKind, e.templateVersion, e.indexName)).toSet,
      Set(
        (SummaryKind.ResearcherProfile, "researcher-profile-v1", "researcher-profile-v1"),
        (SummaryKind.Community, "community-summary-v1", "collaboration-community-v1"),
        (SummaryKind.CollaborationPath, "collaboration-path-v1", "collaboration-path-v1"),
        (SummaryKind.Work, "work-summary-v1", "paper-abstract-v1"),
        (SummaryKind.Topic, "topic-summary-v1", "topic-institution-summary-v1")
      )
    )
    assertEquals(registry.indexErrors(ragConfig.vectors.indexes), Vector.empty)
    val swapped = ragConfig.vectors.indexes.copy(abstracts = "work-summary-v1")
    assert(registry.indexErrors(swapped).exists(_.contains("paper-abstract-v1")))
  }

  test("drift guard: the Spark template constants and prefixes, read as text, match the registry") {
    val source = new String(
      Files.readAllBytes(repoRoot.resolve(registry.rendererSource)),
      StandardCharsets.UTF_8
    )
    assertEquals(registry.driftAgainst(source), Vector.empty)
    // a bumped Spark template, a new constant, or a changed prefix is reported
    val bumped = source.replace("\"work-summary-v1\"", "\"work-summary-v2\"")
    assert(registry.driftAgainst(bumped).exists(_.contains("WorkTemplate")))
    val added = source + "\n  val AbstractTemplate: String = \"abstract-v1\"\n"
    assert(registry.driftAgainst(added).exists(_.contains("AbstractTemplate")))
    val prefix = source.replace("\"Topic \"", "\"Subject \"")
    assert(registry.driftAgainst(prefix).exists(_.contains("Topic ")))
  }

  test("every real Phase 8 unit fixture passes the rag-side registry check") {
    val units = realUnits
    assertEquals(units.map(_.summaryKind).toSet, SummaryKind.values.toSet)
    units.foreach(u => assert(registry.check(u).isRight, registry.check(u).toString))
  }

  test(
    "a unit with an unregistered template version, a wrong window, or a wrong prefix is rejected"
  ) {
    val u = realUnits.find(_.summaryKind == SummaryKind.Work).get
    assert(
      registry
        .check(u.copy(templateVersion = "work-summary-v2"))
        .left
        .exists(_.contains("not registered"))
    )
    assert(
      registry
        .check(u.copy(window = Some(YearWindow(2000, 2001))))
        .left
        .exists(_.contains("window"))
    )
    assert(registry.check(u.copy(text = "Paper " + u.text)).left.exists(_.contains("start with")))
    val p = realUnits.find(_.summaryKind == SummaryKind.ResearcherProfile).get
    assert(registry.check(p.copy(templateVersion = "community-summary-v1")).isLeft)
  }

  test("a malformed registry is refused") {
    assert(TemplateRegistry.parse("{}").isLeft)
    val text = Files.readString(promptsDir.resolve(TemplateRegistry.RelativePath))
    assert(TemplateRegistry.parse(text.replace("\"TOPIC\"", "\"WORK\"")).isLeft)
  }
