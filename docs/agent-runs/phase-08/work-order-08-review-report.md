# Phase 8, work order 08 review report (code-reviewer): narrow re-review of M1

Transcribed by the orchestrator (2026-11-18). **VERDICT: APPROVE.** No critical or major findings; M1 fixed.

1. Reload on model change verified: skip requires same runId, logical content, and `embeddingModel` label (`provider/modelId@modelVersion/outputDimension`, all four `EmbeddingModel` fields) (`VectorLoader.scala:241-248`, `Embedding.scala:30-37`); CURRENT stores it (391-402); per-key compare uses label plus input type (`S3Vectors.scala:226-227`), so no old-model vector is reused or re-stamped; replacements logged and read back. Pre-change CURRENT without the field is never skipped. Unchanged model still skips before scan or embedding.
2. `VectorSearch.sameModel` (`VectorLoader.scala:631-643`) fails closed with non-retryable `EmbeddingModelMismatch`; rag call sites unchanged (`SmokeRunner.scala:86, 107`; `SmokeTestMain.scala:122, 130-137`).
3. DynamoDB and Neptune records and history key `LOAD#<id>` unchanged; `fromItem` optional and string-checked; `recordLoad` replay requires matching model; same-run model reload gives `PointerOutcome.Unchanged` (asserted, `S3VectorsSuite.scala:428`).
4. Both new tests would fail without the fix (read, not run).

Observations below major (not findings): history keeps one item per manifest and model (A → B → A replays the A item as Unchanged; CURRENT correct); a same-run model reload that ends Partial or Failed leaves both models' vectors under the active run, and searches fail closed (availability, not correctness; as WO02 risk 1).

Evidence considered: `check-02-evidence.txt` (1,276 passed, 0 failed, 252 s, 04:19:06).
