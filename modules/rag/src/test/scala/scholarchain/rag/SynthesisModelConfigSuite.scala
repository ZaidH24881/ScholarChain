package scholarchain.rag

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scholarchain.rag.runtime.{LlmProviderKind, PromptSet, RuntimeConfig}
import RagTestSupport.*

/**
 * Phase 14, D11: the runtime LLM model ID comes from the core synthesis model ID
 * (`models.synthesis-model-id`, bound to `SCHOLARCHAIN_SYNTHESIS_MODEL_ID`) when the caller passes
 * it, and from the packaged `runtime.llm.model-id` (`claude-haiku-5-5`) otherwise. Also: the
 * prompts load from an absolute directory, as in the image (`/opt/scholarchain/prompts`).
 */
class SynthesisModelConfigSuite extends munit.FunSuite:

  private def load(id: Option[String], file: Option[Path] = None) = RuntimeConfig.load(file, id)

  test("the packaged default is claude-haiku-5-5 when no core value is given") {
    val c = load(None).fold(e => fail(e.mkString("; ")), identity)
    assertEquals(c.llm.modelId, "claude-haiku-5-5")
    assertEquals(c.llm.effectiveModelId, "claude-haiku-5-5")
    assertEquals(RuntimeConfig.load(None).map(_.llm.modelId), Right("claude-haiku-5-5"))
  }

  test("the core synthesis model ID replaces runtime.llm.model-id, and nothing else") {
    val base = load(None).fold(e => fail(e.mkString("; ")), identity)
    val c    = load(Some("claude-test-model-9")).fold(e => fail(e.mkString("; ")), identity)
    assertEquals(c.llm.modelId, "claude-test-model-9")
    assertEquals(c.llm.effectiveModelId, "claude-test-model-9")
    assertEquals(c.copy(llm = c.llm.copy(modelId = base.llm.modelId)), base)
  }

  test("the core value wins over a rag override file's model-id") {
    val f = Files.createTempFile("rag-model", ".conf")
    try
      Files.writeString(f, "scholarchain-rag.runtime.llm.model-id = \"from-the-rag-file\"\n")
      assertEquals(load(None, Some(f)).map(_.llm.modelId), Right("from-the-rag-file"))
      assertEquals(load(Some("from-core-1"), Some(f)).map(_.llm.modelId), Right("from-core-1"))
    finally Files.deleteIfExists(f)
  }

  test("a blank, spaced, quoted, or overlong core value is refused, naming the key and variable") {
    for bad <- Vector("", "claude haiku", "claude-\"x\"", "x\ny", "m" * 201) do
      val r = load(Some(bad))
      assert(r.isLeft, s"accepted '$bad'")
      val msg = r.left.toOption.get.mkString("; ")
      assert(msg.contains("models.synthesis-model-id"), msg)
      assert(msg.contains("SCHOLARCHAIN_SYNTHESIS_MODEL_ID"), msg)
    assertEquals(load(Some("m" * 200)).map(_.llm.modelId.length), Right(200))
  }

  test("under provider bedrock, a configured bedrock model-id still selects the Bedrock model") {
    val f = Files.createTempFile("rag-bedrock", ".conf")
    try
      Files.writeString(
        f,
        "scholarchain-rag.runtime.llm { provider = \"bedrock\"\n" +
          "  bedrock { region = \"us-east-2\"\n    model-id = \"anthropic.test-model-v1\" } }\n"
      )
      val c = load(Some("claude-test-model-9"), Some(f)).fold(e => fail(e.mkString("; ")), identity)
      assertEquals(c.llm.provider, LlmProviderKind.Bedrock)
      assertEquals(c.llm.modelId, "claude-test-model-9")
      assertEquals(c.llm.effectiveModelId, "anthropic.test-model-v1")
    finally Files.deleteIfExists(f)
  }

  test("PromptSet.load works from an absolute prompts directory outside the working directory") {
    val tmp = Files.createTempDirectory("opt-scholarchain")
    try
      val copy = tmp.resolve("prompts")
      val s    = Files.walk(promptsDir)
      try
        s.iterator.asScala.foreach { p =>
          val t = copy.resolve(promptsDir.relativize(p).toString)
          if Files.isDirectory(p) then Files.createDirectories(t) else Files.copy(p, t)
        }
      finally s.close()
      assert(copy.isAbsolute)
      val cfg      = load(None).fold(e => fail(e.mkString("; ")), identity)
      val fromAbs  = PromptSet.load(copy, cfg.prompts).fold(e => fail(e), identity)
      val fromRepo = PromptSet.load(promptsDir, cfg.prompts).fold(e => fail(e), identity)
      assertEquals(fromAbs.versions, fromRepo.versions)
    finally deleteTree(tmp)
  }
