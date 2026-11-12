# Phase 02 — Work order 07 — factory-engineer: close the late-refusal gap (constitutional)

Human request (2026-11-12), verbatim intent: close the gap found in `docs/agent-runs/phase-02/work-order-06-probe-result.md` — a subagent's `STATUS: COMPLETE` reaches the orchestrator before SubagentStop runs, so the stop hook's refusal arrives too late.

Evidence: `work-order-05-probe-result.md`, `work-order-06-probe-result.md` (hook state under `$TMPDIR/scholarchain-hooks/<session_id>/<agent_id>.edits`, the hook's sbt log, and the replayed refusal message).

## Part 1 — Orchestrator acceptance rule (CLAUDE.md and docs/agents.md)

Add a rule to both files, in the fitting sections and existing style, citing the evidence above:

> Before accepting `STATUS: COMPLETE` from any agent that changed source or build files, the orchestrator confirms `.claude/.last-test-run` is newer than every changed file, or runs `sbt check` itself. Otherwise the result is treated as `FAILED` and routed back to the owner.

"Source or build files" should match the hook's existing `is_source` set (`.scala`, `.sc`, `.sbt`, `.java`, `build.sbt`, `project/**`, `modules/**`, `tests/**`, `prompts/**`, `.scalafmt.conf`) unless you justify a change.

## Part 2 — Mechanical enforcement on the main-session Stop hook

Assess whether the main-session `Stop` hook can refuse to let the orchestrator end its turn while any source recorded as changed in this session (by the orchestrator or any subagent) is newer than the marker. Today, check mode reads only `<agent_id>.edits` (or `main.edits` for the orchestrator).

- If it is straightforward and testable, implement it in `.claude/hooks/verify-tests-ran.sh` (and `lib-policy.sh` only if needed), for example: on `Stop` with no `agent_id`, take the union of every `*.edits` file in the session state directory. Decide and document how it treats files that no longer exist (deleted probes), how it avoids re-blocking on edits already covered by a later passing marker, and whether it runs `sbt check` itself (as SubagentStop does) or only refuses. Consider `stop_hook_active` so the hook cannot loop forever, and keep the existing `BLOCKED-ON` / `FAILED` escape consistent with the rule in Part 1.
- Add behavioral tests to the existing `.claude/hooks/tests/hooktest.sh` (fixtures only under a fresh `mktemp` directory, never the repository). Cover at least: a subagent edit newer than the marker blocks the main Stop; a passing marker newer than all edits allows it; a deleted recorded file; the orchestrator-only case still works; and no loop when `stop_hook_active` is true.
- If it is not straightforward or not reliably testable, do not implement it. Add a numbered entry under "Known limitations" in `docs/agents.md` explaining why, and rely on the Part 1 rule.
- Update the hooks table in `docs/agents.md` if the hook's behavior changes.

## Constraints

- Edit tool only on existing files. Do not create new files; extend `hooktest.sh` in place. If a new file is truly unavoidable, stop and report `BLOCKED-ON` instead of using Write.
- Touch only factory-engineer files: `CLAUDE.md`, `docs/agents.md`, `.claude/hooks/*`. Note: `CLAUDE.md` already has an unratified, uncommitted diff from work order 04 (new "Runtime platform invariants" section); keep it intact and keep the two changes separable in your report.
- Run `bash .claude/hooks/validate-agent-files.sh` (which runs the hook tests) and also `bash .claude/hooks/tests/hooktest.sh` directly; report real pass/fail counts.
- Include `git diff -- CLAUDE.md docs/agents.md .claude/hooks/` verbatim in your report.
- Constitutional change: end with `STATUS: BLOCKED-ON`, `BLOCKED-ON OWNER: human` for ratification and a fresh session. Do not commit.
