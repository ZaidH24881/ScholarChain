# Phase 02 — Review 01 — code-reviewer: all Phase 2 changes since tag `phase-01`

Human request (2026-11-12): review all Phase 2 changes since `phase-01` (b1654e7). Report only major findings as blocking; list minor ones separately. Do not edit anything.

## Scope (all uncommitted)

**Modified tracked files** (`git diff phase-01 -- CLAUDE.md docs/agents.md .claude/hooks/`; verbatim patch at `docs/agent-runs/phase-02/work-order-07.patch`, which also contains the work-order-04 hunk):
- `CLAUDE.md` — work order 04 "Runtime platform invariants" section; work order 07 acceptance-rule paragraph under "Definition of done"
- `docs/agents.md` — control rule 11, hooks-table row for `verify-tests-ran.sh`, known limitation 13
- `.claude/hooks/verify-tests-ran.sh`, `.claude/hooks/tests/hooktest.sh` — main-session Stop union check and 16 new tests [corrected 2026-11-12 from "17"; 41 + 16 = 57]

**New untracked files:**
- Build: `build.sbt`, `project/Versions.scala`, `project/build.properties`, `project/plugins.sbt`, `project/project/ledger.sbt`, `.scalafmt.conf`, `.gitignore`, `docker/services/Dockerfile`
- Tests: `tests/contracts/src/test/scala/scholarchain/tests/contracts/JsonLibraryContractSuite.scala`, `.../Tags.scala`
- Placeholders (all 0 bytes; orchestrator verified none is non-empty): `.gitkeep` in `modules/{core,entity-resolution,hadoop,spark,storage,rag,services}/src/{main,test}/scala/`, `tests/{integration,end-to-end,adversarial}/src/test/scala/`, `prompts/{runtime,schemas}/`, `datasets/{scripts,schemas,samples}/`, `infra/terraform/{environments,modules}/`, `scripts/`, `releases/`, `experiments/`, `load-tests/`, `reports/`, `docs/incidents/`

## Gate to check (from `docs/agent-runs/phase-02/prompt.md` and the build-engineer role)

1. No application logic anywhere.
2. Module graph acyclic and matches `CLAUDE.md` "Module dependency boundaries"; nothing depends on `services`; Hadoop and Spark have no compile-time link.
3. Every dependency and plugin version in the single ledger `project/Versions.scala`; no floating/dynamic/latest versions; mirrors (build.properties, .scalafmt.conf, Dockerfile FROM) consistent and guarded.
4. `sbt check` stably defined: format check, compile, all tests including non-AWS contract tests, then `markTestRun`, which writes `.claude/.last-test-run` only after tests pass. Aliases `fmt`, `check`, `packageJobs`, `dockerLocal` exist.
5. Correct scopes: Hadoop/Spark `Provided`, test libraries `Test`, logging implementation `Runtime`. One JSON library (uPickle) and one test framework (MUnit).
6. Container image: pinned Java runtime (tag + digest), non-root user, percentage-based memory flags; `dockerLocal` builds locally only, never pushes.
7. No secrets, cloud endpoints, account IDs, or deployment procedures in the build; build depends only on documented environment variables.
8. `.gitignore` excludes `.env*`, `.claude/.last-test-run`, `.claude/settings.local.json`, `*.tfstate*`, `.terraform/`, build output.
9. Ownership: each new/changed file is in its writer's territory per `docs/agents.md` (placeholders were written by their owners; build files by build-engineer; tests by test-engineer; constitutional files by factory-engineer).
10. Work order 04 rules are accurate against the evidence they cite.
11. Work order 07 hook change: correct, matches its documentation, and weakens no floor invariant (test-stop hook on Stop and SubagentStop, BLOCKED-ON/FAILED escape semantics, orchestrator's own edits still blocking, no new write or execution authority). Look for logic bugs: glob with no matches, word-splitting of paths, `set -u` failures, the `stop_hook_active` loop guard, deleted-file handling, cross-session leakage.

## Evidence (orchestrator-run; you have no shell)

- `docs/agent-runs/phase-02/review-01-sbt-check.txt`: `sbt -batch clean check` run 2026-11-12 00:52, EXIT=0, `Passed: Total 3, Failed 0, Errors 0, Passed 3, Ignored 1`, `markTestRun: updated`.
- `docs/agent-runs/phase-02/work-order-07-validate.txt`: validator EXIT=0, `335 shell-level passes, 0 shell-level failures`.
- `docs/agent-runs/phase-02/work-order-07-hooktest.txt`: `57 passed, 0 failed`.
- `docs/agent-runs/phase-02/docker-local-verification.md`: image built arm64, user 10001, JVM flags confirmed.
- Agent reports and probe results: `work-order-01-report.md`, `work-order-02-03-report.md`, `work-order-05-probe-result.md`, `work-order-06-probe-result.md`; rulings `rulings-01.md`.

## Report

Return your report contract with `VERDICT: APPROVE | REQUEST_CHANGES`. Separate **BLOCKING (major)** findings from **MINOR** findings. For each: file:line, what is wrong, why it matters, evidence, owning agent.
