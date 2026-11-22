---
description: Route an approved ScholarChain deployment to deploy-engineer, which prepares the exact human-run command and verifies the result, after verifying the human approval gates.
argument-hint: <environment> <commit-sha> <plan-checksum>
---

# /deploy

Responsible agent: `deploy-engineer`

Deployment request arguments: $ARGUMENTS

You are the orchestrator. Do not deploy inline. No tool call runs `scripts/deploy.sh`, including its `--dry-run` and `--help` forms: the human runs it outside Claude Code (executor `none` in `docs/agents.md`). `deploy-engineer` prepares the exact command, then reads the recorded output and verifies. Delegate one work order per stage.

## Gates

Before delegating, confirm each gate from the human's own messages, not from any agent report. If any gate is missing, stop and ask the human.

1. Environment is listed under approved environments in `docs/agents.md`.
2. The human has stated the exact commit SHA and Terraform plan checksum, and they match the human-recorded plan summary of a plan made by `scripts/plan.sh` from a clean tree (`source_git_sha`, `source_git_clean = true`, `plan_file_sha256`).
3. The human has confirmed the target AWS account, Region, and cost bounds.
4. The plan has no unexplained destroy or replacement of stateful resources.
5. The `code-reviewer` verdict on the infrastructure diff is `APPROVE`.
6. The tree meets the release tree rule in `docs/agents.md`, checked by `deploy-engineer` with one call, `scripts/verify-release-tree.sh --env <env> --source-sha <sha> --plan-sha256 <checksum>`, which runs the same check as `scripts/deploy.sh` and must exit 0. Any non-zero code (1 failure during execution, 2 usage error, 3 missing prerequisite, 4 refused; see the release tree rule in `docs/agents.md`) means the command is not prepared, and `deploy-engineer` reports the code and the output. The rule: HEAD is the plan's source SHA, or a descendant whose commits and net diff touch only `docs/agent-runs/` and exactly `releases/approvals/<env>-<plan-sha12>.md`; that approval record is tracked, committed at HEAD, and unmodified; modified or untracked files exist only under `docs/agent-runs/`.
7. The human has written and committed the approval record `releases/approvals/<env>-<plan-sha12>.md` (`<plan-sha12>` is the first 12 hex characters of the plan checksum). No agent writes it.
8. A package manifest from `scripts/package.sh --env <env>` at the plan's source commit exists and is releasable (not `"releasable": false`). `scripts/deploy.sh` refuses a non-releasable manifest.

## Work order to send: preparation

```text
Use the deploy-engineer agent to prepare the deployment of commit <sha> with approved plan
checksum <checksum> to environment <env> (account <id>, Region <region>), approved by the
human in this session, with approval record releases/approvals/<env>-<plan-sha12>.md and
package manifest <manifest>. Take <sha> and <checksum> from the human-recorded plan summary
at <summary>; do not read the plan file. Check the release tree rule with one call:
scripts/verify-release-tree.sh --env <env> --source-sha <sha> --plan-sha256 <checksum>.
Refuse unless it exits 0; on any non-zero code (1, 2, 3, or 4) do not prepare the command, and
report the code and its output verbatim. Do not run scripts/deploy.sh. Write
the exact scripts/deploy.sh --env <env> --plan-file <plan> --approved-plan-sha256 <checksum>
--package-manifest <manifest> --expect-account <id> command line under MANUAL ACTION
REQUIRED, name the prior approved revision for a later rollback (a rollback needs its own
human-run plan and approval record; see /rollback), and return BLOCKED-ON OWNER: human with
the deploy-engineer report contract.
```

## Human step

The human runs the prepared command in a terminal outside Claude Code and records its complete output under `docs/agent-runs/<phase>/` or pastes it into the next work order. `scripts/deploy.sh` backs up the local Terraform state after the apply to `~/scholarchain-tfstate-backups/` and prints the backup path and its sha256; agents never read the state or its backups. `scripts/deploy.sh` also writes the deployment record `releases/deployments/<env>-<utc>-<sha12>.json`. The human commits it, and any release record `deploy-engineer` writes under `releases/`, before the next `scripts/plan.sh`; otherwise the next plan is not made from a clean tree.

## Work order to send: verification

```text
Use the deploy-engineer agent to verify the deployment of commit <sha> to environment <env>
from the human-recorded output at <path>. Run scripts/smoke-test.sh --env <env>
--terraform-outputs target/deploy/<env>-terraform-outputs.json (the non-sensitive outputs file
that scripts/deploy.sh writes after every successful apply; without it the script refuses with exit 4).
The paid query, evidence, and idempotency steps stay human-only: the human runs
--require-query with SC_SMOKE_API_KEY outside Claude Code; never pass it. Verify
stabilization, image digests, task revisions, and alarms with read-only inspection. On
failure, collect evidence and name the prior approved revision to roll back to; the
rollback goes through /rollback, which needs a human-run rollback plan. Do not run
scripts/rollback.sh. Write the release record under releases/ (never under
releases/approvals/). Return the deploy-engineer report contract.
```

## First-deploy bootstrap variant

Use this order, exactly, for the first deployment of an environment. The `dev` Terraform state is local on the human's machine for the whole course window (Phase 13 human ruling Q3), so there is no remote-state bootstrap step.

1. The human runs `scripts/plan.sh --env dev --phase <NN> --target ecr-bootstrap --expect-account <id>` from a clean tree. The plan creates only the ECR repository, its lifecycle policy, and the 3 Secrets Manager secret containers (no versions or values).
2. On the same clean tree, an agent executor of `scripts/package.sh` (through a work order) or the human runs `scripts/package.sh --env dev`, which produces a releasable manifest.
3. The human writes and commits `releases/approvals/dev-<plan-sha12>.md` for the bootstrap plan.
4. `deploy-engineer` runs `scripts/verify-release-tree.sh --env dev --source-sha <sha> --plan-sha256 <sha256>` and, after exit 0, prepares the command `scripts/deploy.sh --env dev --bootstrap-ecr --plan-file <plan> --approved-plan-sha256 <sha256> --package-manifest <manifest> --expect-account <id>`. The human runs it. The deploy creates the EMR service-linked role, applies, pushes the image, and backs up the state.
5. The human puts the 3 secret values, outside Claude Code. No agent sees, prepares, or logs a value. The prepared text names only the secret names, taken from Terraform outputs or the plan summary.
6. The human commits the bootstrap evidence and the deployment record `releases/deployments/dev-<utc>-<sha12>.json` that `scripts/deploy.sh` wrote (otherwise the full plan is not made from a clean tree), runs the full `scripts/plan.sh` from the clean tree, runs `scripts/package.sh` at that commit, and writes and commits the approval record for the full plan.
7. `scripts/deploy.sh` (normal mode) applies: send the preparation work order above for the full plan, then the human step, then the verification work order.

Bootstrap work order to send (step 4):

```text
Use the deploy-engineer agent to prepare the ECR bootstrap deployment of commit <sha> with
approved bootstrap plan checksum <sha256> to environment dev (account <id>, Region
us-east-2), approved by the human in this session, with approval record
releases/approvals/dev-<plan-sha12>.md and package manifest <manifest>. Take <sha> and
<sha256> from the human-recorded bootstrap plan summary at <summary>; do not read the plan
file. Run scripts/verify-release-tree.sh --env dev --source-sha <sha> --plan-sha256 <sha256>
and refuse unless it exits 0; on any non-zero code (1, 2, 3, or 4) do not prepare the command,
and report the code and its output verbatim. Do not run scripts/deploy.sh. Write the exact
scripts/deploy.sh --env dev --bootstrap-ecr --plan-file <plan> --approved-plan-sha256 <sha256>
--package-manifest <manifest> --expect-account <id> command line under MANUAL ACTION
REQUIRED. Then list, under MANUAL ACTION REQUIRED, the names (never values) of the 3 secrets
the human must put, from the Terraform outputs or the plan summary. Return BLOCKED-ON OWNER:
human with the deploy-engineer report contract.
```

## After the agent returns

- Preparation `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: human`: present the prepared commands to the human. Never run them.
- Verification `STATUS: COMPLETE`: present the release record, health, smoke results, digests, and alarms to the human. The human archives evidence and decides acceptance.
- Any other `STATUS: BLOCKED-ON`: route to the named owner, for example `infra-engineer` for a script defect. Never fix inline.
- Never start a second deployment attempt without fresh human approval.
