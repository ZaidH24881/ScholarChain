# Phase 11, work order 12: rag findings with failing adversarial tests (repair loop, round 1)

Owner: `rag-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` repair loop; `work-order-07-report.md` failures 1 to 5; `work-order-04-report.md` (B04-1, B04-7); `work-order-04b-report.md` (B04b-3, B04b-7).
Territory: `modules/rag/**` and `prompts/**`. The adversarial tests under `tests/**` belong to test-engineer. Read them, but never edit them.

Read first: `docs/agent-runs/phase-11/common-rules.md` (binding). Use one command per Bash call, with no pipes, redirects, chains or background runs. Use `rg -F` fixed strings only, with no `(`, `)`, backslash, `$`, `>` or `|`. Run sbt from the repository root, narrow tasks only.

## Findings (only these)
1. **B04-1 (major).** A SEMANTIC_DESCRIPTION claim that states a graph fact, or cites a graph-fact evidence ID, is labelled VERIFIED. A semantic claim that names a coauthorship absent from the graph also verifies. Fix `Verification.scala` so that a SEMANTIC_DESCRIPTION is VERIFIED only when it cites at least one semantic item and asserts no graph or relational fact, such as a coauthorship, a count, a rank, or a bridge or community role, that is not backed by a cited graph fact. Keep its text out of the summary otherwise.
   Failing tests:
   - `RagModelOutputAdversarialSuite` "14. B04-1: ..."
   - `RagModelOutputAdversarialSuite` "14. B04-1 (related): ..."
2. **B04b-3 (minor).** Graph facts dropped by the evidence bound are not disclosed. Report the drop in the answer, as missing evidence or a disclosure.
   Failing test: `RagModelOutputAdversarialSuite` "14. B04b-3: ...".
3. **B04-7 (minor).** A synthesis failure is reported as "The planner output failed validation". Use a stage-correct explanation.
   Failing test: `RagModelOutputAdversarialSuite` "13. B04-7: ...". Also fix the claim in the explain view comment. That comment is in `modules/services`, which service-engineer owns: report it, do not edit it.
4. **B04b-7 (minor).** The planner retry note echoes a key the model chose (`unexpected '<key>'`). Make the retry note and the error text carry no model-chosen text.
   Failing test: `RagModelOutputAdversarialSuite` "13. B04b-7: ...". Also correct `prompts/schemas/semantic-context-block-v1.md:17-18` about runtime evidenceIds.

Each fix also needs a module feature test under `modules/rag/src/test/**` that fails without the fix. If a fix needs a prompt or schema version bump, bump it and update the allowlists consistently. If you believe a failing adversarial test encodes the wrong expectation, do not change the code to fit it. Stop and report your reasoning; the orchestrator escalates disagreements (R9).

## Commands
- `sbt -batch rag/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.RagModelOutputAdversarialSuite scholarchain.tests.adversarial.RagRetrievalAdversarialSuite"`
- `sbt -batch services/test` (services consumes rag)
- `sbt -batch scalafmtCheckAll`

## Report
Use your role's report contract, with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
