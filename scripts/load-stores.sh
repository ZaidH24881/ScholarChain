#!/usr/bin/env bash
# scripts/load-stores.sh: load one approved run into Neptune, DynamoDB, and S3 Vectors (Phase 14
# rulings D4 and E1 point 1; Phase 15 P15-R1 P0-c; docs/agent-runs/phase-15/prep-interfaces.md 5).
#
# Owner (author): infra-engineer. Executor: the human only, outside Claude Code (script-authority
# table: none). It writes to S3 and starts paid ECS tasks, so it refuses to run when CLAUDECODE is
# set, in every mode including --dry-run and --help (exit 4).
#
# What it does:
#   upload  verifies the run's export files against the approved data index, and the embedding
#           cache against its own keys, then uploads what is missing:
#             s3://<graph bucket>/<graph prefix>load/<run-id>/export/{manifests/*.json,neptune/**,load/**}
#             s3://<rag bucket>/<semantic-context prefix>embedding-cache/v1/<hex>.json
#               (decoded from the local stand-in envelope, object metadata sc-format)
#           Before: the prefixes are listed; an existing object with other bytes refuses the run
#           (exit 4), an existing equal object is skipped. The upload is one "aws s3api put-object
#           --if-none-match '*'" per object, at most 8 at a time (S3 answers 412 for an existing
#           key). After: the listing must hold every planned object with its MD5 ETag. There is no
#           delete, no sync, and no overwrite.
#   load    one ECS task ("load-stores") on the task definition revision the query service runs,
#           as the loader task role, in the app subnets with the loader security group.
#   verify  one ECS task ("verify-stores") with the same overrides.
# Default: upload, load, verify. --upload-only, --load-only, and --verify-only run one part (load
# first checks, read-only, that the upload is complete). --dry-run may be combined with them.
# Nothing is ever cleaned up, stopped, or rerun automatically.
#
# Approval: releases/approvals/<env>-load-<run-id>.md (human-owned) must be committed at HEAD and
# unmodified, with run_id, load_manifest_sha256, and data_index_sha256 equal to the data index
# target/package-data/<run-id>/data-index.json (--data-index for another path; written by
# scripts/package.sh, also with --data-index-only). No plan and no release-tree rule apply (no
# plan is involved); the Git SHA and whether the tree is dirty are recorded.
# Budget: sc_budget_check on --cost-ledger with --cost-estimate-usd (default 1.00).
# Neptune must be "available" for load and verify. The script does not start it: it prints the
# start command (the human runs it, then waits about 10 minutes) and exits 4.
#
# Records (generated, write-once, noclobber; UTC; credential_mode included):
#   releases/load-runs/<env>-<run-id>.json             the COMPLETE load: per-store expected and
#                                                      loaded counts. When it exists, another load
#                                                      is refused (exit 4).
#   releases/load-runs/<env>-<run-id>.upload-<utc>.json   a verified upload
#   releases/load-runs/<env>-<run-id>.verify-<utc>.json   a verification, passed or failed
#   releases/load-runs/<env>-<run-id>.attempt-<utc>.json  every attempt that failed after it could
#                                                      have changed AWS state, with step, reason,
#                                                      exit code, and task ARN (P15-R5). The task
#                                                      may still be running; the record says so.
# Working files (ignored by git): target/load-runs/<env>-<run-id>-<utc>/ (plan.tsv with the sha256
# of every object, task logs).
#
# Steps (markers STEP <name> START | OK | FAIL <reason> | DRY-RUN <action>): guard, args, tools,
#   outputs, approval, budget, stage, region, credentials, account, neptune, upload-inventory,
#   upload, upload-verify, upload-record, load-preflight, load-run-task, load-wait, load-logs,
#   load-record, verify-preflight, verify-run-task, verify-wait, verify-logs, verify-record, result.
#
# Timeouts: aws calls 120 s, each upload included (scripts/lib/common.sh). Task polls every 20 s, at
# most 12000 s for load (the loader's store bounds add up to 10500 s) and 900 s for verify; log reads at most 200 pages. Neptune status polling
# inside the loader task: 5000 ms x 360 polls (30 minutes) by default, set on the container;
# their product must leave at least 1800 s of the load wait. Retries: read-only calls only; never
# run-task (a --client-token makes one start idempotent at ECS), never an upload.
#
# Exit codes: 0 OK (including a dry run that passed every check); 1 failure (upload, task, parse,
# failed store or verification, wait expired); 2 usage; 3 missing prerequisite (a tool, the data
# index file); 4 refused by policy (CLAUDECODE, environment, approval, inputs that differ from the
# approved index, budget, account or Region, credentials, Neptune not available, an object with
# other bytes, an incomplete upload for --load-only, an existing COMPLETE record, a running loader
# task).
# Environment variables (names only): SC_AWS_PROFILE (profile mode, a credential_process profile;
# use it: env-mode credentials last about 15 minutes), or AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY,
# AWS_SESSION_TOKEN (env mode). Temporary credentials only.

set -Eeuo pipefail
IFS=$'\n\t'

if [[ -n "${CLAUDECODE+x}" ]]; then
  printf 'STEP guard START\n'
  printf 'STEP guard FAIL CLAUDECODE is set: load-stores.sh is human-only and refuses agent-invoked runs in every mode, including --dry-run and --help; the human runs it outside Claude Code\n' >&2
  exit 4
fi

SC_SCRIPT="load-stores"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

readonly RECORD_DIR=releases/load-runs
readonly CONTAINER=query
readonly POLL_SECONDS=20
# At least the sum of the loader's own whole-store bounds (scholarchain-store-load.conf): Neptune
# 1500 s + DynamoDB 4500 s + S3 Vectors 4500 s = 10500 s, plus 1500 s for the task start, the checks
# before the first store, and the log flush (P15-1-6). check.sh --load-selftest compares the two.
readonly LOAD_WAIT_SECONDS=12000
readonly VERIFY_WAIT_SECONDS=900
readonly LOAD_WAIT_MARGIN_SECONDS=1800
readonly MAX_LOG_PAGES=200

usage() {
  cat <<'EOF'
Usage: scripts/load-stores.sh --env <name> --run-id <run-id> --terraform-outputs <file>
                              --expect-account <12 digits> --cost-ledger <path>
                              [--run-root <dir> --data-store <dir>]
                              [--upload-only | --load-only | --verify-only] [--dry-run]

Required:
  --env <name>                 approved environment (dev)
  --run-id <run-id>            run-<32 lower-case hex>
  --terraform-outputs <file>   target/deploy/<env>-terraform-outputs.json
  --expect-account <id>        the account the caller and the outputs must match
  --cost-ledger <path>         ledger with exactly one CUMULATIVE_AWS_SPEND_USD=<decimal> line
  --run-root <dir>             local run directory, named run_id=<run-id> (not for --verify-only)
  --data-store <dir>           local rag store with the embedding cache (not for --verify-only)

Options:
  --upload-only | --load-only | --verify-only   one part (default: all three)
  --dry-run                    every local check; AWS actions are printed only
  --data-index <file>          default target/package-data/<run-id>/data-index.json
  --cost-estimate-usd <n>      default 1.00
  --neptune-poll-interval-ms <n>  1000 to 60000, default 5000
  --neptune-max-status-polls <n>  1 to 2000, default 360
  -h, --help                   this help

Human-run only: refuses to run when CLAUDECODE is set (every mode). Neptune must be available
(starting it takes about 10 minutes). No delete, no overwrite, no automatic retry of a task.
Exit codes: 0 OK, 1 failure, 2 usage, 3 missing prerequisite, 4 refused.
EOF
}

ENV_NAME=""
RUN_ID=""
RUN_ROOT=""
DATA_STORE=""
OUTPUTS_ARG=""
EXPECT_ACCOUNT=""
LEDGER=""
ESTIMATE=1.00
DATA_INDEX=""
PART=all
NEPTUNE_POLL_MS=5000
NEPTUNE_MAX_POLLS=360

set_part() {
  if [[ "$PART" != all ]]; then usage >&2; exit 2; fi
  PART="$1"
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --env|--run-id|--run-root|--data-store|--terraform-outputs|--expect-account|--cost-ledger|--cost-estimate-usd|--data-index|--neptune-poll-interval-ms|--neptune-max-status-polls)
      [[ $# -ge 2 ]] || { usage >&2; exit 2; } ;;
  esac
  case "$1" in
    --env)               ENV_NAME="$2"; shift 2 ;;
    --run-id)            RUN_ID="$2"; shift 2 ;;
    --run-root)          RUN_ROOT="$2"; shift 2 ;;
    --data-store)        DATA_STORE="$2"; shift 2 ;;
    --terraform-outputs) OUTPUTS_ARG="$2"; shift 2 ;;
    --expect-account)    EXPECT_ACCOUNT="$2"; shift 2 ;;
    --cost-ledger)       LEDGER="$2"; shift 2 ;;
    --cost-estimate-usd) ESTIMATE="$2"; shift 2 ;;
    --data-index)        DATA_INDEX="$2"; shift 2 ;;
    --neptune-poll-interval-ms) NEPTUNE_POLL_MS="$2"; shift 2 ;;
    --neptune-max-status-polls) NEPTUNE_MAX_POLLS="$2"; shift 2 ;;
    --upload-only)       set_part upload; shift ;;
    --load-only)         set_part load; shift ;;
    --verify-only)       set_part verify; shift ;;
    --dry-run)           SC_DRY_RUN=true; shift ;;
    -h|--help)           usage; exit 0 ;;
    *)                   usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init
START_UTC="$(sc_utc)"
STAMP="$(sc_utc_compact)"

# State of this run, read by the exit hook.
MUTATING=false
TASK_SENT=false
PHASE_NOW=""
TASK_ARN=""
TASK_EXIT=""
TASK_STOP_REASON=""
LOG_FILE=""
PARSED=null
GIT_SHA=""
GIT_DIRTY=unknown
TD_ARN=""
CALL_ACCOUNT=""

# base_record <status>: the fields every record of this run shares.
base_record() {
  jq -n --arg schema "scholarchain.load-run/1" --arg status "$1" --arg env "$ENV_NAME" --arg run "$RUN_ID" \
    --arg region "$SC_REGION" --arg account "$CALL_ACCOUNT" --arg sha "$GIT_SHA" --arg dirty "$GIT_DIRTY" \
    --arg cred "$SC_CREDENTIAL_MODE" --arg rec "$SC_LOAD_APPROVAL_RECORD" --arg by "$SC_LOAD_APPROVAL_BY" \
    --arg lms "${INDEX_LMS:-}" --arg dis "${INDEX_SHA:-}" --arg start "$START_UTC" --arg end "$(sc_utc)" \
    --arg phase "$PHASE_NOW" --arg task "$TASK_ARN" --arg td "$TD_ARN" --arg exit "$TASK_EXIT" \
    --arg stop "$TASK_STOP_REASON" --arg log "$LOG_FILE" --argjson parsed "$PARSED" --arg est "$ESTIMATE" '
    def nz: if . == "" then null else . end;
    {schema_version: $schema, status: $status, env: $env, run_id: $run, region: $region,
     account: ($account | nz), git_sha: ($sha | nz), git_dirty: $dirty, credential_mode: ($cred | nz),
     approval: {record: $rec, approved_by: ($by | nz), load_manifest_sha256: ($lms | nz), data_index_sha256: ($dis | nz)},
     start_utc: $start, end_utc: $end, phase: ($phase | nz), cost_estimate_usd: $est,
     task: {arn: ($task | nz), task_definition: ($td | nz), exit_code: ($exit | nz), stopped_reason: ($stop | nz), log_file: ($log | nz)},
     result: $parsed}'
}

# A run that fails once it could have changed AWS state leaves a record with its reason (P15-R5).
# shellcheck disable=SC2329 # invoked by sc_on_exit (scripts/lib/common.sh)
sc_exit_hook() {
  local doc path
  # A second Ctrl-C must not stop the record.
  trap '' INT TERM HUP
  if [[ "$MUTATING" != true || "$SC_EXIT_CODE" == 0 ]]; then return 0; fi
  path="$RECORD_DIR/${ENV_NAME}-${RUN_ID}.attempt-${STAMP}.json"
  if doc="$(trap - ERR; base_record FAILED | jq --arg step "${SC_FAIL_STEP:-$SC_STEP}" --arg reason "${SC_FAIL_REASON:-interrupted or unknown (see the output)}" --arg code "$SC_EXIT_CODE" \
      --argjson running "$(sc_task_may_be_running "$TASK_SENT" "$TASK_ARN" "$TASK_EXIT")" \
      '. + {failure: {step: $step, reason: $reason, exit_code: ($code | tonumber)},
            task_may_still_be_running: $running}')" \
    && mkdir -p -- "$RECORD_DIR" && (set -o noclobber && jq -S . <<<"$doc" >"$path"); then
    printf 'RESULT failed attempt recorded: %s\n' "$path" >&2
  else
    printf 'WARN the failed attempt could not be recorded at %s\n' "$path" >&2
  fi
  if [[ -n "$TASK_ARN" && -z "$TASK_EXIT" ]]; then
    printf 'LEFTOVER ecs-task %s may still be running; nothing is stopped automatically\n' "$TASK_ARN" >&2
  elif [[ "$TASK_SENT" == true && -z "$TASK_ARN" ]]; then
    printf 'LEFTOVER ecs-task unknown: run-task was sent but returned no task; look for it: aws ecs list-tasks --region %s --cluster %s --started-by %s\n' \
      "$SC_REGION" "$CLUSTER" "load-stores-${RUN_ID:4:12}" >&2
  fi
}
# A signal is a failure with a reason (the EXIT trap then records it).
trap 'sc_fail "interrupted by SIGINT"' INT
trap 'sc_fail "interrupted by SIGTERM"' TERM
trap 'sc_fail "interrupted by SIGHUP"' HUP

want() { [[ "$PART" == all || "$PART" == "$1" ]]; }

sc_step args
sc_check_env "$ENV_NAME"
if [[ ! "$RUN_ID" =~ $SC_RUN_ID_RE ]]; then sc_fail "--run-id must be run-<32 lower-case hex>" 2; fi
if [[ -z "$OUTPUTS_ARG" || -z "$LEDGER" ]]; then
  usage >&2
  sc_fail "--terraform-outputs and --cost-ledger are required" 2
fi
if [[ ! "$EXPECT_ACCOUNT" =~ $SC_ACCOUNT_RE ]]; then sc_fail "--expect-account must be 12 digits" 2; fi
if [[ ! "$ESTIMATE" =~ $SC_DECIMAL_RE ]]; then sc_fail "--cost-estimate-usd must be a decimal number" 2; fi
if [[ ! "$NEPTUNE_POLL_MS" =~ ^[1-9][0-9]{3,4}$ ]] || (( NEPTUNE_POLL_MS > 60000 )); then
  sc_fail "--neptune-poll-interval-ms must be an integer from 1000 to 60000" 2
fi
if [[ ! "$NEPTUNE_MAX_POLLS" =~ ^[1-9][0-9]{0,3}$ ]] || (( NEPTUNE_MAX_POLLS > 2000 )); then
  sc_fail "--neptune-max-status-polls must be an integer from 1 to 2000" 2
fi
if (( NEPTUNE_POLL_MS * NEPTUNE_MAX_POLLS / 1000 + LOAD_WAIT_MARGIN_SECONDS > LOAD_WAIT_SECONDS )); then
  sc_fail "the Neptune polling ($NEPTUNE_POLL_MS ms x $NEPTUNE_MAX_POLLS) must leave $LOAD_WAIT_MARGIN_SECONDS s of the $LOAD_WAIT_SECONDS s load wait" 2
fi
if [[ "$PART" != verify ]]; then
  if [[ -z "$RUN_ROOT" || -L "$RUN_ROOT" || ! -d "$RUN_ROOT" ]]; then sc_fail "--run-root must be an existing directory, not a symbolic link" 2; fi
  if [[ -z "$DATA_STORE" || -L "$DATA_STORE" || ! -d "$DATA_STORE" ]]; then sc_fail "--data-store must be an existing directory, not a symbolic link" 2; fi
  RUN_ROOT="$(cd "$RUN_ROOT" && pwd -P)"
  DATA_STORE="$(cd "$DATA_STORE" && pwd -P)"
  if [[ "${RUN_ROOT##*/}" != "run_id=$RUN_ID" ]]; then sc_fail "--run-root is not named run_id=$RUN_ID" 4; fi
fi
DATA_INDEX="${DATA_INDEX:-target/package-data/$RUN_ID/data-index.json}"
FINAL_RECORD="$RECORD_DIR/${ENV_NAME}-${RUN_ID}.json"
WORK_DIR="target/load-runs/${ENV_NAME}-${RUN_ID}-${STAMP}"
sc_log "part=$PART dry_run=$SC_DRY_RUN env=$ENV_NAME run_id=$RUN_ID neptune_poll=${NEPTUNE_POLL_MS}ms x $NEPTUNE_MAX_POLLS"

sc_step tools
sc_require_tools git jq awk python3
if [[ "$SC_DRY_RUN" != true ]]; then sc_require_tools aws; fi

sc_step outputs
OUTPUTS="$(sc_tmpfile outputs)"
sc_outputs_file "$OUTPUTS_ARG" "$OUTPUTS"
if [[ "$(sc_out "$OUTPUTS" environment)" != "$ENV_NAME" ]]; then sc_fail "the Terraform outputs are for another environment" 4; fi
if [[ "$(sc_out "$OUTPUTS" region)" != "$SC_REGION" ]]; then sc_fail "the Terraform outputs are for another Region" 4; fi
if [[ "$(sc_out "$OUTPUTS" account_id)" != "$EXPECT_ACCOUNT" ]]; then sc_fail "the Terraform outputs are for another account" 4; fi
GRAPH_BUCKET="$(sc_out "$OUTPUTS" bucket_names .graph)"
RAG_BUCKET="$(sc_out "$OUTPUTS" bucket_names .rag)"
GRAPH_PREFIX="$(sc_out "$OUTPUTS" storage_prefixes .graph)"
SEMANTIC_PREFIX="$(sc_out "$OUTPUTS" storage_prefixes .semantic_context)"
for p in "$GRAPH_PREFIX" "$SEMANTIC_PREFIX"; do
  if [[ ! "$p" =~ ^[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)*/$ ]]; then sc_fail "unexpected storage prefix '$p'" 4; fi
done
CLUSTER="$(sc_out "$OUTPUTS" ecs_cluster_name)"
QUERY_SERVICE="$(sc_out "$OUTPUTS" query_service_name)"
FAMILY="$(sc_out "$OUTPUTS" query_task_definition_family)"
LOADER_ROLE="$(sc_out "$OUTPUTS" role_arns .loader_task)"
BULK_ROLE="$(sc_out "$OUTPUTS" neptune_loader_role_arn)"
LOADER_SG="$(sc_out "$OUTPUTS" loader_security_group_id)"
SUBNETS="$(jq -c '.app_subnet_ids.value' "$OUTPUTS")"
NEPTUNE_ID="$(sc_out "$OUTPUTS" neptune_cluster_identifier)"
LOG_GROUP="$(sc_out "$OUTPUTS" log_group_names .query)"
sc_check_role_arn "$LOADER_ROLE" "$EXPECT_ACCOUNT"
sc_check_role_arn "$BULK_ROLE" "$EXPECT_ACCOUNT"
if [[ ! "$LOADER_SG" =~ ^sg-[0-9a-f]+$ ]] || ! jq -e 'type == "array" and length >= 1 and all(.[]; type == "string" and startswith("subnet-"))' <<<"$SUBNETS" >/dev/null; then
  sc_fail "loader_security_group_id or app_subnet_ids in the outputs is malformed" 4
fi
EXPORT_PREFIX="${GRAPH_PREFIX}load/${RUN_ID}/export/"
NETWORK="$(jq -cn --argjson s "$SUBNETS" --arg g "$LOADER_SG" '{awsvpcConfiguration: {subnets: $s, securityGroups: [$g], assignPublicIp: "DISABLED"}}')"
sc_log "export=s3://$GRAPH_BUCKET/$EXPORT_PREFIX cache=s3://$RAG_BUCKET/${SEMANTIC_PREFIX}embedding-cache/v1/"

sc_step approval
sc_git_sha GIT_SHA
sc_git_dirty GIT_DIRTY
if [[ ! -f "$DATA_INDEX" || -L "$DATA_INDEX" ]]; then
  sc_fail "data index $DATA_INDEX not found; write it with scripts/package.sh --data-index-only and the four data flags" 3
fi
INDEX_COPY="$SC_TMP/data-index.json"
cp -- "$DATA_INDEX" "$INDEX_COPY"
INDEX_SHA="$(sc_sha256 "$INDEX_COPY")"
INDEX_LMS="$(jq -r '.loadManifestSha256 // empty' "$INDEX_COPY")"
if [[ "$(jq -r '.runId // empty' "$INDEX_COPY")" != "$RUN_ID" ]]; then sc_fail "$DATA_INDEX is for another run" 4; fi
if ! sc_check_load_approval "$ENV_NAME" "$RUN_ID" "$INDEX_LMS" "$INDEX_SHA"; then sc_fail "$SC_LOAD_APPROVAL_ERR" 4; fi
sc_log "approved by $SC_LOAD_APPROVAL_RECORD; load_manifest_sha256=$INDEX_LMS data_index_sha256=$INDEX_SHA git_sha=$GIT_SHA dirty=$GIT_DIRTY"
if want load && [[ -e "$FINAL_RECORD" ]]; then
  sc_fail "$FINAL_RECORD exists: this run is already loaded COMPLETE (use --verify-only)" 4
fi

sc_step budget
if ! sc_budget_check "$LEDGER" "$ESTIMATE"; then sc_fail "$SC_BUDGET_ERR" 4; fi
sc_log "estimate=$ESTIMATE USD remaining=$SC_BUDGET_REMAINING USD"

STAGE="$SC_TMP/stage"
if [[ "$PART" != verify ]]; then
  sc_step stage
  mkdir -m 700 "$STAGE"
  rc=0
  sc_stage_load_inputs "$INDEX_COPY" "$RUN_ID" "$RUN_ROOT" "$DATA_STORE" "$SEMANTIC_PREFIX" "$STAGE" || rc=$?
  if [[ "$rc" == 4 ]]; then sc_fail "the load inputs are refused (EVIDENCE above)" 4; fi
  if [[ "$rc" != 0 ]]; then sc_fail "staging the load inputs failed (exit $rc)"; fi
  PLAN_SHA="$(sc_sha256 "$STAGE/plan.tsv")"
  for a in export cache; do
    sc_result "staged $a: $(awk -F'\t' -v a="$a" '$1 == a { n++; b += $3 } END { printf "objects=%d bytes=%.0f", n, b }' "$STAGE/plan.tsv")"
  done
  sc_result "expected counts of the load manifests: $(cat -- "$STAGE/counts.json"); plan.tsv sha256=$PLAN_SHA"
fi

sc_step region
sc_guard_region

sc_step credentials
sc_guard_credentials

sc_step account
if [[ "$SC_DRY_RUN" == true ]]; then
  sc_dry_cmd aws sts get-caller-identity --region "$SC_REGION" --query Account --output text
else
  sc_expect_account "$EXPECT_ACCOUNT"
  CALL_ACCOUNT="$EXPECT_ACCOUNT"
fi

if [[ "$PART" != upload ]]; then
  sc_step neptune
  if [[ "$SC_DRY_RUN" == true ]]; then
    sc_dry_cmd aws neptune describe-db-clusters --region "$SC_REGION" --db-cluster-identifier "$NEPTUNE_ID" --query 'DBClusters[0].Status' --output text
  else
    sc_capture NEPTUNE_STATUS aws neptune describe-db-clusters --region "$SC_REGION" --db-cluster-identifier "$NEPTUNE_ID" --query 'DBClusters[0].Status' --output text
    if [[ "$NEPTUNE_STATUS" != available ]]; then
      sc_result "Neptune $NEPTUNE_ID is $NEPTUNE_STATUS. Start it (human, if it is stopped), wait about 10 minutes, then rerun: aws neptune start-db-cluster --region $SC_REGION --db-cluster-identifier $NEPTUNE_ID"
      sc_fail "Neptune cluster $NEPTUNE_ID is '$NEPTUNE_STATUS', not available; starting takes about 10 minutes" 4
    fi
    sc_log "Neptune $NEPTUNE_ID is available"
  fi
fi

# list_area <dest> <bucket> <prefix>: [[key, etag], ...] (read-only; the CLI pages).
list_area() {
  local json
  sc_capture json aws s3api list-objects-v2 --region "$SC_REGION" --bucket "$2" --prefix "$3" \
    --expected-bucket-owner "$EXPECT_ACCOUNT" --query 'Contents[].[Key,ETag]' --output json
  printf '%s\n' "$json" >"$1"
}

# inventory: compare the plan with S3; refuse other bytes. Sets N_MISSING (both areas).
N_MISSING=0
inventory() {
  local a bucket prefix
  N_MISSING=0
  for a in export cache; do
    if [[ "$a" == export ]]; then bucket="$GRAPH_BUCKET"; prefix="$EXPORT_PREFIX"; else bucket="$RAG_BUCKET"; prefix="$SEMANTIC_PREFIX"; fi
    if [[ "$a" == cache ]]; then
      list_area "$SC_TMP/list-$a.json" "$bucket" "${prefix}embedding-cache/v1/"
    else
      list_area "$SC_TMP/list-$a.json" "$bucket" "$prefix"
    fi
    sc_compare_listing "$STAGE/plan.tsv" "$a" "$prefix" "$SC_TMP/list-$a.json" "$SC_TMP/missing-$a" "$SC_TMP/conflict-$a"
    if [[ -s "$SC_TMP/conflict-$a" ]]; then
      printf 'EVIDENCE objects with other bytes in s3://%s (first 20):\n' "$bucket" >&2
      head -n 20 "$SC_TMP/conflict-$a" >&2
      sc_fail "s3://$bucket holds $(wc -l <"$SC_TMP/conflict-$a" | tr -d ' ') planned object(s) with other bytes; an overwrite is refused" 4
    fi
    sc_log "s3://$bucket/$prefix: $(wc -l <"$SC_TMP/missing-$a" | tr -d ' ') planned object(s) missing, the rest equal"
    N_MISSING=$((N_MISSING + $(wc -l <"$SC_TMP/missing-$a" | tr -d ' ')))
  done
}

# upload_area <area> <bucket> <prefix> [metadata]: upload the missing staged files only.
upload_area() {
  local a="$1" bucket="$2" prefix="$3" meta="${4:-}"
  if [[ ! -s "$SC_TMP/missing-$a" ]]; then sc_log "$a: nothing to upload"; return 0; fi
  sc_cmd_line aws s3api put-object --region "$SC_REGION" --bucket "$bucket" --key "$prefix<key>" --body "<staged $a file>" --if-none-match '*' --expected-bucket-owner "$EXPECT_ACCOUNT"
  if ! sc_put_missing "$STAGE/$a" "$bucket" "$prefix" "$SC_TMP/missing-$a" "$EXPECT_ACCOUNT" "$meta"; then
    sc_fail "a conditional upload to s3://$bucket/$prefix failed (EVIDENCE above); objects already uploaded stay, and a rerun skips equal ones"
  fi
}

if [[ "$SC_DRY_RUN" == true && "$PART" != verify ]]; then
  sc_step upload-inventory
  sc_dry_cmd aws s3api list-objects-v2 --region "$SC_REGION" --bucket "$GRAPH_BUCKET" --prefix "$EXPORT_PREFIX" --expected-bucket-owner "$EXPECT_ACCOUNT"
  sc_dry_cmd aws s3api list-objects-v2 --region "$SC_REGION" --bucket "$RAG_BUCKET" --prefix "${SEMANTIC_PREFIX}embedding-cache/v1/" --expected-bucket-owner "$EXPECT_ACCOUNT"
  if want upload; then
    sc_step upload
    sc_dry_cmd aws s3api put-object --region "$SC_REGION" --bucket "$GRAPH_BUCKET" --key "$EXPORT_PREFIX<key>" --body "<staged export file>" --if-none-match '*' --expected-bucket-owner "$EXPECT_ACCOUNT" --output json
    sc_dry_cmd aws s3api put-object --region "$SC_REGION" --bucket "$RAG_BUCKET" --key "$SEMANTIC_PREFIX<key>" --body "<staged cache file>" --if-none-match '*' --expected-bucket-owner "$EXPECT_ACCOUNT" --metadata sc-format=embedding-cache-entry-v1 --output json
    sc_dry_note "one put-object per missing object, at most $SC_PUT_CONCURRENCY at a time"
    sc_step upload-verify
    sc_dry_note "list both prefixes again; every planned object must be there with its MD5 ETag"
    sc_step upload-record
    sc_dry_note "write $RECORD_DIR/${ENV_NAME}-${RUN_ID}.upload-<utc>.json"
  else
    sc_dry_note "refuse (exit 4) when a planned object is missing"
  fi
elif [[ "$PART" != verify ]]; then
  mkdir -p -- "$WORK_DIR"
  cp -- "$STAGE/plan.tsv" "$WORK_DIR/plan.tsv"
  sc_step upload-inventory
  inventory
  if want upload; then
    sc_step upload
    PHASE_NOW=upload
    MUTATING=true
    UPLOADED="$N_MISSING"
    upload_area export "$GRAPH_BUCKET" "$EXPORT_PREFIX"
    upload_area cache "$RAG_BUCKET" "$SEMANTIC_PREFIX" sc-format=embedding-cache-entry-v1
    sc_step upload-verify
    inventory
    if [[ "$N_MISSING" != 0 ]]; then sc_fail "$N_MISSING planned object(s) are missing after the upload"; fi
    sc_step upload-record
    DOC="$(base_record UPLOADED | jq --arg sha "$PLAN_SHA" --arg plan "$WORK_DIR/plan.tsv" --argjson n "$UPLOADED" \
      --arg e "s3://$GRAPH_BUCKET/$EXPORT_PREFIX" --arg c "s3://$RAG_BUCKET/$SEMANTIC_PREFIX" --rawfile t "$STAGE/plan.tsv" '
      ($t | split("\n") | map(select(length > 0) | split("\t"))) as $rows
      | def area($a): [$rows[] | select(.[0] == $a)] | {objects: length, bytes: (map(.[2] | tonumber) | add // 0)};
      .upload = {plan_sha256: $sha, plan_file: $plan, uploaded_now: $n, already_present: (($rows | length) - $n),
        export: (area("export") + {prefix: $e, files: [$rows[] | select(.[0] == "export") | {key: .[1], bytes: (.[2] | tonumber), sha256: .[3]}]}),
        embedding_cache: (area("cache") + {prefix: $c})}')"
    sc_write_new_json "$RECORD_DIR/${ENV_NAME}-${RUN_ID}.upload-${STAMP}.json" "$DOC"
    MUTATING=false
    sc_result "upload verified: uploaded=$UPLOADED plan_sha256=$PLAN_SHA record=$RECORD_DIR/${ENV_NAME}-${RUN_ID}.upload-${STAMP}.json"
  elif [[ "$N_MISSING" != 0 ]]; then
    sc_fail "$N_MISSING planned object(s) are not uploaded; run --upload-only first" 4
  fi
fi

# read_task_log <stream> <dest>: every message of the stream, one per line (bounded pages).
read_task_log() {
  local stream="$1" dest="$2" out err token="" next page
  local -a extra
  : >"$dest"
  for ((page = 1; page <= MAX_LOG_PAGES; page++)); do
    extra=()
    if [[ -n "$token" ]]; then extra=(--next-token "$token"); fi
    if ! sc_try out err aws logs get-log-events --region "$SC_REGION" --log-group-name "$LOG_GROUP" \
      --log-stream-name "$stream" --start-from-head --limit 10000 --output json ${extra[@]+"${extra[@]}"}; then
      printf 'EVIDENCE %s\n' "$err" >&2
      return 1
    fi
    jq -r '.events[].message' <<<"$out" >>"$dest"
    next="$(jq -r '.nextForwardToken // empty' <<<"$out")"
    if [[ -z "$next" || "$next" == "$token" ]]; then return 0; fi
    token="$next"
  done
  sc_warn "the task log has more than $MAX_LOG_PAGES pages; the rest is not read"
}

# run_loader_task <load|verify> <wait seconds> <final line regex> <command word...>: one ECS task,
# started once, waited for, and its log saved. Sets TASK_ARN, TASK_EXIT, TASK_STOP_REASON, LOG_FILE.
run_loader_task() {
  local label="$1" wait="$2" marker="$3" overrides started out n id deadline status i
  shift 3
  PHASE_NOW="$label"
  TASK_SENT=false
  TASK_ARN=""
  TASK_EXIT=""
  TASK_STOP_REASON=""
  LOG_FILE=""
  PARSED=null
  overrides="$(sc_loader_overrides "$CONTAINER" "$LOADER_ROLE" "$BULK_ROLE" "$NEPTUNE_POLL_MS" "$NEPTUNE_MAX_POLLS" "$@")"
  started="load-stores-${RUN_ID:4:12}"

  sc_step "$label-preflight"
  if [[ "$SC_DRY_RUN" == true ]]; then
    sc_dry_cmd aws ecs describe-services --region "$SC_REGION" --cluster "$CLUSTER" --services "$QUERY_SERVICE" --query 'services[0].taskDefinition' --output text
    sc_dry_cmd aws ecs list-tasks --region "$SC_REGION" --cluster "$CLUSTER" --started-by "$started" --output json
    sc_step "$label-run-task"
    sc_dry_cmd aws ecs run-task --region "$SC_REGION" --cluster "$CLUSTER" --task-definition "$FAMILY:<revision of the query service>" --launch-type FARGATE --platform-version LATEST --count 1 --network-configuration "$NETWORK" --overrides "$overrides" --started-by "$started" --client-token "<utc>-$label" --propagate-tags TASK_DEFINITION --enable-ecs-managed-tags --output json
    sc_step "$label-wait"
    sc_dry_note "poll aws ecs describe-tasks every $POLL_SECONDS s, at most $wait s"
    sc_step "$label-logs"
    sc_dry_note "aws logs get-log-events of $LOG_GROUP, stream $CONTAINER/$CONTAINER/<task id>"
    sc_step "$label-record"
    if [[ "$label" == load ]]; then
      sc_dry_note "write $FINAL_RECORD (COMPLETE) or an attempt record"
    else
      sc_dry_note "write $RECORD_DIR/${ENV_NAME}-${RUN_ID}.verify-<utc>.json"
    fi
    return 0
  fi
  sc_capture TD_ARN aws ecs describe-services --region "$SC_REGION" --cluster "$CLUSTER" --services "$QUERY_SERVICE" --query 'services[0].taskDefinition' --output text
  if [[ "$TD_ARN" != *":task-definition/$FAMILY:"* ]]; then sc_fail "the query service runs $TD_ARN, not a revision of $FAMILY" 4; fi
  sc_capture out aws ecs describe-task-definition --region "$SC_REGION" --task-definition "$TD_ARN" --query 'taskDefinition.containerDefinitions[].{name: name, image: image}' --output json
  if ! jq -e --arg c "$CONTAINER" 'any(.[]; .name == $c)' <<<"$out" >/dev/null; then sc_fail "$TD_ARN has no container named $CONTAINER"; fi
  sc_log "task definition $TD_ARN: $(jq -c . <<<"$out")"
  sc_capture out aws ecs list-tasks --region "$SC_REGION" --cluster "$CLUSTER" --started-by "$started" --output json
  if [[ "$(jq '.taskArns | length' <<<"$out")" != 0 ]]; then
    sc_fail "a loader task of this run is already active: $(jq -r '.taskArns | join(" ")' <<<"$out")" 4
  fi

  sc_step "$label-run-task"
  mkdir -p -- "$WORK_DIR"
  MUTATING=true
  sc_result "overrides $overrides"
  # Never retried: run-task is not an idempotent read (sc_capture makes one attempt). From here until
  # its task ARN is known, a failure (for example a timeout) leaves it unknown whether a task runs.
  TASK_SENT=true
  sc_capture out aws ecs run-task --region "$SC_REGION" --cluster "$CLUSTER" --task-definition "$TD_ARN" \
    --launch-type FARGATE --platform-version LATEST --count 1 --network-configuration "$NETWORK" \
    --overrides "$overrides" --started-by "$started" --client-token "${STAMP}-$label" \
    --propagate-tags TASK_DEFINITION --enable-ecs-managed-tags --output json
  TASK_ARN="$(jq -r '.tasks[0].taskArn // empty' <<<"$out")"
  if [[ -z "$TASK_ARN" ]]; then
    printf 'EVIDENCE run-task failures: %s\n' "$(jq -c '.failures' <<<"$out")" >&2
    sc_fail "run-task started no task"
  fi
  id="${TASK_ARN##*/}"
  sc_result "$label task $TASK_ARN"

  sc_step "$label-wait"
  deadline=$(( $(date +%s) + wait ))
  status=""
  while :; do
    sc_capture out aws ecs describe-tasks --region "$SC_REGION" --cluster "$CLUSTER" --tasks "$TASK_ARN" --output json
    n="$(jq -r '.tasks[0].lastStatus // "MISSING"' <<<"$out")"
    if [[ "$n" != "$status" ]]; then sc_log "$(sc_utc) task $id $n"; status="$n"; fi
    if [[ "$status" == STOPPED ]]; then break; fi
    if (( $(date +%s) >= deadline )); then
      sc_result "to stop it (human): aws ecs stop-task --region $SC_REGION --cluster $CLUSTER --task $id"
      sc_fail "the $label task did not stop within $wait s (last status $status); it is not stopped automatically"
    fi
    sleep "$POLL_SECONDS"
  done
  TASK_EXIT="$(jq -r --arg c "$CONTAINER" '[.tasks[0].containers[] | select(.name == $c) | .exitCode][0] // "none"' <<<"$out")"
  TASK_STOP_REASON="$(jq -r '[.tasks[0].stopCode, .tasks[0].stoppedReason] | map(select(. != null)) | join(": ")' <<<"$out")"
  sc_result "$label task stopped: exit=$TASK_EXIT reason=$TASK_STOP_REASON"

  sc_step "$label-logs"
  LOG_FILE="$WORK_DIR/$label-task.log"
  for i in 1 2 3 4 5 6; do
    if read_task_log "$CONTAINER/$CONTAINER/$id" "$LOG_FILE" && grep -E -q -e "$marker" "$LOG_FILE"; then break; fi
    if [[ "$i" == 6 ]]; then sc_warn "no line matching '$marker' in the task log"; else sleep 10; fi
  done
  sc_result "task log $LOG_FILE lines=$(wc -l <"$LOG_FILE" | tr -d ' ') sha256=$(sc_sha256 "$LOG_FILE")"
  grep -E -e 'LOAD store=|LOAD_DETAIL|LOAD_RESULT|VERIFY store=|VERIFY_DETAIL|VERIFY_RESULT' "$LOG_FILE" || true
}

if want load; then
  run_loader_task load "$LOAD_WAIT_SECONDS" 'LOAD_RESULT status=' \
    load-stores --run-id "$RUN_ID" --export-prefix "s3://$GRAPH_BUCKET/$EXPORT_PREFIX" --stores neptune,dynamodb,s3-vectors
  if [[ "$SC_DRY_RUN" != true ]]; then
    sc_step load-record
    PARSED="$(sc_parse_load_log "$LOG_FILE" "$STAGE/counts.json" "$RUN_ID")"
    jq -r '.stores[] | "RESULT store=\(.store) expected=\(.expected) loaded=\(.loaded) rejected=\(.rejected) status=\(.status) manifest_expected=\(.manifest_expected)"' <<<"$PARSED"
    if ! jq -e 'all(.stores[]; .manifest_expected == .expected)' <<<"$PARSED" >/dev/null; then
      sc_warn "a store's expected count differs from expectedCounts of its load manifest (recorded, see manifest_expected)"
    fi
    if [[ "$TASK_EXIT" != 0 || "$(jq -r '.complete' <<<"$PARSED")" != true ]]; then
      sc_fail "the load is not COMPLETE: task exit $TASK_EXIT; $(jq -r '.problems | join("; ")' <<<"$PARSED")"
    fi
    DOC="$(base_record COMPLETE | jq --arg sha "$PLAN_SHA" '. + {upload_plan_sha256: $sha}')"
    sc_write_new_json "$FINAL_RECORD" "$DOC"
    MUTATING=false
    sc_result "load record $FINAL_RECORD sha256=$(sc_sha256 "$FINAL_RECORD")"
  fi
fi

if want verify; then
  run_loader_task verify "$VERIFY_WAIT_SECONDS" 'VERIFY_RESULT status=' verify-stores --run-id "$RUN_ID"
  if [[ "$SC_DRY_RUN" != true ]]; then
    sc_step verify-record
    PARSED="$(sc_parse_verify_log "$LOG_FILE" "$RUN_ID")"
    VERIFY_STATUS=VERIFY_FAILED
    if [[ "$TASK_EXIT" == 0 && "$(jq -r '.passed' <<<"$PARSED")" == true ]]; then VERIFY_STATUS=VERIFIED; fi
    VERIFY_RECORD="$RECORD_DIR/${ENV_NAME}-${RUN_ID}.verify-${STAMP}.json"
    DOC="$(base_record "$VERIFY_STATUS")"
    sc_write_new_json "$VERIFY_RECORD" "$DOC"
    MUTATING=false
    sc_result "verify record $VERIFY_RECORD status=$VERIFY_STATUS"
    if [[ "$VERIFY_STATUS" != VERIFIED ]]; then
      sc_fail "verification failed: task exit $TASK_EXIT; $(jq -r '.problems | join("; ")' <<<"$PARSED")"
    fi
  fi
fi

sc_step result
if [[ "$SC_DRY_RUN" == true ]]; then
  sc_result "dry run passed: part=$PART run_id=$RUN_ID (nothing was sent)"
else
  sc_result "done: part=$PART run_id=$RUN_ID start=$START_UTC end=$(sc_utc) credential_mode=$SC_CREDENTIAL_MODE"
fi
sc_step_done
