# Operational scripts

Owner: `infra-engineer` (author of every file here). Execution authority is the script-authority
table in `docs/agents.md`; the approved environment is `dev` (the course, cleanup-mode
environment). Shared helpers live in `lib/common.sh` (sourced, never executed).

Every script: `#!/usr/bin/env bash` and `set -Eeuo pipefail`; no interactive prompt; `--help`;
`--env <name>` accepted, and any name other than `dev` refused; Region `us-east-2` only (any other
`AWS_REGION` or `AWS_DEFAULT_REGION` is refused); no profile is passed to any AWS call, credentials
are the temporary credentials the human exports
(`eval "$(aws configure export-credentials --profile scholarchain --format env)"`), and a static
key (access key ID starting with `AKIA`) is refused; no credential or secret value is printed.

Markers, at the start of a line: `STEP <name> START`, `STEP <name> OK`, `STEP <name> FAIL <reason>`.
Also `CMD <command>` (a command about to run), `EVIDENCE <text>` (the failing command, its exit
code, and its output), `RESULT <text>`, and `WARN <text>`. Every failure exits non-zero.

Script authority (P12-R7 as clarified by `docs/agent-runs/phase-12/human-rulings-02.md` item 1;
`factory-engineer` writes the same mapping into `docs/agents.md` in work order 07). The CLAUDECODE
refusal applies only to the scripts that change AWS state or spend money. **The human executes
those scripts, in a terminal outside Claude Code. Agents prepare the exact command lines, read the
outputs, and verify them.**

| Script | Executors | `--env` | CLAUDECODE refusal | AWS | Flags |
|---|---|---|---|---|---|
| `check.sh` | `*` (agents and orchestrator) | optional | none | none (local build and test only) | `--env`, `--skip-sbt` |
| `plan.sh` | `infra-engineer` (the human runs it in Phase 12) | required | none | read-only (`sts get-caller-identity`, `iam get-role`, provider refresh) | `--env`, `--phase` or `--out-dir` (one required), `--image-tag`, `--expect-account`, `--deployment-trust-role-arn`, `--target ecr-bootstrap` |
| `package.sh` | `infra-engineer`, `deploy-engineer` (local build only, no push) | required | none | none | `--env` |
| `smoke-test.sh` | `infra-engineer`, `deploy-engineer`, `incident-responder` (read-only checks) | required | only the paid `query` step (`STEP query FAIL`, non-zero exit) | read-only (+ one optional, human-only `POST /v1/query`) | `--env`, `--expect-sha`; `SC_SMOKE_API_KEY` |
| `deploy.sh` | human only (outside Claude Code); agents prepare the command, read the output, verify | required | yes | EMR service-linked role (once, idempotent), apply of a saved plan, ECR push | `--env`, `--plan-file`, `--plan-sha256`, `--expect-account`, `--bootstrap-ecr`, `--allow-stateful-destroy` |
| `rollback.sh` | human only (outside Claude Code); agents prepare the command, read the output, verify | required | yes | apply of a saved plan | `--env`, `--to-sha`, `--plan-file`, `--plan-sha256`, `--expect-account` |
| `run-bounded-pipeline.sh` | human only (outside Claude Code); agents prepare the command, read the output, verify | required | yes | dry run: none; `--execute`: EMR cluster, S3 puts | `--env`, `--cost-ledger`, `--terraform-outputs`, `--stage`, `--config`, `--inputs`, `--label`, `--run-id`, `--[no-]user-classpath-first`, `--dry-run`, `--execute`, `--approval-ref` |
| `cleanup.sh` | human only (outside Claude Code); agents prepare the command, read the output, verify | required | yes | deletes the environment | `--env`, `--confirm-account`, `--list-only` |
| `archive-evidence.sh` | (not written yet) | required | | | |
| `run-experiment.sh` | (not written yet) | required | | | |

`check.sh` under agents: it runs `sbt -batch check` in the foreground from the repository root
(the only JVM it starts), executes no other file under `scripts/` (`bash -n` and `shellcheck`
only read them), and makes no AWS call. Standing practice: only the orchestrator runs it without
`--skip-sbt`, one sbt process at a time; other agents use `scripts/check.sh --skip-sbt`.

## Markers per script

- `plan.sh`: `args`, `tools`, `region`, `credentials`, `account`, `deployment-trust`, `git`,
  `files`, `init`, `plan`, `summary`. Output directory: `--phase <NN>` (=
  `docs/agent-runs/phase-<NN>`) or `--out-dir <dir>`; one is required, there is no default.
  Writes `<out-dir>/plan-output-NN.txt` (complete, unfiltered init and plan output; `-no-color`
  drops only ANSI colour codes) and `<out-dir>/plan-summary-NN.txt` (counts from
  `terraform show -json` via `jq`, deleted or replaced resources with stateful types flagged, IAM
  changes, plan sha256, Git SHA, dirty flags, deployment trust ARN, account, Region, Terraform and
  provider versions). NN is the next free number; nothing is overwritten. The binary plan goes to
  `infra/terraform/plans/<env>-NN-<sha12>.tfplan` (ignored by `*.tfplan`). It always passes
  `allowed_account_ids=["<caller account>"]`, `deployment_trusted_role_arns=["<role arn>"]` (the
  caller's role, resolved read-only by `sts get-caller-identity` and `iam get-role`, printed as
  `RESULT deployment_trusted_role_arns=...`; or `--deployment-trust-role-arn`), `source_git_sha`
  (HEAD), and `source_git_clean` (nothing outside `docs/agent-runs/` modified or untracked), which
  `deploy.sh` and `rollback.sh` check.
- `deploy.sh`: `args`, `tools`, `region`, `credentials`, `account`, `plan-verify`, `git`,
  `image-build`, `image-push`, `emr-service-linked-role`, `apply`, `verify` (bootstrap mode:
  `emr-service-linked-role` and `apply` come before `image-build` and `image-push`).
- `rollback.sh`: `args`, `tools`, `region`, `credentials`, `account`, `plan-verify`, `git`,
  `image-check`, `apply`, `verify`.
- `smoke-test.sh`: `args`, `tools`, `region`, `credentials`, `outputs`, `http-healthz`,
  `http-readyz`, `ecs`, `neptune`, `dynamodb`, `s3-vectors`, `query` (optional; with
  `SC_SMOKE_API_KEY` set under `CLAUDECODE` it ends `STEP query FAIL refused under CLAUDECODE ...`,
  sends nothing, and the script exits non-zero: the paid query is human-only, B08-5),
  `emr-network-leftovers` (ends `OK`, or `STEP emr-network-leftovers WARN <n> leftover(s)` with
  `WARN` and `LEFTOVER` lines; summary flag `RESULT emr_network_leftovers=<n>`; it does not change
  the exit status), `result`.
- `run-bounded-pipeline.sh`: `00-arguments` to `06-approval-checklist`, `budget`, `07-emr-steps`
  to `13-result`.
- `cleanup.sh`: `args`, `tools`, `region`, `credentials`, `account`, `names`,
  `inventory-destroy-plan`, `inventory-ecr`, `inventory-s3`, `inventory-neptune-staging`,
  `inventory-spark-checkpoints`, `inventory-s3-vectors`, `inventory-emr`, `inventory-log-groups`,
  `inventory-neptune-snapshots`, `inventory-emr-network` (`LEFTOVER` lines), then `confirm`,
  `empty-buckets`, `delete-images`, `terminate-emr`, `remove-emr-network` (EMR-created VPC
  endpoints deleted and waited for, cross-group rules revoked, EMR-managed security groups
  deleted), `terraform-destroy`, `remove-leftovers`, `verify` (also `REMAINING <resource>` lines;
  every VPC endpoint left in a project VPC is one, and so is any DynamoDB table, ECR repository,
  Cloud Map namespace, CloudWatch alarm, dashboard, or log group, HTTP API, VPC link, or state
  machine with the project name prefix, B08-7). The destroy plan passes the applied
  `deployment_trusted_role_arns` (Terraform output).
- `check.sh`: `args`, `tools`, `sbt-check`, `terraform-fmt`, `terraform-init`,
  `terraform-validate`, `bash-syntax:<file>`, `shell-lint` (shellcheck -x), `agent-files`, `result`.
- `package.sh`: `args`, `tools`, `git`, `jobs`, `image`.
- The refusing scripts (`deploy.sh`, `rollback.sh`, `run-bounded-pipeline.sh`, `cleanup.sh`):
  `STEP guard FAIL` when `CLAUDECODE` is set.

## First deploy (bootstrap order)

The ECR repository does not exist before the first apply. Chosen order: (1) the human runs
`scripts/plan.sh --env dev --phase <NN> --target ecr-bootstrap` and approves that plan (it creates
only the ECR repository and its lifecycle policy); (2) `scripts/deploy.sh --bootstrap-ecr ...`
checks that the plan holds nothing else, applies exactly that plan file, then builds and pushes
the image of the planned commit, tagged with that commit's SHA; (3) the human commits the
bootstrap evidence under `docs/agent-runs/` (step 3 of the runbook in `infra/terraform/README.md`),
so HEAD is a new commit, then runs the full `scripts/plan.sh --env dev --phase <NN>` at that HEAD
and approves it; the full plan records the new SHA as `source_git_sha` and as `image_tag` (default
HEAD); (4) `scripts/deploy.sh ...` builds the image again from a worktree of the new SHA, pushes
it tagged with the new SHA (the application code is the same, since the commits in between touch
only `docs/agent-runs/`), applies the full plan, and verifies the revision. The bootstrap image is
reused, with its push skipped, only when no commit happened between the bootstrap plan and the
full plan, so that both plans record the same SHA. Every apply is a human-approved plan file with
its checksum. See the header of `deploy.sh`.

## Plan, commit, deploy (B08-3)

A saved plan records `source_git_sha` (HEAD at plan time) and `source_git_clean` (nothing outside
`docs/agent-runs/` modified or untracked). `deploy.sh` and `rollback.sh` refuse a plan without
both, and refuse unless HEAD is that commit or a descendant whose commits (each one, merges
against every parent, and the net `git diff --name-only <sha> HEAD`) touch only
`docs/agent-runs/`, with modified and untracked files only under `docs/agent-runs/`. So the human
can commit the plan evidence after the plan and still deploy it. `deploy.sh` also requires
`image_tag` = `source_git_sha` and builds the image from a detached `git worktree` of that commit
under its temporary directory (removed at exit), never from HEAD or uncommitted files. Runbook:
`infra/terraform/README.md`, "Plan, commit, apply runbook".

## Rollback

The human plans the rollback with `scripts/plan.sh --env dev --phase <NN> --image-tag <earlier sha>`
at the current HEAD. `rollback.sh` refuses any change other than an in-place update of `aws_ecs_service`
and a create or replacement of `aws_ecs_task_definition` (Terraform replaces a task definition to
change its image; the old revision is deregistered).

## EMR service-linked role (one-time, Phase 14)

`deploy.sh` (human-run) creates the EMR cleanup service-linked role before the apply, idempotently:
`aws iam create-service-linked-role --aws-service-name elasticmapreduce.amazonaws.com`. The error
InvalidInput "has been taken in this account" counts as success after the read-only confirmation
`aws iam get-role --role-name AWSServiceRoleForEMRCleanup`; any other error stops the deploy with
evidence. The Step Functions role is not granted `iam:CreateServiceLinkedRole`
(human-rulings-02 item 2). See `infra/terraform/docs/infra-design.md`.

## EMR-created network resources

On `emr-spark-8.0.0` private-subnet clusters EMR creates its service interface endpoint in the
project VPC, outside Terraform, and may create EMR-managed security groups. `smoke-test.sh`
reports any left while no project cluster is active; `cleanup.sh` lists them, deletes them before
the network teardown, and counts any endpoint left in its final check (human-rulings-02 item 5).

## Resolved: CLAUDECODE refusal versus the script-authority table

Resolved by `docs/agent-runs/phase-12/human-rulings-02.md` item 1: the refusal stays only in
`deploy.sh`, `rollback.sh`, `run-bounded-pipeline.sh`, and `cleanup.sh`, whose executor is the
human; it was removed from `check.sh` and `package.sh` (local only; `package.sh` never pushes).
