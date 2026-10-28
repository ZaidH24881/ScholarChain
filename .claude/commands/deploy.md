---
description: Route an approved ScholarChain deployment to deploy-engineer after verifying the human approval gates.
argument-hint: <environment> <commit-sha> <plan-checksum>
---

# /deploy

Responsible agent: `deploy-engineer`

Deployment request arguments: $ARGUMENTS

You are the orchestrator. Do not deploy inline. Delegate exactly one work order to `deploy-engineer`.

## Gates

Before delegating, confirm each gate from the human's own messages, not from any agent report. If any gate is missing, stop and ask the human.

1. Environment is listed under approved environments in `docs/agents.md`.
2. The human has stated the exact commit SHA and Terraform plan checksum, and they match `infra-engineer`'s archived plan summary.
3. The human has confirmed the target AWS account, Region, and cost bounds.
4. The plan has no unexplained destroy or replacement of stateful resources.
5. The `code-reviewer` verdict on the infrastructure diff is `APPROVE`.
6. The working tree is clean (`git status --porcelain` prints nothing).

## Work order to send

```text
Use the deploy-engineer agent to deploy commit <sha> with approved plan checksum <checksum>
to environment <env> (account <id>, Region <region>), approved by the human in this session.
Run only scripts/deploy.sh --env <env>, then scripts/smoke-test.sh --env <env>.
Refuse a dirty tree. Wait for stabilization with a bounded timeout. Verify image digests and
task revisions. On failure, collect evidence and run scripts/rollback.sh --env <env> to the
prior approved revision. Write the release record under releases/. Return the deploy-engineer
report contract.
```

## After the agent returns

- `STATUS: COMPLETE`: present the release record, health, smoke results, digests, and alarms to the human. The human archives evidence and decides acceptance.
- `STATUS: BLOCKED-ON`: route to the named owner, for example `infra-engineer` for a script defect. Never fix inline.
- Never start a second deployment attempt without fresh human approval.
