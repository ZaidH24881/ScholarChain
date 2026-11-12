# Phase 02 — Work order 01 — build-engineer

Source: human prompt `docs/agent-runs/phase-02/prompt.md` (verbatim requirements apply).

## Goal

Create the ScholarChain sbt multi-project build from scratch: sbt projects `core`, `entityResolution`, `hadoop`, `sparkAnalytics`, `storage`, `rag`, `services` at the paths and with the dependency edges in `CLAUDE.md` ("Module dependency boundaries"). Read `docs/spec/project-spec.md` for anything build-relevant (Scala, Hadoop, Spark, EMR release, Java versions, packaging).

## Files in scope (your territory only)

- `build.sbt`
- `project/build.properties`, `project/plugins.sbt`, `project/Versions.scala` (single version ledger for every library AND plugin version, including the sbt version if practical; plugins.sbt must read from it or the deviation must be justified), any other `project/*.scala` helpers
- `.scalafmt.conf` (Scala 3 dialect, pinned scalafmt version)
- `.gitignore` (must include the entries in your role file, law 8)
- `docker/**`, `Dockerfile` / `*/Dockerfile` (services image: pinned Java runtime by tag and preferably digest, non-root user, percentage-based memory flags such as `-XX:MaxRAMPercentage`)
- compose file only if justified; if you decide none is justified yet, say why

## Requirements (from the prompt)

- Scala 3 everywhere. Hadoop and Spark via Java / DataFrame APIs where that avoids Scala 2.13 binary assumptions (use `cross CrossVersion.for3Use2_13` only where unavoidable and document it as a risk).
- Every dependency and plugin version pinned exactly in the ledger. No floating, dynamic, `latest`, or `+` versions.
- One JSON library: uPickle unless a documented compatibility problem requires otherwise. One test framework: ScalaTest or MUnit, used consistently.
- Hadoop/Spark `Provided`; test libs `Test`; logging implementation `Runtime`.
- `markTestRun` task updates `.claude/.last-test-run` only after tests pass (it must depend on the test task succeeding). Note: `.claude/.last-test-run` is `generated` territory — no tool call may write it; only the sbt task.
- Aliases: `fmt`, `check`, `packageJobs`, `dockerLocal`. `check` = format check, compile, tests (all modules incl. Test/compile), non-AWS contract tests, then `markTestRun`. `check` must succeed when modules have zero source files and zero tests.
- Build behavior may depend only on explicitly documented environment variables; document every one (in a comment block in `build.sbt` and in your report). No secrets, cloud endpoints, account IDs, or deployment procedures.
- `dockerLocal` must build locally only (no push, no registry endpoint).

## Out of scope — do not write; report as BLOCKED-ON instead

- Module source roots under `modules/<x>/**` (owned by the module owners) and any source or test file there.
- Top-level directories owned by other agents (`datasets/`, `tests/`, `infra/terraform/`, `scripts/`, `releases/`, `experiments/`, `load-tests/`, `prompts/`, `reports/`, `docs/**`). List in your report exactly which directories/placeholder files each owner should create so the orchestrator can route them.
- `scripts/check.sh` (infra-engineer). Control-plane files (factory-engineer).

## Verification

Run `sbt Test/compile`, then `sbt check`, and paste the real tail of each output. Also run `sbt packageJobs` if it does not need Docker; attempt `sbt dockerLocal` only if Docker is available, and report the result exactly either way.

## Report

Use your report contract. Additionally include: the complete version ledger (every entry and value), the module dependency graph, the environment input surface, packaging choices (fat jars vs thin, which modules, assembly merge strategy, image layout), and compatibility risks involving Scala 3 with Hadoop and Spark (including the EMR-supplied Spark/Hadoop/Scala versions you targeted and why).
