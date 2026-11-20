# Phase 11, work order 01: adversarial tests, part A1 (data plane)

Owner: `test-engineer`
Issued by: orchestrator, 2026-11-19. Authority: `prompt.md`, work order A, and rulings R1, R2, R6, R7.
Territory: `tests/**` only (test sources, test resources, test fixtures). Any change under `src/main`, under `modules/**/src/test`, to build definitions, configuration, or agent and hook files is an ownership violation (R6).

Read first: `docs/agent-runs/phase-11/common-rules.md` (binding), `prompt.md` (work order A, verbatim), and the existing suites under `tests/adversarial/src/test/scala/scholarchain/tests/adversarial/` and `tests/contracts/src/test/scala/`. Extend or reuse them; do not duplicate what they already cover. Note what each existing suite already covers in your coverage list.

## Scope of part A1
Work order A is split into three sequential parts so that one sbt runs at a time. Part A1 covers these required categories (numbers follow `prompt.md`):
1. Malformed and truncated DBLP XML.
2. Unicode normalization and confusable characters.
3. Duplicate and conflicting DOI records.
4. Common author names and reordered author lists.
5. Very large blocking groups.
6. Coauthor edges with unresolved or conflicting researcher endpoints.
7. Empty and disconnected graphs.
8. Distinct-degree, component, shortest-path, bridge, and k-core known-graph cases (hand-computed expected values, small graphs).
9. Large-team pair expansion (n*(n-1)/2, the team cap and what happens above it) and common-name researcher-resolution cases.

Modules under test: `core`, `hadoop`, `entity-resolution`, `spark`. Parts A2 (storage and rag) and A3 (services and cross-cutting) follow in later work orders.

## Requirements
- Each test asserts a concrete expected value or a typed rejection, not merely non-null or non-empty. A test that would pass if the behavior broke does not count.
- Call production code through its public API from the test projects (`adversarialTests`, `contractTests`, `integrationTests`, `endToEndTests`). Spark tests use a local SparkSession kept small; reuse any existing test-session helper pattern.
- Keep data bounded and deterministic (fixed seeds, small fixtures). Keep each suite fast; the full check limit is 480 s for everything.
- When a test exposes a production defect, leave it failing. Do not weaken, skip, or tag it away. Record it in FAILURES with the observed value, the expected value, why you expect it (spec section, contract, or invariant), and the owning agent from `docs/agents.md`.
- Name tests so the coverage matrix can cite them: `"<category number>. <what is asserted>"` is a good form.

## Commands
Run `sbt -batch adversarialTests/test` (and the other test projects you changed) and `sbt -batch scalafmtCheckAll` after your last change. Copy the exact `Passed`/`Failed` summary lines into the report.

## Report
Use your role's report contract. In addition:
- COVERAGE BY REQUIREMENT: for each of categories 1 to 9, list `suite :: test name` and the production function each test calls. Mark gaps explicitly as `GAP: <reason>`.
- FAILURES: one line per failing test, as in the contract.
- RISKS: residual risks you could not test without live AWS, a cluster, or production changes.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)` once your narrow runs are done.
