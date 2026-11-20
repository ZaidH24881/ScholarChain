# Phase 11, work order 17 report (rag-engineer): B16a-1 and B16a-2, round 2 on B04-1. Archived and summarized by the orchestrator, 2026-11-20. Results are as the agent reported them.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending; v3 prompt routing)
OWNER: rag-engineer

## Fix
- **New file** `modules/rag/src/main/scala/scholarchain/rag/runtime/RelationalTerms.scala` holds a precise R5b matcher.
- **Verification.scala** no longer uses the prefix stem list. `relationalTerms` now delegates to `RelationalTerms.find`, with the same signature.
- **Matching rules.** Matching runs on NameFold text after bundle names are removed, and on whole words only. The matcher counts:
  - coauthor and co- verbs, collaborate, partner, "jointly", joint plus paper or work, "together with", "alongside", "teamed" and "team up";
  - shared-work patterns, colleague, advisee and mentee, advisor/student/associate constructions;
  - whole-word superlatives, with exclusions such as "most of", "on top of" and "leading to";
  - rank constructions;
  - graph-role nouns, but only in relational constructions (a possessive, "same community", "bridge between", "connected to", "path from", and similar), and not when a topical noun follows.
- **Uncertainty text is still scanned**, because a kept claim's uncertainty is shown to the user. It uses the same precise matcher.
- **RuntimeRepairSuite** (the agent's own module test): one assertion expected "Edgeworth" to match the stem `edge`, which is exactly the prefix behaviour B16a-1 rejects. It now uses the name "Ada Most" instead.

## Tests
**New `RelationalPrecisionSuite.scala`** (5 tests):
1. 16 benign topic and profile sentences produce no terms. They include every phrase named in the work order, plus "most of her work", "on top of", "collaborative filtering", "shortest path algorithms", "nearest neighbor search", "k-core decomposition" and others.
2. The relational set is found.
3. The B16a-2 paraphrases are found: co-wrote, co-supervised, doctoral advisor, advised by, close colleague of, teamed up, alongside, close associate of, her students.
4. A workflow made only of benign semantic claims is VERIFIED with no abstention.
5. Every relational claim is UNSUPPORTED with reasons exactly [R5b] and abstains with ALL_CLAIMS_FAILED. A benign text paired with a relational uncertainty is also caught.

**Before the fix:** Total 5, Failed 4 ("networks" and "edge" matched; co-wrote missed; community detection removed; "teamed up" verified). **After the fix:**

| Suite | Total | Failed |
|---|---|---|
| rag/test | 129 | 0 |
| RagModelOutput + RagRetrieval adversarial (expectations unchanged) | 33 | 0 |
| services/test | 80 | 0 |

`scalafmtCheckAll` passed. There were no refusals; one zsh glob error came from the agent's own arguments.

## Not done: answer-synthesis-v3
The agent stopped per the work order, because the version change reaches outside `modules/rag/**` and `prompts/**`. The services frozen API examples embed the synthesis prompt version and hash:
- `modules/services/src/test/resources/api-examples/explain-response.json:78-79`
- `query-response-sync.json:54, 70`
- `job-result-response.json:54, 70`

These are owned by service-engineer. Proposed sequence:
1. rag-engineer adds `prompts/runtime/answer-synthesis-v3.md` (v2 is kept), switches `scholarchain-rag.conf:175`, and updates the rag tests that name v2 (RuntimeStagesSuite:44, RuntimeVerifierSubjectSuite:597). The output schema stays v2.
2. service-engineer regenerates the three examples.

Proposed v3 rule-6 text: "SEMANTIC_DESCRIPTION text and uncertainty describe research topics and profile content only. They must not state relations between researchers (coauthorship, collaboration, advising, colleagues, working with or alongside anyone), counts, ranks, superlatives about researchers, or graph roles (connections, paths, communities, components, k-core, bridges, centrality). State such facts only with a graph-fact kind that cites GRAPH_FACTS."

## Risks reported
R5b is still lexical. Residual false negatives include "worked closely with" beyond three words, "shares a lab with" and "her circle". Residual false positives, which fail closed, include "works with relational data", "top conferences", "industry partners" and "her network of sensors". R5a, R7 and idsOut still narrow any leak. Until v3 ships, the model is not told to keep relations out of semantic text.
