# Phase 11, work order 12 report (rag-engineer): B04-1, B04b-3, B04-7, B04b-7. Archived and summarized by the orchestrator, 2026-11-20. Results are as the agent reported them.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending)
OWNER: rag-engineer

Refusal (control rule 12): `rg -F -A 4 -e "B04-1 |" -e "B04-7 |" docs/agent-runs/phase-11/work-order-04-report.md` was refused. Verbatim: "ScholarChain policy BLOCKED this action. Blocked: Executing 'docs/agent-runs/phase-11/work-order-04-report.md' is denied: it is not an approved script location. ... Phase evidence under docs/agent-runs/** is never executable." The cause was a banned `|` in the search pattern, which is the known false positive. The agent did not retry it, and it says the repair did not depend on that read. Policy owner: factory-engineer and the human. Under the banned-character rule, no ruling is needed.

FILES CREATED: `modules/rag/src/test/scala/scholarchain/rag/RuntimeRepairSuite.scala` (6 feature tests).
FILES MODIFIED (rag): `runtime/Verification.scala`, `runtime/Model.scala`, `runtime/Planner.scala`, `runtime/Synthesis.scala`, `runtime/Pipeline.scala`, `runtime/EvidenceBuilder.scala`, `schema/JsonSchema.scala`, the test `SemanticContextSuite.scala` (one assertion matched the old error text), and `prompts/schemas/semantic-context-block-v1.md` (documentation only). Five files were reformatted by `sbt rag/scalafmtAll` through the shell.

Behaviour changes:
- B04-1 adds two verifier rules, applied after R5.
  - R5a: a SEMANTIC_DESCRIPTION that cites no semantic item is UNSUPPORTED.
  - R5b: a SEMANTIC_DESCRIPTION whose text or uncertainty asserts a graph or relational fact is UNSUPPORTED. Bundle names are removed, then a lexical term list is matched: coauthorship and collaboration terms, graph terms, superlatives, and shared-work phrases.
  - Any relational statement must use a graph-fact kind.
- B04b-3: dropped graph facts add the missing-evidence entry "N of M graph facts were left out by the evidence bounds, so the facts shown may be incomplete". The summary states it.
- B04-7: the explanation names the failing stage, "The query planner output ..." or "The answer synthesis output ...". The error code is unchanged.
- B04b-7: schema errors count unexpected keys ("$at: N unexpected key(s)"), and rule errors name the slot only. No text chosen by the model reaches retry notes, audit errors or abstention details.
- Prompt, schema and model versions are unchanged. The allowlist of operations is unchanged.

Narrow results after formatting: `rag/test` Total 124, Failed 0. The two Rag adversarial suites: Total 33, Failed 0; all 5 WO 07 rag failures now pass. `services/test` Total 63, Failed 0, run before formatting. `scalafmtCheckAll` success. The agent did not revert the fixes to watch the new tests fail; it argues they fail without the fixes by construction.

Risks reported:
- R5b is lexical and conservative. It wrongly removes benign descriptions ("pathology", "most of her work") and misses paraphrases ("a close associate of X"). Real model output may lose more semantic claims than before. The orchestrator flags this for the code-review re-read.
- Only dropped graph facts are disclosed. Dropped semantic items still appear only in the audit.
- Core plan validation messages (Pipeline corePlan) were not checked for model-chosen topic, venue or institution text.

Follow-up for service-engineer, recorded as minor B04-7b: the `Views.scala:161-164` comment ("no planner error text") is wrong, because `explain` copies `abstention.explanation` (line 190). After this repair that text is fixed validator text with no model-chosen content.
