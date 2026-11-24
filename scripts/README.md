# Operational scripts

Owner: `infra-engineer` (author of every file here). Execution authority is the script-authority
table in `docs/agents.md`; the approved environment is `dev` (the course, cleanup-mode
environment). Shared helpers live in `lib/common.sh` (sourced, never executed).

**GitHub Actions are not used; the scripts are the reproducibility interface; CI is optional and
not configured** (P13-R12). The README reproduction instructions and the final demonstration use
these same scripts.

## Rules every script follows

- `#!/usr/bin/env bash`, `set -Eeuo pipefail`, an ERR trap that prints `STEP <current> FAIL`,
  `--help`, no interactive prompt; bash 3.2 compatible (the macOS `/bin/bash`).
- `--env <name>`; any name other than `dev` is refused. Region `us-east-2` only (any other
  `AWS_REGION` or `AWS_DEFAULT_REGION` is refused). Credentials (one shared guard,
  `sc_guard_credentials` in `lib/common.sh`; human ruling C1), temporary credentials only, in one
  of two modes:
  - **profile mode**, `SC_AWS_PROFILE=<name>` (name `^[A-Za-z0-9_.-]{1,64}$`, otherwise exit 2):
    `AWS_PROFILE=<name>` is exported for every `aws` and `terraform` call, and any exported
    `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`, `AWS_CREDENTIAL_EXPIRATION`,
    and `AWS_DEFAULT_PROFILE` are unset for the run (environment credentials take precedence over
    `AWS_PROFILE` in the CLI and the Terraform provider). A real run first checks, with
    `aws configure export-credentials --profile <name> --format env` into a mode-600 file in the
    script's temporary directory (never printed), that a session token is present and the key is
    not `AKIA` (exit 4 otherwise). Use a `credential_process` profile (the human's
    `scholarchain-process`), which the CLI and the provider renew on expiry: exported
    credentials last about 15 minutes, and the full apply (Neptune, 15-25 minutes) outlives them.
    Refused under `CLAUDECODE` (exit 4), so no agent-run `plan.sh` or `smoke-test.sh` makes the
    CLI read the human's AWS configuration;
  - **env mode** (no `SC_AWS_PROFILE`): the temporary credentials the human exports
    (`eval "$(aws configure export-credentials --profile scholarchain --format env)"`);
    `AWS_PROFILE` and `AWS_DEFAULT_PROFILE` are unset for the run.

  A static key (access key ID starting with `AKIA`) is refused in both modes (exit 4), the caller
  account must equal `--expect-account` (exit 4), and every script prints
  `[<script>] credential mode: profile (<name>)` or `[<script>] credential mode: env`. The
  deployment and rollback records (`scholarchain.deployment-record/3`) and the pipeline run record
  (`scholarchain.pipeline-run-record/3`) carry `credential_mode` (`"profile:<name>"` or `"env"`).
- No secret value is printed, logged, or read by a script. `SC_SMOKE_API_KEY` and
  `SC_EXPERIMENT_API_KEY` are read from the environment, written only to a mode-600 header file in
  the script's temporary directory, passed to curl as `-H @file`, and shown as `<redacted>`.
  The services read their secret values inside AWS.
- Every `aws` and `terraform` call runs through one helper in `lib/common.sh` with a per-call
  timeout (below). Retries only for idempotent reads and idempotent puts (below).
- The human-only scripts refuse to run when `CLAUDECODE` is set, in every mode including
  `--dry-run` and `--help` (exit 4).

### Exit codes (all scripts)

| Code | Meaning |
|---|---|
| 0 | OK, including a dry run that passed every check |
| 1 | failure during execution |
| 2 | usage error |
| 3 | missing prerequisite (tool absent, wrong JDK, Docker daemon not running) |
| 4 | refused by policy: CLAUDECODE, dirty tree, approval missing or mismatched, wrong account or Region, budget, non-releasable package manifest, not-approved experiment manifest |

Script-specific additions: `run-bounded-pipeline.sh` and `run-experiment.sh` also refuse a stage
or kind that the runner does not implement with 4; `smoke-test.sh` reports a failed check
(including the CLAUDECODE refusal of the paid query) with 1, a partial result with
`--require-query` with 1, and refuses the `terraform output` path under CLAUDECODE with 4;
`run-experiment.sh` exits 1 for a `failed` run (its `run-record.json` is still written);
`collect-evidence.sh` exits 1 when a destination path would be hidden by `.gitignore`.

### Markers

At the start of a line: `STEP <name> START`, `STEP <name> OK`, `STEP <name> FAIL <reason>`, and in
dry runs `STEP <name> DRY-RUN <exact command or action>`, with the same step names and order as the
real run. Also `CMD <command>`, `RETRY <n>/<max> <step> <reason>`, `EVIDENCE <text>`,
`RESULT <text>`, `WARN <text>`, `LEFTOVER ...`, `REMAINING ...`, and `EXCLUDED ...`
(collect-evidence.sh). `run-bounded-pipeline.sh` also prefixes its own log lines with
`[run-bounded-pipeline]`.

Standard output of the data helpers (P13-1-B08-2): `RETRY` lines always go to stderr. The helpers
whose stdout is data (`sc_capture`, `sc_try`, `sc_aws_stdout`, `sc_tf_outputs`, `sc_plan_json`,
`sc_plan_normalized`, `sc_out`, the body of `sc_http_expect`, and `_sc_manifest_config_digest`)
write their `CMD`, `RETRY`, `WARN`, and log lines to stderr, so `$(...)`, pipes, and redirects
receive only the data. To keep every line in a log file, record both streams
(`2>&1 | tee <file>`).

Expected failures and command substitutions (P13-2-1, P13-2-2): every script runs with
`set -E`, so a command substitution inherits the ERR trap. A command whose non-zero exit is an
expected outcome (in a condition, after `||`, or with its exit code captured) is therefore never
the last command of a `$(...)`: it runs as a plain command that writes a temporary file, or the
substitution starts with `trap - ERR`. Sites: `collect-evidence.sh` `ignored_paths`
(`git check-ignore` exits 1 when nothing is ignored); `run-bounded-pipeline.sh` step 12 (the step
log download and gunzip, and `_run-manifest.json`); `lib/common.sh` `sc_record_source_sha`
(`git show` of a missing approval record), `sc_verify_release_tree` (both `git rev-list` calls;
a failure now stops the step with exit 1 and its stderr instead of reading as "no commit"), and
`sc_validate_experiment_manifest` (`trap - ERR` before `jq`); `run-experiment.sh`
`sc_exit_hook` (`trap - ERR` before `build_record`).

### Timeouts

A portable bash timeout (`sc_timeout`; macOS has no `timeout(1)`, so no coreutils prerequisite):
SIGTERM at the bound, SIGKILL 30 s later, exit 124. Exception (P13-1-B08-7): `terraform apply`
and `terraform destroy` get SIGTERM only, never SIGKILL, so Terraform finishes its running
operations and writes the state; the script waits for it to exit (a `WARN` says so), returns
124, and `sc_tf_apply` still backs up the state (deploy, rollback, and the cleanup destroy).

Design of the apply path (P13-2-7):

- No upper bound after SIGTERM and no SIGKILL, by decision: any automatic kill can cut Terraform
  off while it writes the local state (human ruling Q3), which no backend could restore. The
  `WARN` tells the human to wait and, only if they must stop, to copy
  `infra/terraform/terraform.tfstate` to a safe place first; it repeats every 300 s
  (`SC_TF_STOP_NOTICE_SECONDS`) with the time since SIGTERM.
- INT (Ctrl-C) and TERM sent to the script during `terraform apply` are trapped and not
  forwarded. The script prints a `WARN`, waits until Terraform has exited by itself, backs up the
  state, and exits 1 with `STEP <step> FAIL interrupted by SIG...`. The apply runs in a background
  job that starts with INT ignored, so Ctrl-C cannot kill `tee` and break Terraform's output pipe.
  Ctrl-C at the terminal also reaches Terraform itself, which stops gracefully. Do not press
  Ctrl-C again: a second one makes Terraform exit at once and can lose the local state.
- A failed, timed-out, or interrupted apply (or cleanup destroy) retires a previous
  `target/deploy/<env>-terraform-outputs.json` to `<file>.stale-<utc>` with a `WARN` (P13-3-1).
  When only a TERM arrived and Terraform still finished with exit 0, the script keeps exit 1 and
  prints `WARN apply completed (exit 0) after an interrupt ...`: the outputs file and the
  deployment record were not written and the post-apply steps did not run (a stop request must
  not start them); review `terraform -chdir=infra/terraform output -json`, then make a new
  no-change plan, approve it, and run the script again.
- Watchdogs: each timeout watchdog is registered in the script's temporary directory and stopped
  as soon as its command ends; the EXIT trap stops any that is left (`sc_stop_watchdogs`), and a
  watchdog checks its registry file and its target before every signal, so it neither outlives
  the script nor signals a reused PID.

| Call | Bound |
|---|---|
| `aws` (default) | 120 s |
| `aws s3 cp`, `aws s3 sync` | 1800 s |
| `aws ecs wait services-stable` | 1200 s |
| `aws emr wait cluster-terminated` | 3600 s |
| other `aws ... wait` | 1800 s |
| `terraform` init, show, output, version, fmt, validate | 600 s |
| `terraform plan` | 1800 s |
| `terraform apply` (deploy, rollback, cleanup destroy) | 3600 s |
| `docker push` | 1800 s; ECR login 120 s; `docker info` 20 s |
| local builds through `sc_run` (sbt, docker build) | 3600 s |
| HTTP (`curl --max-time`) | 10 s health checks; 90 s smoke query; experiment `request_timeout_seconds` |
| EMR pipeline run | `SC_EMR_MAX_RUNTIME_SECONDS` (at most 10800 s), then the run's own cluster is terminated |
| experiment run | `max_duration_minutes` of the manifest |

### Retries

Only idempotent reads (`aws ... describe-*`, `get-*`, `list-*`, `head-*`, `batch-get-*`,
`sts get-caller-identity`, `s3 ls`, `s3 cp`/`sync` from S3 to a local path) are retried, and only
on a timeout or a transient error (throttling, 5xx, connection errors): at most 4 attempts,
backoff 2, 4, 8 s, each printed as `RETRY`. Idempotent puts: the ECR push of an immutable tag
(an existing tag counts as success only when its digest is the packaged image: the local
`RepoDigests` entry, the manifest digest, or the `batch-get-image` config digest must match the
local image ID; otherwise exit 4, P13-1-B08-6) and `archive-evidence.sh`'s conditional `put-object`
(`--if-none-match '*'`, with the object re-checked before each retry). Never retried:
`terraform apply` (or any terraform command), `create-*`, `delete-*`, `terminate-*`,
`start-execution`, `stop-execution`, `RunJobFlow` (`emr create-cluster`), `put-object` of the
pipeline uploads, and every query.

### Dry runs (P13-R2)

`deploy.sh`, `rollback.sh`, `run-bounded-pipeline.sh`, `run-experiment.sh`, `load-stores.sh`,
`archive-evidence.sh`, and `cleanup.sh` take `--dry-run`; `smoke-test.sh` too. A dry run makes no
AWS call, no `curl` or other network call, no `docker push` or `docker login`, and no `terraform`
command (not even `terraform show -json` of a saved plan, so a plan's contents are checked only in
the real run). It validates arguments, prerequisites, approval inputs, the Git state, and the
manifests, prints every remaining step as `STEP <name> DRY-RUN`, and exits 0 or with the refusal
code. `sc_dry_run_guard` stands in front of every network-capable helper: a dry run that reaches
one exits 1. The human runs the dry runs (the scripts are human-only).

## Script table

| Script | Executors | `--env` | CLAUDECODE refusal | AWS | Flags |
|---|---|---|---|---|---|
| `check.sh` | `*` (agents and orchestrator) | optional | none | none | `--env`, `--skip-sbt`; one self-test only: `--records-selftest`, `--credentials-selftest`, `--evidence-selftest`, `--load-selftest`, `--experiment-selftest`, `--pipeline-selftest` |
| `package.sh` | `infra-engineer`, `deploy-engineer` | required | none | none (local build; no push) | `--env`, `--data-run`, `--data-run-root`, `--data-store`, `--data-er` (all four together), `--data-index-only` |
| `plan.sh` | `infra-engineer` (the human runs it with credentials) | required | none | read-only | `--env`, `--phase` or `--out-dir`, `--plan-number`, `--image-tag`, `--expect-account`, `--deployment-trust-role-arn`, `--target ecr-bootstrap` |
| `verify-release-tree.sh` | `deploy-engineer`, `infra-engineer` | required | none | none (read-only git) | `--env`, `--source-sha`, `--plan-sha256` |
| `collect-evidence.sh` | `*` | optional | none | none (local) | `--env`, `--phase`, `--runs-dir` |
| `smoke-test.sh` | `infra-engineer`, `deploy-engineer`, `incident-responder` | required | the paid query steps, and the `terraform output` path (exit 4) | read-only (+ the human-only paid query) | `--env`, `--terraform-outputs`, `--api-endpoint`, `--researcher`, `--expect-sha`, `--expect-digest`, `--expect-unready`, `--require-query` (with a researcher name it also needs `--graph-node <id>`), `--graph-node`, `--http-only`, `--alarm-wait`, `--dry-run`; `SC_SMOKE_API_KEY` |
| `deploy.sh` | human only | required | yes | EMR service-linked role, apply, ECR push | `--env`, `--plan-file`, `--approved-plan-sha256`, `--package-manifest`, `--expect-account`, `--bootstrap-ecr`, `--allow-stateful-destroy`, `--dry-run` |
| `rollback.sh` | human only | required | yes | apply | `--env`, `--to-sha`, `--plan-file`, `--approved-plan-sha256`, `--expect-account`, `--dry-run` |
| `run-bounded-pipeline.sh` | human only | required | yes | `--execute`: EMR cluster, S3 puts | `--env`, `--cost-ledger`, `--terraform-outputs [<file>]`, `--stage hadoop\|spark`, `--hadoop-run-id`, `--hadoop-snapshot`, `--decisions-dir` (all three for `spark`), `--config`, `--inputs`, `--label`, `--run-id`, `--[no-]user-classpath-first`, `--dry-run`, `--execute`, `--approval-ref` |
| `load-stores.sh` | human only | required | yes | S3 puts, two ECS tasks | `--env`, `--run-id`, `--terraform-outputs`, `--expect-account`, `--cost-ledger`, `--run-root`, `--data-store`, `--upload-only` or `--load-only` or `--verify-only`, `--dry-run`, `--data-index`, `--cost-estimate-usd`, `--neptune-poll-interval-ms`, `--neptune-max-status-polls` |
| `run-experiment.sh` | human only | required | yes | `--execute`: state machine or queries | `--env`, `--manifest`, `--cost-ledger`, `--terraform-outputs`, `--dry-run` or `--execute`, `--run-id`; `SC_EXPERIMENT_API_KEY` |
| `archive-evidence.sh` | human only | required | yes | `--execute`: CloudWatch reads, S3 puts | `--env`, `--evidence-dir`, `--terraform-outputs`, `--export-metrics`, `--from`, `--to`, `--dry-run` or `--execute` |
| `cleanup.sh` | human only | required | yes | deletes the environment | `--env`, `--confirm-account`, `--dry-run`, `--list-only`, `--no-preserve-reports`, `--keep-log-groups` |

"Human only" means executor `none`: the human runs it in a terminal outside Claude Code; agents
prepare the exact command lines, read the recorded output, and verify it.

`config/terraform-outputs.dev.example.json` is a placeholder `terraform output -json` document
(no real account or ID) for the dry runs; `config/bounded-pipeline.dev.example.conf` and
`config/bounded-pipeline.inputs.conf` configure the pipeline.

### Terraform outputs file (P13-1-B08-4)

`deploy.sh` and `rollback.sh` (human-run), after a successful apply, write
`target/deploy/<env>-terraform-outputs.json` (ignored build output; replaced on each apply): the
`terraform output -json` entries whose `sensitive` is `false`. Any other output is dropped by name,
and only the dropped names are printed (`infra/terraform/outputs.tf` has no sensitive root output
today). This file is the `--terraform-outputs` source of `smoke-test.sh`, `run-experiment.sh`,
`archive-evidence.sh`, and `run-bounded-pipeline.sh`, so no agent-run script reads the local
state: `smoke-test.sh` under CLAUDECODE refuses (exit 4) to run without `--terraform-outputs` or
`--api-endpoint`. If `terraform output -json` fails after a successful apply (or a bootstrap
apply leaves no outputs), the previous file is renamed to
`target/deploy/<env>-terraform-outputs.json.stale-<utc>` with a `WARN`, so it cannot be mistaken
for the outputs of the current state.

## Steps per script

- `check.sh` (fail fast, fixed order): `args`, `tools` (JDK 17 through `JAVA_HOME`, else exit 3;
  sbt, terraform, shellcheck, python3, jq, git, with versions), `json-config` (`jq empty` on every
  `*.json` git lists), `hook-syntax`, `agent-files` (`.claude/hooks/validate-agent-files.sh`, which
  runs the hook tests), `shell-syntax` (`bash -n` on every script; every top-level `scripts/*.sh`
  must be executable and, when tracked, have git index mode `100755`; `lib/*.sh` is sourced and
  exempt), `shell-lint` (`shellcheck -x`), the self-tests `record-parsing`,
  `credential-modes`, `evidence-screen`, `load-stores`, `experiment-http-load`, and
  `pipeline-record`, `terraform-fmt`,
  `terraform-init` (`-backend=false`), `terraform-validate`, `schema-validation` (every JSON
  Schema under `prompts/schemas/`, `experiments/schema/`, and the module resources declares
  `$schema` and passes a stdlib-only structural meta-check, recursing into nested schemas: known
  draft URI; valid `type` names; `required` entries present in `properties`; patterns compile
  with Python `re`; numeric bounds are numbers; local `$ref` resolves. Not validated: the full
  official meta-schemas, unknown keywords, remote `$ref`, `format`, and ECMA-262 versus Python
  regex differences; see the header of `check.sh`. Every `experiments/manifests/*.json` passes the
  shared validator in structure mode),
  `sbt-check` (`sbt -batch check`: scalafmt, verifyLedger, verifyJdkGuard, Test/compile, every
  non-AwsLive test including the contract tests), `test-report` (JUnit XML:
  `RESULT tests total= passed= failed= errors= skipped=`), `result`. `--skip-sbt` skips
  `sbt-check` and `test-report`; the result says so. The dataset manifest validator under
  `datasets/scripts/` is a human-run gate and is not run.
- `package.sh`: `args`, `tools` (Docker daemon checked first: `STEP tools FAIL docker daemon not
  running`, exit 3), `git`, `manifest-dir`, with the data flags `data-select`, `data-stage`,
  `data-approval`, then `jobs` (`sbt -batch packageJobs`), `image` (`sbt -batch
  services/assembly`, then `docker build --platform linux/arm64` from a context with `app.jar`
  and `prompts/`, plus `--build-context scholarchain-data=target/package-data/<run-id>`),
  `manifest`. The data (Phase 14, E1 ruling 1a): exactly the selected files of the run root,
  the store, and the ER output are staged in `target/package-data/<run-id>/` with
  `data-index.json` (the recipe is in the header of `package.sh`); `RESULT data run_id=...
  load_manifest_sha256=... data_index_sha256=... file_count=... total_bytes=...`. Releasable
  (`"releasable": true`, label `org.scholarchain.releasable=true`) only when the tree is clean
  (nothing modified or untracked outside `docs/agent-runs/`, the plan.sh rule), the data flags
  are given, and `releases/approvals/<env>-load-<run-id>.md` is committed, unmodified, and
  matches; otherwise not releasable, and when the record is absent or differs the values to pin
  are printed as `RESULT data_run_id=<id> load_manifest_sha256=<hex> data_index_sha256=<hex>`.
  A dirty tree tags `<git-sha>-dirty`. The image carries the labels `org.scholarchain.releasable`,
  `org.scholarchain.dirty`, `org.scholarchain.git-sha`, and the data labels
  `org.scholarchain.data-run-id`, `org.scholarchain.data-load-manifest-sha256`,
  `org.scholarchain.data-index-sha256`, which deploy.sh checks on the image itself. Manifest
  (`scholarchain.package-manifest/2`, with the `data` object):
  `target/package/<sha12>[-dirty]/package-manifest.json`; an existing directory is refused (remove
  it to rebuild). `RESULT manifest=<path> sha256=<hex>`. `--data-index-only` stops after
  `data-approval` (no sbt, Docker, or manifest).
- `plan.sh`: `args`, `tools`, `region`, `credentials`, `account`, `deployment-trust`, `git`,
  `files`, `init`, `plan`, `summary`. Writes `<out-dir>/plan-output-NN.txt` (complete output),
  `plan-summary-NN.txt` (counts, deletes, IAM changes, `plan_file_sha256=`,
  `plan_normalized_digest=`, Git SHA, account, Region, versions), and `plan-normalized-NN.txt`
  (`address<TAB>actions<TAB>value-hash`, hashes only). `--plan-number NN` refuses a taken number.
  `--target ecr-bootstrap` plans the ECR repository, its lifecycle policy, and the 3 secret
  containers. Never applies.
- `verify-release-tree.sh`: `args`, `tools`, `release-tree` (the same `sc_verify_release_tree` as
  deploy.sh and rollback.sh).
- `collect-evidence.sh`: `args`, `tools`, `discover`, `screen` (`EXCLUDED` lines;
  `SECRET-PATTERN <path> <pattern name>` and exit 4 on a secret pattern), `name`, `destinations`
  (every source segment `target` becomes `_target` in the destination; duplicate destinations exit
  4; `git check-ignore --no-index` on every destination, exit 1 if any is ignored, nothing
  written), `write` (`index.json` lists `source`, `destination`, and `remapped` per file),
  `checksums`, `ignore-check` (the same check on every written file). Also gathered:
  every file of an experiment run directory (`experiments/*/raw/<run>/**`; `.jsonl`, `.log`, and
  `.tsv` are allowed there; a raw file over 5 MB is stored as `<file>.gz` with both sha256 values
  in `index.json`, and an excluded raw file is listed in `index.json` `excluded` with its sha256 and
  bytes, both null when it is excluded by name, location, or as token-like),
  `releases/deployments/*.md`, `releases/load-runs/*.json`, and the human's run logs from
  `--runs-dir <dir>` or, with `--phase <NN>`, `~/scholarchain-runs/phase-<NN>/` when it exists
  (copied to `runs/<dir name>/`, source recorded with `~`, same screen and secret patterns).
- `smoke-test.sh` (also the graph and evidence readyz checks, `ecs` over the three services, a
  `graph-route` step, `--http-only` with `RESULT smoke=http-only`, and `--alarm-wait`, which waits,
  bounded, only for the `-running-tasks` alarms): `args`, `tools`, `region`, `credentials`, `outputs`, `http-healthz`,
  `http-readyz` (`--expect-unready`: 503 passes as `RESULT readyz=503 expected`, result
  partial), `ecs` (`--expect-sha` tag and `--expect-digest` image digest of every running
  container), `neptune`, `dynamodb`, `s3-vectors`, `alarms` (read-only `describe-alarms` over the
  `alarm_names` output, `TargetTracking-*` excluded; `ALARM-STATE <name> <state>` lines and
  `RESULT alarms=PASS no critical alarm active ...` or `RESULT alarms=FAIL ...`) (only with
  Terraform outputs), then (with `SC_SMOKE_API_KEY`, human only) `query`, `evidence`,
  `idempotency`, then `error-path` (unauthenticated `POST /v1/query`, expected typed 401 with a
  trace ID; runs under agents), `emr-network-leftovers`, `result`. The last line is
  `RESULT smoke=full` only when the query, evidence, and idempotency steps all ran and passed,
  the AWS checks ran, and `/readyz` answered 200; otherwise `RESULT smoke=partial (...)` (`readyz
  unready (expected)`, `query not run`, `aws checks not run`). `--require-query` makes partial a
  failure (exit 1); use it for the release gate (not with `--expect-unready`, exit 2).
- `deploy.sh`: `args`, `tools`, `region`, `credentials`, `git-tree`, `plan-checksum` (the plan is
  copied once into the mode-700 temporary directory; checksum, show, and apply use that copy),
  `plan-verify`, `release-tree`, `package-manifest` (exactly
  `target/package/<sha12>/package-manifest.json`, where `<sha12>` is the first 12 characters of
  the plan's `source_git_sha`, not of the plan file's sha256; releasable manifest; the image's labels
  `releasable=true`, `dirty=false`, `git-sha=<plan sha>`; the local tag
  `scholarchain-<env>-services:<sha>` resolves to the manifest's image ID; dry runs too),
  `data-approval` (the manifest's `data` values equal the committed, unmodified
  `releases/approvals/<env>-load-<run-id>.md` and the image's data labels; exit 4 otherwise; dry
  runs and bootstrap too), `account`, then `image-push`, `emr-service-linked-role`, `apply`,
  `outputs`, `verify` (the query, graph, and evidence services, newest revision, rollout COMPLETED; every running container: tag `<sha>` and `imageDigest` = the pushed
  digest), `record` (`scholarchain.deployment-record/3`: `/2` added the `data` block and
  `image.running_digest_verified`, `/3` adds `credential_mode`; rollback.sh writes the same schema
  with `data: null`)
  (bootstrap: `emr-service-linked-role`, `apply`, `outputs`, `image-push`, `record`).
- `rollback.sh`: `args`, `tools`, `region`, `credentials`, `git-tree`, `plan-checksum` (private
  copy, as deploy.sh), `plan-verify`, `release-tree`, `account`, `image-check`, `apply`, `outputs`,
  `verify` (tag `<to-sha>` and the ECR digest of that tag on every running container), `record`.
- `run-bounded-pipeline.sh`: `00-arguments` to `06-approval-checklist`, `budget`,
  `approval-record` (`--approval-ref releases/approvals/<env>-pipeline-<label>.md`, committed and
  matching; `--execute` needs `--label` or `--run-id`), `07-emr-steps` to `13-result`. Stages
  `hadoop` (committed samples, plus the pinned DBLP slice with
  `--inputs scripts/config/bounded-pipeline.slice.conf`) and `spark` (a Hadoop run and the local ER
  decisions made for it). Run record `releases/pipeline-runs/<env>-<label>.json`
  (`scholarchain.pipeline-run-record/3`, `lib/pipeline-record.sh`): written once on every exit of an
  execute run after create-cluster was sent, also after a signal; `status` is `proven` or `failed`,
  `failure` is null or `{step, reason, exit_code}`, `run` holds the cluster ID, name, and state, the
  step ID and state, and `cluster_may_be_running` (`"unknown"` when create-cluster returned no ID),
  `evidence` holds the stage's counters and durations (null when not available). `/3` adds `stage`,
  `status`, `failure`, `inputs_sha256`, and `evidence`. `record_incomplete: true` marks a minimal
  record. An existing record is refused before any upload and never overwritten; a record that cannot
  be written is printed in full with `ERROR RUN RECORD NOT WRITTEN`. A cluster that may still run is a
  `LEFTOVER emr-cluster` line; the script terminates one only at its maximum runtime.
- `load-stores.sh`: `args`, `tools`, `outputs`, `approval`, `budget`, `stage`, `region`,
  `credentials`, `account`, `neptune` (must be `available`), `upload-*`, `load-*`, `verify-*`,
  `result`. Uploads are one conditional `put-object` per object. The load wait is at most 12000 s
  (the loader's store bounds add up to 10500 s), the verify wait 900 s; a task is never stopped or
  rerun automatically. A load is COMPLETE only with one `LOAD_RESULT status=COMPLETE` line; a
  verification passes only with one `VERIFY_RESULT status=OK run=<run-id> exit=0` line, every check
  `ok=true`, and a check of every store. Records (`scholarchain.load-run/1`) in `releases/load-runs/`:
  `<env>-<run-id>.json` (COMPLETE), `.upload-<utc>`, `.verify-<utc>`, and `.attempt-<utc>` (a failure,
  with `task_may_still_be_running` `true`, `false`, or `"unknown"` when run-task was sent and no task
  came back).
- `run-experiment.sh` (runner v2; kinds `pipeline`, `query-load`, `http-load`): `args`, `tools`, `manifest-structure`, `manifest-approval`, `kind`,
  `outputs`, `limits`, `region`, `credentials`, `run-id`, `account`, `run-dir` (created only
  after every refusal check), `run`, `run-record`. Status: `completed` (every request answered
  200, or the execution SUCCEEDED; exit 0), `partial` (query-load: some requests failed or the
  deadline stopped it; exit 0 with a WARN), `failed` (every request failed, or the execution did
  not succeed; exit 1). A run that aborts after `run-dir` still writes `run-record.json` with
  status `failed` and `aborted: {step, exit_code}`. `http-load` (`lib/experiment-http-load.sh`) runs
  the committed `load-tests/loadgen.py`, polls ECS every 15 s, waits 300 s, then collects scaling
  activities, service events, and the manifest's metrics; it only prints the `stop-task` command of an
  action. Its parameter rules are those of the manifest schema. An aborted `http-load` run has no such
  collection; the AWS sources keep the data for a later read.
- `archive-evidence.sh`: `args`, `tools`, `verify-sums`, `outputs`, `region`, `credentials`,
  `account`, `export-metrics`, `upload`, `verify-upload`.
- `cleanup.sh`: `args`, `tools`, `region`, `credentials`, `account`, `names`, `inventory-tagged`,
  `inventory-destroy-plan`, `inventory-ecr`, `inventory-s3`, `inventory-neptune-staging`,
  `inventory-spark-checkpoints`, `inventory-s3-vectors`, `inventory-emr`, `inventory-emr-network`,
  `inventory-log-groups`, `inventory-neptune-snapshots`, then `confirm`, `state-backup`,
  `preserve-reports`, `empty-buckets`, `delete-images`, `terminate-emr`, `remove-emr-network`,
  `terraform-destroy`, `remove-leftovers`, `verify` (`REMAINING` lines).

## Approval mechanism (P13-R3, human ruling Q1)

0. Data (Phase 14, I3): `scripts/package.sh --env dev --data-run <run-id> --data-run-root <dir>
   --data-store <dir> --data-er <dir> --data-index-only` prints the data values; the human writes
   and commits `releases/approvals/dev-load-<run-id>.md` with exactly one line each of
   `run_id: <run-id>`, `load_manifest_sha256: <64-hex>`, `data_index_sha256: <64-hex>`,
   `env: dev`, `approved_by: <name>`, `approved_utc: <ISO-8601>`. This record must be committed
   BEFORE steps 2 and 3 (the release-tree rule lets later commits touch only `docs/agent-runs/`
   and the plan approval record).
1. The human commits the change, so nothing outside `docs/agent-runs/` is modified or untracked.
2. The human runs `scripts/plan.sh --env dev --phase <NN> --expect-account <id>` (clean tree:
   `source_git_clean = true`).
3. On the same commit, `scripts/package.sh --env dev` with the four data flags (an agent executor
   or the human) writes a releasable package manifest.
4. The human writes and commits `releases/approvals/dev-<plan-sha12>.md` (agents never write it)
   with exactly these lines:

   ```text
   plan_sha256: <64-hex plan_file_sha256 from plan-summary-NN.txt>
   env: dev
   account: <12-digit account>
   region: us-east-2
   source_git_sha: <40-hex git sha from plan-summary-NN.txt>
   approved_by: <name>
   approved_utc: <ISO-8601, for example 2026-11-21T10:00:00Z>
   ```

   Committing the plan evidence under `docs/agent-runs/` in the same or another commit is allowed.
5. `deploy-engineer` runs `scripts/verify-release-tree.sh --env dev --source-sha <sha>
   --plan-sha256 <sha256>` (the same check as deploy.sh) and prepares the deploy command.
6. The human runs `scripts/deploy.sh --env dev --plan-file <plan> --approved-plan-sha256 <sha256>
   --package-manifest <manifest> --expect-account <id>`.

The release-tree rule: HEAD is the plan's `source_git_sha`, or a descendant whose every later
commit and net diff touch only `docs/agent-runs/` and exactly that approval record; modified or
untracked files only under `docs/agent-runs/`; the record committed at HEAD and unmodified.
deploy.sh pushes the packaged image (re-tagged `<ecr uri>:<sha>`), so what was packaged is what is
deployed. It writes `releases/deployments/<env>-<utc>-<sha12>.json`; **the human commits that
record before the next plan** (an untracked file outside `docs/agent-runs/` makes the next plan
`source_git_clean=false`). Rollback uses the same mechanism with a rollback plan
(`scripts/plan.sh ... --image-tag <earlier sha>`).

## First deploy (human ruling Q3 (d), B16-3)

1. The human runs `scripts/plan.sh --env dev --phase <NN> --target ecr-bootstrap
   --expect-account <id>` from a clean tree: the plan creates only the ECR repository, its
   lifecycle policy, and the 3 Secrets Manager secret containers (no versions or values).
2. `scripts/package.sh --env dev` with the four data flags at that commit (releasable manifest:
   the load approval record must already be committed; deploy.sh checks the data in bootstrap
   mode too).
3. The human writes and commits `releases/approvals/dev-<plan-sha12>.md`.
4. `deploy-engineer` runs `scripts/verify-release-tree.sh` and prepares
   `scripts/deploy.sh --env dev --bootstrap-ecr --plan-file <plan> --approved-plan-sha256 <sha256>
   --package-manifest <manifest> --expect-account <id>`; the human runs it. It creates the EMR
   service-linked role, applies, pushes the image, and backs up the state.
5. The human puts the 3 secret values outside Claude Code (no agent sees or prepares a value).
6. The human commits the bootstrap evidence and the deployment record, runs the full
   `scripts/plan.sh` from the clean tree and `scripts/package.sh` at that commit, and writes and
   commits the approval record.
7. `scripts/deploy.sh` (normal mode) applies.

There is no remote-state step: `dev` uses local state for the course window (Q3).

## Terraform state (human ruling Q3)

`infra/terraform/terraform.tfstate` is local on the human's machine and gitignored
(`*.tfstate*`); no agent reads it. `deploy.sh` and `rollback.sh` after every apply (successful,
failed, timed out, or interrupted by INT or TERM, after Terraform has exited), and `cleanup.sh` before it deletes anything and again after its destroy
apply (`-cleanup-destroy`), copy it to
`~/scholarchain-tfstate-backups/<env>-<utc>-<git-sha12>-<script>.tfstate` (directory 700, file
600) and print `RESULT state_backup=<path> sha256=<hex>`; the content is never printed.

## Evidence (P13-R8)

`scripts/collect-evidence.sh` (agents may run it) writes `evidence/<utc>-<sha12>/` with
`index.json` and `SHA256SUMS`: test reports, plan summaries and normalized lists, check evidence,
package manifests, experiment manifests and raw run files, pipeline run records, approval and
deployment records. It never includes secrets, `.env*`, keys, state, plans, jars, or binaries,
and refuses (exit 4) a file that matches a secret pattern. **Decision: `evidence/` is committed
(small text evidence only), not gitignored.** Because `.gitignore` has `target/` (any depth), a
source such as `modules/core/target/test-reports/x.xml` is stored as
`modules/core/_target/test-reports/x.xml`; `index.json` records both paths, and the script fails
(exit 1) if `git check-ignore --no-index` reports any destination path (P13-1-B08-1).
`evidence/` has exactly two writers (P13-2-3): this script writes `evidence/<utc>-<sha12>/`, and
the human-run `scripts/archive-evidence.sh` writes `evidence/<name>-cloudwatch/`.
`scripts/archive-evidence.sh` (human only) verifies
`SHA256SUMS`, optionally exports the alarm and dashboard metrics to `evidence/<name>-cloudwatch/`,
and uploads both directories to `s3://<reports bucket>/reports/evidence/<name>/` (idempotent;
never overwrites different bytes).

## Cleanup policy

`scripts/cleanup.sh` (human only; `--env dev --confirm-account <id>`) lists everything first
(`--list-only` stops there; `--dry-run` makes no AWS call), then, after the account is confirmed
again: (1) backs up the local state; (2) downloads the `reports/` prefix (including
`reports/evidence/`) to `~/scholarchain-cleanup-preserve/<utc>/` unless `--no-preserve-reports`;
(3) empties the buckets, deletes the images, terminates EMR clusters, removes the EMR-created
network resources, applies the destroy plan, and removes the leftovers; (4) verifies that nothing
billable remains (`REMAINING` lines), including anything still tagged `Project=scholarchain`,
`Environment=dev` (Resource Groups Tagging API). Log groups keep their 7-day retention until the
cleanup; record the export decision (an `archive-evidence.sh --export-metrics` run, or a note that
no export is needed) before running it; `--keep-log-groups` leaves them to expire. The local
`evidence/` directory is never touched.

## Rollback

`scripts/rollback.sh` refuses any change other than an in-place update of `aws_ecs_service` and a
create or replacement of `aws_ecs_task_definition`, and requires the image of `--to-sha` in ECR.

## EMR service-linked role and EMR-created network resources

`deploy.sh` creates the EMR cleanup service-linked role once, idempotently (InvalidInput "has been
taken in this account" counts as success after `aws iam get-role`). On `emr-spark-8.0.0`
private-subnet clusters EMR creates its service interface endpoint and may create EMR-managed
security groups outside Terraform; `smoke-test.sh` reports them and `cleanup.sh` removes them
before the network teardown (human-rulings-02 item 5).
