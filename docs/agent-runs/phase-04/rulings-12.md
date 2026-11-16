# Phase 4 rulings 12 (human, on work order 24; recorded by orchestrator)

This is the final Phase 4 repair round.

1. **Remaining major: repair now, as proposed.** hadoop-engineer always writes the full run manifest (commit, dirty flag, versions, config) beside the output, whether the run ID was derived or given, and records the commit in `_run-summary.json`. infra-engineer changes the smoke script to pass a label instead of a random run ID and to record the derived run ID. Tests for both paths.
2. **Minors 1–3 of review 24 are carry-overs** (table below).
3. **Smoke script syntax:** the human reran `bash -n` (`human-bash-n-smoke-script-2.txt`; empty, consistent with no syntax errors).
4. **`wt:91b8010570ca529fd60d29422ec844ac`** is recorded as verified by tests only.
5. After the repair: the orchestrator runs `sbt check` and the local bounded pipeline, then a narrow code-reviewer re-review scoped only to this major and regressions from it. Any finding that is not a regression from this repair becomes a carry-over.
6. Every work order, and the orchestrator: Read, Grep, and Glob for reading; Bash only for sbt, in the foreground with the maximum timeout; stop on any refusal. Do not commit.

## Carry-overs added
| Carry-over | Target | Owner |
|---|---|---|
| J03, J06, and J07 reducers (and IdentifierConsolidation) hold all values for a key in memory (`Values.sorted`); popular ISSN or topic groups grow with the number of works | Full-scale Hadoop work | hadoop-engineer |
| `hadoop.policy-version` set to a code-version-family token passes the startup check but throws in every task | Later Hadoop work | hadoop-engineer |
| TestSourceHygieneSuite skips non-UTF-8 files silently and scans only `tests/`; no guard for `modules/**/src/test` | Later test work | test-engineer, module owners |
| `wt:91b8010570ca529fd60d29422ec844ac` verified by tests only (no independent cross-check) | Record | human |

Source: the human's message in session, 2026-11-15.
