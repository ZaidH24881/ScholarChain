# Phase 03 — Work order 09 — factory-engineer report

Agent status: BLOCKED-ON, owner human. The edits are done and the validator passed. Ratification is pending, and one read-only command was refused and reported.

Orchestrator verification: `git diff -U0` of CLAUDE.md and docs/agents.md shows exactly the two insertions below, matching the agent's report. No hook or settings file was changed.

## Changes (Edit tool only)
- `docs/agents.md`, Control rules: new item 12, "Refusals end that line of work".
  - When a hook, a permission rule, or the permission classifier refuses a tool call, the agent stops and returns `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner.
  - The agent never retries the same intent in another form: rewording, renaming, re-encoding, quoting changes, splitting the command, switching tools, shells, or interpreters, or reproducing a refused script's logic inline.
  - A suspected false positive is still reported.
  - Fixing a genuine typo or wrong path is allowed, as is running an unrelated command.
  - Work orders never instruct an agent to work around a refusal.
  - Evidence: `work-order-08-report.md`.
- `CLAUDE.md`, Ownership section: a matching bullet that points to control rule 12.
- No role files were touched. The agent's rationale: CLAUDE.md, which imports docs/agents.md, is already loaded into every agent session.

## Validation
`bash .claude/hooks/validate-agent-files.sh`: exit 0. The hooktest summary is "57 passed, 0 failed" and the overall summary is "335 shell-level passes, 0 shell-level failures".

## Refusal reported, not retried (rule 12 applied)
The agent ran a read-only grep of its validator log in the session scratchpad, combined with `git diff`. The guard refused it: "Executing '.../scratchpad/validate.log' from the temporary directory is denied." This is probably a guard false positive. The orchestrator obtained the git diff separately; the grep was not retried.

## Open decisions for the human
1. Ratify control rule 12 and the CLAUDE.md bullet, then start a fresh session.
2. Keep or revert the work order 04 dataset-scripts hunks in docs/agents.md (table rows and prose). They have no effect without the unapproved guard line.
3. Possible guard false positive on grepping temp-directory files (factory-engineer and the human).
