# Work order 01 report: factory-engineer (saved by the orchestrator; condensed)

STATUS: COMPLETE per the agent; pending code review and human ratification at the Phase 15 gate (then a fresh session). Until then the interim rule stays in force.

Files: .claude/hooks/{guard-dangerous,guard-paths,lib-policy,validate-agent-files}.sh, .claude/hooks/tests/hooktest.sh, docs/agents.md (limitation 19, changelog). Complete diff: `git diff -- .claude/hooks docs/agents.md`.

## Incident (I-13): the guard was broken mid-session
Ten separate live edits left two broken windows: `ST_LINES` uninitialized, then the awk scan printed records before its `US` separator was defined. The agent says both failed closed and no command was allowed that should have been refused; causes inferred from edit order, not reproduced. Effect: every agent's shell was refused for part of WO 02, 03, 04, 07, 10 and 16. Lesson: change live hooks in one edit, or with every other agent stopped. The orchestrator ran WO 01 in parallel with others and shares the cause.

## Validation (agent-reported; `bash .claude/hooks/validate-agent-files.sh`, exit 0)
hooktest summary: 545 passed, 0 failed; summary: 630 shell-level passes, 0 failures; 0 FAIL lines.

## Deviations and self-reports
- Rule applied on the raw-text scan's words, not the normalized segments (quoting is lost there).
- One `find infra/terraform -maxdepth 3 -type d` (directory names only) broke the interim rule. Pipes, loops and compound commands.
- One existing allow probe (Grep over infra/terraform, no filter) became a block probe, as the ruling requires.

## Open
Carry-forward 9 (ARGS[@]) not done (about ten lines). `find infra/terraform -maxdepth 1` allowed. The validator takes over 3 min, above the 120 s PostToolUse timeout. code-reviewer must now give Grep a glob or type for the root or infra/terraform. Remaining gaps in limitation 19.
