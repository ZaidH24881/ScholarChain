# Phase 11, work order 04b: supplementary review of the rag code WO 04 did not cover

Owner: `code-reviewer` (fresh context). Shared instructions: `work-order-02-code-reviewer-template.md` (binding). Finding ids: `B04b-<n>`.
Read-only. Use Read, Grep, and Glob.

Context: WO 04 (`work-order-04-report.md`, read it first) reviewed services in full and part of rag runtime. It left these uncovered. Review them now, applying all twelve items:
- `modules/rag/src/main/scala/scholarchain/rag/runtime/`: Planner.scala, GraphStages.scala, EvidenceBuilder.scala, Model.scala, RuntimeConfig.scala, NameFold.scala.
- `modules/rag/src/main/scala/scholarchain/rag/`: the benchmark, ingest, embedding, chunking, context, smoke, templates, and schema packages (including JsonSchema.scala).
- `prompts/**`: every file except `prompts/runtime/answer-synthesis-v2.md` (lines 40 to 69 were reviewed). Check for prompt-injection resistance (retrieved text treated as data, never instructions), schema versions that match the code, and claims the verifier does not enforce.
- Tests: `modules/rag/src/test/**` and `modules/services/src/test/**` for item 10 (tests that would pass with the behavior broken), including `ApiExamplesSuite.scala`.

Do not repeat WO 04's findings. Cite them when a new finding extends one.
