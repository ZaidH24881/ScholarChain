# Phase 02 — Work order 09 — factory-engineer: rewrite the runtime platform invariants and add a known limitation (constitutional)

Rulings: `docs/agent-runs/phase-02/rulings-02.md`, item 3. Review: `docs/agent-runs/phase-02/review-01-report.md` (major 1; minors 1 and 2). Build facts: `docs/agent-runs/phase-02/work-order-08-report.md`.

## 1. Rewrite the CLAUDE.md "Runtime platform invariants" section

Replace both existing bullets, which are unratified work from work order 04. The new content must state:
- Spark targets `emr-spark-8.0.0` (Spark 4.0.2, Scala 2.13.16, Corretto 17) on Scala 2.13.
- The Scala standard library is never shaded or renamed.
- DataFrame and Java APIs remain preferred, per the spec.
- S3 access uses S3A. EMRFS is not used; the release guide says it is no longer available.
- Service container images target `linux/arm64`, ECS Fargate task definitions request the ARM64 runtime platform, and this is enforced by `--platform linux/arm64` in `dockerLocal`.

Cite the evidence:
- `rulings-02.md` (item 1)
- `work-order-08-report.md` (release facts, packaging, image)
- the release guide URL in that report

Remove the citations to `rulings-01.md` item 1 and `work-order-01-report.md` Risks 1, which have been superseded, or note that they are superseded. Do not add rules the human did not request; for example, MapReduce support is still an open human question.

## 2. Add a known limitation in docs/agents.md

Add the next numbered entry under "Known limitations". A quoted `STATUS: BLOCKED-ON` or `STATUS: FAILED` anywhere in the orchestrator's final message waives the main-session stop check for every stale subagent edit, because the escape grep matches anywhere in the message (`.claude/hooks/verify-tests-ran.sh`, the escape check; see review-01-report.md minor 2). Control rule 11 remains the primary control. Do not change the hook.

## Constraints

- Edit tool only, and only on `CLAUDE.md` and `docs/agents.md`. Change no other text, apart from any cross-reference that the new limitation number requires.
- Run `bash .claude/hooks/validate-agent-files.sh` and report the real result, including the hooktest summary.
- Include `git diff -- CLAUDE.md docs/agents.md` verbatim.
- This is a constitutional change: end with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: human`. Do not commit.
