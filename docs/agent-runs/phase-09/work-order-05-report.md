# Phase 9, work order 05 report (code-reviewer), transcribed by the orchestrator

VERDICT: REQUEST_CHANGES. 4 majors and 8 minors, all owned by rag-engineer. No findings in the core or storage changes that were read.

## Majors
- **M1. Unverified text reaches the summary** (Pipeline.scala:228; Workflow.scala:56-60, 97-99, 150-152; Verification.scala:193-206). There are four routes:
  - (a) Model `missingEvidence` strings without digits are printed as "Missing evidence: …".
  - (b) A digit-free MISSING_EVIDENCE claim is kept as PARTIALLY_SUPPORTED (R1Absent).
  - (c) A graph-fact claim with no values that cites any graph fact, of any kind, is kept (R9). R4 checks only that some graph fact is cited.
  - (d) R8 keeps a claim when one value matches and another is NotFound, so the unmatched number stays in the text.

  Repair direction: drop or re-check model `missingEvidence`; graph-fact claims must carry checkable values and cite a fact of a matching kind; any NotFound value makes the claim UNSUPPORTED.
- **M2. Quantity without a researcherId or window matches any row** (Verification.scala:112-118; answer-synthesis-output-v1.json:56). An empty `ends` set is a subset of anything, so 97 attributed to the wrong researcher is VERIFIED. Names in the text are never compared with `researcherIds`.
- **M3. Homonym probe limit hides candidates** (Resolver.scala:76-78, 99-103; conf `homonym-probe-limit = 20`). For "Wei Wang", where the slice holds 0003 and 0137, the probes find only 0003. The name then resolves silently as "single-candidate". This violates rulings-03 item 2.
- **M4. The benchmark's expected answers come from the code under test** (Generator.scala:62, 161-204; Scoring.scala:145-151). The expected ambiguous candidates come from `ResearcherResolver.candidates`, and the expected rankings come from the new rank index. So resolution=1.0 is circular. Metric, edge, component and community expectations come from direct key reads and are fine. Deterministic and semantic scores are kept separate correctly.

## Minors
1. `AnswerResponse.claims` keeps the text of removed UNSUPPORTED and CONFLICTING claims, which contradicts the comment at Verification.scala:35-37.
2. COMMUNITY_ANALYSIS passes the plan `limit` (capped at 10) as the neighbour-community limit, above `neighbour-limit = 5`. Storage still bounds it.
3. The model's `unsupportedReason` is copied into the abstention summary unchecked.
4. Dataset strings (titles, names) sit in the "GRAPH_FACTS (authoritative)" prompt section outside the untrusted markers.
5. Graph facts truncated by max-graph-facts or the token budget are not disclosed as missing.
6. The RuntimeWorkflowSuite PATH_HOP "every claim fails" test exercises R3 (an unknown ID). No test covers M1 or M2.
7. rag main imports the concrete `LocalRuntime`. The reviewer accepts this for Phase 9, but the adapters should move to the composition root before the AWS adapters arrive.
8. `--budget-usd Infinity` crashes BenchmarkMain with NumberFormatException before any call. It is not a bypass.

## Found sound
- Cypher is parameterized and run-scoped.
- Plan operations are allowlisted, and limits and depth are clamped.
- `BudgetedLlm` checks the call limit and the worst-case budget before every attempt; retries are bounded.
- The API key is used only in `x-api-key`; errors are redacted, and the audit holds neither the question text nor the key.
- The audit contents are complete.
- Rank-key encoding, ties, active-run filtering and the page bound are correct.
- AWS `queryIndex` is correct.
- The ER SHA-256 check is in place.
- Ownership is consistent.

## Not read
- Storage tests, core test changes, query-planner-v1.md, the query-plan and audit schemas, the benchmark spec files, QuestionTemplates.scala, NameFold.scala, RuntimeConfig.scala, and the work-order-02 report.
- M3 depends on the data; the reviewer could not check homonym numbering in the slice.

## Commands run
48 tool calls, all Read, Glob or Grep (listed in the agent's report).
