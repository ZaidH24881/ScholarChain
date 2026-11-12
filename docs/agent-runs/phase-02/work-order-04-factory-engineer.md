# Phase 02 — Work order 04 — factory-engineer: two CLAUDE.md project rules (constitutional)

Human request (2026-11-11): add two project rules to `CLAUDE.md`, citing `docs/agent-runs/phase-02/`. Edit tool only. Run the validator and show the diff. Do not commit.

Evidence to cite: `docs/agent-runs/phase-02/rulings-01.md` (item 1), `docs/agent-runs/phase-02/work-order-01-report.md` (Risks 1), `docs/agent-runs/phase-02/docker-local-verification.md` (arm64 build).

## Rule 1 — Spark API restriction

Spark code uses only Java and DataFrame APIs (no `spark.implicits`, Scala UDFs, Scala RDD API, case-class encoders, or GraphX), because EMR 7.14 runs Spark on Scala 2.12 while the build compiles against the Scala 2.13 artifacts. An EMR smoke run of a sample job is required as early as infrastructure allows.

## Rule 2 — Container architecture

Service container images target `linux/arm64`, and ECS Fargate task definitions must request the ARM64 runtime platform, to match local builds.

## Constraints

- Modify `CLAUDE.md` only, using the Edit tool only (no Write, no shell edits). Place the rules in the most fitting existing section (for example "Engineering invariants" or a new short subsection), in the file's existing style, each citing the evidence path(s) above.
- Do not change any other text, file, hook, or agent definition. If you believe another constitutional file must change to stay consistent, report it as a recommendation rather than making the change.
- Run `bash .claude/hooks/validate-agent-files.sh` after the edit and report the real result (pass/fail counts and any failures).
- Produce the unified diff with `git diff -- CLAUDE.md` and include it verbatim in your report.
- This is a constitutional change: report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: human` for ratification and a fresh session. Do not self-ratify. Do not commit.
