# Phase 03 — Work order 10 — factory-engineer report (accepted, pending ratification)

STATUS: COMPLETE. Orchestrator verification: `git diff --stat -- docs/agents.md CLAUDE.md .claude .mcp.json` shows CLAUDE.md +1 (rule 12 bullet, work order 09) and docs/agents.md +2 (rule 12 and the human-run gate bullet). No hook, settings, or .mcp.json change. No `datasets/scripts` script-authority rows remain.

## Changes (docs/agents.md, Edit tool only)
- Reverted every work order 04 addition:
  - the two script-authority rows;
  - the intro sentence;
  - the "Dataset scripts" bullet.
- Added the bullet "Dataset validation is a human-run gate". It says:
  - no `datasets/scripts/**` script is in the table, so no tool call may run or `source` any of them;
  - the human runs `validate-manifest.sh` and `test-validate-manifest.sh` outside Claude Code, and the output is recorded under `docs/agent-runs/<phase>/`;
  - dataset-engineer authors and maintains both scripts, reports `bash -n` results, and never runs or replicates them (rule 12).

## Validation
`bash .claude/hooks/validate-agent-files.sh`: exit 0. Hooktest "57 passed, 0 failed"; "335 shell-level passes, 0 shell-level failures".

## Open decisions for the human
1. `.claude/agents/dataset-engineer.md` line 28, procedure step 4, says "Run the manifest validation". This now conflicts with the human-run gate. The agent suggests a later factory-engineer change to: "Report `bash -n` on every script; manifest validation is human-run (see docs/agents.md)."
2. Ratification at phase close (rulings-06, item 1).
