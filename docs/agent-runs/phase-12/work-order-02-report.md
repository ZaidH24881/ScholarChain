# Phase 12, work order 02 report (factory-engineer), recorded by the orchestrator

STATUS: COMPLETE (a constitutional diff is prepared; it takes effect only after human ratification at the Phase 12 gate and a fresh session)
OWNER: factory-engineer

## Changes
- `docs/agents.md` "AWS access": replaced with the P12-R9 wording. The human, or `deploy-engineer` and `infra-engineer` under a work order that authorizes it, may access AWS via the aws CLI or Terraform, profile scholarchain, us-east-2. `experiment-engineer` and `incident-responder` may run only read-only describe/list/get/logs commands, and only under such a work order. "Read-only" is a procedural control (AccountFullAccessRole). "No AWS MCP server" now reads "No MCP server has AWS account access". `aws-docs` is retained as public documentation only (B35a-3). A changelog entry was added.
- `CLAUDE.md` "No console mutation": "Agents may inspect AWS read-only" is replaced by the per-role P12-R9 rule (B35a-2).
- Role files for `experiment-engineer`, `incident-responder`, `infra-engineer`, and `deploy-engineer`: the AWS-access lines are aligned with P12-R9. The `deploy-engineer` line gains the work-order condition, which narrows it.
- `.claude/hooks/validate-agent-files.sh`: the aws-api fence OK line is printed only when no agent has the grant (B35a-8). The overall result logic is unchanged.
- No tool list, ownership entry, roster, settings.json, or hook decision changed.

Review the complete diff with `git diff -- CLAUDE.md docs/agents.md .claude/agents .claude/hooks/validate-agent-files.sh`.

## Validation
`bash .claude/hooks/validate-agent-files.sh` passed: "hooktest summary: 296 passed, 0 failed"; "449 shell-level passes, 0 shell-level failures"; no FAIL lines. The new failure branch of the fence (an agent that still holds an aws-api grant) was not exercised by a mutated-copy test. The agent checked it by reading the code only.

## Refusal (control rule 12)
The command `rg -n -F "AWS access" .claude` was refused: "ScholarChain policy BLOCKED this action. Blocked: aws access /users/zaidhaidry/scholarchain/.claude is not a read-only AWS operation." The cause is known limitation 1: the agent's pattern contained the word "aws", against common-rules. The command was not retried.

## Open decision for the human
P12-R9 allows the infra agent AWS access "via the aws CLI or Terraform" when a work order authorizes it. The role file keeps `infra-engineer` at read-only inspection, which is narrower. Widening it would need an explicit ruling. P12-R1 already forbids AWS access in this phase.
