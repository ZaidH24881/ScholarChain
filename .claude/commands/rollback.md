---
description: Route a ScholarChain release rollback to deploy-engineer, which prepares the exact human-run command and verifies the result, with bounded, human-approved autonomy.
argument-hint: <environment> <target-revision-or-release-id> <reason>
---

# /rollback

Responsible agent: `deploy-engineer`

Rollback request arguments: $ARGUMENTS

You are the orchestrator. Do not roll back inline. No tool call runs `scripts/rollback.sh`, including its `--dry-run` and `--help` forms: only the human runs it, outside Claude Code (executor `none` in `docs/agents.md`). `deploy-engineer` prepares the exact command and verifies the outcome. `incident-responder` may recommend a rollback, but it does not prepare or execute one.

## Gates

1. The human has approved this specific rollback in this session, naming the environment and the target revision. An agent's recommendation is not approval.
2. The target revision is a previously approved release recorded under `releases/`.
3. The environment is an approved environment in `docs/agents.md`.
4. The rollback changes service revisions only. Any data repair, schema change, Terraform change, or resource deletion is outside `/rollback` and needs a separate human decision.
5. The human has run the rollback plan (see "Human step: rollback plan" below) and stated in this session the plan file path and its sha256, the target SHA, and the account ID. The plan summary records `image_tag` equal to the target SHA and `source_git_clean = true`, and the plan changes only the ECS task definition and service. An agent's report of a plan or checksum is not approval.
6. The tree meets the release tree rule in `docs/agents.md` against the rollback plan's source SHA (`source_git_sha`), checked by `deploy-engineer` with one call, `scripts/verify-release-tree.sh --env <env> --source-sha <source-sha> --plan-sha256 <plan-sha256>`, which runs the same check as `scripts/rollback.sh` and must exit 0. Any non-zero code (1 failure during execution, 2 usage error, 3 missing prerequisite, 4 refused; see the release tree rule in `docs/agents.md`) means the command is not prepared, and `deploy-engineer` reports the code and the output. The rule: HEAD is that SHA or a descendant whose commits and net diff touch only `docs/agent-runs/` and exactly `releases/approvals/<env>-<plan-sha12>.md`; that approval record is tracked, committed at HEAD, and unmodified; modified or untracked files exist only under `docs/agent-runs/`. `scripts/rollback.sh` builds nothing; it requires the image of the target SHA to exist.
7. The human has written and committed the approval record `releases/approvals/<env>-<plan-sha12>.md` for the rollback plan (`<plan-sha12>` is the first 12 hex characters of its sha256). No agent writes it.

## Human step: rollback plan

Before the preparation work order, the human runs, in a terminal outside Claude Code at the current HEAD (no tool call runs `scripts/plan.sh` in this flow):

```text
scripts/plan.sh --env <env> --phase <NN> --image-tag <earlier approved sha> --expect-account <id>
```

The human reviews the plan summary and output, records the plan file path and its sha256 under `docs/agent-runs/<phase>/`, writes and commits the approval record `releases/approvals/<env>-<plan-sha12>.md`, and states them in this session.

## Limits on autonomous action

- `deploy-engineer` prepares exactly one `scripts/rollback.sh` command with the approved target, rollback plan, checksum, and account. After the human runs it, `deploy-engineer` reads the recorded output and runs `scripts/smoke-test.sh --env <env> --terraform-outputs target/deploy/<env>-terraform-outputs.json` (the non-sensitive outputs file that `scripts/rollback.sh` writes after every successful apply; without it the script refuses with exit 4 under an agent). The paid query, evidence, and idempotency steps stay human-only: the human runs `--require-query` with `SC_SMOKE_API_KEY` outside Claude Code.
- No retries beyond what the script itself defines. If the rollback or smoke test fails, the agent stops and returns `BLOCKED-ON` with evidence. It does not improvise.
- No destructive data actions, no scale changes, no Terraform.

## Work order to send: preparation

```text
Use the deploy-engineer agent to prepare the rollback of environment <env> to approved
release <target> (Git SHA <to-sha>), approved by the human in this session for reason:
<reason>. The human-run rollback plan is <plan-file> with approved sha256 <plan-sha256>,
planned from source SHA <source-sha>, for account <id>, with approval record
releases/approvals/<env>-<plan-sha12>.md. Take <source-sha> and <plan-sha256> from the
human-recorded plan summary at <summary>; do not read the plan file. Check the release tree
rule with one call:
scripts/verify-release-tree.sh --env <env> --source-sha <source-sha> --plan-sha256 <plan-sha256>.
Refuse unless it exits 0; on any non-zero code (1, 2, 3, or 4) do not prepare the command,
and report the code and its output verbatim. Do not run scripts/rollback.sh.
Write the exact command
scripts/rollback.sh --env <env> --to-sha <to-sha> --plan-file <plan-file> --approved-plan-sha256 <plan-sha256> --expect-account <id>
under MANUAL ACTION REQUIRED and return BLOCKED-ON OWNER: human with the deploy-engineer
report contract.
```

## Human step

The human runs the prepared command outside Claude Code and records its complete output under `docs/agent-runs/<phase>/` or pastes it into the next work order. `scripts/rollback.sh` backs up the local Terraform state after its apply to `~/scholarchain-tfstate-backups/` and prints the backup path and its sha256; agents never read the state or its backups. `scripts/rollback.sh` also writes the rollback record `releases/deployments/<env>-<utc>-<to-sha12>.json` (kind `rollback`). The human commits it, and any release record `deploy-engineer` writes under `releases/`, before the next `scripts/plan.sh`; otherwise the next plan is not made from a clean tree.

## Work order to send: verification

```text
Use the deploy-engineer agent to verify the rollback of environment <env> to release
<target> from the human-recorded output at <path>. Run scripts/smoke-test.sh --env <env>
--terraform-outputs target/deploy/<env>-terraform-outputs.json. The paid query, evidence, and
idempotency steps stay human-only (--require-query with SC_SMOKE_API_KEY); never pass it.
Do not repair data, change schemas, or edit any file except the release record under
releases/. Return the deploy-engineer report contract with ROLLBACK ACTION filled in.
```

## After the agent returns

Present the prepared command or the release record and smoke results. If an incident is open, delegate to `incident-responder` to update the incident report with the rollback outcome.
