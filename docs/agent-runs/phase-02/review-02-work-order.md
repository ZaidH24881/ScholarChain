# Phase 02 — Review 02 — code-reviewer: re-review against review-01-report.md

Human request (2026-11-12): run a fresh review of the repair changes, checked against `docs/agent-runs/phase-02/review-01-report.md`. Report only major findings as blocking; list minor findings separately. Do not edit anything.

## What changed since review 01

Rulings: `docs/agent-runs/phase-02/rulings-02.md`. Ruling 1 is reopened, and the runtime is now `emr-spark-8.0.0`. Items 5 (shared `AwsLive` tag) and the hadoop/entityResolution purity enforcement are deferred to later phases by the human; they are not findings for this review.

- **Work order 08 (build-engineer):** `project/Versions.scala`, `build.sbt`, `docker/services/Dockerfile`. Report: `work-order-08-report.md`.
  - Retargeted to Spark 4.0.2 and Hadoop 3.4.2.
  - Scala 3.3.7 and munit 1.3.3, to meet a scala-library ceiling of 2.13.16.
  - Shade rule removed; scala-library excluded from the job jars; scala3-library_3 bundled unshaded.
  - `verifyLedger` gained a scala-library ceiling check.
  - `--platform linux/arm64` in `dockerLocal`; `app.jar` root:root 0444.
- **Work order 09 (factory-engineer):**
  - `CLAUDE.md` "Runtime platform invariants" rewritten.
  - `docs/agents.md` known limitation 14 (the quoted-status waiver).
  - Diff of all constitutional changes since `phase-01`, including the unratified work orders 04, 07 and 09: `work-order-09.patch`.
- **Records:** the hook-test count is corrected to 16 new tests in `repair-01-report.md` and `review-01-work-order.md`.

## Check

1. For each finding in review-01-report.md (major 1; minors 1–6), state whether it is RESOLVED, DEFERRED (by human ruling), or OPEN, with evidence.
2. Re-check the original Phase 2 gate in `docs/agent-runs/phase-02/prompt.md` against the current files, including:
   - no application logic;
   - acyclic module graph;
   - single ledger with no floating versions;
   - `check` definition and `markTestRun` ordering;
   - Provided, Test and Runtime scopes;
   - pinned non-root image with percentage memory flags;
   - no secrets or endpoints;
   - `.gitignore`;
   - no floor invariant weakened by the hook change.
3. Check the new work for correctness:
   - Can Scala 3.3.7 code with bundled scala3-library_3 and no scala-library run on Spark 4.0.2 / Scala 2.13.16?
   - Is the `assemblyExcludedJars` filter right?
   - Is the `verifyLedger` ceiling check sound (all configurations, evictions)?
   - Is the Dockerfile ownership and mode correct, and does it stay compatible with `verifyLedger`'s FROM-line mirror?
   - Do the `CLAUDE.md` rules match `rulings-02.md` and the evidence they cite?
   - Is limitation 14 accurate against `.claude/hooks/verify-tests-ran.sh`?
4. Treat these as known open human questions, not defects of this work: MapReduce support on emr-spark-8.0.0, and how the hadoop job jar gets scala-library at runtime (`work-order-08-report.md` Risks 1–2). You may comment on the risk.

## Evidence (orchestrator-run; you have no shell)

- `work-order-08-sbt-check.txt`: `sbt -batch clean check` run by the orchestrator. EXIT=0, `resolved scala-library 2.13.16 (ceiling 2.13.16)`, `Passed: Total 3, Failed 0, Errors 0, Passed 3`, `markTestRun: updated`. The tripwire line "1 failed, 1 ignored, 0 total" is explained in `work-order-08-report.md` Risk 5.
- `work-order-09-validate.txt`: validator run by the orchestrator, EXIT=0, `57 passed, 0 failed`, `335 shell-level passes, 0 shell-level failures`.
- `work-order-08-report.md`: covers packageJobs, the jar content checks, and the dockerLocal image inspection, all as run by build-engineer.

## Report

Use your report contract with `VERDICT: APPROVE | REQUEST_CHANGES`. Give **BLOCKING (major)** findings and **MINOR** findings separately, plus the status table for the review-01 findings. For each finding give file:line, evidence and owning agent.
