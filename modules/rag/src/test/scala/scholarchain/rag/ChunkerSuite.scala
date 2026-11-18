package scholarchain.rag

import scholarchain.core.*
import scholarchain.rag.chunking.*
import scholarchain.rag.config.ChunkingConfig
import scholarchain.rag.embedding.Utf8UpperBoundEstimator
import RagTestSupport.*

class ChunkerSuite extends munit.FunSuite:

  private val estimator = Utf8UpperBoundEstimator(ragConfig.embedding.perTextOverheadTokens)
  private val permitted = TextLicense.Permitted("OPENALEX", "CC0-1.0")

  /** Synthetic long text: paragraphs of distinct sentences, well over 4,096 code points. */
  private val long: String =
    (1 to 6)
      .map(p =>
        (1 to 12)
          .map(s =>
            f"Paragraph $p%d sentence $s%02d says something about collaboration graphs and bridges."
          )
          .mkString(" ")
      )
      .mkString("\n\n")

  test("every real Phase 8 unit yields exactly one chunk whose ID is the summary ID") {
    val chunker = Chunker(ragConfig.chunking, estimator)
    resource("fixtures/phase8-units.jsonl").split("\n").filter(_.nonEmpty).foreach { l =>
      val s  = ok(Json.decode[SemanticSummary](l))
      val cs = chunker.chunk(ChunkSource(s.summaryId, s.text, permitted)).toOption.get
      assertEquals(
        cs.map(c => (c.chunkId, c.text, c.contentHash)),
        Vector((s.summaryId, s.text, s.contentHash))
      )
      assert(cs.head.estimatedTokens < ragConfig.embedding.maxTokensPerText)
    }
  }

  test(
    "synthetic long text is split at sentence boundaries with bounded overlap, IDs, and hashes"
  ) {
    assert(long.codePointCount(0, long.length) > SemanticSummary.MaxTextCodePoints)
    val cfg = ChunkingConfig(
      "chunking-v1",
      maxTokensPerChunk = 900,
      overlapTokens = 200,
      maxChunksPerUnit = 32
    )
    val chunker = Chunker(cfg, estimator)
    val cs      =
      chunker.chunk(ChunkSource("ss:unit", long, permitted)).fold(r => fail(r.toString), identity)
    assert(cs.size > 3, cs.size.toString)
    assertEquals(cs.map(_.chunkId), cs.indices.map(i => f"ss:unit#c${i + 1}%04d").toVector)
    cs.foreach { c =>
      assertEquals(c.text, long.substring(c.start, c.end))
      assertEquals(c.contentHash, StableHash.contentHash(c.text))
      assert(c.estimatedTokens <= cfg.maxTokensPerChunk, c.estimatedTokens.toString)
      assertEquals((c.count, c.policyVersion), (cs.size, "chunking-v1"))
    }
    // every chunk but the last ends at a sentence end; chunks cover the text in order
    cs.init.foreach(c =>
      assert(".!?".contains(long.substring(c.start, c.end).trim.last), c.text.takeRight(20))
    )
    assertEquals((cs.head.start, cs.last.end), (0, long.length))
    val pairs = cs.zip(cs.tail)
    pairs.foreach { (a, b) =>
      assert(b.start <= a.end && b.end > a.end, s"$a / $b")
      val overlap = long.substring(b.start, a.end)
      assert(overlap.isEmpty || estimator.estimateTokens(overlap) <= cfg.overlapTokens, overlap)
    }
    assert(pairs.exists((a, b) => b.start < a.end), "some chunk overlaps its predecessor")
    // deterministic
    assertEquals(chunker.chunk(ChunkSource("ss:unit", long, permitted)), Right(cs))
  }

  test("text without spaces is cut on code points, never inside a surrogate pair") {
    val text = "𝔸" * 3000 // MATHEMATICAL DOUBLE-STRUCK CAPITAL A, a surrogate pair
    val cfg  = ChunkingConfig("chunking-v1", 2000, 100, 64)
    val cs   = Chunker(cfg, estimator).chunk(ChunkSource("k", text, permitted)).toOption.get
    assert(cs.size > 1)
    cs.foreach { c =>
      assert(!Character.isLowSurrogate(c.text.charAt(0)), "chunk starts inside a pair")
      assert(
        !Character.isHighSurrogate(c.text.charAt(c.text.length - 1)),
        "chunk ends inside a pair"
      )
    }
  }

  test("the license gate refuses text that may not be embedded; the chunk count is bounded") {
    val chunker = Chunker(ragConfig.chunking, estimator)
    assertEquals(
      chunker.chunk(
        ChunkSource("k", long, TextLicense.NotPermitted("abstract license forbids reuse"))
      ),
      Left(ChunkRefusal.LicenseNotPermitted("abstract license forbids reuse"))
    )
    assertEquals(
      chunker.chunk(ChunkSource("k", "short", TextLicense.NotPermitted("no"))).left.map(_.wire),
      Left("LICENSE_NOT_PERMITTED")
    )
    val tight = Chunker(ChunkingConfig("chunking-v1", 900, 100, 2), estimator)
    assert(
      tight
        .chunk(ChunkSource("k", long, permitted))
        .left
        .exists(_.isInstanceOf[ChunkRefusal.TooManyChunks])
    )
    assertEquals(chunker.chunk(ChunkSource("k", "   ", permitted)), Left(ChunkRefusal.EmptyText))
  }
