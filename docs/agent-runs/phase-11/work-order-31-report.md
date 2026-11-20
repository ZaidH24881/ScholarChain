# Phase 11, work order 31 report (factory-engineer): ruling 7, aws-api MCP server removed. Archived and summarized by the orchestrator, 2026-11-20.

STATUS: BLOCKED-ON (human ratification and a fresh session; constitutional)
OWNER: factory-engineer

## Files changed (9; `git diff --stat`: 26 insertions, 34 deletions)
- `.mcp.json`: the whole `aws-api` block is removed, including its `${AWS_REGION:-us-east-1}` default. This also closes B05-2.
- `.claude/settings.json`: `mcp__aws-api` is removed from the `ask` list. All `deny` entries are unchanged.
- `docs/agents.md`:
  - The MCP section now says "declares three servers".
  - The aws-api row, its environment variables, its prerequisite and its version pin are removed.
  - A new "### AWS access" subsection holds the replacement text.
  - A new "## Changelog" section has the 2026-11-20 entry for ruling 7.
- `.claude/agents/{infra,deploy,experiment}-engineer.md` and `incident-responder.md`: `mcp__aws-api` is removed from `tools:`. The body text in three of these files now refers to read-only AWS CLI verbs, used only when a work order authorizes AWS access.
- `.claude/hooks/validate-agent-files.sh`: the server is no longer required. The validator now fails if the server is declared or if any agent is granted it.
- `.claude/hooks/guard-dangerous.sh`: only the `ROUTE_AWS` message text changed. Its logic is unchanged.
- `CLAUDE.md`: unchanged, because it had no aws-api references.

## Privilege delta
Every change narrows privileges. Four agents and the orchestrator lose `mcp__aws-api`, and nothing is widened.

## Validation
`bash .claude/hooks/validate-agent-files.sh` passes:
- "hooktest summary: 296 passed, 0 failed"
- "summary: 449 shell-level passes, 0 shell-level failures"
- "PASS mcp: aws-api server not declared (ruling 7)"

## Verification of the replacement text (orchestrator)
`docs/agents.md:254` reads: "No AWS MCP server is used in this project (Phase 11, ruling 7). AWS access occurs only through phase work orders, via the aws CLI or Terraform under profile scholarchain (aws login temporary credentials, home region us-east-2), run by the human or by the deploy/infra agents when a work order authorizes it."

The second sentence matches `human-rulings.md` ruling 7 word for word. The first sentence restates the ruling. The orchestrator checked this with Read after its own `rg` was refused (orchestrator-refusals.md, item 2).

## Refusals and deviations
- One refusal. `rg -F -n "AWS access occurs only through" docs/agent-runs/phase-11` matched the "aws access" text rule (known limitation 1). It was not retried, and the orchestrator verified the text instead (see above).
- One deviation. A read-only `rg -n -i` regex containing `|` ran without being refused.

## Notes for the human
1. Ratify the diff and restart the session. Hooks load live (limitation 8), so the validator and settings changes may already be active.
2. `CLAUDE.md` still says "Agents may inspect AWS read-only" under "No console mutation". This does not contradict ruling 7. Tightening it to "only when a work order authorizes it" would be a separate constitutional change.
