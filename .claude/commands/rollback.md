---
description: Route a ScholarChain release rollback to deploy-engineer with bounded, human-approved autonomy.
argument-hint: <environment> <target-revision-or-release-id> <reason>
---

# /rollback

Responsible agent: `deploy-engineer`

Rollback request arguments: $ARGUMENTS

You are the orchestrator. Do not roll back inline. Only `deploy-engineer` executes `scripts/rollback.sh`. `incident-responder` may recommend a rollback, but it does not execute one.

## Gates

1. The human has approved this specific rollback in this session, naming the environment and the target revision. An agent's recommendation is not approval.
2. The target revision is a previously approved release recorded under `releases/`.
3. The environment is an approved environment in `docs/agents.md`.
4. The rollback changes service revisions only. Any data repair, schema change, Terraform change, or resource deletion is outside `/rollback` and needs a separate human decision.

## Limits on autonomous action

- `deploy-engineer` runs exactly `scripts/rollback.sh --env <env>` with the approved target, then `scripts/smoke-test.sh --env <env>`.
- No retries beyond what the script itself defines. If the rollback or smoke test fails, the agent stops and returns `BLOCKED-ON` with evidence. It does not improvise.
- No destructive data actions, no scale changes, no Terraform.

## Work order to send

```text
Use the deploy-engineer agent to roll back environment <env> to approved release <target>,
approved by the human in this session for reason: <reason>.
Run only scripts/rollback.sh --env <env> with that target, then scripts/smoke-test.sh --env <env>.
Do not repair data, change schemas, or edit any file except the release record under releases/.
Return the deploy-engineer report contract with ROLLBACK ACTION filled in.
```

## After the agent returns

Present the release record and smoke results. If an incident is open, delegate to `incident-responder` to update the incident report with the rollback outcome.
