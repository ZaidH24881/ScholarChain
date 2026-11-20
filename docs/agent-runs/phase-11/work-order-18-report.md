# Phase 11, work order 18 report (rag-engineer): answer-synthesis-v3. Archived and summarized by the orchestrator, 2026-11-20. Results are as reported by the agent.

STATUS: BLOCKED-ON (service-engineer WO 19, then orchestrator)
OWNER: rag-engineer

Changes:
- New `prompts/runtime/answer-synthesis-v3.md`. It is v2 byte for byte except for the heading and the WO 17 rule-6 text, which is appended to rule 6. v2 is unchanged (sha256 898ce154…642fa2). The output schema stays `answer-synthesis-output-v2`.
- `scholarchain-rag.conf`: `synthesis = "runtime/answer-synthesis-v3.md"`. `Synthesis.scala` has a comment change only.
- Rag tests updated: `RuntimeStagesSuite.scala:44` and `RuntimeVerifierSubjectSuite.scala:597`.
- New `SynthesisPromptV3Suite.scala` (3 tests): v3 is loaded, with version, path, hash, rule text, schema and audit versions checked; v2 can still be loaded without the rule; the system prompt sent to the stub LLM contains the rule.
- No other version reference names the synthesis prompt. `PromptSet.versions` reads it from the file.

v3 hash: `sha256:d1748be8d4c77832a4e655ac82ab85bc3c231705514a970887ecd6bb008427c8`. This is `shasum -a 256` of the file. Running the same method on the v2 file reproduces the frozen v2 hash.

Narrow results:

| Run | Result |
|---|---|
| `rag/test` | Total 132, Failed 0 |
| Rag adversarial suites | 33/33 |
| `services/test` | Total 80, Failed 4, all in ApiExamplesSuite (expected) |
| `scalafmtCheckAll` | success on the second run, after a format fix |

The 4 failing ApiExamplesSuite tests are the match tests for query-sync, job-result and explain, plus "field changes fail". The diff shows only the version string. The first name was read from the output; the other three were reconstructed from the template.

No refusals.

Risk: whether v3 reduces relational leakage in real model output was not measured, because Phase 11 makes no paid calls. That measurement is deferred to the groundedness evaluation.
