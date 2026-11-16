Rulings on work order 24:

Remaining major: repair now, as proposed. hadoop-engineer always writes the full run manifest (commit, dirty flag, versions, config) beside the output, whether the run ID was derived or given, and records the commit in _run-summary.json. infra-engineer changes the smoke script to pass a label instead of a random run ID and to record the derived run ID. Add tests for both paths.
Minors 1–3 are carry-overs; add minor 1 (J03, J06, and J07 reducers hold all values for a key) to the carry-over table.
I reran bash -n: docs/agent-runs/phase-04/human-bash-n-smoke-script-2.txt. The wt: ID is recorded as verified by tests only.
This is the final Phase 4 repair round. Then run sbt check and the local bounded pipeline yourself, then a narrow code-reviewer re-review scoped only to this major and regressions from it. Any finding that is not a regression from this repair becomes a carry-over.
Every work order, and you as orchestrator: Read, Grep, and Glob for reading; Bash only for sbt, in the foreground with the maximum timeout; stop on any refusal. Do not commit.
