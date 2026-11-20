# Phase 11, work order 07: adversarial tests, part A2 (storage and rag)

Owner: `test-engineer`, in a fresh context.
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` (work order A) and rulings R1, R2, R6, R7.
Territory: `tests/**` only (R6).

Read first:
- `docs/agent-runs/phase-11/common-rules.md` (binding).
- `prompt.md`.
- `work-order-01-report.md`: your predecessor's part A1, plus the process deviations recorded there, which must not recur.
- The relevant review findings in `review-report.md` and in `work-order-03-report.md`, `-03b-`, `-04-` and `-04b-report.md`. Turn each reviewer failure scenario in your categories into a test where you can: a reviewer finding is a candidate defect, and a failing test confirms it.

## Process (restated; WO 01 broke these)
- One command per Bash call. No pipes (`|`), no redirects, no `&&` chains, no background runs, no `tail`. Run every sbt task in the foreground.
- If the console cuts off sbt output, read the JUnit XML under `tests/*/target/test-reports/` with Read. Do not rerun sbt in the background.
- Use `rg -F` with fixed strings only, never a regex.

## Scope of part A2 (category numbers follow `prompt.md`)
10. Missing topic, institution, abstract, or researcher-profile metadata (rag semantic context and storage reads).
11. Duplicate vector keys and stale model versions (storage S3 Vectors loader and reads; rag embedding model versioning).
12. Prompt injection in title, abstract, and full-text chunks. Use fake LLM and embedding clients. Assert that injected text never changes the plan, never becomes an instruction, and never produces a VERIFIED claim.
13. LLM malformed JSON and fabricated identifiers. Cover the planner and synthesis replies: invalid JSON, schema violations, unknown evidence IDs, and researcher IDs that are not in the bundle.
14. Unsupported answer claims. Include the B04-1 scenario: a SEMANTIC_DESCRIPTION claim that states a graph fact and cites a graph-fact ID. Also cover B04b-3, where dropped facts are not disclosed.
15. Neptune timeout, using fakes or stubs at the existing client seams.
16. DynamoDB conditional-write conflict, using fakes at the existing seams. Include the ambiguous retry after a successful put (B03-11).
17. S3 Vectors throttling or transient failure, using fakes at the existing seams.

Also add these test-engineer items from the review:
- B04b-6: a drift test that `rag` NameFold equals entity-resolution TextFold.fold on an adversarial corpus.
- B03b-8: an adversarial case for index lag or eventual consistency at the storage read seam, where the seams allow it.
- B05-12: make `TestSourceHygieneSuite` fail on a test file that is not valid UTF-8 instead of skipping it. This is your own suite.

## Requirements
These are unchanged from WO 01: concrete assertions only; leave failing tests failing and report each one with its owner; never weaken a test; keep the data bounded and deterministic; name tests `"<category>. <assertion>"`; use no live AWS and no paid API.

## Commands
- `sbt -batch adversarialTests/test`, plus any other test project you changed.
- `sbt -batch scalafmtCheckAll`.

## Report
Use your role's report contract. Include COVERAGE BY REQUIREMENT for categories 10 to 17 and the three extra items, with `suite :: test`, the production function under test, and `GAP:` where there is no test. Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
