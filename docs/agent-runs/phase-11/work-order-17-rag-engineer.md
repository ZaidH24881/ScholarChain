# Phase 11, work order 17: R5b over-removal (repair loop, round 2 on B04-1)

Owner: `rag-engineer`, fresh context.
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` repair loop; `work-order-16a-report.md` (B16a-1 major, B16a-2 minor). This is round 2 on finding B04-1; R9 allows at most 3 rounds.
Territory: `modules/rag/**` and `prompts/**`. Tests under `tests/**` belong to test-engineer: read them, never edit them.

Read `docs/agent-runs/phase-11/common-rules.md` first; it is binding. One command per Bash call. No pipes, redirects, chains or background runs. `rg -F` fixed strings must not contain `(`, `)`, `\`, `$`, `>`, `|` or `;`. Run sbt from the repository root, narrow tasks only.

Also read `work-order-12-report.md` (your predecessor's R5a/R5b design), `work-order-16a-report.md`, `Verification.scala`, `NameFold.scala`, and `prompts/runtime/answer-synthesis-v2.md`.

## Findings
1. **B16a-1 (major).** The R5b stems match word prefixes. For example, `top` matches "topics", `most` matches "mostly", and `network`, `path`, `edge`, `cluster`, `rank`, `communit`, `component` and `degree` match ordinary CS research-area words. The uncertainty text is scanned too. As a result, grounded topic and profile descriptions are judged UNSUPPORTED, and semantic-only answers abstain.
   Required:
   - Keep R5b as a fail-closed backstop for real relational and graph assertions.
   - Use whole-word matching for superlatives and short generic stems.
   - Do not treat research-area nouns as graph assertions on their own. "neural networks", "edge computing", "community detection", "pathology", "ranking functions" and "graph clustering" as topics must stay VERIFIED.
   - Relational forms must still be caught: "coauthored with X", "the strongest bridge", "ranked first", "most central", "in the same community as", "connected to".
   - Decide whether scanning the uncertainty text is needed. If you keep it, apply the same precision.
   - Add module feature tests that fail on the current code, covering a corpus of benign topic and profile descriptions (at least those named above, plus "Her research topics include query optimization" and "She mostly works on databases") and the relational set above. Show that the tests fail before the fix.
   - Add an instruction to the synthesis prompt that SEMANTIC_DESCRIPTION text must not state relations, counts, ranks or graph roles. That is a new prompt version, `answer-synthesis-v3`. Update the version allowlists, the configuration that selects the prompt, and the audit consistently. Keep v2 in place as a historical file. If the version change touches anything outside `modules/rag/**` and `prompts/**`, stop and report it.
2. **B16a-2 (minor).** Paraphrases get through: "co-wrote" folds to "cowrote"; "doctoral advisor", "colleague", "teamed up" and "alongside" are not caught. Narrow this where it is cheap (co- prefixes; advisor, student and colleague terms). Record any residual risk.

If you believe the reviewer's expectation is wrong, stop and explain. Do not weaken the adversarial tests' expectations: every RagModelOutput and RagRetrieval test must still pass.

## Commands
- `sbt -batch rag/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.RagModelOutputAdversarialSuite scholarchain.tests.adversarial.RagRetrievalAdversarialSuite"`
- `sbt -batch services/test`
- `sbt -batch scalafmtCheckAll`

## Report
Your role's report contract, with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
