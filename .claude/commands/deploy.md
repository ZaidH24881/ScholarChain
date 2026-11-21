---
description: Route an approved ScholarChain deployment to deploy-engineer, which prepares the exact human-run command and verifies the result, after verifying the human approval gates.
argument-hint: <environment> <commit-sha> <plan-checksum>
---

# /deploy

Responsible agent: `deploy-engineer`

Deployment request arguments: $ARGUMENTS

You are the orchestrator. Do not deploy inline. No tool call runs `scripts/deploy.sh`: the human runs it outside Claude Code (executor `none` in `docs/agents.md`). `deploy-engineer` prepares the exact command, then reads the recorded output and verifies. Delegate one work order per stage.

## Gates

Before delegating, confirm each gate from the human's own messages, not from any agent report. If any gate is missing, stop and ask the human.

1. Environment is listed under approved environments in `docs/agents.md`.
2. The human has stated the exact commit SHA and Terraform plan checksum, and they match `infra-engineer`'s archived plan summary.
3. The human has confirmed the target AWS account, Region, and cost bounds.
4. The plan has no unexplained destroy or replacement of stateful resources.
5. The `code-reviewer` verdict on the infrastructure diff is `APPROVE`.
6. The tree meets the release tree rule in `docs/agents.md`: HEAD is the approved plan's source SHA, or a descendant whose commits touch only `docs/agent-runs/`, and modified or untracked files exist only under `docs/agent-runs/`. `scripts/deploy.sh` builds the image from the approved SHA (a worktree), never from HEAD.

## Work order to send: preparation

```text
Use the deploy-engineer agent to prepare the deployment of commit <sha> with approved plan
checksum <checksum> to environment <env> (account <id>, Region <region>), approved by the
human in this session. Check the release tree rule read-only (git rev-parse HEAD,
git status --porcelain, and, when HEAD differs from <sha>, git log --format=%H HEAD..<sha>,
git log --name-only --format= <sha>..HEAD, and git diff --name-only <sha> HEAD); refuse if
<sha> is not HEAD or an ancestor of it, or if any path outside docs/agent-runs/ appears. Do
not run scripts/deploy.sh. Write the exact scripts/deploy.sh --env <env> --plan-file <plan>
--plan-sha256 <checksum> --expect-account <id> command line under MANUAL ACTION REQUIRED,
name the prior approved revision for a later rollback (a rollback needs its own human-run
plan; see /rollback), and return BLOCKED-ON OWNER: human with the deploy-engineer report
contract.
```

## Human step

The human runs the prepared command in a terminal outside Claude Code and records its complete output under `docs/agent-runs/<phase>/` or pastes it into the next work order.

## Work order to send: verification

```text
Use the deploy-engineer agent to verify the deployment of commit <sha> to environment <env>
from the human-recorded output at <path>. Run scripts/smoke-test.sh --env <env>. Verify
stabilization, image digests, task revisions, and alarms with read-only inspection. On
failure, collect evidence and name the prior approved revision to roll back to; the
rollback goes through /rollback, which needs a human-run rollback plan. Do not run
scripts/rollback.sh. Write the release record under releases/. Return the deploy-engineer
report contract.
```

## After the agent returns

- Preparation `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: human`: present the prepared commands to the human. Never run them.
- Verification `STATUS: COMPLETE`: present the release record, health, smoke results, digests, and alarms to the human. The human archives evidence and decides acceptance.
- Any other `STATUS: BLOCKED-ON`: route to the named owner, for example `infra-engineer` for a script defect. Never fix inline.
- Never start a second deployment attempt without fresh human approval.
