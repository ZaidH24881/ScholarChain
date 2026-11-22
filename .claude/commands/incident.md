---
description: Route diagnosis of a ScholarChain runtime or pipeline incident to incident-responder.
argument-hint: <symptom> <environment> [time-window] [trace-or-run-ids]
---

# /incident

Responsible agent: `incident-responder`

Incident arguments: $ARGUMENTS

You are the orchestrator. Do not diagnose inline. Delegate one work order to `incident-responder`.

## Gates

1. The environment is an approved environment in `docs/agents.md`.
2. Diagnosis is read-only. The only approved recovery action is re-verification with `scripts/smoke-test.sh --env <env> --terraform-outputs target/deploy/<env>-terraform-outputs.json` (the non-sensitive outputs file that the human-run `scripts/deploy.sh` and `scripts/rollback.sh` write after every successful apply; without it the script refuses with exit 4 under an agent). The paid query, evidence, and idempotency steps stay human-only: the human runs `--require-query` with `SC_SMOKE_API_KEY` outside Claude Code.
3. Escalate to the human before any action touching data integrity, security, or destructive operations.
4. Never manufacture a destructive incident in a live shared course account.

## Work order to send

```text
Use the incident-responder agent to diagnose: <symptom> in environment <env>
during <time window>, with trace or run IDs <ids>.
Use read-only inspection only. Write the incident report under docs/incidents/<incident-id>.md
with every required field. If a release rollback is warranted, recommend it with evidence
and set BLOCKED-ON OWNER: deploy-engineer; do not execute it.
Return the incident-responder report contract.
```

## After the agent returns

- If it recommends rollback, present the recommendation to the human. Only after explicit human approval, run `/rollback`.
- Route follow-up fixes to the owner named in `FOLLOW-UP OWNER`, and runbook updates to `documentation-engineer`.
