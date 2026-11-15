# Phase 4 work order 03: factory-engineer report (summary recorded by orchestrator)

Agent status: BLOCKED-ON (the validator summary lines were not seen). Not ratified, not committed.

## Change (text only)
- `docs/agents.md`, control rule 12 now says:
  - Using the designated tool for an action is not a workaround. The designated tools are Read, Write, Edit, and Grep where available.
  - That tool's own hooks still apply.
  - A designated tool used as one step of retrying a refused intent is still a retry. The example given is Write followed by shell processing.
  - Evidence cited: rulings-01 items 1 and 3, rulings-02 item 2, rulings-03 item 3.
- `CLAUDE.md`, the rule 12 bullet: one matching sentence.
- `docs/agents.md`, limitation 1:
  - Its tool guidance now matches rule 12.
  - It records the four Phase 4 false positives as accepted known limitations.
  - It describes no change to guard behavior.
- Orchestrator check:
  - `git status --short -- .claude CLAUDE.md docs/agents.md .mcp.json` shows only `M CLAUDE.md` and `M docs/agents.md`.
  - `git diff --stat` shows 2 files, 3 insertions and 3 deletions.

## Validation
- `bash .claude/hooks/validate-agent-files.sh` ran to completion. Its output was large, so Claude Code saved it to the session tool-results file (`~/.claude/projects/-Users-zaidhaidry-ScholarChain/8007c884-.../tool-results/buluxq2lu.txt`).
- Every line the agent saw was a PASS, but the final summary lines were not seen. **The validation result is unconfirmed.**

## Refusal (verbatim, abbreviated)
`Blocked: Executing '/users/zaidhaidry/.claude/projects/-users-zaidhaidry-scholarchain/8007c884-1613-4f84-902e-945ed91c427a/tool-results/buluxq2lu.txt' is denied: it is outside the approved script locations.` The command was `tail -15 <tool-results file>; grep -c '^PASS' ...`. This is a likely new executable-location false positive: a file operand given to `tail` was read as a program to run.

## Orchestrator note
The orchestrator did not read the tool-results file. Reading it would recover the result that the refused command would have produced, which is a retry under the clarified rule 12. The human confirms the validator summary.
