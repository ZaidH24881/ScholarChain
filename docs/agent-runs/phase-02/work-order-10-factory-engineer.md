# Phase 02 — Work order 10 — factory-engineer: text-only fixes from review 02 (constitutional)

Human request (2026-11-12): make text-only fixes from `docs/agent-runs/phase-02/review-02-report.md`, using the Edit tool only. Run the validator and show the diff. Do not commit.

## Fixes

1. **Minor 1.** In the `CLAUDE.md` "Runtime platform invariants" Spark runtime bullet, replace "Spark code builds against Scala 2.13" with exactly: "Spark code is Scala 3 and compiles against Spark's Scala 2.13 artifacts (`for3Use2_13`)".
2. **Minor 2.** In the `CLAUDE.md` container architecture bullet, add `docs/agent-runs/phase-02/review-02-evidence-build.txt` as evidence for the arm64 rule. It shows `dockerLocal: docker build --platform linux/arm64 ...`. You may keep the existing citations.
3. **Minor 3.** In `docs/agents.md` "Known limitations", correct the acceptance statement. Limitations 1–12 stay "accepted by the human architect on 2026-10-28". Limitations 13 and 14 show as accepted in Phase 2 on 2026-11-12.
4. **Minor 6.** In the `CLAUDE.md` "Runtime platform invariants" section, add one line stating that Scala-specific Spark APIs (`spark.implicits`, Scala UDFs, case-class encoders) do not compile under Scala 3 and must not be used. Place it with the Spark APIs bullet, for example as its continuation or the next bullet.

## Constraints

- Edit tool only, and only on `CLAUDE.md` and `docs/agents.md`. Change no other text.
- Run `bash .claude/hooks/validate-agent-files.sh` and report the real exit status, the summary line, and the hooktest summary.
- Include `git diff -- CLAUDE.md docs/agents.md` verbatim, and identify which hunks belong to this work order.
- Constitutional change: end with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: human`. Do not commit.
