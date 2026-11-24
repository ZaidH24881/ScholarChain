#!/usr/bin/env bash
# scripts/run-bounded-pipeline.sh
#
# Bounded EMR smoke run of the ScholarChain pipeline.
#
# Owner (author): infra-engineer. Executor: the human only, outside Claude Code, with --env
# (human-rulings-02 item 1; script-authority table in docs/agents.md). It starts EMR clusters and
# writes to S3, so it refuses to run at once (STEP guard FAIL) when CLAUDECODE is set (P12-R7), in
# dry run too. Agents (deploy-engineer) prepare the exact command line and read and verify the
# output.
#
# Markers: STEP <nn-name> START, STEP <nn-name> OK, STEP <nn-name> FAIL <reason> (greppable at the
# start of a line); DRY-RUN, AWS, RESULT, WARN, and ERROR lines carry the [run-bounded-pipeline]
# prefix.
#
# Budget (P12-R7, Phase 11 gate). --cost-ledger <path> is required, in dry run too. The ledger
# must hold exactly one line CUMULATIVE_AWS_SPEND_USD=<decimal> (the project's AWS spend so far).
# The project cap is SC_PROJECT_CAP_USD (default 24, maximum 24). The step "budget" refuses
# (exit 4, STEP budget FAIL) when the ledger is missing, malformed, or ambiguous, when the run's
# estimate exceeds the per-run hard cap of 8 USD, or when it exceeds the cap minus the cumulative
# spend. It runs before any AWS call, upload, or mutation. When the estimate is unknown
# (placeholder rate), the per-run hard cap is used as the estimate. The cap and the ledger check
# are the shared sc_budget_check of scripts/lib/common.sh (the same code as run-experiment.sh).
#
# Terraform outputs (--terraform-outputs [<file>]). With this flag the script takes from the
# Terraform outputs the work bucket (pipeline_work_uri), the subnet (app_subnet_ids[0]), the EMR
# log URI, the EMR service role and instance profile names, the EMR security configuration name,
# and the three EMR security group IDs (emr_security_group_ids.primary, .core, .service_access).
# The outputs come from <file> (a saved "terraform output -json" document) when the next argument
# is a file name, else from terraform -chdir=infra/terraform output -json (local state, timed;
# execute mode only: a dry run never runs terraform, so there the values stay placeholders and the
# would-be command is printed as DRY-RUN). A config value of FROM_TERRAFORM, or an empty one, is
# filled from the output; a different configured value is refused as a conflict. The account ID
# stays configuration: it is the human's expectation, checked against the Terraform state account
# and the caller. The Terraform state machine
# (pipeline_state_machine_arn) is not used here: this script is the bounded carry-over-1 smoke
# run, whose proof needs its own steps (label index, conditional uploads, own-cluster timeout
# termination); the state machine is the Phase 14/15 pipeline path.
#
# Implemented stages: hadoop (the MapReduce job graph J01..J07 through
# scholarchain.hadoop.HadoopPipelineMain) and spark (the graph run scholarchain.spark.SparkGraphJob).
# Every other stage is refused with exit 4 ("stage not implemented by this runner").
#
# Stage hadoop, external slice. Every input is a committed sample under datasets/samples/, except
# one: an inputs config may name the pinned DBLP slice (SC_EXTERNAL_DBLP, relative to
# ${SC_DATA_ROOT:-$HOME/scholarchain-data}, with SC_EXTERNAL_DBLP_SHA256 and SC_EXTERNAL_DBLP_BYTES;
# scripts/config/bounded-pipeline.slice.conf). Only ALLOWED_EXTERNAL_DBLP is accepted, as a regular
# file outside the repository, at most HARD_MAX_EXTERNAL_BYTES, with the pinned size and sha256.
# It is identified as external:dblp/<file name> (as in the local run manifest) in inputs_sha256.
#
# Stage spark. --hadoop-run-id, --hadoop-snapshot, and --decisions-dir name a Hadoop run under this
# work prefix and the local ER decisions made for it. The decision manifest's input.runId and
# input.datasetSnapshot must name that run, every output file must match the manifest's size and
# sha256, and (execute) the run's _run-manifest.json in S3 must have the manifest's
# input.runManifestSha256. The run spec is scripts/config/spark-run-spec.template.json with the five
# @...@ values filled in. inputs_sha256 covers the decision files (path decisions/<file>), the spec
# template (path spec-template/spark-run-spec.template.json), and the Hadoop run manifest (path
# hadoop-run/<run ID>/<snapshot>/_run-manifest.json). One cluster with the same bounds runs the jar
# copy and spark-submit. Outputs: s3://<bucket>/<prefix>/spark/label=<label>/run_id=<run ID>/ and
# checkpoints in <prefix>/spark-checkpoints/label=<label>/. Spark needs emr-spark-8.x.y.
#
# Evidence (both stages). After the step the script waits (bounded, read-only) for the cluster to
# end, so that its logs are in S3, and keeps local copies of summaries, manifests, and step logs in
# target/pipeline-runs/<env>-<label>/ (created once, never overwritten). Hadoop: the run record
# holds each job's task counts and counters (_run-summary.json; the MapReduce framework counters,
# such as shuffle bytes, from the step stdout), each job's duration from the S3 times of its
# _SUCCESS marker (the gap since the previous marker, so it includes submission), and the job
# history times from the archived .jhist file names. Spark: the run record holds sparkStatistics
# and the durationMs.* values of _run-summary.json, and the sha256 of every export manifest. A
# part that is not available is null, never estimated.
#
# DRY RUN IS THE DEFAULT. Without --execute the script makes no AWS call, no network call, and no
# terraform call, uploads nothing, and creates nothing: it validates configuration, prints the
# human approval checklist, and prints every AWS command it would run as
# STEP <nn-name> DRY-RUN <command>, then exits 0 (or 4 on a refusal). Every AWS call goes through
# awsp, which calls sc_aws_stdout (scripts/lib/common.sh): its dry-run guard aborts with exit 1
# if a dry run ever reaches it. Every AWS call is timed (120 s; s3 cp 1800 s); only the read-only
# calls (sts get-caller-identity, list-*, describe-*, s3 cp from S3) are retried, at most 4
# attempts on transient errors, each printed as RETRY. create-cluster (RunJobFlow), put-object,
# and terminate-clusters are never retried. The polling loop is bounded by the maximum runtime.
#
# Run record (execute mode): releases/pipeline-runs/<env>-<run label>.json, written once (an existing
# one is refused before any upload) by scripts/lib/pipeline-record.sh on EVERY exit after
# create-cluster was sent (P15-1-1): status "proven" or "failed" with failure {step, reason,
# exit_code}, also after a signal or when create-cluster returned no ID. Content: dataset snapshot (tag and per-source dates), run label, run ID and its
# source, cluster and step IDs, the step state, the non-secret configuration (release label,
# applications, scheme, instance types and counts, time bounds, user-classpath-first, approval
# reference, cost bound, remaining budget), the inputs with sha256, the jar sha256, the Git SHA,
# and the output locations (staging, label index, and run prefixes, the EMR log URI and step log
# URI), the credential mode (credential_mode: "profile:<name>" or "env"; schema
# scholarchain.pipeline-run-record/3 since Phase 15, which adds stage spark, inputs_sha256, and the
# evidence object; /2 since human ruling C1, /1 before), start and end UTC. The
# human commits it before the next run (the run needs a clean tree).
#
# Run identity. The script passes a run LABEL to HadoopPipelineMain --run-id. The job turns a
# label into a run ID derived from its full run manifest (commit, dirty flag, versions, config,
# snapshots, recorded input URIs, label), so the run ID is known only once the job starts.
# The label is --label <text> or, by default, smoke-<env>-<UTC yyyymmddThhmmssZ>-<git sha 12>,
# made only of A-Z a-z 0-9 . _ - (the job's label escape leaves those unchanged). --run-id
# run-<32 hex> is an explicit override for reruns: the job uses that value as given, and it is
# also the label of the index entry.
#
# S3 layout under s3://<bucket>/<SC_PIPELINE_PREFIX>/:
#   _staging/label=<label>/dataset_snapshot=<tag>/job/<jar>              (this script)
#   _staging/label=<label>/dataset_snapshot=<tag>/input/<source>/<file>  (this script)
#   _run-index/label=<label>/run_id=<run ID>/dataset_snapshot=<tag>.json (the job, write-once)
#   run_id=<run ID>/dataset_snapshot=<tag>/_run-manifest.json, <job>/, _run-summary.json (the job)
# Staging never depends on the run ID (that would be circular, because the derived ID depends on
# the recorded input URIs, which include the staging prefix).
#
# Approval record (Phase 14 carry-forward). --execute needs --label <label> (or --run-id) and
# --approval-ref releases/approvals/<env>-pipeline-<label>.md, a human-written record that is
# committed at HEAD and unmodified and holds exactly one line each of
#   label: <label>   inputs_sha256: <64-hex>   env: <env>   account: <SC_AWS_ACCOUNT_ID>
#   max_cost_usd: <decimal, >= the run estimate, <= 8>   approved_by: <name>
#   approved_utc: <ISO-8601>
# inputs_sha256 is the sha256 of the text of one "<sha256>  <path>\n" line per bounded input, the
# lines sorted with LC_ALL=C sort -u (the same recipe for both stages; stage spark's input paths
# are listed under "Stage spark" above). Step approval-record (after the budget step, before any AWS
# call) prints the values to pin as a RESULT line in every run, refuses a missing or mismatched
# record with exit 4 in execute mode, and only warns in a dry run.
#
# With --execute it:
#   1. refuses a dirty Git tree and records the Git SHA;
#   2. checks that the caller's account matches the configured account (SC_AWS_ACCOUNT_ID, the
#      expected account the human supplies) before any upload or mutation;
#   3. refuses if _run-index/label=<label>/ or _staging/label=<label>/ already holds any object
#      (and, with --run-id, if run_id=<run ID>/ does); read-only listing. It never deletes or
#      overwrites S3 data, and every upload is a conditional put that fails if the key exists;
#   4. uploads the job jar and the bounded committed samples to the label-based staging prefix;
#   5. creates ONE transient EMR cluster (1 primary + at most HARD_MAX_CORE_INSTANCES core
#      nodes), named and tagged by the label and the Git SHA, with --auto-terminate, an idle
#      auto-termination policy (--auto-termination-policy IdleTimeout=<bounded seconds>, so a
#      cluster terminates even if this script dies before its steps run), and two
#      command-runner.jar steps, both ActionOnFailure=TERMINATE_CLUSTER:
#        a. copy the job jar to the primary node (hadoop fs -copyToLocal);
#        b. hadoop jar <job jar> scholarchain.hadoop.HadoopPipelineMain --run-id <label> ...
#           under `timeout`;
#   6. polls the step read-only until it ends or the maximum runtime passes; past the maximum
#      runtime it terminates the cluster this invocation created (and only that cluster);
#   7. read-only: fetches step status, cluster status, and the step logs; reads the run ID from
#      the single object under _run-index/label=<label>/ (falling back to the RUN_ID= line of
#      the step stdout only when the index is missing), prints it as "RESULT run-id <id>", and
#      fails if there is not exactly one index entry and no fallback; then fetches
#      _run-manifest.json and _run-summary.json (job counters) and checks that j07-export exists
#      under run_id=<run ID>/dataset_snapshot=<tag>/.
#
# Configuration (never literals in this file): see scripts/config/bounded-pipeline.dev.example.conf
# for every SC_* key of the environment config, and scripts/config/bounded-pipeline.inputs.conf
# for the committed bounded inputs and their dataset snapshots. Environment variables with the
# same SC_* names override file values. No secrets are read or needed. The filled environment
# config lives outside the repository, by default at
# ${XDG_CONFIG_HOME:-$HOME/.config}/scholarchain/bounded-pipeline.<env>.conf, so account and
# resource names never sit in the tree; --execute refuses a --config file inside the repository.
#
# Region and credentials (docs/spec/aws-account-setup.md; Phase 12 work order 04). The account's
# home Region is us-east-2 and AWS denies Regional services elsewhere, so SC_AWS_REGION defaults
# to us-east-2 and the configuration step refuses any other value, and any other AWS_REGION or
# AWS_DEFAULT_REGION, before any AWS call or upload. Credentials come from the shared guard
# sc_guard_credentials of scripts/lib/common.sh (human ruling C1), in one of two modes:
#   profile mode: the environment variable SC_AWS_PROFILE=<name> (^[A-Za-z0-9_.-]{1,64}$; a
#     malformed name exits 2) exports AWS_PROFILE=<name> for every aws call and unsets
#     AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN, AWS_CREDENTIAL_EXPIRATION, and
#     AWS_DEFAULT_PROFILE for the run; --execute first checks with aws configure export-credentials
#     --profile <name> --format env (output kept in a 0600 file under SC_TMP, never printed) that
#     a session token is present and the key is not AKIA (exit 4 otherwise). A credential_process
#     profile is renewed by the aws CLI on expiry, so long runs do not outlive their credentials.
#     SC_AWS_PROFILE in the config file is accepted for old files and ignored: only the
#     environment variable selects profile mode;
#   env mode (SC_AWS_PROFILE unset): --execute requires the exported temporary credentials
#     AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY, and AWS_SESSION_TOKEN (aws configure
#     export-credentials --profile scholarchain --format env); AWS_PROFILE and AWS_DEFAULT_PROFILE
#     are unset for the run.
# A static long-term key (an access key ID starting with AKIA) is refused in every mode. The log
# prints "[run-bounded-pipeline] credential mode: profile (<name>)" or "... credential mode: env",
# and the run record (schema scholarchain.pipeline-run-record/3) has credential_mode
# ("profile:<name>" or "env"). No credential value is printed.
#
# Cost (docs/spec/aws-account-setup.md: $24/month spend limit; the project pauses at the limit).
# The estimate covers EC2 + EMR instance-hours, an EBS allowance per instance-hour, and a fixed
# per-run allowance for S3 storage and requests and for EMR logs in S3; see HARD_MAX_COST_CAP_USD.
#
# Exit codes: 0 success (dry run printed, or execution proved), 1 runtime failure,
# 2 usage error, 3 missing prerequisite (a required tool), 4 refused precondition, invalid
# configuration, budget, or a stage that is not implemented.

set -Eeuo pipefail
IFS=$'\n\t'

if [[ -n "${CLAUDECODE+x}" ]]; then
  printf 'STEP guard START\n'
  printf 'STEP guard FAIL CLAUDECODE is set: run-bounded-pipeline.sh is human-only and refuses agent-invoked runs in every mode, including --dry-run and --help (P12-R7, P13-R2)\n' >&2
  exit 4
fi

SC_SCRIPT="run-bounded-pipeline"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"
# shellcheck source-path=SCRIPTDIR source=lib/pipeline-record.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/pipeline-record.sh"

readonly SCRIPT_NAME="run-bounded-pipeline"
readonly MARK="[${SCRIPT_NAME}]"
readonly HADOOP_MAIN_CLASS="scholarchain.hadoop.HadoopPipelineMain"
readonly SPARK_MAIN_CLASS="scholarchain.spark.SparkGraphJob"
readonly SPARK_SPEC_TEMPLATE="scripts/config/spark-run-spec.template.json"

# Mirrors the approved-environment block in docs/agents.md (owned by factory-engineer).
readonly -a APPROVED_ENVS=(dev)

# ---------------------------------------------------------------------------
# Hard bounds enforced by this script. Configuration may lower them, never raise them.
# Raising any of them is an expensive scale change that needs human approval and a reviewed
# change to this file.
# ---------------------------------------------------------------------------
readonly PRIMARY_INSTANCE_COUNT=1
readonly HARD_MAX_CORE_INSTANCES=2
readonly HARD_MAX_STEP_TIMEOUT_SECONDS=7200
readonly HARD_MAX_RUNTIME_SECONDS=10800
readonly HARD_MAX_INPUT_BYTES=1048576   # datasets/dataset-manifest.yaml sample_budget_bytes
# The one external input (P0-d): this DBLP slice only, at its exact size, pinned by the inputs
# config. Not counted in HARD_MAX_INPUT_BYTES.
readonly ALLOWED_EXTERNAL_DBLP="dblp/snapshot_date=2026-11-01/dblp-2026-11-01.head-8388608.slice.xml"
readonly HARD_MAX_EXTERNAL_BYTES=44564216
# ER decisions of the slice are about 165 MB.
readonly HARD_MAX_DECISION_BYTES=268435456
# Uploads above this size use the S3 copy timeout instead of the 120 s API timeout.
readonly LARGE_UPLOAD_BYTES=16777216
# Bounded wait for the cluster to end, so that EMR has archived its logs.
readonly CLUSTER_END_WAIT_SECONDS=900
# Cost cap per run. The account spend limit is 24 USD per month and the project pauses at the
# limit (docs/spec/aws-account-setup.md). 8 USD is one third of the limit: one run alone stays
# below the 50% (12 USD) notification, and at least 16 USD of the month remains for the
# standing services (S3, DynamoDB, S3 Vectors, Neptune, ECS), S3 and log storage, and a rerun.
# The worst case under the other hard bounds (3 instances x 4 billed hours, see MAX_HOURS, at an
# assumed ~0.25 USD per instance-hour EC2 + EMR for the allowed xlarge types, plus the EBS and
# S3/log allowances below) is 3 x 4 x (0.25 + 0.02) + 1.00 = 4.24 USD, so 8 USD also leaves room
# for a higher human-supplied rate. Raising this value needs human approval. The value lives in
# scripts/lib/common.sh (SC_MAX_RUN_COST_USD), shared with run-experiment.sh.
readonly HARD_MAX_COST_CAP_USD="$SC_MAX_RUN_COST_USD"
# Project AWS spend cap (P12-R4: the whole project stays under 24 USD). SC_PROJECT_CAP_USD may
# lower it, never raise it (common.sh SC_MAX_PROJECT_CAP_USD).
readonly HARD_MAX_PROJECT_CAP_USD="$SC_MAX_PROJECT_CAP_USD"
# Allowances added to the estimate. Configuration may raise them, never lower them.
# EBS: up to 128 GiB of volumes per instance at <= 0.10 USD per GB-month (gp2; gp3 is cheaper)
# over 730 h is ~0.0175 USD per instance-hour, rounded up to 0.02.
readonly MIN_EBS_USD_PER_INSTANCE_HOUR=0.02
# S3 and logs: the staged jar and inputs, job outputs, and EMR logs in S3 (each run well under
# 5 GB; ~0.023 USD per GB-month for a month is ~0.12 USD), plus PUT/GET/LIST requests (a few
# thousand at ~0.005 USD per 1000), rounded up to 1 USD per run.
readonly MIN_S3_LOGS_USD_PER_RUN=1.00
# Idle auto-termination policy (EMR --auto-termination-policy IdleTimeout, seconds).
readonly MIN_IDLE_TIMEOUT_SECONDS=300
readonly HARD_MAX_IDLE_TIMEOUT_SECONDS=3600
readonly FETCH_STEP_TIMEOUT_SECONDS=600
readonly KILL_AFTER_SECONDS=120
readonly MIN_POLL_SECONDS=15
readonly MAX_POLL_SECONDS=300
# Small general-purpose instance types only.
readonly -a ALLOWED_INSTANCE_TYPES=(m7g.xlarge m6g.xlarge m7i.xlarge m6i.xlarge m5.xlarge)
# Home Region (docs/spec/aws-account-setup.md). AWS denies Regional
# services outside the home Region, so no other Region is accepted.
readonly DEFAULT_AWS_REGION=us-east-2
readonly -a ALLOWED_AWS_REGIONS=(us-east-2)

# Keys accepted from the environment config file. SC_AWS_PROFILE is accepted for old config
# files and ignored there: profile mode is selected only by the environment variable.
readonly -a ENV_KEYS=(
  SC_AWS_ACCOUNT_ID SC_AWS_REGION SC_AWS_PROFILE
  SC_PIPELINE_BUCKET SC_PIPELINE_PREFIX
  SC_EMR_RELEASE_LABEL SC_EMR_APPLICATIONS SC_JOB_URI_SCHEME
  SC_EMR_PRIMARY_INSTANCE_TYPE SC_EMR_CORE_INSTANCE_TYPE SC_EMR_CORE_INSTANCE_COUNT
  SC_EMR_SUBNET_ID SC_EMR_LOG_URI SC_EMR_SERVICE_ROLE SC_EMR_INSTANCE_PROFILE
  SC_EMR_SECURITY_CONFIGURATION
  SC_EMR_PRIMARY_SG_ID SC_EMR_CORE_SG_ID SC_EMR_SERVICE_ACCESS_SG_ID
  SC_EMR_STEP_TIMEOUT_SECONDS SC_EMR_MAX_RUNTIME_SECONDS SC_POLL_INTERVAL_SECONDS
  SC_EMR_LOCAL_JAR_DIR SC_USER_CLASSPATH_FIRST
  SC_S3_KMS_KEY_ARN
  SC_EMR_IDLE_TIMEOUT_SECONDS
  SC_COST_USD_PER_INSTANCE_HOUR SC_COST_CAP_USD SC_PROJECT_CAP_USD
  SC_COST_EBS_USD_PER_INSTANCE_HOUR SC_COST_S3_LOGS_USD_PER_RUN
  SC_PROJECT_TAG SC_HADOOP_JAR SC_SPARK_JAR
)
# Keys accepted from the inputs config file.
readonly -a INPUT_KEYS=(
  SC_INPUT_DBLP SC_INPUT_DBLP_DTD SC_INPUT_OPENALEX_WORKS SC_INPUT_OPENALEX_AUTHORS
  SC_INPUT_CROSSREF SC_INPUT_ORCID SC_INPUT_DBLP_DTD_SHA256
  SC_EXTERNAL_DBLP SC_EXTERNAL_DBLP_SHA256 SC_EXTERNAL_DBLP_BYTES
  SC_SNAPSHOT_DBLP SC_SNAPSHOT_OPENALEX SC_SNAPSHOT_CROSSREF SC_SNAPSHOT_ORCID
)

# Regular expressions (kept in variables for portable [[ =~ ]] behaviour on bash 3.2+).
readonly SAFE_RE='^[A-Za-z0-9._:/=+@,-]+$'
readonly KV_RE='^(SC_[A-Z0-9_]+)=(.*)$'
readonly COMMENT_RE='^[[:space:]]*#'
readonly QUOTED_RE='^"(.*)"$'
readonly ACCOUNT_RE='^[0-9]{12}$'
readonly REGION_RE='^[a-z]{2}(-[a-z]+)+-[0-9]$'
readonly BUCKET_RE='^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$'
readonly PREFIX_RE='^[A-Za-z0-9._=-]+(/[A-Za-z0-9._=-]+)*$'
readonly LABEL_SPARK8_RE='^emr-spark-8\.[0-9]+\.[0-9]+$'
readonly LABEL_EMR7_RE='^emr-7\.[0-9]+\.[0-9]+$'
readonly APPS_RE='^[A-Za-z]+(,[A-Za-z]+)*$'
readonly SCHEME_RE='^(s3|s3a)$'
readonly SUBNET_RE='^subnet-[0-9a-f]{8,17}$'
readonly LOG_URI_RE='^s3://[a-z0-9][a-z0-9.-]{1,61}[a-z0-9](/[A-Za-z0-9._=/-]*)?$'
readonly ROLE_RE='^[A-Za-z0-9+=,.@_/:-]+$'
readonly INT_RE='^[0-9]+$'
readonly LOCAL_DIR_RE='^/[A-Za-z0-9._/-]+$'
readonly BOOL_RE='^(true|false)$'
readonly KMS_RE='^arn:aws[a-z-]*:kms:[a-z0-9-]+:[0-9]{12}:(key|alias)/[A-Za-z0-9/_-]+$'
readonly DECIMAL_RE='^[0-9]+(\.[0-9]+)?$'
readonly TAG_RE='^[A-Za-z0-9._-]+$'
readonly PATH_RE='^[A-Za-z0-9._/-]+$'
readonly SAMPLE_PATH_RE='^datasets/samples/[A-Za-z0-9._/-]+$'
readonly DATE_RE='^[0-9]{4}-[0-9]{2}-[0-9]{2}$'
readonly RUN_ID_RE='^run-[0-9a-f]{32}$'
# Run label: only characters the job's label escape leaves unchanged, so no escaping is needed.
readonly RUN_LABEL_RE='^[A-Za-z0-9._-]{1,128}$'
readonly APPROVAL_RE='^[A-Za-z0-9._/:=+@,-]{1,200}$'
readonly SG_RE='^sg-[0-9a-f]{8,17}$'
readonly SHA256_RE='^[0-9a-f]{64}$'
readonly SNAPSHOT_TAG_RE='^crossref-[0-9]{4}-[0-9]{2}-[0-9]{2}_dblp-[0-9]{4}-[0-9]{2}-[0-9]{2}_openalex-[0-9]{4}-[0-9]{2}-[0-9]{2}_orcid-[0-9]{4}-[0-9]{2}-[0-9]{2}$'
readonly DECISION_PATH_RE='^(researcher|work)-decisions/part-[0-9]{5}\.jsonl$'
readonly CLUSTER_ID_RE='^j-[A-Z0-9]{1,40}$'
readonly FROM_TF=FROM_TERRAFORM

# ---------------------------------------------------------------------------
# Output helpers. Every line starts with the marker so the log is greppable:
#   STEP <nn-name> START | OK | FAIL <reason>   a stage of the run (no prefix, line start)
#   DRY-RUN aws ...     a command that would run (dry run)
#   AWS aws ...         a command that is running (execute)
#   RESULT ...          an outcome
#   WARN / ERROR        problems
# ---------------------------------------------------------------------------
CURRENT_STEP=""
log()  { printf '%s %s\n' "$MARK" "$*"; }
# step <nn name>: close the open step with OK and start the next (spaces become '-').
step() {
  if [[ -n "$CURRENT_STEP" ]]; then printf 'STEP %s OK\n' "$CURRENT_STEP"; fi
  CURRENT_STEP="${*// /-}"
  printf 'STEP %s START\n' "$CURRENT_STEP"
}
step_ok() {
  if [[ -n "$CURRENT_STEP" ]]; then printf 'STEP %s OK\n' "$CURRENT_STEP"; fi
  CURRENT_STEP=""
}
warn() { printf '%s WARN %s\n' "$MARK" "$*" >&2; }
die()  {
  local code="$1"
  shift
  PR_FAIL_STEP="${CURRENT_STEP:-main}"
  PR_FAIL_REASON="$*"
  printf '%s ERROR %s\n' "$MARK" "$*" >&2
  printf 'STEP %s FAIL %s\n' "${CURRENT_STEP:-main}" "$*" >&2
  exit "$code"
}

# shellcheck disable=SC2329 # invoked by the ERR trap below
on_err() {
  local rc="$1" line="$2" cmd="$3"
  PR_FAIL_STEP="${CURRENT_STEP:-main}"
  PR_FAIL_REASON="command failed at line $line (exit $rc)"
  printf '%s ERROR command failed at line %s (exit %s)\n' "$MARK" "$line" "$rc" >&2
  printf '%s EVIDENCE failing command: %s\n' "$MARK" "$cmd" >&2
  if [[ -n "${CLUSTER_ID:-}" && "${CLUSTER_ID}" != "<dry-run>" ]]; then
    printf '%s ERROR cluster %s was created by this run; its steps terminate it on failure or timeout\n' \
      "$MARK" "$CLUSTER_ID" >&2
  fi
  printf 'STEP %s FAIL command failed at line %s (exit %s; the script exits 1)\n' "${CURRENT_STEP:-main}" "$line" "$rc" >&2
  # P13-3-2 (Phase 14): an unexpected error always exits 1, inside the documented 0-4 set.
  exit 1
}
trap 'on_err "$?" "$LINENO" "$BASH_COMMAND"' ERR

STEPS_FILE=""
# The temporary directory of the shared helpers (timeout flags, captured output); removed at exit.
SC_TMP="$(mktemp -d "${TMPDIR:-/tmp}/scholarchain-${SCRIPT_NAME}.XXXXXX")"
chmod 700 "$SC_TMP"
# shellcheck disable=SC2329 # invoked by the EXIT trap below
cleanup_tmp() {
  # First the run record of a run that fails after create-cluster was sent (P15-1-1); it reads
  # files in SC_TMP. Never fails.
  pr_exit_hook "$1" || true
  # No timeout watchdog of the shared helpers outlives the script (P13-2-7).
  sc_stop_watchdogs
  if [[ -n "$STEPS_FILE" && -f "$STEPS_FILE" ]]; then rm -f -- "$STEPS_FILE"; fi
  if [[ -n "$SC_TMP" && -d "$SC_TMP" ]]; then rm -rf -- "$SC_TMP"; fi
}
trap 'cleanup_tmp "$?"' EXIT
# shellcheck disable=SC2329 # invoked by the signal traps below
on_signal() {
  PR_FAIL_STEP="${CURRENT_STEP:-main}"
  PR_FAIL_REASON="interrupted by SIG$1"
  printf 'STEP %s FAIL interrupted by SIG%s\n' "${CURRENT_STEP:-main}" "$1" >&2
  exit 1
}
trap 'on_signal INT' INT
trap 'on_signal TERM' TERM
trap 'on_signal HUP' HUP

usage() {
  cat <<'EOF'
Usage: scripts/run-bounded-pipeline.sh --env <name> --cost-ledger <path> [options]

Required:
  --env <name>                 approved environment (dev)
  --cost-ledger <path>         cost ledger with exactly one line CUMULATIVE_AWS_SPEND_USD=<decimal>;
                               the run is refused when its estimate exceeds SC_PROJECT_CAP_USD
                               (default and maximum 24) minus that spend (dry run too)

Options:
  --terraform-outputs [<file>] take the work bucket, subnet, EMR log URI, roles, security
                               configuration, and the three EMR security groups from <file> (a
                               saved terraform output -json) or, with --execute and no file, from
                               terraform output -json (local state; no AWS call)
  --stage <name>               stage to run: hadoop or spark (default: hadoop)
  --hadoop-run-id <run-<32 hex>>  spark: the Hadoop run to read (below the work prefix)
  --hadoop-snapshot <tag>      spark: that run's dataset snapshot tag
  --decisions-dir <dir>        spark: local ER decision export made for that run
  --config <file>              environment config, outside the repository (default:
                               ${XDG_CONFIG_HOME:-$HOME/.config}/scholarchain/bounded-pipeline.<env>.conf);
                               --execute refuses a file inside the repository or a symbolic link
  --inputs <file>              bounded inputs config (default: scripts/config/bounded-pipeline.inputs.conf)
  --label <text>               run label passed to the job, [A-Za-z0-9._-]{1,128}, not of the
                               form run-<32 hex> (default:
                               smoke-<env>-<UTC yyyymmddThhmmssZ>-<git sha 12>); the job derives
                               the run ID from its run manifest and this label
  --run-id <run-<32 hex>>      rerun override: the job uses this run ID as given (it is also the
                               index label); excludes --label
  --user-classpath-first       set mapreduce.job.user.classpath.first=true (and
                               HADOOP_USER_CLASSPATH_FIRST=true for the job client)
  --no-user-classpath-first    force the option off (overrides SC_USER_CLASSPATH_FIRST)
  --dry-run                    print what would run and exit 0 (the default)
  --execute                    run on AWS; needs a clean Git tree, --label (or --run-id), and
                               --approval-ref
  --approval-ref <path>        releases/approvals/<env>-pipeline-<label>.md: the committed human
                               approval record of this run (required with --execute; checked
                               in dry run when given)
  -h, --help                   this help

Dry run makes no AWS, network, or terraform call. Execute mode never deletes or overwrites S3 data.
Credentials: SC_AWS_PROFILE=<profile> in the environment (profile mode: AWS_PROFILE is exported,
exported keys are cleared, a session token is required) or exported temporary credentials (env
mode); AKIA keys are refused in both. Region us-east-2.
Human-run only: refuses to run when CLAUDECODE is set (every mode, including --dry-run and --help).
Markers: STEP <nn-name> START | OK | FAIL <reason> | DRY-RUN <command>; RETRY lines.
Exit codes: 0 OK, 1 failure, 2 usage, 3 missing prerequisite, 4 refused.
EOF
}

is_member() {
  local needle="$1" x
  shift
  for x in "$@"; do
    if [[ "$x" == "$needle" ]]; then return 0; fi
  done
  return 1
}

print_cmd() {
  local label="$1"
  shift
  if [[ "$label" == DRY-RUN ]]; then
    printf 'STEP %s DRY-RUN' "${CURRENT_STEP:-main}"
  else
    printf '%s %s' "$MARK" "$label"
  fi
  printf ' %q' "$@"
  printf '\n'
}

mode_label() { if [[ "$EXECUTE" == true ]]; then printf 'AWS'; else printf 'DRY-RUN'; fi; }

# Every AWS CLI call goes through awsp. No --profile option is passed: the call uses AWS_PROFILE
# (profile mode) or the exported temporary credentials (env mode), checked in step 02 before any
# AWS call. sc_aws_stdout applies the dry-run guard,
# the per-call timeout, and the bounded retry of idempotent reads (scripts/lib/common.sh).
awsp() { sc_aws_stdout "$@"; }

# Print an AWS command; run it only in execute mode. Output is shown, never hidden.
aws_run() {
  print_cmd "$(mode_label)" aws "$@"
  if [[ "$EXECUTE" == true ]]; then awsp "$@"; fi
}

# Print an AWS command; in execute mode run it and store its output in the named variable.
aws_capture() {
  local __var="$1" __out
  shift
  print_cmd "$(mode_label)" aws "$@"
  if [[ "$EXECUTE" == true ]]; then
    __out="$(awsp "$@")"
    printf -v "$__var" '%s' "$__out"
    printf '%s RESULT %s\n' "$MARK" "$__out"
  else
    printf -v "$__var" '%s' "<dry-run>"
  fi
}

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum -- "$1" | awk '{print $1}'
  else
    shasum -a 256 -- "$1" | awk '{print $1}'
  fi
}

mtime_of() {
  stat -c %Y -- "$1" 2>/dev/null || stat -f %m -- "$1"
}

# Load KEY=VALUE lines. Only listed keys are accepted; nothing is sourced or expanded.
# An environment variable that is already set and non-empty wins over the file.
load_conf() {
  local file="$1" line key val n=0
  shift
  [[ -f "$file" ]] || die 4 "config file not found: $file"
  while IFS= read -r line || [[ -n "$line" ]]; do
    n=$((n + 1))
    line="${line%$'\r'}"
    if [[ -z "${line//[[:space:]]/}" || "$line" =~ $COMMENT_RE ]]; then continue; fi
    if [[ "$line" =~ $KV_RE ]]; then
      key="${BASH_REMATCH[1]}"
      val="${BASH_REMATCH[2]}"
    else
      die 4 "$file:$n: expected KEY=VALUE with a key that starts with SC_"
    fi
    is_member "$key" "$@" || die 4 "$file:$n: unknown key $key"
    if [[ "$val" =~ $QUOTED_RE ]]; then val="${BASH_REMATCH[1]}"; fi
    if [[ -z "${!key:-}" ]]; then printf -v "$key" '%s' "$val"; fi
  done < "$file"
}

PLACEHOLDERS=()
# check KEY REGEX [optional]: validate a configuration value; CHANGE_ME values are collected.
check() {
  local key="$1" re="$2" optional="${3:-}" v
  v="${!key:-}"
  if [[ -z "$v" ]]; then
    if [[ "$optional" == optional ]]; then return 0; fi
    die 4 "$key is required (set it in the config file or the environment)"
  fi
  if [[ "$v" == *CHANGE_ME* ]]; then
    PLACEHOLDERS+=("$key")
    return 0
  fi
  [[ "$v" =~ $re ]] || die 4 "$key has an invalid value: $v"
}

is_placeholder() { is_member "$1" ${PLACEHOLDERS[@]+"${PLACEHOLDERS[@]}"}; }

# join_words <word...>: the words joined by single spaces on one line (independent of IFS).
join_words() {
  local IFS=' '
  printf '%s' "$*"
}

check_int_range() {
  local key="$1" lo="$2" hi="$3" v
  v="${!key}"
  if is_placeholder "$key"; then die 4 "$key must be a number, not a placeholder"; fi
  [[ "$v" =~ $INT_RE ]] || die 4 "$key must be an integer, was $v"
  if (( v < lo || v > hi )); then die 4 "$key=$v is outside the enforced bound [$lo, $hi]"; fi
}

json_array() {
  local out="" x
  for x in "$@"; do
    [[ "$x" =~ $SAFE_RE ]] || die 4 "unsafe step argument: $x"
    out+="${out:+,}\"$x\""
  done
  printf '[%s]' "$out"
}

# ---------------------------------------------------------------------------
# Arguments
# ---------------------------------------------------------------------------
ENV_NAME=""
STAGE="hadoop"
CONFIG_FILE=""
INPUTS_FILE=""
RUN_ID_ARG=""
HADOOP_RUN_ID=""
HADOOP_SNAPSHOT=""
DECISIONS_DIR=""
LABEL_ARG=""
APPROVAL_REF=""
UCF_ARG=""
EXECUTE=false
SAW_DRY_RUN=false
CLUSTER_ID=""
COST_LEDGER=""
USE_TF_OUTPUTS=false
TF_OUTPUTS_FILE=""
START_UTC="$(sc_utc)"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)          [[ $# -ge 2 ]] || die 2 "--env needs a value"; ENV_NAME="$2"; shift 2 ;;
    --stage)        [[ $# -ge 2 ]] || die 2 "--stage needs a value"; STAGE="$2"; shift 2 ;;
    --hadoop-run-id)   [[ $# -ge 2 ]] || die 2 "--hadoop-run-id needs a value"; HADOOP_RUN_ID="$2"; shift 2 ;;
    --hadoop-snapshot) [[ $# -ge 2 ]] || die 2 "--hadoop-snapshot needs a value"; HADOOP_SNAPSHOT="$2"; shift 2 ;;
    --decisions-dir)   [[ $# -ge 2 ]] || die 2 "--decisions-dir needs a value"; DECISIONS_DIR="$2"; shift 2 ;;
    --config)       [[ $# -ge 2 ]] || die 2 "--config needs a value"; CONFIG_FILE="$2"; shift 2 ;;
    --inputs)       [[ $# -ge 2 ]] || die 2 "--inputs needs a value"; INPUTS_FILE="$2"; shift 2 ;;
    --run-id)       [[ $# -ge 2 ]] || die 2 "--run-id needs a value"; RUN_ID_ARG="$2"; shift 2 ;;
    --label)        [[ $# -ge 2 ]] || die 2 "--label needs a value"; LABEL_ARG="$2"; shift 2 ;;
    --approval-ref) [[ $# -ge 2 ]] || die 2 "--approval-ref needs a value"; APPROVAL_REF="$2"; shift 2 ;;
    --cost-ledger)  [[ $# -ge 2 ]] || die 2 "--cost-ledger needs a value"; COST_LEDGER="$2"; shift 2 ;;
    --terraform-outputs)
      USE_TF_OUTPUTS=true
      if [[ $# -ge 2 && "$2" != -* ]]; then TF_OUTPUTS_FILE="$2"; shift 2; else shift; fi ;;
    --user-classpath-first)    UCF_ARG=true; shift ;;
    --no-user-classpath-first) UCF_ARG=false; shift ;;
    --execute)      EXECUTE=true; shift ;;
    --dry-run)      SAW_DRY_RUN=true; shift ;;
    -h|--help)      usage; exit 0 ;;
    *)              usage >&2; die 2 "unknown argument: $1" ;;
  esac
done

if [[ "$EXECUTE" == true && "$SAW_DRY_RUN" == true ]]; then
  die 2 "--execute and --dry-run are mutually exclusive"
fi
if [[ "$EXECUTE" == true ]]; then SC_DRY_RUN=false; else SC_DRY_RUN=true; fi
if [[ -n "$RUN_ID_ARG" && -n "$LABEL_ARG" ]]; then
  die 2 "--label and --run-id are mutually exclusive"
fi

step "00 arguments"
[[ -n "$ENV_NAME" ]] || { usage >&2; die 2 "--env <name> is required"; }
is_member "$ENV_NAME" "${APPROVED_ENVS[@]}" \
  || die 4 "environment '$ENV_NAME' is not approved (approved: ${APPROVED_ENVS[*]})"
[[ -n "$COST_LEDGER" ]] || { usage >&2; die 2 "--cost-ledger <path> is required (dry run too)"; }

case "$STAGE" in
  hadoop)
    [[ -z "$HADOOP_RUN_ID$HADOOP_SNAPSHOT$DECISIONS_DIR" ]] \
      || die 2 "--hadoop-run-id, --hadoop-snapshot, and --decisions-dir are for --stage spark" ;;
  spark)
    [[ -n "$HADOOP_RUN_ID" && -n "$HADOOP_SNAPSHOT" && -n "$DECISIONS_DIR" ]] \
      || die 2 "--stage spark needs --hadoop-run-id, --hadoop-snapshot, and --decisions-dir"
    [[ "$HADOOP_RUN_ID" =~ $RUN_ID_RE ]] || die 2 "--hadoop-run-id must be run-<32 lowercase hex>, was $HADOOP_RUN_ID"
    [[ "$HADOOP_SNAPSHOT" =~ $SNAPSHOT_TAG_RE ]] || die 2 "--hadoop-snapshot is not a dataset snapshot tag: $HADOOP_SNAPSHOT"
    [[ -z "$RUN_ID_ARG" && -z "$INPUTS_FILE" && -z "$UCF_ARG" ]] \
      || die 2 "--run-id, --inputs, and --[no-]user-classpath-first are for --stage hadoop"
    [[ -d "$DECISIONS_DIR" && ! -L "$DECISIONS_DIR" ]] || die 2 "--decisions-dir is not a directory (or is a symbolic link): $DECISIONS_DIR"
    DECISIONS_DIR="$(cd "$DECISIONS_DIR" && pwd -P)" ;;
  graph|load|rag|all)
    die 4 "stage '$STAGE' is not implemented by this runner; use --stage hadoop or --stage spark" ;;
  *) die 2 "unknown stage '$STAGE' (implemented: hadoop, spark)" ;;
esac

if [[ "$EXECUTE" == true ]]; then
  [[ -n "$APPROVAL_REF" ]] || die 4 "--execute requires --approval-ref releases/approvals/<env>-pipeline-<label>.md (the committed human approval record)"
  # The approval record is named after the label, so it cannot name the default label, which
  # holds the UTC time of the run.
  [[ -n "$LABEL_ARG" || -n "$RUN_ID_ARG" ]] \
    || die 2 "--execute needs --label <label> or --run-id <run-id>: the approval record releases/approvals/<env>-pipeline-<label>.md is named after it"
fi
if [[ -n "$APPROVAL_REF" ]]; then
  [[ "$APPROVAL_REF" =~ $APPROVAL_RE ]] || die 4 "--approval-ref has characters outside [A-Za-z0-9._/:=+@,-]"
fi

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
cd "$REPO_ROOT"

log "mode=$(if [[ "$EXECUTE" == true ]]; then printf execute; else printf dry-run; fi) env=$ENV_NAME stage=$STAGE"

# ---------------------------------------------------------------------------
# Tools
# ---------------------------------------------------------------------------
step "01 tools"
for tool in git awk tr sort paste unzip date jq; do
  command -v "$tool" >/dev/null 2>&1 || die 3 "required tool not found: $tool"
done
if [[ "$EXECUTE" == true ]]; then
  for tool in aws gzip mktemp; do
    command -v "$tool" >/dev/null 2>&1 || die 3 "required tool not found: $tool"
  done
  if [[ "$USE_TF_OUTPUTS" == true && -z "$TF_OUTPUTS_FILE" ]]; then
    command -v terraform >/dev/null 2>&1 || die 3 "required tool not found: terraform"
  fi
fi

# ---------------------------------------------------------------------------
# Configuration
# ---------------------------------------------------------------------------
step "02 configuration"
# The environment config holds account and resource names, so its default lives outside the
# repository: ${XDG_CONFIG_HOME:-$HOME/.config}/scholarchain/bounded-pipeline.<env>.conf.
# --execute refuses a config file inside the repository or a config file that is a symbolic link.
# The committed bounded inputs config stays in the repository.
if [[ -z "$CONFIG_FILE" ]]; then
  CONFIG_HOME="${XDG_CONFIG_HOME:-}"
  if [[ -z "$CONFIG_HOME" ]]; then
    [[ -n "${HOME:-}" ]] || die 4 "neither XDG_CONFIG_HOME nor HOME is set; pass --config <file outside the repository>"
    CONFIG_HOME="${HOME}/.config"
  fi
  CONFIG_FILE="${CONFIG_HOME%/}/scholarchain/bounded-pipeline.${ENV_NAME}.conf"
fi
: "${INPUTS_FILE:=scripts/config/bounded-pipeline.inputs.conf}"
log "config=$CONFIG_FILE inputs=$INPUTS_FILE"
[[ -f "$CONFIG_FILE" ]] \
  || die 4 "config file not found: $CONFIG_FILE (copy scripts/config/bounded-pipeline.${ENV_NAME}.example.conf there, outside the repository, and fill it in)"
CONFIG_DIR_PHYS="$(cd "$(dirname "$CONFIG_FILE")" && pwd -P)"
# Compared in lowercase so a differently cased path on a case-insensitive filesystem is still caught.
CONFIG_DIR_LC="$(printf '%s' "$CONFIG_DIR_PHYS" | tr '[:upper:]' '[:lower:]')"
REPO_ROOT_LC="$(printf '%s' "$REPO_ROOT" | tr '[:upper:]' '[:lower:]')"
if [[ "$CONFIG_DIR_LC" == "$REPO_ROOT_LC" || "$CONFIG_DIR_LC" == "$REPO_ROOT_LC"/* ]]; then
  if [[ "$EXECUTE" == true ]]; then
    die 4 "config file $CONFIG_FILE is inside the repository ($REPO_ROOT); move it outside the repository (default location: see --help)"
  fi
  warn "config file $CONFIG_FILE is inside the repository; --execute would refuse"
fi
if [[ -L "$CONFIG_FILE" ]]; then
  if [[ "$EXECUTE" == true ]]; then
    die 4 "config file $CONFIG_FILE is a symbolic link; --execute needs a regular file outside the repository"
  fi
  warn "config file $CONFIG_FILE is a symbolic link; --execute would refuse"
fi
# SC_AWS_PROFILE (human ruling C1) is taken from the environment only: an old config file line
# SC_AWS_PROFILE=... is still accepted but ignored, so a stale file cannot switch the credential
# mode.
SC_AWS_PROFILE_FROM_ENV="${SC_AWS_PROFILE:-}"
load_conf "$CONFIG_FILE" "${ENV_KEYS[@]}"
if [[ "$STAGE" == hadoop ]]; then
  # The external slice and its pins come from the inputs file only, never from the environment.
  unset SC_EXTERNAL_DBLP SC_EXTERNAL_DBLP_SHA256 SC_EXTERNAL_DBLP_BYTES SC_INPUT_DBLP_DTD_SHA256
  load_conf "$INPUTS_FILE" "${INPUT_KEYS[@]}"
fi
if [[ -z "$SC_AWS_PROFILE_FROM_ENV" && -n "${SC_AWS_PROFILE:-}" ]]; then
  warn "SC_AWS_PROFILE in $CONFIG_FILE is ignored; profile mode is selected only by the environment variable SC_AWS_PROFILE"
fi
SC_AWS_PROFILE="$SC_AWS_PROFILE_FROM_ENV"

# Terraform outputs (--terraform-outputs [<file>]): a saved outputs file, or (execute mode only)
# a timed local state read. No AWS call. A dry run without a file runs no terraform: the values
# stay placeholders and the command is printed as DRY-RUN.
TF_JSON=""
tf_out() { jq -r --arg n "$1" ".[\$n].value | ${2:-.} // empty" <<<"$TF_JSON"; }
# from_tf KEY VALUE: fill KEY from an output; a different configured value is a conflict.
from_tf() {
  local key="$1" val="$2" cur="${!1:-}"
  [[ -n "$val" ]] || die 4 "terraform output for $key is missing or null"
  if [[ -z "$cur" || "$cur" == "$FROM_TF" ]]; then
    printf -v "$key" '%s' "$val"
    log "$key=$val (terraform output)"
  elif [[ "$cur" != "$val" ]]; then
    die 4 "$key=$cur conflicts with the terraform output value $val; set it to $FROM_TF or remove it"
  fi
}
TF_READ=false
if [[ "$USE_TF_OUTPUTS" == true && -n "$TF_OUTPUTS_FILE" ]]; then
  [[ -f "$TF_OUTPUTS_FILE" && ! -L "$TF_OUTPUTS_FILE" ]] || die 2 "terraform outputs file not found or a symbolic link: $TF_OUTPUTS_FILE"
  jq -e 'type == "object" and length > 0 and all(.[]; type == "object" and has("value"))' "$TF_OUTPUTS_FILE" >/dev/null 2>&1 \
    || die 2 "$TF_OUTPUTS_FILE is not a terraform output -json document"
  TF_JSON="$(cat -- "$TF_OUTPUTS_FILE")"
  log "terraform outputs from $TF_OUTPUTS_FILE"
  TF_READ=true
elif [[ "$USE_TF_OUTPUTS" == true && "$EXECUTE" == true ]]; then
  print_cmd LOCAL terraform -chdir=infra/terraform output -json
  TF_FILE="$(sc_tmpfile tf-outputs)"
  TF_ERR="$(sc_tmpfile tf-outputs-err)"
  _sc_attempts "$TF_FILE" "$TF_ERR" terraform -chdir=infra/terraform output -json \
    || { cat -- "$TF_ERR" >&2; die 4 "terraform output -json failed (initialize with scripts/plan.sh and apply first)"; }
  TF_JSON="$(cat -- "$TF_FILE")"
  [[ "$(jq -r 'length' <<<"$TF_JSON")" != 0 ]] || die 4 "terraform output -json is empty: no applied state"
  TF_READ=true
elif [[ "$USE_TF_OUTPUTS" == true ]]; then
  print_cmd DRY-RUN terraform -chdir=infra/terraform output -json
  warn "dry run without an outputs file: the FROM_TERRAFORM values stay placeholders (pass --terraform-outputs <file> to resolve them)"
  for key in SC_PIPELINE_BUCKET SC_EMR_SUBNET_ID SC_EMR_LOG_URI SC_EMR_SERVICE_ROLE SC_EMR_INSTANCE_PROFILE SC_EMR_SECURITY_CONFIGURATION \
    SC_EMR_PRIMARY_SG_ID SC_EMR_CORE_SG_ID SC_EMR_SERVICE_ACCESS_SG_ID; do
    if [[ -z "${!key:-}" || "${!key}" == "$FROM_TF" ]]; then printf -v "$key" '%s' "CHANGE_ME_FROM_TERRAFORM"; fi
  done
fi
if [[ "$TF_READ" == true ]]; then
  [[ "$(tf_out environment)" == "$ENV_NAME" ]] \
    || die 4 "the Terraform state is for environment '$(tf_out environment)', not '$ENV_NAME'"
  TF_ACCOUNT="$(tf_out account_id)"
  if [[ -n "${SC_AWS_ACCOUNT_ID:-}" && "$SC_AWS_ACCOUNT_ID" != *CHANGE_ME* && "$SC_AWS_ACCOUNT_ID" != "$TF_ACCOUNT" ]]; then
    die 4 "SC_AWS_ACCOUNT_ID=$SC_AWS_ACCOUNT_ID differs from the Terraform state account $TF_ACCOUNT"
  fi
  WORK_URI="$(tf_out pipeline_work_uri)"
  WORK_REST="${WORK_URI#s3://}"
  from_tf SC_PIPELINE_BUCKET "${WORK_REST%%/*}"
  WORK_PREFIX="${WORK_REST#*/}"
  from_tf SC_EMR_SUBNET_ID "$(tf_out app_subnet_ids '.[0]')"
  from_tf SC_EMR_LOG_URI "$(tf_out emr_log_uri)"
  from_tf SC_EMR_SERVICE_ROLE "$(tf_out emr_service_role_name)"
  from_tf SC_EMR_INSTANCE_PROFILE "$(tf_out emr_instance_profile_name)"
  from_tf SC_EMR_SECURITY_CONFIGURATION "$(tf_out emr_security_configuration_name)"
  from_tf SC_EMR_PRIMARY_SG_ID "$(tf_out emr_security_group_ids '.primary')"
  from_tf SC_EMR_CORE_SG_ID "$(tf_out emr_security_group_ids '.core')"
  from_tf SC_EMR_SERVICE_ACCESS_SG_ID "$(tf_out emr_security_group_ids '.service_access')"
  # The instance role may write only below the work prefix, so the pipeline prefix must be in it.
  if [[ -n "$WORK_PREFIX" && "${SC_PIPELINE_PREFIX:-}/" != "$WORK_PREFIX"* ]]; then
    die 4 "SC_PIPELINE_PREFIX=${SC_PIPELINE_PREFIX:-} is not below the Terraform pipeline work prefix $WORK_PREFIX"
  fi
fi
for key in SC_PIPELINE_BUCKET SC_EMR_SUBNET_ID SC_EMR_LOG_URI SC_EMR_SERVICE_ROLE SC_EMR_INSTANCE_PROFILE SC_EMR_SECURITY_CONFIGURATION \
  SC_EMR_PRIMARY_SG_ID SC_EMR_CORE_SG_ID SC_EMR_SERVICE_ACCESS_SG_ID; do
  if [[ "${!key:-}" == "$FROM_TF" ]]; then
    die 4 "$key=$FROM_TF needs --terraform-outputs"
  fi
done

: "${SC_EMR_RELEASE_LABEL:=emr-spark-8.0.0}"
: "${SC_EMR_CORE_INSTANCE_COUNT:=1}"
: "${SC_EMR_STEP_TIMEOUT_SECONDS:=3600}"
: "${SC_EMR_MAX_RUNTIME_SECONDS:=5400}"
: "${SC_POLL_INTERVAL_SECONDS:=60}"
: "${SC_EMR_LOCAL_JAR_DIR:=/home/hadoop}"
: "${SC_USER_CLASSPATH_FIRST:=false}"
: "${SC_PROJECT_TAG:=scholarchain}"
: "${SC_EMR_SECURITY_CONFIGURATION:=}"
: "${SC_S3_KMS_KEY_ARN:=}"
: "${SC_HADOOP_JAR:=}"
: "${SC_SPARK_JAR:=}"
: "${SC_AWS_REGION:=$DEFAULT_AWS_REGION}"
: "${SC_PROJECT_CAP_USD:=$HARD_MAX_PROJECT_CAP_USD}"
: "${SC_EMR_IDLE_TIMEOUT_SECONDS:=900}"
: "${SC_COST_EBS_USD_PER_INSTANCE_HOUR:=$MIN_EBS_USD_PER_INSTANCE_HOUR}"
: "${SC_COST_S3_LOGS_USD_PER_RUN:=$MIN_S3_LOGS_USD_PER_RUN}"
if [[ -n "$UCF_ARG" ]]; then SC_USER_CLASSPATH_FIRST="$UCF_ARG"; fi

# Release-dependent defaults. emr-spark-8.0.0 lists no selectable "Hadoop" application and has
# no EMRFS (CLAUDE.md; prereq-01-emr-mapreduce-evidence.md), so the defaults are Spark (which
# brings YARN and hadoop-mapred) and the S3A connector. The EMR 7.x fallback uses the Hadoop
# application and the EMR s3:// scheme.
if [[ "$SC_EMR_RELEASE_LABEL" =~ $LABEL_SPARK8_RE ]]; then
  : "${SC_EMR_APPLICATIONS:=Spark}"
  : "${SC_JOB_URI_SCHEME:=s3a}"
elif [[ "$SC_EMR_RELEASE_LABEL" =~ $LABEL_EMR7_RE ]]; then
  : "${SC_EMR_APPLICATIONS:=Hadoop}"
  : "${SC_JOB_URI_SCHEME:=s3}"
else
  die 4 "SC_EMR_RELEASE_LABEL must be emr-spark-8.x.y (default emr-spark-8.0.0) or the EMR 7.x fallback emr-7.x.y, was $SC_EMR_RELEASE_LABEL"
fi
if [[ "$STAGE" == spark ]]; then
  # The Spark jar targets Spark 4.0.2 and Scala 2.13 (CLAUDE.md), so the EMR 7.x fallback does not apply.
  [[ "$SC_EMR_RELEASE_LABEL" =~ $LABEL_SPARK8_RE ]] \
    || die 4 "--stage spark needs SC_EMR_RELEASE_LABEL=emr-spark-8.x.y, was $SC_EMR_RELEASE_LABEL"
  [[ ",$SC_EMR_APPLICATIONS," == *,Spark,* ]] || die 4 "--stage spark needs Spark in SC_EMR_APPLICATIONS, was $SC_EMR_APPLICATIONS"
  [[ "$SC_JOB_URI_SCHEME" == s3a ]] || die 4 "--stage spark needs SC_JOB_URI_SCHEME=s3a, was $SC_JOB_URI_SCHEME"
fi

check SC_AWS_ACCOUNT_ID "$ACCOUNT_RE"
# The Region is never a placeholder: it has an approved default, and any other value (including
# AWS_REGION and AWS_DEFAULT_REGION) is refused here, before any AWS call or upload, in dry run
# and execute mode alike.
[[ "$SC_AWS_REGION" =~ $REGION_RE ]] || die 4 "SC_AWS_REGION has an invalid value: $SC_AWS_REGION"
is_member "$SC_AWS_REGION" "${ALLOWED_AWS_REGIONS[@]}" \
  || die 4 "SC_AWS_REGION=$SC_AWS_REGION is refused; the account's home Region is ${DEFAULT_AWS_REGION} (allowed: ${ALLOWED_AWS_REGIONS[*]}; docs/spec/aws-account-setup.md)"
for var in AWS_REGION AWS_DEFAULT_REGION; do
  if [[ -n "${!var:-}" && "${!var}" != "$SC_AWS_REGION" ]]; then
    die 4 "$var=${!var} is refused; only ${DEFAULT_AWS_REGION} is allowed"
  fi
done
export AWS_REGION="$SC_AWS_REGION" AWS_DEFAULT_REGION="$SC_AWS_REGION"
# Credentials: the shared guard of scripts/lib/common.sh (human ruling C1), the same in every AWS
# script. Profile mode (SC_AWS_PROFILE=<name>) exports AWS_PROFILE and clears any exported
# credentials; env mode needs the exported temporary credentials. AKIA keys are refused in both.
# A dry run makes no AWS call: env mode only warns about missing credentials, and profile mode
# skips the export-credentials check. Credential values are never printed.
if [[ "$EXECUTE" == true ]]; then
  sc_guard_credentials
else
  sc_guard_credentials dry-run
fi
log "credentials=$SC_CREDENTIAL_MODE (values not printed) region=$SC_AWS_REGION"
check SC_PIPELINE_BUCKET "$BUCKET_RE"
check SC_PIPELINE_PREFIX "$PREFIX_RE"
check SC_EMR_APPLICATIONS "$APPS_RE"
check SC_JOB_URI_SCHEME "$SCHEME_RE"
check SC_EMR_PRIMARY_INSTANCE_TYPE "$SAFE_RE"
check SC_EMR_CORE_INSTANCE_TYPE "$SAFE_RE"
check SC_EMR_CORE_INSTANCE_COUNT "$INT_RE"
check SC_EMR_SUBNET_ID "$SUBNET_RE"
check SC_EMR_LOG_URI "$LOG_URI_RE"
check SC_EMR_SERVICE_ROLE "$ROLE_RE"
check SC_EMR_INSTANCE_PROFILE "$ROLE_RE"
check SC_EMR_SECURITY_CONFIGURATION "$SAFE_RE" optional
# The Terraform EMR security groups (tagged for AmazonEMRServicePolicy_v2) are always passed
# explicitly: from the Terraform output emr_security_group_ids with --terraform-outputs, or as
# configured IDs without it.
check SC_EMR_PRIMARY_SG_ID "$SG_RE"
check SC_EMR_CORE_SG_ID "$SG_RE"
check SC_EMR_SERVICE_ACCESS_SG_ID "$SG_RE"
check SC_PROJECT_CAP_USD "$DECIMAL_RE"
check SC_EMR_STEP_TIMEOUT_SECONDS "$INT_RE"
check SC_EMR_MAX_RUNTIME_SECONDS "$INT_RE"
check SC_POLL_INTERVAL_SECONDS "$INT_RE"
check SC_EMR_LOCAL_JAR_DIR "$LOCAL_DIR_RE"
check SC_USER_CLASSPATH_FIRST "$BOOL_RE"
check SC_S3_KMS_KEY_ARN "$KMS_RE" optional
check SC_COST_USD_PER_INSTANCE_HOUR "$DECIMAL_RE"
check SC_COST_CAP_USD "$DECIMAL_RE"
check SC_EMR_IDLE_TIMEOUT_SECONDS "$INT_RE"
check SC_COST_EBS_USD_PER_INSTANCE_HOUR "$DECIMAL_RE"
check SC_COST_S3_LOGS_USD_PER_RUN "$DECIMAL_RE"
check SC_PROJECT_TAG "$TAG_RE"
check SC_HADOOP_JAR "$PATH_RE" optional
check SC_SPARK_JAR "$PATH_RE" optional
if [[ "$STAGE" == hadoop ]]; then
  for key in SC_SNAPSHOT_DBLP SC_SNAPSHOT_OPENALEX SC_SNAPSHOT_CROSSREF SC_SNAPSHOT_ORCID; do
    check "$key" "$DATE_RE"
  done
  check SC_INPUT_DBLP_DTD_SHA256 "$SHA256_RE" optional
  if [[ -n "${SC_EXTERNAL_DBLP:-}" ]]; then
    [[ "$SC_EXTERNAL_DBLP" == "$ALLOWED_EXTERNAL_DBLP" ]] \
      || die 4 "SC_EXTERNAL_DBLP=$SC_EXTERNAL_DBLP is refused; the only external input is $ALLOWED_EXTERNAL_DBLP"
    [[ "${SC_EXTERNAL_DBLP_SHA256:-}" =~ $SHA256_RE ]] || die 4 "SC_EXTERNAL_DBLP needs a 64-hex SC_EXTERNAL_DBLP_SHA256 in $INPUTS_FILE"
    [[ "${SC_EXTERNAL_DBLP_BYTES:-}" =~ ^[1-9][0-9]{0,9}$ ]] || die 4 "SC_EXTERNAL_DBLP needs an integer SC_EXTERNAL_DBLP_BYTES in $INPUTS_FILE"
    if (( SC_EXTERNAL_DBLP_BYTES > HARD_MAX_EXTERNAL_BYTES )); then
      die 4 "SC_EXTERNAL_DBLP_BYTES=$SC_EXTERNAL_DBLP_BYTES is above the hard maximum $HARD_MAX_EXTERNAL_BYTES"
    fi
  fi
fi

for key in SC_EMR_PRIMARY_INSTANCE_TYPE SC_EMR_CORE_INSTANCE_TYPE; do
  if ! is_placeholder "$key"; then
    is_member "${!key}" "${ALLOWED_INSTANCE_TYPES[@]}" \
      || die 4 "$key=${!key} is not in the bounded allowlist: $(join_words "${ALLOWED_INSTANCE_TYPES[@]}")"
  fi
done
check_int_range SC_EMR_CORE_INSTANCE_COUNT 1 "$HARD_MAX_CORE_INSTANCES"
check_int_range SC_EMR_STEP_TIMEOUT_SECONDS 300 "$HARD_MAX_STEP_TIMEOUT_SECONDS"
check_int_range SC_EMR_MAX_RUNTIME_SECONDS 900 "$HARD_MAX_RUNTIME_SECONDS"
check_int_range SC_POLL_INTERVAL_SECONDS "$MIN_POLL_SECONDS" "$MAX_POLL_SECONDS"
check_int_range SC_EMR_IDLE_TIMEOUT_SECONDS "$MIN_IDLE_TIMEOUT_SECONDS" "$HARD_MAX_IDLE_TIMEOUT_SECONDS"
for pair in "SC_COST_EBS_USD_PER_INSTANCE_HOUR:$MIN_EBS_USD_PER_INSTANCE_HOUR" \
  "SC_COST_S3_LOGS_USD_PER_RUN:$MIN_S3_LOGS_USD_PER_RUN"; do
  key="${pair%%:*}"
  floor="${pair#*:}"
  if is_placeholder "$key"; then die 4 "$key must be a number, not a placeholder"; fi
  if awk -v v="${!key}" -v f="$floor" 'BEGIN { exit !(v < f) }'; then
    die 4 "$key=${!key} is below the enforced minimum allowance of $floor USD"
  fi
done
if [[ -n "$SC_S3_KMS_KEY_ARN" ]] && ! is_placeholder SC_S3_KMS_KEY_ARN; then
  [[ "$SC_S3_KMS_KEY_ARN" == *":kms:${SC_AWS_REGION}:"* ]] \
    || die 4 "SC_S3_KMS_KEY_ARN must be a key in ${SC_AWS_REGION}, was $SC_S3_KMS_KEY_ARN"
fi
if (( SC_EMR_MAX_RUNTIME_SECONDS <= SC_EMR_STEP_TIMEOUT_SECONDS + FETCH_STEP_TIMEOUT_SECONDS )); then
  die 4 "SC_EMR_MAX_RUNTIME_SECONDS must exceed SC_EMR_STEP_TIMEOUT_SECONDS + $FETCH_STEP_TIMEOUT_SECONDS (provisioning margin)"
fi
if ! is_placeholder SC_COST_CAP_USD; then
  if awk -v c="$SC_COST_CAP_USD" -v h="$HARD_MAX_COST_CAP_USD" 'BEGIN { exit !(c > h) }'; then
    die 4 "SC_COST_CAP_USD=$SC_COST_CAP_USD exceeds the hard cap of $HARD_MAX_COST_CAP_USD USD"
  fi
fi

if is_placeholder SC_PROJECT_CAP_USD; then die 4 "SC_PROJECT_CAP_USD must be a number, not a placeholder"; fi
if awk -v c="$SC_PROJECT_CAP_USD" -v h="$HARD_MAX_PROJECT_CAP_USD" 'BEGIN { exit !(c > h) }'; then
  die 4 "SC_PROJECT_CAP_USD=$SC_PROJECT_CAP_USD exceeds the project cap of $HARD_MAX_PROJECT_CAP_USD USD"
fi

if (( ${#PLACEHOLDERS[@]} > 0 )); then
  # Joined with spaces: "${PLACEHOLDERS[*]}" joins with the first character of IFS, which is a
  # newline here (IFS=$'\n\t'), and wrapped the WARN and ERROR lines (dry-run WARN wrap).
  PLACEHOLDER_LIST="$(join_words "${PLACEHOLDERS[@]}")"
  if [[ "$EXECUTE" == true ]]; then
    die 4 "placeholder (CHANGE_ME) values remain: $PLACEHOLDER_LIST"
  fi
  warn "placeholder (CHANGE_ME) values, shown unresolved in this dry run: $PLACEHOLDER_LIST"
fi

# ---------------------------------------------------------------------------
# Bounded inputs (committed samples and the pinned slice; or the ER decisions of stage spark)
# ---------------------------------------------------------------------------
step "03 inputs"
# Parallel arrays, one entry per input: source role, recorded path (approval record and run
# record), local file, sha256, and the key below the staging prefix (empty: not uploaded).
INPUT_SRC=()
INPUT_PATH=()
INPUT_FILE=()
INPUT_SHA=()
INPUT_STAGED=()
TOTAL_INPUT_BYTES=0
EXTERNAL_BYTES=0
if [[ "$STAGE" == hadoop ]]; then
add_inputs() {
  local src="$1" list="$2" p
  local IFS=' '
  local -a parts=()
  read -r -a parts <<< "$list" || true
  for p in ${parts[@]+"${parts[@]}"}; do
    INPUT_SRC+=("$src")
    INPUT_PATH+=("$p")
    INPUT_FILE+=("$p")
    INPUT_STAGED+=("input/${src}/${p##*/}")
  done
}
add_inputs dblp-dtd         "${SC_INPUT_DBLP_DTD:-}"
add_inputs dblp             "${SC_INPUT_DBLP:-}"
add_inputs openalex-works   "${SC_INPUT_OPENALEX_WORKS:-}"
add_inputs openalex-authors "${SC_INPUT_OPENALEX_AUTHORS:-}"
add_inputs crossref         "${SC_INPUT_CROSSREF:-}"
add_inputs orcid            "${SC_INPUT_ORCID:-}"
if [[ -n "${SC_EXTERNAL_DBLP:-}" ]]; then
  DATA_ROOT="${SC_DATA_ROOT:-${HOME:-}/scholarchain-data}"
  EXTERNAL_FILE="${DATA_ROOT%/}/${SC_EXTERNAL_DBLP}"
  [[ "$EXTERNAL_FILE" == /* && -f "$EXTERNAL_FILE" && ! -L "$EXTERNAL_FILE" ]] \
    || die 4 "external slice not found, not a regular file, or not an absolute path: $EXTERNAL_FILE"
  EXTERNAL_DIR_LC="$(cd "$(dirname "$EXTERNAL_FILE")" && pwd -P | tr '[:upper:]' '[:lower:]')"
  if [[ "$EXTERNAL_DIR_LC" == "$REPO_ROOT_LC" || "$EXTERNAL_DIR_LC" == "$REPO_ROOT_LC"/* ]]; then
    die 4 "the external slice must be outside the repository: $EXTERNAL_FILE"
  fi
  INPUT_SRC+=(dblp)
  INPUT_PATH+=("external:dblp/${SC_EXTERNAL_DBLP##*/}")
  INPUT_FILE+=("$EXTERNAL_FILE")
  INPUT_STAGED+=("input/dblp/${SC_EXTERNAL_DBLP##*/}")
fi
(( ${#INPUT_PATH[@]} > 0 )) || die 4 "no bounded input files are configured in $INPUTS_FILE"

for src in dblp-dtd dblp openalex-works openalex-authors crossref orcid; do
  count=0
  for i in "${!INPUT_SRC[@]}"; do
    if [[ "${INPUT_SRC[$i]}" == "$src" ]]; then count=$((count + 1)); fi
  done
  if (( count == 0 )); then die 4 "no input files configured for $src"; fi
  if [[ "$src" == dblp-dtd ]] && (( count != 1 )); then die 4 "exactly one DBLP DTD is required, found $count"; fi
done

for i in "${!INPUT_PATH[@]}"; do
  p="${INPUT_PATH[$i]}"
  f="${INPUT_FILE[$i]}"
  if [[ "$p" != external:* ]]; then
    [[ "$p" =~ $SAMPLE_PATH_RE && "$p" != *..* ]] || die 4 "input $p is not a committed sample under datasets/samples/"
  fi
  [[ -f "$f" ]] || die 4 "input file not found: $f"
  bytes=$(( $(wc -c < "$f") ))
  INPUT_SHA[i]="$(sha256_of "$f")"
  if [[ "$p" == external:* ]]; then
    [[ "$bytes" == "$SC_EXTERNAL_DBLP_BYTES" && "${INPUT_SHA[$i]}" == "$SC_EXTERNAL_DBLP_SHA256" ]] \
      || die 4 "external slice $f (bytes $bytes, sha256 ${INPUT_SHA[$i]}) does not match its pins in $INPUTS_FILE"
    EXTERNAL_BYTES=$((EXTERNAL_BYTES + bytes))
  else
    TOTAL_INPUT_BYTES=$((TOTAL_INPUT_BYTES + bytes))
  fi
  if [[ "${INPUT_SRC[$i]}" == dblp-dtd && -n "${SC_INPUT_DBLP_DTD_SHA256:-}" && "${INPUT_SHA[$i]}" != "$SC_INPUT_DBLP_DTD_SHA256" ]]; then
    die 4 "DBLP DTD $p sha256 ${INPUT_SHA[$i]} differs from SC_INPUT_DBLP_DTD_SHA256"
  fi
  log "input ${INPUT_SRC[$i]} $p bytes=$bytes sha256=${INPUT_SHA[$i]}"
done
if (( TOTAL_INPUT_BYTES > HARD_MAX_INPUT_BYTES )); then
  die 4 "bounded inputs total $TOTAL_INPUT_BYTES bytes, above the hard maximum $HARD_MAX_INPUT_BYTES"
fi
log "inputs total bytes=$TOTAL_INPUT_BYTES (hard maximum $HARD_MAX_INPUT_BYTES) external bytes=$EXTERNAL_BYTES (hard maximum $HARD_MAX_EXTERNAL_BYTES)"

# Snapshot tag exactly as HadoopPipeline.snapshotTag: sorted "<source lowercase>-<date>" joined by "_".
SNAPSHOT_TAG="$(printf '%s\n' \
  "dblp-${SC_SNAPSHOT_DBLP}" "openalex-${SC_SNAPSHOT_OPENALEX}" \
  "crossref-${SC_SNAPSHOT_CROSSREF}" "orcid-${SC_SNAPSHOT_ORCID}" \
  | LC_ALL=C sort | paste -sd '_' -)"
else
# Stage spark: the local ER decisions, checked against their manifest, then the spec template.
add_spark_input() {  # <path> <file> <sha256> <staged key, or empty>
  INPUT_SRC+=("${1%%/*}")
  INPUT_PATH+=("$1")
  INPUT_FILE+=("$2")
  INPUT_SHA+=("$3")
  INPUT_STAGED+=("$4")
}
DECISION_MANIFEST="$DECISIONS_DIR/_decision-manifest.json"
[[ -f "$DECISION_MANIFEST" && ! -L "$DECISION_MANIFEST" ]] || die 4 "decision manifest not found: $DECISION_MANIFEST"
jq -e 'type == "object" and (.outputs | type == "array" and length >= 2)
  and ([.outputs[].path] | any(startswith("researcher-decisions/")) and any(startswith("work-decisions/")))
  and (.input.runId | type == "string") and (.input.datasetSnapshot | type == "string")
  and (.input.runManifestSha256 | type == "string")' "$DECISION_MANIFEST" >/dev/null \
  || die 4 "$DECISION_MANIFEST lacks outputs or input identity fields"
DECISION_RUN_ID="$(jq -r '.input.runId' "$DECISION_MANIFEST")"
DECISION_SNAPSHOT="$(jq -r '.input.datasetSnapshot' "$DECISION_MANIFEST")"
HADOOP_MANIFEST_SHA="$(jq -r '.input.runManifestSha256 | ltrimstr("sha256:")' "$DECISION_MANIFEST")"
DECISION_POLICY="$(jq -r '.policyVersion' "$DECISION_MANIFEST")"
[[ "$DECISION_RUN_ID" == "$HADOOP_RUN_ID" ]] \
  || die 4 "the decisions were made for Hadoop run $DECISION_RUN_ID, not --hadoop-run-id $HADOOP_RUN_ID"
[[ "$DECISION_SNAPSHOT" == "$HADOOP_SNAPSHOT" ]] \
  || die 4 "the decisions were made for snapshot $DECISION_SNAPSHOT, not --hadoop-snapshot $HADOOP_SNAPSHOT"
[[ "$HADOOP_MANIFEST_SHA" =~ $SHA256_RE ]] || die 4 "$DECISION_MANIFEST has a malformed input.runManifestSha256"
add_spark_input decisions/_decision-manifest.json "$DECISION_MANIFEST" "$(sha256_of "$DECISION_MANIFEST")" decisions/_decision-manifest.json
TOTAL_INPUT_BYTES=$(( $(wc -c < "$DECISION_MANIFEST") ))
DECISION_LIST="$(sc_tmpfile decision-outputs)"
jq -r '.outputs[] | [.path, (.bytes | tostring), (.sha256 | ltrimstr("sha256:"))] | @tsv' "$DECISION_MANIFEST" >"$DECISION_LIST"
while IFS=$'\t' read -r p want_bytes want_sha; do
  [[ "$p" =~ $DECISION_PATH_RE ]] || die 4 "unexpected decision output path: $p"
  f="$DECISIONS_DIR/$p"
  [[ -f "$f" && ! -L "$f" ]] || die 4 "decision file not found or a symbolic link: $f"
  bytes=$(( $(wc -c < "$f") ))
  sha="$(sha256_of "$f")"
  [[ "$bytes" == "$want_bytes" && "$sha" == "$want_sha" ]] \
    || die 4 "decision file $f (bytes $bytes, sha256 $sha) differs from $DECISION_MANIFEST"
  TOTAL_INPUT_BYTES=$((TOTAL_INPUT_BYTES + bytes))
  add_spark_input "decisions/$p" "$f" "$sha" "decisions/$p"
done <"$DECISION_LIST"
# The job reads every file of these directories, so a file outside the manifest is refused.
DECISION_FILES="$(find "$DECISIONS_DIR/researcher-decisions" "$DECISIONS_DIR/work-decisions" -type f ! -name '.*' ! -name '_*' | awk 'END { print NR }')"
DECISION_LISTED="$(sort -u "$DECISION_LIST" | awk 'END { print NR }')"
[[ "$DECISION_FILES" == "$DECISION_LISTED" ]] \
  || die 4 "$DECISIONS_DIR holds $DECISION_FILES data files, its manifest lists $DECISION_LISTED"
if (( TOTAL_INPUT_BYTES > HARD_MAX_DECISION_BYTES )); then
  die 4 "decision files total $TOTAL_INPUT_BYTES bytes, above the hard maximum $HARD_MAX_DECISION_BYTES"
fi
[[ -f "$SPARK_SPEC_TEMPLATE" && ! -L "$SPARK_SPEC_TEMPLATE" ]] || die 4 "spec template not found: $SPARK_SPEC_TEMPLATE"
jq -e '.nonce == "@NONCE@" and .hadoopRunRoot == "@HADOOP_RUN_ROOT@" and .decisionRoot == "@DECISION_ROOT@"
  and .outputRoot == "@OUTPUT_ROOT@" and .checkpointDir == "@CHECKPOINT_DIR@" and .overwrite == false' "$SPARK_SPEC_TEMPLATE" >/dev/null \
  || die 4 "$SPARK_SPEC_TEMPLATE does not hold the expected placeholders"
add_spark_input "spec-template/${SPARK_SPEC_TEMPLATE##*/}" "$SPARK_SPEC_TEMPLATE" "$(sha256_of "$SPARK_SPEC_TEMPLATE")" ""
add_spark_input "hadoop-run/${HADOOP_RUN_ID}/${HADOOP_SNAPSHOT}/_run-manifest.json" "" "$HADOOP_MANIFEST_SHA" ""
for i in "${!INPUT_PATH[@]}"; do log "input ${INPUT_PATH[$i]} sha256=${INPUT_SHA[$i]}"; done
log "inputs decision bytes=$TOTAL_INPUT_BYTES (hard maximum $HARD_MAX_DECISION_BYTES) decision policy=$DECISION_POLICY"
SNAPSHOT_TAG="$HADOOP_SNAPSHOT"
fi
log "dataset snapshot=$SNAPSHOT_TAG"

# ---------------------------------------------------------------------------
# Git state and job jar
# ---------------------------------------------------------------------------
step "04 git-and-jar"
GIT_SHA="$(git -C "$REPO_ROOT" rev-parse HEAD)"
GIT_SHORT="$(git -C "$REPO_ROOT" rev-parse --short=12 HEAD)"
GIT_DIRTY="$(git -C "$REPO_ROOT" status --porcelain)"
if [[ -n "$GIT_DIRTY" ]]; then
  if [[ "$EXECUTE" == true ]]; then
    die 4 "the Git tree is dirty; execution needs a clean tree at the approved commit"
  fi
  warn "the Git tree is dirty; --execute would refuse"
  TREE_STATE="dirty"
else
  TREE_STATE="clean"
fi
log "git sha=$GIT_SHA tree=$TREE_STATE"

if [[ "$STAGE" == spark ]]; then
  JAR_PATH="$SC_SPARK_JAR"
  JAR_MODULE=spark
  MAIN_CLASS="$SPARK_MAIN_CLASS"
else
  JAR_PATH="$SC_HADOOP_JAR"
  JAR_MODULE=hadoop
  MAIN_CLASS="$HADOOP_MAIN_CLASS"
fi
if [[ -z "$JAR_PATH" ]]; then
  shopt -s nullglob
  jars=(modules/"$JAR_MODULE"/target/scala-*/scholarchain-"$JAR_MODULE"-assembly-*.jar)
  shopt -u nullglob
  if (( ${#jars[@]} > 1 )); then
    die 4 "more than one $JAR_MODULE assembly jar found; set SC_HADOOP_JAR or SC_SPARK_JAR: $(join_words "${jars[@]}")"
  elif (( ${#jars[@]} == 1 )); then
    JAR_PATH="${jars[0]}"
  fi
fi

PASS_MAIN_CLASS=true
JAR_SHA256="unknown"
if [[ -n "$JAR_PATH" && -f "$JAR_PATH" ]]; then
  JAR_NAME="${JAR_PATH##*/}"
  JAR_SHA256="$(sha256_of "$JAR_PATH")"
  MANIFEST_MAIN="$( (unzip -p "$JAR_PATH" META-INF/MANIFEST.MF 2>/dev/null || true) \
    | tr -d '\r' | awk -F': *' '$1 == "Main-Class" { print $2 }')"
  if [[ -z "$MANIFEST_MAIN" ]]; then
    PASS_MAIN_CLASS=true
  elif [[ "$MANIFEST_MAIN" == "$MAIN_CLASS" ]]; then
    # hadoop jar uses the manifest Main-Class; passing the class name again would become the
    # first program argument and HadoopPipelineMain would refuse it.
    PASS_MAIN_CLASS=false
  else
    die 4 "jar manifest Main-Class is $MANIFEST_MAIN, expected $MAIN_CLASS or none"
  fi
  JAR_MTIME="$(mtime_of "$JAR_PATH")"
  HEAD_TIME="$(git -C "$REPO_ROOT" log -1 --format=%ct)"
  if (( JAR_MTIME < HEAD_TIME )); then
    warn "the jar is older than the HEAD commit; rebuild it with scripts/package.sh or sbt packageJobs"
  fi
  log "jar=$JAR_PATH sha256=$JAR_SHA256 manifest-main-class=${MANIFEST_MAIN:-none}"
else
  if [[ "$EXECUTE" == true ]]; then
    die 4 "$JAR_MODULE assembly jar not found (${JAR_PATH:-modules/${JAR_MODULE}/target/scala-*/scholarchain-${JAR_MODULE}-assembly-*.jar}); run sbt packageJobs"
  fi
  JAR_NAME="scholarchain-${JAR_MODULE}-assembly-VERSION.jar"
  warn "$JAR_MODULE assembly jar not found; the dry run shows the placeholder name $JAR_NAME and passes the main class explicitly"
fi
[[ "$JAR_NAME" =~ $SAFE_RE ]] || die 4 "jar file name has unsafe characters: $JAR_NAME"

# ---------------------------------------------------------------------------
# Run identity and locations
# ---------------------------------------------------------------------------
step "05 run-identity"
# The job receives RUN_LABEL as --run-id. A label is turned into a derived run ID by the job; a
# run-<32 hex> value (only through --run-id) is used by the job as given.
if [[ -n "$RUN_ID_ARG" ]]; then
  [[ "$RUN_ID_ARG" =~ $RUN_ID_RE ]] || die 4 "--run-id must be run-<32 lowercase hex>, was $RUN_ID_ARG"
  RUN_LABEL="$RUN_ID_ARG"
  RUN_ID="$RUN_ID_ARG"
  RUN_ID_SOURCE="given"
else
  if [[ -n "$LABEL_ARG" ]]; then
    RUN_LABEL="$LABEL_ARG"
  else
    RUN_LABEL="smoke-${ENV_NAME}-$(date -u +%Y%m%dT%H%M%SZ)-${GIT_SHORT}"
  fi
  [[ "$RUN_LABEL" =~ $RUN_LABEL_RE ]] \
    || die 4 "run label must match [A-Za-z0-9._-]{1,128}, was $RUN_LABEL"
  if [[ "$RUN_LABEL" =~ $RUN_ID_RE ]]; then
    die 4 "run label $RUN_LABEL has the form of a run ID; use --run-id for an explicit run ID"
  fi
  RUN_ID="<derived-after-step>"
  RUN_ID_SOURCE="derived"
fi

B="$SC_PIPELINE_BUCKET"
STAGING_LABEL_KEY="${SC_PIPELINE_PREFIX}/_staging/label=${RUN_LABEL}"
STAGING_KEY="${STAGING_LABEL_KEY}/dataset_snapshot=${SNAPSHOT_TAG}"
INDEX_LABEL_KEY="${SC_PIPELINE_PREFIX}/_run-index/label=${RUN_LABEL}"
JAR_KEY="${STAGING_KEY}/job/${JAR_NAME}"
S="$SC_JOB_URI_SCHEME"
JOB_OUTPUT_ROOT="${S}://${B}/${SC_PIPELINE_PREFIX}"
JOB_INPUT_ROOT="${S}://${B}/${STAGING_KEY}/input"
JOB_JAR_URI="${S}://${B}/${JAR_KEY}"
LOCAL_JAR="${SC_EMR_LOCAL_JAR_DIR%/}/${RUN_LABEL}-${JAR_NAME}"
LOG_URI="${SC_EMR_LOG_URI%/}/"
CLUSTER_NAME="${SC_PROJECT_TAG}-${ENV_NAME}-bounded-${STAGE}-${RUN_LABEL}"
# Stage spark only: output and checkpoint roots of this label, the Hadoop run, and the decisions.
SPARK_OUT_KEY="${SC_PIPELINE_PREFIX}/spark/label=${RUN_LABEL}"
SPARK_CKPT_KEY="${SC_PIPELINE_PREFIX}/spark-checkpoints/label=${RUN_LABEL}"
SPARK_SPEC_KEY="${STAGING_KEY}/spec/spark-run-spec.json"
HADOOP_RUN_KEY="${SC_PIPELINE_PREFIX}/run_id=${HADOOP_RUN_ID}/dataset_snapshot=${SNAPSHOT_TAG}"
# Local copies of fetched evidence (target/ is ignored by Git).
FETCH_DIR="target/pipeline-runs/${ENV_NAME}-${RUN_LABEL}"
RUN_RECORD="releases/pipeline-runs/${ENV_NAME}-${RUN_LABEL}.json"

# The run prefix is known before the step only for --run-id; otherwise it is set after the step
# from the label index (step 12).
set_run_keys() {
  RUN_ID_KEY="${SC_PIPELINE_PREFIX}/run_id=${RUN_ID}"
  RUN_KEY="${RUN_ID_KEY}/dataset_snapshot=${SNAPSHOT_TAG}"
  if [[ "$STAGE" == spark ]]; then
    RUN_ID_KEY="${SPARK_OUT_KEY}/run_id=${RUN_ID}"
    RUN_KEY="$RUN_ID_KEY"
  fi
}
set_run_keys

log "run label=$RUN_LABEL"
log "run id=$RUN_ID (source $RUN_ID_SOURCE)"
log "staging prefix=s3://${B}/${STAGING_KEY}/"
log "label index prefix=s3://${B}/${INDEX_LABEL_KEY}/"
log "run prefix=s3://${B}/${RUN_KEY}/"
log "job output root=$JOB_OUTPUT_ROOT (the job writes ${JOB_OUTPUT_ROOT}/run_id=<run ID>/dataset_snapshot=${SNAPSHOT_TAG}/<job>/)"
log "job input root=$JOB_INPUT_ROOT"

S3_SSE_ARGS=()
if [[ -n "$SC_S3_KMS_KEY_ARN" ]] && ! is_placeholder SC_S3_KMS_KEY_ARN; then
  S3_SSE_ARGS=(--server-side-encryption aws:kms --ssekms-key-id "$SC_S3_KMS_KEY_ARN")
fi

# ---------------------------------------------------------------------------
# Human approval checklist (printed before any execution)
# ---------------------------------------------------------------------------
step "06 approval-checklist"
TOTAL_INSTANCES=$((PRIMARY_INSTANCE_COUNT + SC_EMR_CORE_INSTANCE_COUNT))
# Billed hours: the maximum runtime plus the idle timeout (a cluster whose steps never run, or
# whose poller died, lives at most until the idle policy ends it), rounded up to whole hours.
MAX_HOURS=$(( (SC_EMR_MAX_RUNTIME_SECONDS + SC_EMR_IDLE_TIMEOUT_SECONDS + 3599) / 3600 ))
if is_placeholder SC_COST_USD_PER_INSTANCE_HOUR || is_placeholder SC_COST_CAP_USD; then
  COST_BOUND="unknown (placeholder rate or cap)"
else
  COST_BOUND="$(awk -v n="$TOTAL_INSTANCES" -v h="$MAX_HOURS" -v r="$SC_COST_USD_PER_INSTANCE_HOUR" \
    -v e="$SC_COST_EBS_USD_PER_INSTANCE_HOUR" -v s="$SC_COST_S3_LOGS_USD_PER_RUN" \
    'BEGIN { printf "%.2f", n * h * (r + e) + s }')"
  if awk -v e="$COST_BOUND" -v c="$SC_COST_CAP_USD" 'BEGIN { exit !(e > c) }'; then
    die 4 "estimated cost bound $COST_BOUND USD exceeds SC_COST_CAP_USD=$SC_COST_CAP_USD"
  fi
fi
cat <<EOF
${MARK} ===== HUMAN APPROVAL CHECKLIST =====
${MARK}   environment           : ${ENV_NAME}
${MARK}   account               : ${SC_AWS_ACCOUNT_ID}
${MARK}   region                : ${SC_AWS_REGION} (allowed: ${ALLOWED_AWS_REGIONS[*]})
${MARK}   credentials           : ${SC_CREDENTIAL_MODE} (temporary credentials only; AKIA keys refused)
${MARK}   security groups       : primary ${SC_EMR_PRIMARY_SG_ID} / core ${SC_EMR_CORE_SG_ID} / service access ${SC_EMR_SERVICE_ACCESS_SG_ID}
${MARK}   cost ledger           : ${COST_LEDGER} (project cap ${SC_PROJECT_CAP_USD} USD; checked in the budget step before any AWS call)
${MARK}   EMR release label     : ${SC_EMR_RELEASE_LABEL} (applications: ${SC_EMR_APPLICATIONS}; job URI scheme: ${SC_JOB_URI_SCHEME})
${MARK}   instances             : primary ${PRIMARY_INSTANCE_COUNT} x ${SC_EMR_PRIMARY_INSTANCE_TYPE}, core ${SC_EMR_CORE_INSTANCE_COUNT} x ${SC_EMR_CORE_INSTANCE_TYPE} (hard maximum: 1 primary + ${HARD_MAX_CORE_INSTANCES} core)
${MARK}   step timeout          : ${SC_EMR_STEP_TIMEOUT_SECONDS} s (hard maximum ${HARD_MAX_STEP_TIMEOUT_SECONDS} s), jar fetch ${FETCH_STEP_TIMEOUT_SECONDS} s
${MARK}   maximum runtime       : ${SC_EMR_MAX_RUNTIME_SECONDS} s (hard maximum ${HARD_MAX_RUNTIME_SECONDS} s); then this run's cluster is terminated
${MARK}   termination           : --auto-terminate after the last step; ActionOnFailure=TERMINATE_CLUSTER on every step; idle auto-termination after ${SC_EMR_IDLE_TIMEOUT_SECONDS} s (hard maximum ${HARD_MAX_IDLE_TIMEOUT_SECONDS} s)
${MARK}   estimated cost bound  : ${COST_BOUND} USD = ${TOTAL_INSTANCES} instances x ${MAX_HOURS} h x (${SC_COST_USD_PER_INSTANCE_HOUR} EC2 + EMR rate supplied by the human + ${SC_COST_EBS_USD_PER_INSTANCE_HOUR} EBS allowance) USD per instance-hour + ${SC_COST_S3_LOGS_USD_PER_RUN} USD S3 and log allowance; hours = maximum runtime + idle timeout, rounded up
${MARK}   cost cap              : ${SC_COST_CAP_USD} USD (hard cap ${HARD_MAX_COST_CAP_USD} USD; account spend limit 24 USD per month)
${MARK}   subnet / roles        : ${SC_EMR_SUBNET_ID} / service ${SC_EMR_SERVICE_ROLE} / instance profile ${SC_EMR_INSTANCE_PROFILE}
${MARK}   log URI               : ${LOG_URI}
${MARK}   run label             : ${RUN_LABEL} (passed to the job as --run-id; cluster name and tags use it)
${MARK}   run ID                : ${RUN_ID} (source ${RUN_ID_SOURCE}; a derived ID is read from the label index after the step)
${MARK}   dataset snapshot      : ${SNAPSHOT_TAG}
${MARK}   staging prefix        : s3://${B}/${STAGING_LABEL_KEY}/ (must not exist; the derived run ID depends on these URIs)
${MARK}   label index prefix    : s3://${B}/${INDEX_LABEL_KEY}/ (must not exist; the job writes exactly one entry)
${MARK}   run prefix            : s3://${B}/${RUN_KEY}/ (written by the job; nothing is deleted or overwritten)
${MARK}   bounded inputs        : ${#INPUT_PATH[@]} inputs, ${TOTAL_INPUT_BYTES} bytes, plus ${EXTERNAL_BYTES} bytes of the pinned external slice (stage ${STAGE})
${MARK}   git sha / tree        : ${GIT_SHA} / ${TREE_STATE}
${MARK}   job jar               : ${JAR_PATH:-not built} sha256 ${JAR_SHA256}
${MARK}   user classpath first  : ${SC_USER_CLASSPATH_FIRST}
${MARK}   approval reference    : ${APPROVAL_REF:-none (dry run)}
${MARK} =====================================
EOF

# ---------------------------------------------------------------------------
# Budget (P12-R7, Phase 11 gate): before any AWS call, upload, or mutation, in dry run too.
# ---------------------------------------------------------------------------
step "budget"
if [[ "$COST_BOUND" =~ $DECIMAL_RE ]]; then
  RUN_ESTIMATE="$COST_BOUND"
  ESTIMATE_SOURCE="estimated cost bound"
else
  RUN_ESTIMATE="$HARD_MAX_COST_CAP_USD"
  ESTIMATE_SOURCE="per-run hard cap (the estimate is unknown)"
fi
# The shared check (scripts/lib/common.sh): per-run cap 8 USD, project cap, and the ledger.
sc_budget_check "$COST_LEDGER" "$RUN_ESTIMATE" "$SC_PROJECT_CAP_USD" || die 4 "$SC_BUDGET_ERR"
REMAINING_BUDGET="$SC_BUDGET_REMAINING"
CUMULATIVE_SPEND="$SC_BUDGET_SPEND"
log "budget: project cap ${SC_PROJECT_CAP_USD} USD - cumulative spend ${CUMULATIVE_SPEND} USD = remaining ${REMAINING_BUDGET} USD; run estimate ${RUN_ESTIMATE} USD (${ESTIMATE_SOURCE})"
log "RESULT budget ok: ${RUN_ESTIMATE} USD <= ${REMAINING_BUDGET} USD remaining"

# ---------------------------------------------------------------------------
# Pipeline approval record (Phase 14 carry-forward): --approval-ref is bound to a committed,
# human-written record. Local reads and read-only git only; before any AWS call, in dry run too.
# ---------------------------------------------------------------------------
step "approval-record"
SC_ROOT="$REPO_ROOT"
APPROVAL_RECORD_EXPECTED="${SC_APPROVAL_DIR}/${ENV_NAME}-pipeline-${RUN_LABEL}.md"
INPUTS_TEXT="$(sc_tmpfile inputs-sha-text)"
: >"$INPUTS_TEXT"
for i in "${!INPUT_PATH[@]}"; do
  printf '%s  %s\n' "${INPUT_SHA[$i]}" "${INPUT_PATH[$i]}" >>"$INPUTS_TEXT"
done
INPUTS_SORTED="$(sc_tmpfile inputs-sha-sorted)"
LC_ALL=C sort -u "$INPUTS_TEXT" >"$INPUTS_SORTED"
INPUTS_SHA256="$(sc_sha256_text <"$INPUTS_SORTED")"
log "inputs_sha256=$INPUTS_SHA256 (sha256 of one '<sha256>  <path>' line per bounded input, sorted by path)"

# check_pipeline_approval: 0 when the record matches this run; else 1 with APPROVAL_ERR set.
APPROVAL_ERR=""
APPROVAL_BY=""
APPROVAL_UTC=""
check_pipeline_approval() {
  local content f v
  APPROVAL_ERR=""
  if [[ "$APPROVAL_REF" != "$APPROVAL_RECORD_EXPECTED" ]]; then
    APPROVAL_ERR="--approval-ref '$APPROVAL_REF' is not the record of this run, $APPROVAL_RECORD_EXPECTED"
    return 1
  fi
  if ! sc_git_committed_unmodified "$APPROVAL_RECORD_EXPECTED"; then
    APPROVAL_ERR="approval record $APPROVAL_RECORD_EXPECTED is missing, untracked, not committed at HEAD, or modified (the human writes and commits it)"
    return 1
  fi
  f="$(sc_tmpfile pipeline-approval)"
  if ! git -C "$REPO_ROOT" show "HEAD:$APPROVAL_RECORD_EXPECTED" >"$f" 2>/dev/null; then
    APPROVAL_ERR="git show HEAD:$APPROVAL_RECORD_EXPECTED failed"
    return 1
  fi
  content="$(<"$f")"
  if ! _sc_record_value v "$content" label || [[ "$v" != "$RUN_LABEL" ]]; then
    APPROVAL_ERR="approval record needs exactly one line 'label: $RUN_LABEL'"; return 1
  fi
  if ! _sc_record_value v "$content" inputs_sha256 || [[ "$v" != "$INPUTS_SHA256" ]]; then
    APPROVAL_ERR="approval record needs exactly one line 'inputs_sha256: $INPUTS_SHA256'"; return 1
  fi
  if ! _sc_record_value v "$content" env || [[ "$v" != "$ENV_NAME" ]]; then
    APPROVAL_ERR="approval record needs exactly one line 'env: $ENV_NAME'"; return 1
  fi
  if ! _sc_record_value v "$content" account || [[ "$v" != "$SC_AWS_ACCOUNT_ID" ]]; then
    APPROVAL_ERR="approval record needs exactly one line 'account: <the configured SC_AWS_ACCOUNT_ID>'"; return 1
  fi
  if ! _sc_record_value v "$content" max_cost_usd || [[ ! "$v" =~ $DECIMAL_RE ]]; then
    APPROVAL_ERR="approval record needs exactly one line 'max_cost_usd: <decimal USD>'"; return 1
  fi
  if awk -v e="$RUN_ESTIMATE" -v m="$v" 'BEGIN { exit !(e > m) }'; then
    APPROVAL_ERR="the run estimate $RUN_ESTIMATE USD exceeds the approved max_cost_usd $v"; return 1
  fi
  if awk -v m="$v" -v h="$HARD_MAX_COST_CAP_USD" 'BEGIN { exit !(m > h) }'; then
    APPROVAL_ERR="the approved max_cost_usd $v exceeds the per-run hard cap $HARD_MAX_COST_CAP_USD USD"; return 1
  fi
  if ! _sc_record_value v "$content" approved_by || [[ -z "$v" ]]; then
    APPROVAL_ERR="approval record needs exactly one non-empty line 'approved_by: <name>'"; return 1
  fi
  APPROVAL_BY="$v"
  if ! _sc_record_value v "$content" approved_utc || [[ ! "$v" =~ $SC_ISO8601_RE ]]; then
    APPROVAL_ERR="approval record needs exactly one line 'approved_utc: <ISO-8601>'"; return 1
  fi
  APPROVAL_UTC="$v"
  return 0
}

log "RESULT pipeline approval record to write and commit: $APPROVAL_RECORD_EXPECTED with label: $RUN_LABEL, inputs_sha256: $INPUTS_SHA256, env: $ENV_NAME, account: ${SC_AWS_ACCOUNT_ID}, max_cost_usd: <at least $RUN_ESTIMATE, at most $HARD_MAX_COST_CAP_USD>, approved_by, approved_utc"
if [[ "$EXECUTE" == true ]]; then
  check_pipeline_approval || die 4 "$APPROVAL_ERR"
  log "approval record $APPROVAL_RECORD_EXPECTED matches this run (approved_by=$APPROVAL_BY approved_utc=$APPROVAL_UTC)"
elif [[ -n "$APPROVAL_REF" ]]; then
  if check_pipeline_approval; then
    log "dry run: approval record $APPROVAL_RECORD_EXPECTED matches this run"
  else
    warn "dry run: $APPROVAL_ERR; --execute would refuse"
  fi
else
  log "dry run: no --approval-ref; --execute needs --approval-ref $APPROVAL_RECORD_EXPECTED"
fi

# ---------------------------------------------------------------------------
# EMR steps
# ---------------------------------------------------------------------------
step "07 emr-steps"
FETCH_ARGS=(timeout "--kill-after=${KILL_AFTER_SECONDS}" "$FETCH_STEP_TIMEOUT_SECONDS"
  hadoop fs -copyToLocal "$JOB_JAR_URI" "$LOCAL_JAR")

RUN_ARGS=(timeout "--kill-after=${KILL_AFTER_SECONDS}" "$SC_EMR_STEP_TIMEOUT_SECONDS")
SPEC_FILE=""
SPEC_SHA256=""
if [[ "$STAGE" == spark ]]; then
  SPEC_FILE="$(sc_tmpfile spark-run-spec)"
  jq --arg nonce "$RUN_LABEL" --arg hadoop "${S}://${B}/${HADOOP_RUN_KEY}" \
    --arg decisions "${S}://${B}/${STAGING_KEY}/decisions" --arg out "${S}://${B}/${SPARK_OUT_KEY}" \
    --arg ckpt "${S}://${B}/${SPARK_CKPT_KEY}" \
    '.nonce = $nonce | .hadoopRunRoot = $hadoop | .decisionRoot = $decisions | .outputRoot = $out | .checkpointDir = $ckpt' \
    "$SPARK_SPEC_TEMPLATE" >"$SPEC_FILE"
  SPEC_SHA256="$(sha256_of "$SPEC_FILE")"
  log "spark run spec sha256=$SPEC_SHA256"
  cat -- "$SPEC_FILE"
  # Client deploy mode, so the step's stdout holds the driver output (SPARK_GRAPH_RUN runId=...).
  RUN_ARGS+=(spark-submit --deploy-mode client --class "$MAIN_CLASS" "$LOCAL_JAR" "${S}://${B}/${SPARK_SPEC_KEY}")
else
if [[ "$SC_USER_CLASSPATH_FIRST" == true ]]; then
  RUN_ARGS+=(env HADOOP_USER_CLASSPATH_FIRST=true)
fi
RUN_ARGS+=(hadoop jar "$LOCAL_JAR")
if [[ "$PASS_MAIN_CLASS" == true ]]; then RUN_ARGS+=("$MAIN_CLASS"); fi
if [[ "$SC_USER_CLASSPATH_FIRST" == true ]]; then
  # Generic option, parsed by ToolRunner before the pipeline arguments.
  RUN_ARGS+=(-D mapreduce.job.user.classpath.first=true)
fi
RUN_ARGS+=(--run-id "$RUN_LABEL" --output-root "$JOB_OUTPUT_ROOT" --input-root "$JOB_INPUT_ROOT")
for i in "${!INPUT_PATH[@]}"; do
  src="${INPUT_SRC[$i]}"
  RUN_ARGS+=("--${src}" "${JOB_INPUT_ROOT}/${src}/${INPUT_PATH[$i]##*/}")
done
RUN_ARGS+=(--snapshot "DBLP=${SC_SNAPSHOT_DBLP}" --snapshot "OPENALEX=${SC_SNAPSHOT_OPENALEX}"
  --snapshot "CROSSREF=${SC_SNAPSHOT_CROSSREF}" --snapshot "ORCID=${SC_SNAPSHOT_ORCID}")
fi

FETCH_STEP_NAME="${SC_PROJECT_TAG}-fetch-job-jar"
RUN_STEP_NAME="${SC_PROJECT_TAG}-${STAGE}-pipeline"
STEPS_JSON="[{\"Type\":\"CUSTOM_JAR\",\"Name\":\"${FETCH_STEP_NAME}\",\"ActionOnFailure\":\"TERMINATE_CLUSTER\",\"Jar\":\"command-runner.jar\",\"Args\":$(json_array "${FETCH_ARGS[@]}")},{\"Type\":\"CUSTOM_JAR\",\"Name\":\"${RUN_STEP_NAME}\",\"ActionOnFailure\":\"TERMINATE_CLUSTER\",\"Jar\":\"command-runner.jar\",\"Args\":$(json_array "${RUN_ARGS[@]}")}]"
log "steps json=$STEPS_JSON"

if [[ "$EXECUTE" == true ]]; then
  STEPS_FILE="$(mktemp "${TMPDIR:-/tmp}/scholarchain-emr-steps.XXXXXX")"
  printf '%s\n' "$STEPS_JSON" > "$STEPS_FILE"
  STEPS_REF="file://${STEPS_FILE}"
else
  STEPS_REF="file://<temporary steps file written at execution>"
fi

APP_ARGS=()
IFS=',' read -r -a app_names <<< "$SC_EMR_APPLICATIONS" || true
for a in ${app_names[@]+"${app_names[@]}"}; do APP_ARGS+=("Name=${a}"); done

SECURITY_ARGS=()
if [[ -n "$SC_EMR_SECURITY_CONFIGURATION" ]] && ! is_placeholder SC_EMR_SECURITY_CONFIGURATION; then
  SECURITY_ARGS=(--security-configuration "$SC_EMR_SECURITY_CONFIGURATION")
fi

TAG_ARGS=("Project=${SC_PROJECT_TAG}" "Environment=${ENV_NAME}" "RunLabel=${RUN_LABEL}" "GitSha=${GIT_SHA}"
  "Stage=${STAGE}" "DatasetSnapshot=${SNAPSHOT_TAG}" "ManagedBy=scripts/run-bounded-pipeline.sh"
  "ApprovalRef=${APPROVAL_REF:-dry-run}"
  "for-use-with-amazon-emr-managed-policies=true")
# The last tag lets AmazonEMRServicePolicy_v2 (the Terraform EMR service role) act on the cluster.
# A derived run ID is not known before the step; only a given run ID is tagged.
if [[ "$RUN_ID_SOURCE" == given ]]; then TAG_ARGS+=("RunId=${RUN_ID}"); fi

# ---------------------------------------------------------------------------
# Preflight (read-only)
# ---------------------------------------------------------------------------
step "08 preflight"
aws_capture CALLER_ACCOUNT sts get-caller-identity --region "$SC_AWS_REGION" --query Account --output text
if [[ "$EXECUTE" == true && "$CALLER_ACCOUNT" != "$SC_AWS_ACCOUNT_ID" ]]; then
  die 4 "caller account $CALLER_ACCOUNT does not match SC_AWS_ACCOUNT_ID=$SC_AWS_ACCOUNT_ID"
fi
# refuse_existing <prefix key> <what>: read-only listing; refuse if any object exists below it.
refuse_existing() {
  local prefix="$1" what="$2" found
  aws_capture found s3api list-objects-v2 --region "$SC_AWS_REGION" \
    --bucket "$B" --prefix "${prefix}/" --max-items 1 \
    --expected-bucket-owner "$SC_AWS_ACCOUNT_ID" --query 'Contents[0].Key' --output text
  if [[ "$EXECUTE" == true && -n "$found" && "$found" != "None" ]]; then
    die 4 "$what s3://${B}/${prefix}/ already exists (found $found); choose a new label or run ID"
  fi
}
if [[ "$STAGE" == spark ]]; then
  refuse_existing "$SPARK_OUT_KEY" "Spark output prefix"
  refuse_existing "$SPARK_CKPT_KEY" "Spark checkpoint prefix"
  # The Hadoop run the decisions were made for must be the one in S3.
  print_cmd "$(mode_label)" aws s3 cp --region "$SC_AWS_REGION" "s3://${B}/${HADOOP_RUN_KEY}/_run-manifest.json" -
  if [[ "$EXECUTE" == true ]]; then
    HADOOP_MANIFEST_FILE="$(sc_tmpfile hadoop-run-manifest)"
    awsp s3 cp --region "$SC_AWS_REGION" "s3://${B}/${HADOOP_RUN_KEY}/_run-manifest.json" - >"$HADOOP_MANIFEST_FILE" \
      || die 4 "Hadoop run manifest not found at s3://${B}/${HADOOP_RUN_KEY}/_run-manifest.json"
    [[ "$(sha256_of "$HADOOP_MANIFEST_FILE")" == "$HADOOP_MANIFEST_SHA" ]] \
      || die 4 "s3://${B}/${HADOOP_RUN_KEY}/_run-manifest.json differs from the run manifest the decisions were made from ($HADOOP_MANIFEST_SHA)"
    log "Hadoop run manifest sha256 matches the decision manifest"
  fi
else
  refuse_existing "$INDEX_LABEL_KEY" "label index prefix"
fi
refuse_existing "$STAGING_LABEL_KEY" "staging prefix"
if [[ "$EXECUTE" == true && -e "$FETCH_DIR" ]]; then
  die 4 "local evidence directory $FETCH_DIR already exists; choose a new label"
fi
if [[ "$EXECUTE" == true ]] && [[ -e "$RUN_RECORD" || -L "$RUN_RECORD" ]]; then
  die 4 "run record $RUN_RECORD already exists and is never overwritten; choose a new label"
fi
if [[ "$RUN_ID_SOURCE" == given ]]; then
  refuse_existing "$RUN_ID_KEY" "run prefix"
fi

# ---------------------------------------------------------------------------
# Uploads (conditional: each put fails if the key exists)
# ---------------------------------------------------------------------------
step "09 upload"
put_new() {
  local key="$1" body="$2" size=0
  local -a put=(s3api put-object --region "$SC_AWS_REGION" --bucket "$B" --key "$key" --body "$body"
    --if-none-match '*' --expected-bucket-owner "$SC_AWS_ACCOUNT_ID"
    ${S3_SSE_ARGS[@]+"${S3_SSE_ARGS[@]}"} --query ETag --output text)
  if [[ -f "$body" ]]; then size=$(( $(wc -c < "$body") )); fi
  if (( size <= LARGE_UPLOAD_BYTES )); then
    aws_run "${put[@]}"
    return 0
  fi
  # A large body needs more than the 120 s API timeout; the same guard, one bounded attempt.
  print_cmd "$(mode_label)" aws "${put[@]}"
  if [[ "$EXECUTE" == true ]]; then
    sc_dry_run_guard "aws s3api put-object"
    sc_timeout "$SC_AWS_S3_COPY_TIMEOUT" aws "${put[@]}"
  fi
}
put_new "$JAR_KEY" "${JAR_PATH:-$JAR_NAME}"
for i in "${!INPUT_PATH[@]}"; do
  if [[ -n "${INPUT_STAGED[$i]}" ]]; then
    put_new "${STAGING_KEY}/${INPUT_STAGED[$i]}" "${INPUT_FILE[$i]}"
  fi
done
if [[ "$STAGE" == spark ]]; then put_new "$SPARK_SPEC_KEY" "$SPEC_FILE"; fi

# ---------------------------------------------------------------------------
# Cluster
# ---------------------------------------------------------------------------
step "10 create-cluster"
# From here on every exit of an execute run writes the run record (pr_exit_hook), also when
# create-cluster fails after it was sent.
PR_CREATE_SENT=true
aws_capture CLUSTER_ID emr create-cluster --region "$SC_AWS_REGION" \
  --name "$CLUSTER_NAME" \
  --release-label "$SC_EMR_RELEASE_LABEL" \
  --applications "${APP_ARGS[@]}" \
  --instance-groups \
  "InstanceGroupType=MASTER,InstanceCount=${PRIMARY_INSTANCE_COUNT},InstanceType=${SC_EMR_PRIMARY_INSTANCE_TYPE}" \
  "InstanceGroupType=CORE,InstanceCount=${SC_EMR_CORE_INSTANCE_COUNT},InstanceType=${SC_EMR_CORE_INSTANCE_TYPE}" \
  --ec2-attributes "SubnetId=${SC_EMR_SUBNET_ID},InstanceProfile=${SC_EMR_INSTANCE_PROFILE},EmrManagedMasterSecurityGroup=${SC_EMR_PRIMARY_SG_ID},EmrManagedSlaveSecurityGroup=${SC_EMR_CORE_SG_ID},ServiceAccessSecurityGroup=${SC_EMR_SERVICE_ACCESS_SG_ID}" \
  --service-role "$SC_EMR_SERVICE_ROLE" \
  --log-uri "$LOG_URI" \
  ${SECURITY_ARGS[@]+"${SECURITY_ARGS[@]}"} \
  --auto-terminate \
  --auto-termination-policy "IdleTimeout=${SC_EMR_IDLE_TIMEOUT_SECONDS}" \
  --step-concurrency-level 1 \
  --steps "$STEPS_REF" \
  --tags "${TAG_ARGS[@]}" \
  --query ClusterId --output text
if [[ "$EXECUTE" == true && ! "$CLUSTER_ID" =~ $CLUSTER_ID_RE ]]; then
  CLUSTER_RAW="$CLUSTER_ID"
  CLUSTER_ID=""
  die 1 "create-cluster was sent but returned no cluster ID (got '${CLUSTER_RAW:0:100}')"
fi
CLUSTER_START="$(date +%s)"
log "cluster id=$CLUSTER_ID"

aws_capture STEP_LIST emr list-steps --region "$SC_AWS_REGION" --cluster-id "$CLUSTER_ID" \
  --query 'Steps[].[Name,Id]' --output text
RUN_STEP_ID="<dry-run>"
if [[ "$EXECUTE" == true ]]; then
  RUN_STEP_ID="$(printf '%s\n' "$STEP_LIST" | awk -F'\t' -v n="$RUN_STEP_NAME" '$1 == n { print $2 }')"
  [[ -n "$RUN_STEP_ID" ]] || die 1 "step $RUN_STEP_NAME not found on cluster $CLUSTER_ID"
fi
log "pipeline step id=$RUN_STEP_ID"

# ---------------------------------------------------------------------------
# Wait (read-only polling, bounded by the maximum runtime)
# ---------------------------------------------------------------------------
step "11 wait"
STEP_STATE="<dry-run>"
TIMED_OUT=false
if [[ "$EXECUTE" == true ]]; then
  DEADLINE=$((CLUSTER_START + SC_EMR_MAX_RUNTIME_SECONDS))
  while :; do
    STEP_STATE="$(awsp emr describe-step --region "$SC_AWS_REGION" --cluster-id "$CLUSTER_ID" \
      --step-id "$RUN_STEP_ID" --query Step.Status.State --output text)"
    log "POLL step=$RUN_STEP_ID state=$STEP_STATE elapsed=$(( $(date +%s) - CLUSTER_START ))s"
    case "$STEP_STATE" in
      COMPLETED|FAILED|CANCELLED|INTERRUPTED) break ;;
    esac
    if (( $(date +%s) >= DEADLINE )); then
      TIMED_OUT=true
      warn "maximum runtime ${SC_EMR_MAX_RUNTIME_SECONDS}s reached; terminating cluster $CLUSTER_ID created by this run"
      aws_run emr terminate-clusters --region "$SC_AWS_REGION" --cluster-ids "$CLUSTER_ID"
      break
    fi
    sleep "$SC_POLL_INTERVAL_SECONDS"
  done
else
  print_cmd DRY-RUN aws emr describe-step --region "$SC_AWS_REGION" --cluster-id "$CLUSTER_ID" \
    --step-id "$RUN_STEP_ID" --query Step.Status.State --output text
  log "dry run: would poll every ${SC_POLL_INTERVAL_SECONDS}s for at most ${SC_EMR_MAX_RUNTIME_SECONDS}s, then terminate only cluster <dry-run>"
fi

# ---------------------------------------------------------------------------
# Evidence (read-only)
# ---------------------------------------------------------------------------
step "12 evidence"
if [[ "$EXECUTE" == true ]]; then
  mkdir -p target/pipeline-runs
  mkdir "$FETCH_DIR"
  # EMR archives the logs (step stdout, job history) by the time the cluster has ended.
  END_DEADLINE=$(( $(date +%s) + CLUSTER_END_WAIT_SECONDS ))
  while :; do
    CLUSTER_STATE="$(awsp emr describe-cluster --region "$SC_AWS_REGION" --cluster-id "$CLUSTER_ID" \
      --query Cluster.Status.State --output text)"
    log "POLL cluster=$CLUSTER_ID state=$CLUSTER_STATE"
    case "$CLUSTER_STATE" in TERMINATED|TERMINATED_WITH_ERRORS) break ;; esac
    if (( $(date +%s) >= END_DEADLINE )); then
      warn "cluster $CLUSTER_ID is still $CLUSTER_STATE after ${CLUSTER_END_WAIT_SECONDS}s; check that it ends (idle auto-termination is set)"
      break
    fi
    sleep "$SC_POLL_INTERVAL_SECONDS"
  done
else
  log "dry run: would wait at most ${CLUSTER_END_WAIT_SECONDS}s for the cluster to end and keep fetched evidence in $FETCH_DIR"
fi
# fetch <S3 key> <file name in FETCH_DIR>: print the download; in execute mode run it. A missing
# object is an expected outcome: 1 with a warning, and no file is left.
fetch() {
  local key="$1" dest="$FETCH_DIR/$2"
  print_cmd "$(mode_label)" aws s3 cp --region "$SC_AWS_REGION" "s3://${B}/${key}" -
  if [[ "$EXECUTE" != true ]]; then return 0; fi
  if awsp s3 cp --region "$SC_AWS_REGION" "s3://${B}/${key}" - >"$dest"; then
    log "fetched $dest sha256=$(sha256_of "$dest")"
    return 0
  fi
  rm -f -- "$dest"
  warn "not available: s3://${B}/${key}"
  return 1
}
aws_run emr describe-step --region "$SC_AWS_REGION" --cluster-id "$CLUSTER_ID" \
  --step-id "$RUN_STEP_ID" --query Step.Status --output json
aws_run emr describe-cluster --region "$SC_AWS_REGION" --cluster-id "$CLUSTER_ID" \
  --query 'Cluster.{State:Status.State,Reason:Status.StateChangeReason,ReleaseLabel:ReleaseLabel,LogUri:LogUri,Tags:Tags}' \
  --output json
STEP_LOG_URI="${LOG_URI}${CLUSTER_ID}/steps/${RUN_STEP_ID}/"
log "step logs=${STEP_LOG_URI} (stdout.gz holds the pipeline summary with job counters; logs can lag by minutes)"
STEP_STDOUT=""
for f in stdout.gz stderr.gz; do
  print_cmd "$(mode_label)" aws s3 cp --region "$SC_AWS_REGION" "${STEP_LOG_URI}${f}" -
  if [[ "$EXECUTE" == true ]]; then
    # Captured (for the RUN_ID= fallback below) and then printed in full; never hidden.
    # P13-2-2: a missing log is an expected outcome, so the download and gunzip are plain
    # commands in the condition writing temporary files, never a command substitution (where
    # set -E would run the ERR trap on the expected failure and print a false STEP ... FAIL).
    LOG_GZ="$(sc_tmpfile step-log-gz)"
    LOG_TXT="$(sc_tmpfile step-log)"
    if awsp s3 cp --region "$SC_AWS_REGION" "${STEP_LOG_URI}${f}" - >"$LOG_GZ" \
      && gzip -dc <"$LOG_GZ" >"$LOG_TXT"; then
      LOG_TEXT="$(<"$LOG_TXT")"
      printf '%s\n' "$LOG_TEXT"
      cp -- "$LOG_TXT" "$FETCH_DIR/step-${f%.gz}.txt"
      if [[ "$f" == stdout.gz ]]; then STEP_STDOUT="$LOG_TEXT"; fi
    else
      warn "step log ${f} not available yet at ${STEP_LOG_URI}"
    fi
  fi
done

STAGE_EVIDENCE="$(sc_tmpfile stage-evidence)"
printf 'null\n' >"$STAGE_EVIDENCE"
MANIFEST_OK=false
MANIFEST_COMMIT_MATCH=false
SUMMARY_OK=false
EXPORT_OK=false
RUN_ID_FROM="none"
if [[ "$STAGE" == hadoop ]]; then
# Run ID: from the single label index entry written by the job before its first job; the
# RUN_ID= line of the step stdout is used only when the index is missing.
log "run-id lookup: label index s3://${B}/${INDEX_LABEL_KEY}/ (expected exactly one entry run_id=<run ID>/dataset_snapshot=${SNAPSHOT_TAG}.json)"
aws_capture INDEX_KEYS s3api list-objects-v2 --region "$SC_AWS_REGION" \
  --bucket "$B" --prefix "${INDEX_LABEL_KEY}/" \
  --expected-bucket-owner "$SC_AWS_ACCOUNT_ID" --query 'Contents[].Key' --output text
if [[ "$EXECUTE" == true ]]; then
  INDEX_ENTRIES=()
  if [[ -n "$INDEX_KEYS" && "$INDEX_KEYS" != "None" ]]; then
    while IFS= read -r k; do
      if [[ -n "$k" && "$k" != "None" ]]; then INDEX_ENTRIES+=("$k"); fi
    done <<< "$(printf '%s\n' "$INDEX_KEYS" | tr '\t' '\n')"
  fi
  if (( ${#INDEX_ENTRIES[@]} > 1 )); then
    die 1 "label index s3://${B}/${INDEX_LABEL_KEY}/ holds ${#INDEX_ENTRIES[@]} entries, expected exactly one: ${INDEX_ENTRIES[*]}"
  elif (( ${#INDEX_ENTRIES[@]} == 1 )); then
    INDEX_KEY="${INDEX_ENTRIES[0]}"
    INDEX_REST="${INDEX_KEY#"${INDEX_LABEL_KEY}/run_id="}"
    FOUND_RUN_ID="${INDEX_REST%%/*}"
    if [[ "$INDEX_REST" != "${FOUND_RUN_ID}/dataset_snapshot=${SNAPSHOT_TAG}.json" || ! "$FOUND_RUN_ID" =~ $RUN_ID_RE ]]; then
      die 1 "unexpected label index entry s3://${B}/${INDEX_KEY} (expected ${INDEX_LABEL_KEY}/run_id=run-<32 hex>/dataset_snapshot=${SNAPSHOT_TAG}.json)"
    fi
    print_cmd AWS aws s3 cp --region "$SC_AWS_REGION" "s3://${B}/${INDEX_KEY}" -
    INDEX_BODY="$(awsp s3 cp --region "$SC_AWS_REGION" "s3://${B}/${INDEX_KEY}" -)"
    printf '%s\n' "$INDEX_BODY"
    [[ "$INDEX_BODY" == *"$FOUND_RUN_ID"* ]] \
      || die 1 "label index entry s3://${B}/${INDEX_KEY} does not name run ID $FOUND_RUN_ID"
    RUN_ID_FROM="index"
  else
    warn "label index s3://${B}/${INDEX_LABEL_KEY}/ is empty; falling back to the RUN_ID= line of ${STEP_LOG_URI}stdout.gz"
    FOUND_RUN_ID="$(printf '%s\n' "$STEP_STDOUT" | awk -F'=' '$1 == "RUN_ID" { print $2 }')"
    [[ "$FOUND_RUN_ID" =~ $RUN_ID_RE ]] \
      || die 1 "no label index entry under s3://${B}/${INDEX_LABEL_KEY}/ and no single RUN_ID=run-<32 hex> line in ${STEP_LOG_URI}stdout.gz (step state $STEP_STATE); the run ID is unknown"
    RUN_ID_FROM="stdout"
  fi
  if [[ "$RUN_ID_SOURCE" == given && "$FOUND_RUN_ID" != "$RUN_ID" ]]; then
    die 1 "the job recorded run ID $FOUND_RUN_ID, but --run-id $RUN_ID was given"
  fi
  RUN_ID="$FOUND_RUN_ID"
  set_run_keys
  log "RESULT run-id ${RUN_ID}"
  log "RESULT run-label ${RUN_LABEL} run-id-source ${RUN_ID_SOURCE} run-id-from ${RUN_ID_FROM} run-prefix s3://${B}/${RUN_KEY}/"
else
  print_cmd DRY-RUN aws s3 cp --region "$SC_AWS_REGION" \
    "s3://${B}/${INDEX_LABEL_KEY}/run_id=${RUN_ID}/dataset_snapshot=${SNAPSHOT_TAG}.json" -
  log "dry run: would print RESULT run-id <id> from the single label index entry and use it for the checks below"
fi

else
# Stage spark: the output root is new for this label, so it holds at most one run directory.
aws_capture SPARK_RUNS s3api list-objects-v2 --region "$SC_AWS_REGION" \
  --bucket "$B" --prefix "${SPARK_OUT_KEY}/run_id=" --delimiter / \
  --expected-bucket-owner "$SC_AWS_ACCOUNT_ID" --query 'CommonPrefixes[].Prefix' --output text
if [[ "$EXECUTE" == true ]]; then
  FOUND_RUN_ID="${SPARK_RUNS#"${SPARK_OUT_KEY}/run_id="}"
  FOUND_RUN_ID="${FOUND_RUN_ID%/}"
  if [[ "$FOUND_RUN_ID" =~ $RUN_ID_RE ]]; then
    RUN_ID="$FOUND_RUN_ID"
    RUN_ID_FROM="output-prefix"
    set_run_keys
    log "RESULT run-id ${RUN_ID}"
  else
    warn "not exactly one Spark run under s3://${B}/${SPARK_OUT_KEY}/ (step state $STEP_STATE)"
  fi
fi
fi

if [[ "$EXECUTE" != true || "$RUN_ID_FROM" != none ]]; then
  # P13-2-2: a missing object is an expected outcome, so fetch runs in a condition.
  if fetch "${RUN_KEY}/_run-manifest.json" _run-manifest.json && [[ "$EXECUTE" == true ]]; then
    MANIFEST_OK=true
    MANIFEST_BODY="$(<"$FETCH_DIR/_run-manifest.json")"
    if [[ "$STAGE" == hadoop ]]; then printf '%s\n' "$MANIFEST_BODY"; fi
    if [[ "$MANIFEST_BODY" == *"$GIT_SHORT"* ]]; then
      MANIFEST_COMMIT_MATCH=true
    else
      warn "_run-manifest.json does not mention git commit $GIT_SHA; the jar may have been built from another commit"
    fi
  fi
  if fetch "${RUN_KEY}/_run-summary.json" _run-summary.json && [[ "$EXECUTE" == true ]]; then
    if jq -e --arg r "$RUN_ID" '.runId == $r' "$FETCH_DIR/_run-summary.json" >/dev/null; then
      SUMMARY_OK=true
    else
      warn "_run-summary.json does not name run ID $RUN_ID"
    fi
  fi
fi

# json_or_null <file>: the file when it holds exactly one JSON value, else null.
json_or_null() { if jq -se 'length == 1' "$1" >/dev/null 2>&1; then cat -- "$1"; else printf 'null\n'; fi; }

if [[ "$STAGE" == hadoop ]]; then
  aws_capture EXPORT_KEY s3api list-objects-v2 --region "$SC_AWS_REGION" \
    --bucket "$B" --prefix "${RUN_KEY}/j07-export/" --max-items 1 \
    --expected-bucket-owner "$SC_AWS_ACCOUNT_ID" --query 'Contents[0].Key' --output text
  if [[ "$EXECUTE" == true && -n "$EXPORT_KEY" && "$EXPORT_KEY" != "None" ]]; then EXPORT_OK=true; fi

  # Job durations: the S3 times of the run manifest and of each job's _SUCCESS marker.
  SUCCESS_QUERY="Contents[?ends_with(Key, '/_SUCCESS') || ends_with(Key, '/_run-manifest.json')].{Key: Key, LastModified: LastModified}"
  LOG_REST="${LOG_URI#s3://}"
  LOG_BUCKET="${LOG_REST%%/*}"
  JHIST_PREFIX="${LOG_REST#*/}${CLUSTER_ID}/hadoop-mapreduce/"
  print_cmd "$(mode_label)" aws s3api list-objects-v2 --region "$SC_AWS_REGION" --bucket "$B" --prefix "${RUN_KEY}/" \
    --expected-bucket-owner "$SC_AWS_ACCOUNT_ID" --query "$SUCCESS_QUERY" --output json
  print_cmd "$(mode_label)" aws s3api list-objects-v2 --region "$SC_AWS_REGION" --bucket "$LOG_BUCKET" --prefix "$JHIST_PREFIX" \
    --expected-bucket-owner "$SC_AWS_ACCOUNT_ID" --query 'Contents[].Key' --output json
  if [[ "$EXECUTE" == true ]]; then
    MARKERS="$FETCH_DIR/success-markers.json"
    awsp s3api list-objects-v2 --region "$SC_AWS_REGION" --bucket "$B" --prefix "${RUN_KEY}/" \
      --expected-bucket-owner "$SC_AWS_ACCOUNT_ID" --query "$SUCCESS_QUERY" --output json >"$MARKERS" \
      || warn "success markers not listed"
    JHIST="$FETCH_DIR/job-history-keys.json"
    awsp s3api list-objects-v2 --region "$SC_AWS_REGION" --bucket "$LOG_BUCKET" --prefix "$JHIST_PREFIX" \
      --expected-bucket-owner "$SC_AWS_ACCOUNT_ID" --query 'Contents[].Key' --output json >"$JHIST" \
      || warn "job history files not listed"
    DURATIONS="$(sc_tmpfile durations)"
    jq --arg run "${RUN_KEY}/" '
      [(. // [])[] | (.Key | ltrimstr($run)) as $k
        | select($k == "_run-manifest.json" or ($k | test("^j0[1-7]-[a-z-]+/_SUCCESS$")))
        | {job: ($k | split("/")[0]), utc: .LastModified,
           t: (.LastModified | sub("(\\.[0-9]+)?(Z|\\+00:00)$"; "Z") | fromdateiso8601)}]
      | sort_by(.t, .job) as $m
      | [range(1; $m | length) as $i | {job: $m[$i].job, finished_utc: $m[$i].utc, seconds: ($m[$i].t - $m[$i - 1].t)}]' \
      "$MARKERS" >"$DURATIONS" || warn "job durations not derived"
    # A .jhist file name holds the job ID, the submit, finish, and start times (epoch ms), the
    # finished map and reduce tasks, and the status; "-" inside a field is written as %2D.
    HISTORY="$(sc_tmpfile job-history)"
    jq '[(. // [])[] | split("/")[-1]
      | capture("^(?<job_id>job_[0-9]+_[0-9]+)-(?<submit>[0-9]{13})-[^-]*-(?<name>[^-]*)-(?<finish>[0-9]{13})-(?<maps>[0-9]+)-(?<reduces>[0-9]+)-(?<status>[A-Z]+)-[^-]*-(?<start>[0-9]{13})\\.jhist")
      | {job_id, name: (.name | gsub("%2D"; "-")), status, submit_ms: (.submit | tonumber), start_ms: (.start | tonumber),
         finish_ms: (.finish | tonumber), maps: (.maps | tonumber), reduces: (.reduces | tonumber)}]
      | unique_by(.job_id)' "$JHIST" >"$HISTORY" || warn "job history names not parsed"
    # All counters as printed by the job's summary; framework counters are kept for the record.
    COUNTERS="$(sc_tmpfile framework-counters)"
    if [[ -f "$FETCH_DIR/step-stdout.txt" ]]; then
      awk '/^--- [0-9]+\. j0[1-7]-/ { job = $3; group = ""; next }
        /^    \[[^]]*\]$/ { group = $1; gsub(/[][]/, "", group); next }
        job != "" && group != "" && group !~ /^scholarchain/ && /^      [A-Za-z0-9_.-]+ = -?[0-9]+$/ { printf "%s\t%s\t%s\t%s\n", job, group, $1, $3 }' \
        "$FETCH_DIR/step-stdout.txt" \
        | jq -Rn '[inputs | split("\t") | {job: .[0], group: .[1], name: .[2], value: (.[3] | tonumber)}]' >"$COUNTERS" \
        || warn "framework counters not parsed"
    fi
    if [[ "$SUMMARY_OK" == true && "$MANIFEST_OK" == true ]]; then
      jq -n --slurpfile s "$FETCH_DIR/_run-summary.json" --slurpfile m "$FETCH_DIR/_run-manifest.json" \
        --slurpfile d <(json_or_null "$DURATIONS") --slurpfile h <(json_or_null "$HISTORY") --slurpfile c <(json_or_null "$COUNTERS") \
        '($c[0] | if . == null or length == 0 then null else . end) as $fc
        | ($d[0] | if . == null or length == 0 then null else . end) as $du
        | ($h[0] | if . == null or length == 0 then null else . end) as $hi
        | {manifest_inputs: $m[0].manifest.inputs, manifest_parameters: $m[0].manifest.parameters,
           sources: {counters: "_run-summary.json", framework_counters: "step stdout",
                     duration_seconds: "gap between S3 LastModified of consecutive _SUCCESS markers (first: _run-manifest.json)",
                     job_history: "archived .jhist file names"},
           jobs: [$s[0].jobs[] | .name as $n
             | {name, mapTasks, reduceTasks, counters, stats,
                framework_counters: (if $fc == null then null else [$fc[] | select(.job == $n) | del(.job)] end),
                duration_seconds: (if $du == null then null else ([$du[] | select(.job == $n) | .seconds] | first) end)}],
           job_history: $hi}' >"$STAGE_EVIDENCE" || { warn "Hadoop evidence not assembled"; printf 'null\n' >"$STAGE_EVIDENCE"; }
      jq -r '(.jobs // [])[] | "JOB \(.name) maps=\(.mapTasks) reduces=\(.reduceTasks) seconds=\(.duration_seconds) shuffle_bytes=\([(.framework_counters // [])[] | select(.name == "REDUCE_SHUFFLE_BYTES") | .value] | first) rejected=\([.counters[] | select(.group == "scholarchain.pipeline" and .name == "REJECTED_RECORDS") | .value] | first)"' \
        "$STAGE_EVIDENCE" || warn "job lines not printed (the evidence is in the run record)"
    fi
  fi
else
  print_cmd "$(mode_label)" aws s3 cp --region "$SC_AWS_REGION" --recursive "s3://${B}/${RUN_KEY}/export/manifests/" "$FETCH_DIR/export-manifests/"
  if [[ "$EXECUTE" == true && "$SUMMARY_OK" == true && "$MANIFEST_OK" == true ]]; then
    mkdir "$FETCH_DIR/export-manifests"
    awsp s3 cp --region "$SC_AWS_REGION" --recursive "s3://${B}/${RUN_KEY}/export/manifests/" "$FETCH_DIR/export-manifests/" \
      || warn "export manifests not fetched"
    EXPORTS="[]"
    for f in dynamodb neptune s3 s3-vectors; do
      m="$FETCH_DIR/export-manifests/${f}.json"
      if [[ -f "$m" ]] && jq -e . "$m" >/dev/null 2>&1; then
        EXPORTS="$(jq -c --arg n "$f.json" --arg h "$(sha256_of "$m")" '. + [{name: $n, sha256: $h}]' <<<"$EXPORTS")"
      fi
    done
    if [[ "$(jq 'length' <<<"$EXPORTS")" == 4 ]] \
      && jq -e '.invariantFailureCount == 0' "$FETCH_DIR/_run-summary.json" >/dev/null \
      && jq -e --arg h "$HADOOP_RUN_ID" '.resolved.hadoopRunId == $h' "$FETCH_DIR/_run-manifest.json" >/dev/null; then
      EXPORT_OK=true
    fi
    jq -n --slurpfile s "$FETCH_DIR/_run-summary.json" --slurpfile m "$FETCH_DIR/_run-manifest.json" --argjson e "$EXPORTS" \
      '{hadoop_run_id: $m[0].resolved.hadoopRunId, er_policy_version: $m[0].resolved.erPolicyVersion,
        spark: $m[0].spark, build: $m[0].build, export_manifests: $e,
        invariant_failure_count: $s[0].invariantFailureCount, spark_statistics: $s[0].sparkStatistics,
        durations_ms: ($s[0] | with_entries(select(.key | startswith("durationMs."))))}' >"$STAGE_EVIDENCE" \
      || { warn "Spark evidence not assembled"; printf 'null\n' >"$STAGE_EVIDENCE"; }
    cat -- "$STAGE_EVIDENCE"
  fi
fi

# ---------------------------------------------------------------------------
# Result
# ---------------------------------------------------------------------------
step "13 result"
if [[ "$EXECUTE" != true ]]; then
  printf 'STEP %s DRY-RUN write the run record %s (dataset snapshot, run label and ID, cluster and step IDs, configuration, inputs, jar, output locations, start and end UTC)\n' "$CURRENT_STEP" "$RUN_RECORD"
  log "RESULT dry-run complete; no AWS, network, or terraform call was made. Re-run with --execute --approval-ref <ref> after human approval."
  step_ok
  exit 0
fi

# Run record (execute mode, proven or not; scripts/lib/pipeline-record.sh).
NOT_PROVEN=""
if [[ "$STAGE" == spark ]]; then
  if [[ "$STEP_STATE" != COMPLETED || "$EXPORT_OK" != true ]]; then
    NOT_PROVEN="the Spark run is not proven (step state $STEP_STATE, export manifests $EXPORT_OK, summary $SUMMARY_OK, manifest $MANIFEST_OK)"
  fi
elif [[ "$STEP_STATE" != COMPLETED || "$EXPORT_OK" != true || "$SUMMARY_OK" != true || "$MANIFEST_OK" != true || "$RUN_ID_FROM" != index ]]; then
  NOT_PROVEN="the run is not proven (step state $STEP_STATE, j07-export $EXPORT_OK, summary $SUMMARY_OK, manifest $MANIFEST_OK, run id from $RUN_ID_FROM)"
fi
if [[ -n "$NOT_PROVEN" ]]; then
  PR_FAIL_STEP="$CURRENT_STEP"
  PR_FAIL_REASON="$NOT_PROVEN"
  pr_write_record failed 1 || die 1 "$NOT_PROVEN; the run record was not written (printed above)"
else
  pr_write_record proven 0 || die 1 "the run is proven but its record was not written (printed above)"
fi
# Stage spark without a run directory: no run ID, and the run prefix is the output root.
if [[ "$RUN_ID_FROM" == none ]]; then
  RUN_ID=""
  RUN_KEY="$SPARK_OUT_KEY"
fi

log "RESULT run_label=$RUN_LABEL run_id=$RUN_ID run_id_source=$RUN_ID_SOURCE run_id_from=$RUN_ID_FROM cluster=$CLUSTER_ID step=$RUN_STEP_ID state=$STEP_STATE timed_out=$TIMED_OUT git_sha=$GIT_SHA jar_sha256=$JAR_SHA256"
if [[ "$STAGE" == spark ]]; then
  log "RESULT export manifests present=$EXPORT_OK run_manifest=$MANIFEST_OK manifest_commit_matches=$MANIFEST_COMMIT_MATCH run_summary=$SUMMARY_OK prefix=s3://${B}/${RUN_KEY}/ local=$FETCH_DIR"
  if [[ -z "$NOT_PROVEN" ]]; then
    log "RESULT spark-run PROVEN: $SPARK_MAIN_CLASS ran on ${SC_EMR_RELEASE_LABEL} for Hadoop run $HADOOP_RUN_ID"
    step_ok
    exit 0
  fi
  die 1 "$NOT_PROVEN; read ${STEP_LOG_URI}"
fi
log "RESULT j07-export present=$EXPORT_OK run_manifest=$MANIFEST_OK manifest_commit_matches=$MANIFEST_COMMIT_MATCH run_summary=$SUMMARY_OK prefix=s3://${B}/${RUN_KEY}/"
if [[ "$RUN_ID_FROM" != index ]]; then
  log "RESULT label index entry missing under s3://${B}/${INDEX_LABEL_KEY}/; the run ID came from ${RUN_ID_FROM}, so the run is not proven"
fi
if [[ -z "$NOT_PROVEN" ]]; then
  log "RESULT carry-over-1 PROVEN: a Hadoop job jar ran J01..J07 on ${SC_EMR_RELEASE_LABEL} (applications ${SC_EMR_APPLICATIONS}, scheme ${SC_JOB_URI_SCHEME})"
  log "RESULT carry-over-2 OBSERVED: the run succeeded with user-classpath-first=${SC_USER_CLASSPATH_FIRST}"
  step_ok
  exit 0
fi
log "RESULT carry-over-1 NOT PROVEN on ${SC_EMR_RELEASE_LABEL}; read the step logs at ${STEP_LOG_URI}"
log "RESULT carry-over-2 user-classpath-first=${SC_USER_CLASSPATH_FIRST}; a scala.* NoSuchMethodError or LinkageError in the logs points to the classpath conflict"
die 1 "$NOT_PROVEN"
