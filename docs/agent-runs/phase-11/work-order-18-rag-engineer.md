# Phase 11, work order 18: answer-synthesis-v3 (B16a-1, prompt part), rag side

Owner: `rag-engineer`, fresh context.
Issued by: orchestrator, 2026-11-20. Authority: `work-order-16a-report.md` (B16a-1 minimum repair) and `work-order-17-report.md` (proposed sequencing).
Territory: `modules/rag/**`, `prompts/**`.

Read first: `common-rules.md` (binding), `work-order-17-report.md`, `prompts/runtime/answer-synthesis-v2.md`, `modules/rag/src/main/resources/scholarchain-rag.conf`.

## Required
1. Add `prompts/runtime/answer-synthesis-v3.md`: v2 plus the rule-6 text proposed in `work-order-17-report.md`. Keep v2 unchanged as a historical file. The output schema stays `answer-synthesis-output-v2`.
2. Switch `scholarchain-rag.conf:175` to v3, and update every rag allowlist, audit and version reference consistently.
3. Update the rag tests that name v2 (RuntimeStagesSuite:44, RuntimeVerifierSubjectSuite:597, and any others you find). Add a module test that the loaded synthesis prompt is v3 and contains the new SEMANTIC_DESCRIPTION rule.
4. **Expected:** `services/test` will fail on the three frozen API examples that embed the v2 name and hash. Service-engineer updates them next (WO 19). Report the exact v3 prompt name and `sha256` hash as the services examples will see it, plus the failing services test names. Do not touch `modules/services/**`.

## Commands
- `sbt -batch rag/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.RagModelOutputAdversarialSuite scholarchain.tests.adversarial.RagRetrievalAdversarialSuite"`
- `sbt -batch services/test`: expected to fail only in ApiExamplesSuite; report which tests.
- `sbt -batch scalafmtCheckAll`

## Report
Use your role's report contract. Set `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: service-engineer (WO 19 examples), then orchestrator (full sbt check)`.
