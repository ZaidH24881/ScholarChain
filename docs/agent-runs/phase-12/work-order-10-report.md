# Phase 12, work order 10 report (factory-engineer), recorded by the orchestrator

STATUS: COMPLETE. This is a constitutional diff, which the human ratifies at the gate with the WO 02 and WO 07 diffs. No refusals.

## Changes
- **B08-9:** in the script-authority table, env-required becomes `yes` for `scripts/package.sh` and `scripts/cleanup.sh`.
  - The hook now refuses `package.sh` without `--env <approved>`. This narrows what agents may do.
  - `bash -n` is unaffected.
  - The `cleanup.sh` row documents only, because its executor is `none`.
  - A new validator check and 5 probes cover these rows.
- **B08-10:** only the message text in `guard-dangerous.sh` changed.
  - `ROUTE_TF` and `ROUTE_AWS` now say the human runs the approved scripts outside Claude Code, and agents prepare and verify.
  - Every `none` script gets a generic human-only message. The cleanup sentence appears only for `cleanup.sh`.
  - The decision logic is unchanged. The `none` branch still always blocks.
- A changelog entry was added.

Files changed: `docs/agents.md`, `.claude/hooks/guard-dangerous.sh`, `.claude/hooks/validate-agent-files.sh`.

## Validation
The orchestrator re-ran `bash .claude/hooks/validate-agent-files.sh` itself. It exited 0 with "hooktest summary: 296 passed, 0 failed" and "465 shell-level passes, 0 shell-level failures".

The agent also checked the four refusal messages by hand: each probe returned rc=2 with the intended text.

## Still open for the human
- The `run-experiment.sh` and `archive-evidence.sh` rows.
- `settings.json` deny entries for `deploy.sh`, `rollback.sh`, and `run-bounded-pipeline.sh`.
- Narrowing the deploy-engineer AWS wording.
