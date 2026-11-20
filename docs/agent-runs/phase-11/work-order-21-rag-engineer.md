# Phase 11, work order 21: R5b coverage regression (repair loop, round 3 on B04-1, the last round under R9)

Owner: `rag-engineer`, in a fresh context.
Issued by: orchestrator, 2026-11-20. Authority: `work-order-20-report.md` (B20-1 major; B20-2 and B20-3 minor).
Territory: `modules/rag/**`, `prompts/**`. Never edit `tests/**`.

Read first:
- `docs/agent-runs/phase-11/common-rules.md` (binding: one command per Bash call; no pipes, redirects, chains or background runs; `rg -F` fixed strings without `(`, `)`, `\`, `$`, `>`, `|`, `;`; sbt from the repository root, narrow tasks only).
- `work-order-12-report.md`, `work-order-16a-report.md`, `work-order-17-report.md`, `work-order-20-report.md`.
- `RelationalTerms.scala`, `Verification.scala`, `NameFold.scala`, `RelationalPrecisionSuite.scala`.

**This is the last round allowed on this finding. If the re-review after it is not APPROVE, the matter goes to the human.**

## Required
1. **B20-1 (major).** Restore fail-closed coverage without bringing back B16a-1.
   - A folded bundle-name possessive (name + "s", for example "ada lovelaces network") is treated like her, his, their, its.
   - Bare graph-role and metric nouns count when no topical noun follows: degree, centrality, component, community, network, cluster, and rank as a verb ("ranks highly", "ranked"). Also cover "center of the network", "high degree", "giant component" and similar.
   - Re-check the other round-1 stems named in WO 16a and WO 20 (collaborat, connect, path, edge, neighbour), so that relational uses are caught and topical uses are not.
   - Add feature tests that pass bundle names (names ≠ Nil), covering every B20-1 input, and confirm the tests fail before the fix.
   - Every sentence in the existing benign corpus must stay VERIFIED.
2. **B20-2 (minor).** Narrow the shared-work pattern so that topical "work/works/papers … with <topic>" is not removed, while "worked with X" and "published with X" still are. A practical approach is to require a person reference after "with": a bundle name, a pronoun, or "colleague(s)/coauthor(s)/students". Add these tests:
   - "Her work deals with query optimization." must stay VERIFIED.
   - "She works on databases, with a focus on indexing." must stay VERIFIED.
   - "She worked with Charles Babbage." must be removed.
3. **B20-3 (minor).** Catch active advisor verbs ("advised", "supervised", "mentored", "studied under") when followed by a bundle name or a pronoun, and catch name-possessive "student". Update the residual-risk list in the `RelationalTerms.scala` header to name every known remaining class.

If you find B20-1 cannot be closed lexically without reintroducing B16a-1, stop and say so with examples. The orchestrator will escalate the design choice (for example a structural rule for SEMANTIC_DESCRIPTION) to the human.

## Commands
- `sbt -batch rag/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.RagModelOutputAdversarialSuite scholarchain.tests.adversarial.RagRetrievalAdversarialSuite"`
- `sbt -batch services/test`
- `sbt -batch scalafmtCheckAll`

## Report
Your role's report contract, with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
