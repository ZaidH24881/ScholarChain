#!/usr/bin/env bash
# scripts/run-experiment.sh: execute one approved experiment manifest (P13-R9).
#
# Owner (author): infra-engineer. Executor: the human only, outside Claude Code (script-authority
# table: none; Phase 12 rulings-04 item 3). It runs cloud experiments that spend money and change
# AWS state, so it refuses to run when CLAUDECODE is set, in every mode including --dry-run and
# --help (exit 4). experiment-engineer prepares the exact command and, after the human runs it,
# derives tables and plots from the recorded raw results.
#
# Manifest contract: experiments/schema/experiment-manifest.schema.json (experiment-engineer).
# The shared validator sc_validate_experiment_manifest (scripts/lib/common.sh) runs in full mode:
#   - the schema and its cross-field rules (experiment_id = file name; cost_estimate_usd <=
#     max_cost_usd; approval oneOf: {"status":"not-approved"} with no other key, or
#     {"status":"approved","record":"releases/approvals/dev-experiment-<experiment_id>.md"});
#   - approval.status approved (a not-approved manifest, such as
#     experiments/manifests/example-query-load.json, is refused with exit 4, dry run included);
#   - the manifest is experiments/manifests/<id>.json, committed at HEAD and unmodified;
#   - the approval record is committed and unmodified and holds experiment_id, manifest_sha256
#     (= the sha256 of the committed manifest), env: dev, approved_by, approved_utc, and
#     max_cost_usd (= resource_limits.max_cost_usd), one line each;
#   - cost_estimate_usd <= max_cost_usd <= 8, and max_cost_usd fits the remaining budget of the
#     cost ledger (sc_budget_check, the same code as run-bounded-pipeline.sh);
#   - a clean Git tree.
#
# Kinds implemented by runner v2 (others exit 4 "kind not implemented by runner v2"; no result is
# ever faked):
#   pipeline    starts the Terraform EMR state machine (output pipeline_state_machine_arn) once
#               with the input {"runLabel": <run-id>, "steps": [{"Name": parameters.step_name,
#               "HadoopJarStep": {"Jar": "command-runner.jar", "Args": parameters.step_args}}]},
#               then polls describe-execution every 30 s; at max_duration_minutes it calls
#               stop-execution once (the state machine's idle auto-termination, <= 900 s, ends the
#               cluster after a stop). Bounds: the configured EMR instance maximum in
#               infra/terraform/environments/<env>.tfvars (emr_max_instances) must be <=
#               max_emr_instances, else exit 4.
#   query-load  bounded concurrent POST /v1/query (mode sync) requests: for each
#               parameters.concurrency_levels entry c (1 <= c <= max_concurrency), warmup_requests
#               + requests_per_level requests in batches of c parallel curl processes, each with
#               --max-time parameters.request_timeout_seconds (1..120, default 30), think_time_ms
#               between batches. The total must be <= max_requests and <= max_llm_calls (each
#               query makes at least one model call; the service's own spend cap is the hard
#               bound), and the configured query_max_count in the tfvars must be <=
#               max_ecs_tasks, else exit 4. Questions: parameters.questions (array of strings) or
#               question_set "smoke" (a fixed built-in set). Every latency and status is recorded.
#   http-load   (Phase 15; scripts/lib/experiment-http-load.sh) the committed load generator
#               load-tests/loadgen.py runs parameters.phases. In parallel the runner polls ecs
#               describe-services every 15 s; after the load it waits 300 s and collects the scaling
#               activities, the service events, and the manifest's metrics (60 s periods; window =
#               the run plus 300 s). Bounds: max_requests <= 300000, max_llm_calls <= 20,
#               max_ecs_tasks <= 8 (>= query_max_count + 2 x reader_max_count of the tfvars or the
#               variable defaults), max_concurrency <= 100, phases <=
#               max_duration_minutes (the load is stopped there; the 300 s tail and the collection
#               come after it). Runner and load generator both enforce max_requests and
#               max_llm_calls. A run of more than 600 s needs SC_AWS_PROFILE (profile mode):
#               exported credentials would expire before the last poll (exit 4).
#               Optional parameters.actions (Experiment F; at most 5): {"name", "type":
#               "ecs-stop-task", "service": graph|evidence, "offset_seconds"}. The runner only PRINTS
#               the exact aws ecs stop-task command and records when the human presses Enter (a
#               terminal on standard input is required; 300 s timeout); the human runs it. This kind
#               never mutates AWS.
#               The load generator gets the API key only in the environment variable
#               SC_EXPERIMENT_API_KEY, and no AWS credentials.
# Placeholder metric dimensions: a value of the form UNRESOLVED-<...> is resolved from the
# Terraform outputs file (ApiId: the host label of api_endpoint; ClusterName: ecs_cluster_name;
# ServiceName: the query, graph, or evidence service that the placeholder names;
# DBClusterIdentifier: neptune_cluster_identifier); any other unresolvable placeholder is refused
# (exit 4). The resolved values are in run-record.json.
#
# Evidence: experiments/<experiment_id>/raw/<run-id>/ (append-only: an existing run directory is
# refused): run-record.json (commit SHA, manifest sha256, approval record, resource limits, start
# and end UTC, Region, run IDs, metric locations: namespace, metric, dimensions, stat, period,
# time window; log groups; S3 prefixes) and the raw results (query-load: requests.tsv; pipeline:
# execution.json and start-execution.json; http-load: the files listed in the header of
# scripts/lib/experiment-http-load.sh, each with its sha256 in run-record.json http_load.raw_files).
#
# Steps (markers STEP <name> START | OK | FAIL <reason> | DRY-RUN <action>):
#   guard, args, tools, manifest-structure, manifest-approval, kind, outputs, limits, region,
#   credentials, run-id, account, run-dir, run, run-record.
# Every refusal check (approval, budget, and tree in manifest-approval; Region; account) runs
# before run-dir creates the append-only raw directory (P13-1-B08-14).
#
# Run status (P13-1-B08-14), in run-record.json "status" with an "expectations" object:
#   completed  every step met its recorded expectation: query-load, every planned request was sent
#              and answered HTTP 200; pipeline, the execution status is SUCCEEDED; http-load, see
#              exp_http_status in scripts/lib/experiment-http-load.sh. Exit 0.
#   partial    http-load: some requests answered 200 and any expectation was missed (including a
#              failed poll or collection read, or an unconfirmed action); query-load: some requests answered 200 and some did not, or the deadline
#              stopped the run before every planned request was sent. Exit 0 with a WARN (a failure
#              rate under load is a legitimate experimental result; the counts are recorded).
#   failed     query-load: no request answered 200 (every request failed); http-load: the
#              same, or a runner bound was exceeded; pipeline: any final
#              status other than SUCCEEDED, including a stop at max_duration_minutes. Exit 1.
# A run that aborts after the raw directory was created (for example a failed AWS call) still
# writes run-record.json, status failed, with "aborted": {step, exit_code} (an EXIT hook); a run
# is never silently discarded.
#
# Terraform outputs: --terraform-outputs target/deploy/<env>-terraform-outputs.json, the
# non-sensitive outputs that deploy.sh and rollback.sh write after every successful apply
# (P13-1-B08-4). This script never runs terraform.
# --dry-run (P13-R2): every local check above runs; the account check, the run, and the record
# are printed as DRY-RUN (API key redacted). No AWS, network, or terraform call. Exit 0, or 4.
#
# Timeouts: aws calls 120 s (scripts/lib/common.sh); each query --max-time; the whole run
# max_duration_minutes. Retries: only the read-only describe-execution and sts calls; never
# start-execution, stop-execution, or a query.
#
# Exit codes: 0 OK; 1 failure; 2 usage; 3 missing prerequisite; 4 refused by policy
# (CLAUDECODE, not approved, record mismatch, budget, dirty tree, bounds, kind not implemented,
# unresolvable dimension, existing run directory, account or Region).
# Environment variables (names only): SC_EXPERIMENT_API_KEY (query-load, http-load; --execute; never
# printed); SC_AWS_PROFILE (profile mode, human ruling C1: a credential_process profile name,
# ^[A-Za-z0-9_.-]{1,64}$; AWS_PROFILE is exported and any exported AWS_ACCESS_KEY_ID,
# AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN, and AWS_CREDENTIAL_EXPIRATION are cleared for the
# run), or, without it (env mode), AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN
# (--execute). Temporary credentials only in both modes (AKIA refused, exit 4; a missing session
# token in profile mode exits 4; a malformed SC_AWS_PROFILE exits 2); the log prints
# "[run-experiment] credential mode: profile (<name>)" or "[run-experiment] credential mode: env".

set -Eeuo pipefail
IFS=$'\n\t'

if [[ -n "${CLAUDECODE+x}" ]]; then
  printf 'STEP guard START\n'
  printf 'STEP guard FAIL CLAUDECODE is set: run-experiment.sh is human-only and refuses agent-invoked runs in every mode, including --dry-run and --help; the human runs it outside Claude Code\n' >&2
  exit 4
fi

SC_SCRIPT="run-experiment"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"
# shellcheck source-path=SCRIPTDIR source=lib/experiment-http-load.sh
source "$SCRIPT_DIR/lib/experiment-http-load.sh"

readonly RUNNER_VERSION=2
readonly RUN_ID_RE='^[a-z0-9][a-z0-9-]{2,79}$'
readonly POLL_SECONDS=30
readonly MAX_STEP_ARGS=60
readonly -a SMOKE_QUESTIONS=(
  "Which researchers have the most distinct coauthors?"
  "Which collaboration communities are the largest in the most recent window?"
  "Which researchers bridge the most collaboration communities?"
)

usage() {
  cat <<'EOF'
Usage: scripts/run-experiment.sh --env <name> --manifest experiments/manifests/<id>.json
                                 --cost-ledger <path> --terraform-outputs <file>
                                 (--dry-run | --execute) [--run-id <id>]

Required:
  --env <name>                 approved environment (dev)
  --manifest <path>            an approved, committed manifest under experiments/manifests/
  --cost-ledger <path>         ledger with exactly one CUMULATIVE_AWS_SPEND_USD=<decimal> line
  --terraform-outputs <file>   target/deploy/<env>-terraform-outputs.json (non-sensitive outputs,
                               written by deploy.sh and rollback.sh after every
                               successful apply)
  --dry-run | --execute        exactly one

Options:
  --run-id <id>                [a-z0-9-], 3 to 80 characters (default:
                               <experiment_id>-<utc>-<git sha12>)
  -h, --help                   this help

Human-run only: refuses to run when CLAUDECODE is set (every mode). Refuses any manifest that is
not approved by a committed approval record (P13-R9).
Credentials: SC_AWS_PROFILE=<profile> (profile mode: a credential_process profile; exported keys
are cleared for the run) or exported temporary credentials (env mode). Temporary credentials only,
AKIA refused. Log line: credential mode: profile (<name>) | env.
Run status: completed (exit 0), partial (exit 0, WARN), failed (exit 1; run-record.json is
still written).
Exit codes: 0 OK, 1 failure, 2 usage, 3 missing prerequisite, 4 refused.
EOF
}

ENV_NAME=""
MANIFEST=""
LEDGER=""
OUTPUTS_ARG=""
RUN_ID=""
MODE=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)               [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    --manifest)          [[ $# -ge 2 ]] || { usage >&2; exit 2; }; MANIFEST="$2"; shift 2 ;;
    --cost-ledger)       [[ $# -ge 2 ]] || { usage >&2; exit 2; }; LEDGER="$2"; shift 2 ;;
    --terraform-outputs) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; OUTPUTS_ARG="$2"; shift 2 ;;
    --run-id)            [[ $# -ge 2 ]] || { usage >&2; exit 2; }; RUN_ID="$2"; shift 2 ;;
    --dry-run)           if [[ -n "$MODE" ]]; then usage >&2; exit 2; fi; MODE=dry-run; shift ;;
    --execute)           if [[ -n "$MODE" ]]; then usage >&2; exit 2; fi; MODE=execute; shift ;;
    -h|--help)           usage; exit 0 ;;
    *)                   usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init
if [[ "$MODE" == dry-run ]]; then SC_DRY_RUN=true; fi
START_UTC="$(sc_utc)"

sc_step args
sc_check_env "$ENV_NAME"
if [[ -z "$MODE" ]]; then usage >&2; sc_fail "exactly one of --dry-run and --execute is required" 2; fi
if [[ -z "$MANIFEST" || -z "$LEDGER" || -z "$OUTPUTS_ARG" ]]; then
  usage >&2
  sc_fail "--manifest, --cost-ledger, and --terraform-outputs are required" 2
fi
if [[ -n "$RUN_ID" && ! "$RUN_ID" =~ $RUN_ID_RE ]]; then
  sc_fail "--run-id must match ^[a-z0-9][a-z0-9-]{2,79}\$" 2
fi
if [[ ! -f "$MANIFEST" ]]; then
  sc_fail "manifest not found: $MANIFEST" 2
fi
sc_log "mode=$MODE env=$ENV_NAME manifest=$MANIFEST runner=v$RUNNER_VERSION"

sc_step tools
sc_require_tools git jq awk
if [[ "$MODE" == execute ]]; then sc_require_tools aws curl; fi

sc_step manifest-structure
if ! sc_validate_experiment_manifest "$MANIFEST" structure; then
  printf 'EVIDENCE %s\n' "$SC_MANIFEST_ERRORS" >&2
  sc_fail "manifest $MANIFEST does not match experiments/schema/experiment-manifest.schema.json" 4
fi
EXP_ID="$(jq -r '.experiment_id' "$MANIFEST")"
KIND="$(jq -r '.kind' "$MANIFEST")"
sc_log "experiment_id=$EXP_ID kind=$KIND spec_experiment=$(jq -r '.spec_experiment' "$MANIFEST") approval=$(jq -r '.approval.status' "$MANIFEST")"

sc_step manifest-approval
if ! sc_validate_experiment_manifest "$MANIFEST" full "$LEDGER"; then
  printf 'EVIDENCE %s\n' "$SC_MANIFEST_ERRORS" >&2
  sc_fail "refused: $(head -n 1 <<<"$SC_MANIFEST_ERRORS")" 4
fi
MANIFEST_SHA256="$(sc_sha256 "$MANIFEST")"
APPROVAL_RECORD="$(jq -r '.approval.record' "$MANIFEST")"
sc_log "approved by $APPROVAL_RECORD; manifest sha256=$MANIFEST_SHA256; budget remaining=$SC_BUDGET_REMAINING USD"

sc_step kind
case "$KIND" in
  http-load)
    sc_require_tools python3
    sc_log "kind $KIND is implemented by runner v$RUNNER_VERSION" ;;
  pipeline|query-load) sc_log "kind $KIND is implemented by runner v$RUNNER_VERSION" ;;
  *) sc_fail "kind not implemented by runner v$RUNNER_VERSION: $KIND (Phase 15 extends the runner)" 4 ;;
esac

sc_step outputs
OUTPUTS="$(sc_tmpfile outputs)"
sc_outputs_file "$OUTPUTS_ARG" "$OUTPUTS"
if [[ "$(sc_out "$OUTPUTS" environment)" != "$ENV_NAME" ]]; then
  sc_fail "the Terraform outputs are for another environment" 4
fi
if [[ "$(sc_out "$OUTPUTS" region)" != "$SC_REGION" ]]; then
  sc_fail "the Terraform outputs are for another Region" 4
fi
OUT_ACCOUNT="$(sc_out "$OUTPUTS" account_id)"
API="$(sc_out "$OUTPUTS" api_endpoint)"
API="${API%/}"
API_ID="${API#https://}"
API_ID="${API_ID%%.*}"
if [[ ! "$API_ID" =~ ^[a-z0-9]{1,32}$ ]]; then
  API_ID=""
fi
# Resolve UNRESOLVED-<...> dimension values (Phase 13 work order 04 addendum; Phase 15 work order 05).
METRICS="$(exp_resolve_metrics "$MANIFEST" "$OUTPUTS" "$API_ID")"
UNRESOLVED="$(jq -r '[.[] | .dimensions | to_entries[] | select(.value | startswith("UNRESOLVABLE:")) | "\(.key)=\(.value | ltrimstr("UNRESOLVABLE:"))"] | unique | join(" ")' <<<"$METRICS")"
if [[ -n "$UNRESOLVED" ]]; then
  sc_fail "metric dimension placeholder(s) cannot be resolved from the Terraform outputs: $UNRESOLVED" 4
fi
sc_log "metric dimensions resolved: $(jq -c '[.[] | .dimensions] | unique' <<<"$METRICS")"
LOG_GROUPS="$(jq -c '(.log_group_names.value // {}) | [.[]]' "$OUTPUTS")"

sc_step limits
LIMITS="$(jq -c '.resource_limits' "$MANIFEST")"
lim() { jq -r --arg k "$1" '.[$k]' <<<"$LIMITS"; }
TFVARS="$SC_TF_DIR/environments/${ENV_NAME}.tfvars"
tfvar() { awk -v k="$1" '$1 == k && $2 == "=" { print $3; exit }' "$TFVARS"; }
MAX_DURATION_SECONDS=$(( $(lim max_duration_minutes) * 60 ))
PARAMS="$(jq -c '.parameters' "$MANIFEST")"
case "$KIND" in
  pipeline)
    EMR_MAX="$(tfvar emr_max_instances)"
    if [[ ! "$EMR_MAX" =~ ^[0-9]+$ ]]; then sc_fail "emr_max_instances not found in $TFVARS" 4; fi
    if (( EMR_MAX > $(lim max_emr_instances) )); then
      sc_fail "the environment allows up to $EMR_MAX EMR instances (emr_max_instances in $TFVARS), more than max_emr_instances=$(lim max_emr_instances)" 4
    fi
    STEP_NAME="$(jq -r '.step_name // empty' <<<"$PARAMS")"
    if [[ ! "$STEP_NAME" =~ ^[A-Za-z0-9._-]{1,128}$ ]]; then
      sc_fail "parameters.step_name must be 1 to 128 characters of [A-Za-z0-9._-]" 4
    fi
    if ! jq -e --argjson n "$MAX_STEP_ARGS" '(.step_args | type == "array") and (.step_args | length >= 1 and length <= $n) and all(.step_args[]; type == "string")' <<<"$PARAMS" >/dev/null; then
      sc_fail "parameters.step_args must be an array of 1 to $MAX_STEP_ARGS strings (the command-runner.jar arguments)" 4
    fi
    STATE_MACHINE="$(sc_out "$OUTPUTS" pipeline_state_machine_arn)"
    sc_log "pipeline: state machine $STATE_MACHINE; EMR instances <= $EMR_MAX <= $(lim max_emr_instances); duration <= ${MAX_DURATION_SECONDS}s"
    ;;
  query-load)
    ECS_MAX="$(tfvar query_max_count)"
    if [[ ! "$ECS_MAX" =~ ^[0-9]+$ ]]; then sc_fail "query_max_count not found in $TFVARS" 4; fi
    if (( ECS_MAX > $(lim max_ecs_tasks) )); then
      sc_fail "the query service can scale to $ECS_MAX tasks (query_max_count in $TFVARS), more than max_ecs_tasks=$(lim max_ecs_tasks)" 4
    fi
    if ! jq -e --argjson c "$(lim max_concurrency)" '(.concurrency_levels | type == "array" and length >= 1) and all(.concurrency_levels[]; type == "number" and . == floor and . >= 1 and . <= $c)' <<<"$PARAMS" >/dev/null; then
      sc_fail "parameters.concurrency_levels must be a non-empty array of integers from 1 to max_concurrency=$(lim max_concurrency)" 4
    fi
    PER_LEVEL="$(jq -r '.requests_per_level // empty' <<<"$PARAMS")"
    WARMUP="$(jq -r '.warmup_requests // 0' <<<"$PARAMS")"
    REQ_TIMEOUT="$(jq -r '.request_timeout_seconds // 30' <<<"$PARAMS")"
    THINK_MS="$(jq -r '.think_time_ms // 0' <<<"$PARAMS")"
    for pair in "requests_per_level:$PER_LEVEL:1:20000" "warmup_requests:$WARMUP:0:1000" "request_timeout_seconds:$REQ_TIMEOUT:1:120" "think_time_ms:$THINK_MS:0:60000"; do
      IFS=: read -r pk pv plo phi <<<"$pair"
      if [[ ! "$pv" =~ ^[0-9]+$ ]] || (( pv < plo || pv > phi )); then
        sc_fail "parameters.$pk must be an integer from $plo to $phi, was '$pv'" 4
      fi
    done
    LEVELS=()
    while IFS= read -r c; do LEVELS+=("$c"); done < <(jq -r '.concurrency_levels[]' <<<"$PARAMS")
    TOTAL=$(( ${#LEVELS[@]} * (PER_LEVEL + WARMUP) ))
    if (( TOTAL > $(lim max_requests) )); then
      sc_fail "the run would send $TOTAL requests, more than max_requests=$(lim max_requests)" 4
    fi
    if (( TOTAL > $(lim max_llm_calls) )); then
      sc_fail "the run would send $TOTAL queries (at least one model call each), more than max_llm_calls=$(lim max_llm_calls)" 4
    fi
    QUESTIONS=()
    if jq -e '.questions | type == "array"' <<<"$PARAMS" >/dev/null 2>&1; then
      while IFS= read -r q; do QUESTIONS+=("$q"); done < <(jq -r '.questions[] | select(type == "string" and length > 0 and length <= 1000)' <<<"$PARAMS")
    elif [[ "$(jq -r '.question_set // empty' <<<"$PARAMS")" == smoke ]]; then
      QUESTIONS=("${SMOKE_QUESTIONS[@]}")
    fi
    if [[ "${#QUESTIONS[@]}" -eq 0 ]]; then
      sc_fail "parameters.questions (array of 1 to 1000-character strings) or question_set \"smoke\" is required" 4
    fi
    sc_log "query-load: levels=${LEVELS[*]} per_level=$PER_LEVEL warmup=$WARMUP total=$TOTAL timeout=${REQ_TIMEOUT}s think=${THINK_MS}ms questions=${#QUESTIONS[@]} ecs_max=$ECS_MAX"
    ;;
  http-load)
    if ! HTTP_ERRORS="$(trap - ERR; exp_http_check "$MANIFEST")"; then
      printf 'EVIDENCE %s\n' "$HTTP_ERRORS" >&2
      sc_fail "http-load parameters: $(head -n 1 <<<"$HTTP_ERRORS")" 4
    fi
    EXP_LOADGEN="$EXP_LOADGEN_PATH"
    exp_check_loadgen "$EXP_LOADGEN"
    EXP_LOADGEN_SHA256="$(sc_sha256 "$EXP_LOADGEN")"
    ECS_MAX=0
    for svc in query reader reader; do # reader: graph and evidence, reader_max_count each
      svc_max="$(exp_max_count "$TFVARS" "$SC_TF_DIR/variables.tf" "$svc")"
      if [[ ! "$svc_max" =~ ^[0-9]+$ ]]; then
        sc_fail "${svc}_max_count not found in $TFVARS or as a default in $SC_TF_DIR/variables.tf" 4
      fi
      ECS_MAX=$((ECS_MAX + svc_max))
    done
    if (( ECS_MAX > $(lim max_ecs_tasks) )); then
      sc_fail "the query, graph, and evidence services can scale to $ECS_MAX tasks, more than max_ecs_tasks=$(lim max_ecs_tasks)" 4
    fi
    EXP_CLUSTER="$(sc_out "$OUTPUTS" ecs_cluster_name)"
    EXP_PREFIXED_SERVICES=()
    for svc in query graph evidence; do
      svc_name="$(jq -r --arg n "${svc}_service_name" '.[$n].value // empty' "$OUTPUTS")"
      if [[ ! "$svc_name" =~ ^[A-Za-z0-9_-]{1,255}$ ]]; then
        sc_fail "the Terraform outputs have no usable ${svc}_service_name; deploy the Phase 15 services first" 4
      fi
      EXP_PREFIXED_SERVICES+=("$svc_name")
    done
    EXP_PHASES="$(jq '.phases | length' <<<"$PARAMS")"
    EXP_PLANNED_SECONDS="$(jq '[.phases[].duration_seconds] | add' <<<"$PARAMS")"
    EXP_MAX_SECONDS=$((EXP_PLANNED_SECONDS + 300))
    if (( EXP_MAX_SECONDS > MAX_DURATION_SECONDS )); then EXP_MAX_SECONDS="$MAX_DURATION_SECONDS"; fi
    EXP_MAX_REQUESTS="$(lim max_requests)"
    EXP_MAX_LLM="$(lim max_llm_calls)"
    EXP_ACTIONS="$(exp_http_actions "$MANIFEST")"
    EXP_EVERY="$EXP_POLL_INTERVAL"
    EXP_BASE_URL="$API"
    EXP_MANIFEST="$MANIFEST"
    if (( EXP_PLANNED_SECONDS > EXP_ENV_MODE_MAX_SECONDS )) && [[ -z "${SC_AWS_PROFILE:-}" ]]; then
      if [[ "$MODE" == dry-run ]]; then
        sc_warn "SC_AWS_PROFILE is not set; --execute would refuse a run of $EXP_PLANNED_SECONDS s (exported credentials expire too soon)"
      else
        sc_fail "a run of $EXP_PLANNED_SECONDS s needs SC_AWS_PROFILE (profile mode): exported credentials last about 15 minutes" 4
      fi
    fi
    if [[ "$MODE" == execute && "$EXP_ACTIONS" != "[]" && ! -t 0 ]]; then
      sc_fail "the manifest has actions: standard input must be a terminal for the Enter confirmation" 4
    fi
    sc_log "http-load: phases=$EXP_PHASES planned=${EXP_PLANNED_SECONDS}s max_seconds=$EXP_MAX_SECONDS actions=$(jq 'length' <<<"$EXP_ACTIONS") max_requests=$EXP_MAX_REQUESTS max_llm_calls=$EXP_MAX_LLM ecs_max=$ECS_MAX loadgen=$EXP_LOADGEN sha256=$EXP_LOADGEN_SHA256"
    ;;
esac

sc_step region
sc_guard_region

sc_step credentials
if [[ "$MODE" == dry-run ]]; then
  sc_guard_credentials dry-run
  if [[ ( "$KIND" == query-load || "$KIND" == http-load ) && -z "${SC_EXPERIMENT_API_KEY:-}" ]]; then
    sc_warn "SC_EXPERIMENT_API_KEY is not set; --execute would refuse"
  fi
else
  sc_guard_credentials
  if [[ ( "$KIND" == query-load || "$KIND" == http-load ) && -z "${SC_EXPERIMENT_API_KEY:-}" ]]; then
    sc_fail "SC_EXPERIMENT_API_KEY is required for a $KIND run (never printed)" 4
  fi
fi

sc_step run-id
GIT_SHA=""
sc_git_sha GIT_SHA
if [[ -z "$RUN_ID" ]]; then
  RUN_ID="${EXP_ID}-$(sc_utc_compact | tr '[:upper:]' '[:lower:]')-${GIT_SHA:0:12}"
fi
if [[ ! "$RUN_ID" =~ $RUN_ID_RE ]]; then
  sc_fail "the run ID $RUN_ID does not match ^[a-z0-9][a-z0-9-]{2,79}\$ (pass --run-id)" 2
fi
RAW_DIR="experiments/${EXP_ID}/raw/${RUN_ID}"
if [[ -e "$RAW_DIR" ]]; then
  sc_fail "$RAW_DIR already exists: raw results are append-only; choose another --run-id" 4
fi
sc_log "run id=$RUN_ID raw=$RAW_DIR"

# Every refusal check (approval, budget, tree: manifest-approval; Region: region; account: here)
# runs BEFORE the append-only raw directory is created (P13-1-B08-14).
sc_step account
if [[ "$MODE" == dry-run ]]; then
  sc_dry_cmd aws sts get-caller-identity --region "$SC_REGION" --query Account --output text
  sc_dry_note "check: the caller account equals the Terraform outputs account $OUT_ACCOUNT"
else
  sc_expect_account "$OUT_ACCOUNT"
fi

sc_step run-dir
RAW_CREATED=false
RECORD_WRITTEN=false
RUN_STEP=""
RUN_STATUS=""
EXECUTION_STATUS=""
RUN_IDS="{}"
S3_PREFIXES="[]"
REQ_PLANNED=0
REQ_SENT=0
REQ_OK=0
STOPPED_AT_DEADLINE=false
HTTP_RECORD=null
if [[ -e "$RAW_DIR" ]]; then
  sc_fail "$RAW_DIR already exists: raw results are append-only; choose another --run-id" 4
fi
if [[ "$MODE" == dry-run ]]; then
  sc_dry_note "mkdir -p $RAW_DIR (append-only raw results; created only after every refusal check passed)"
else
  mkdir -p "experiments/${EXP_ID}/raw"
  mkdir "$RAW_DIR"
  RAW_CREATED=true
fi

# build_record <status>: the run-record.json document (also used by the exit hook below).
build_record() {
  local status="$1" end metric_locations
  end="${END_UTC:-$(sc_utc)}"
  metric_locations="$(jq -c --arg region "$SC_REGION" --arg start "$START_UTC" --arg end "$end" \
    '[.[] | {namespace, metric_name, dimensions, stat, period_seconds, region: $region, window: {start_utc: $start, end_utc: $end}}]' <<<"$METRICS")"
  jq -n \
    --arg schema "scholarchain.experiment-run-record/1" --arg runner "$RUNNER_VERSION" --arg id "$EXP_ID" \
    --arg kind "$KIND" --arg spec "$(jq -r '.spec_experiment' "$MANIFEST")" --arg run_id "$RUN_ID" \
    --arg sha "$GIT_SHA" --arg manifest "$MANIFEST" --arg msha "$MANIFEST_SHA256" --arg rec "$APPROVAL_RECORD" \
    --argjson limits "$LIMITS" --arg start "$START_UTC" --arg end "$end" --arg region "$SC_REGION" \
    --arg env "$ENV_NAME" --arg account "$OUT_ACCOUNT" --arg snapshot "$(jq -r '.dataset_snapshot' "$MANIFEST")" \
    --argjson run_ids "$RUN_IDS" --arg status "$status" --arg exec_status "$EXECUTION_STATUS" \
    --argjson metrics "$metric_locations" \
    --argjson log_groups "$LOG_GROUPS" --argjson s3 "$S3_PREFIXES" --arg spend "$SC_BUDGET_SPEND" \
    --arg remaining "$SC_BUDGET_REMAINING" --arg api "$API" \
    --argjson planned "$REQ_PLANNED" --argjson sent "$REQ_SENT" --argjson ok "$REQ_OK" \
    --argjson deadline "$STOPPED_AT_DEADLINE" --arg aborted_step "${2:-}" --arg exit_code "${3:-}" --argjson http "$HTTP_RECORD" \
    'def nz: if . == "" then null else . end;
     {schema_version: $schema, runner_version: ($runner | tonumber), experiment_id: $id, kind: $kind,
      spec_experiment: $spec, run_id: $run_id, status: $status, execution_status: ($exec_status | nz),
      expectations: (if $kind == "query-load"
                     then {rule: "every planned request sent and answered HTTP 200", planned: $planned,
                           sent: $sent, ok: $ok, failed: ($sent - $ok), stopped_at_deadline: $deadline}
                     elif $kind == "http-load"
                     then {rule: "the load generator exited 0, every planned phase ran, every request answered 200, every poll and collection read worked, every action was confirmed",
                           sent: $sent, ok: $ok, failed: ($sent - $ok), stopped_at_deadline: $deadline}
                     else {rule: "the execution status is SUCCEEDED", stopped_at_deadline: $deadline} end),
      aborted: (if $aborted_step == "" and $exit_code == "" then null
                else {step: ($aborted_step | nz), exit_code: ($exit_code | nz)} end),
      git_sha: $sha,
      manifest: {path: $manifest, sha256: $msha}, approval_record: $rec, resource_limits: $limits,
      dataset_snapshot: $snapshot, env: $env, region: $region, account: $account,
      start_utc: $start, end_utc: $end, run_ids: $run_ids, api_endpoint: $api,
      budget: {cumulative_spend_usd_before: $spend, remaining_usd_before: $remaining},
      metric_locations: {cloudwatch: $metrics, log_groups: $log_groups, s3_prefixes: $s3}}
     + (if $kind == "http-load" then {http_load: $http} else {} end)'
}

# A run that fails after the raw directory exists still writes run-record.json, status failed,
# with the step and exit code (P13-1-B08-14: a failed run is never silently discarded).
# shellcheck disable=SC2329 # invoked by sc_on_exit (scripts/lib/common.sh)
sc_exit_hook() {
  trap - ERR
  # http-load: no load generator and no poller outlives the script (also after Ctrl-C). set -e is
  # not in force here: sc_on_exit calls this function on the left of "||".
  exp_http_stop_children
  if [[ "$RAW_CREATED" == true && "$RECORD_WRITTEN" != true && ! -e "$RAW_DIR/run-record.json" ]]; then
    local doc summary files
    if [[ "$KIND" == http-load ]] && summary="$(exp_http_summary "$RAW_DIR" "$EXP_PHASES")" \
      && files="$(exp_raw_files "$RAW_DIR")"; then
      REQ_SENT="$(jq -r '.sent' <<<"$summary")"
      REQ_OK="$(jq -r '.ok' <<<"$summary")"
      HTTP_RECORD="$(exp_http_record "$summary" "$files")" || HTTP_RECORD=null
    fi
    # trap - ERR first (P13-2-2): a failure here has its own WARN below; the ERR trap inherited
    # through set -E must not print a false STEP ... FAIL from inside the substitution.
    if doc="$(trap - ERR; build_record failed "${RUN_STEP:-unknown}" "$SC_EXIT_CODE")"; then
      (set -o noclobber && jq -S . <<<"$doc" >"$RAW_DIR/run-record.json") \
        && printf 'RESULT run record %s written for the aborted run (status failed, step %s, exit %s)\n' \
          "$RAW_DIR/run-record.json" "${RUN_STEP:-unknown}" "$SC_EXIT_CODE" >&2
    else
      printf 'WARN could not build the run record of the aborted run in %s\n' "$RAW_DIR" >&2
    fi
  fi
}

# --- run ----------------------------------------------------------------------------------------
sc_step run
RUN_STEP=run
DEADLINE=$(( $(date +%s) + MAX_DURATION_SECONDS ))
case "$KIND" in
  pipeline)
    INPUT="$(jq -c --arg label "$RUN_ID" --arg name "$STEP_NAME" '{runLabel: $label, steps: [{Name: $name, HadoopJarStep: {Jar: "command-runner.jar", Args: .step_args}}]}' <<<"$PARAMS")"
    S3_PREFIXES="$(jq -c '[(.pipeline_work_uri.value // empty), (.emr_log_uri.value // empty)]' "$OUTPUTS")"
    if [[ "$MODE" == dry-run ]]; then
      sc_dry_cmd aws stepfunctions start-execution --region "$SC_REGION" --state-machine-arn "$STATE_MACHINE" --name "$RUN_ID" --input "$INPUT"
      sc_dry_note "every ${POLL_SECONDS}s: aws stepfunctions describe-execution --region $SC_REGION --execution-arn <arn> (read-only, retried); at ${MAX_DURATION_SECONDS}s: aws stepfunctions stop-execution --execution-arn <arn> (once)"
      RUN_STATUS=dry-run
    else
      START_OUT=""
      sc_capture START_OUT aws stepfunctions start-execution --region "$SC_REGION" --state-machine-arn "$STATE_MACHINE" \
        --name "$RUN_ID" --input "$INPUT" --output json
      printf '%s\n' "$START_OUT" >"$RAW_DIR/start-execution.json"
      EXEC_ARN="$(jq -r '.executionArn' <<<"$START_OUT")"
      RUN_IDS="$(jq -cn --arg a "$EXEC_ARN" '{execution_arn: $a}')"
      sc_result "execution $EXEC_ARN started"
      DESC=""
      while :; do
        sc_capture DESC aws stepfunctions describe-execution --region "$SC_REGION" --execution-arn "$EXEC_ARN" \
          --query '{status: status, startDate: startDate, stopDate: stopDate, error: error, cause: cause}' --output json
        EXECUTION_STATUS="$(jq -r '.status' <<<"$DESC")"
        sc_log "POLL execution status=$EXECUTION_STATUS"
        if [[ "$EXECUTION_STATUS" != RUNNING ]]; then break; fi
        if (( $(date +%s) >= DEADLINE )); then
          sc_warn "max_duration_minutes reached: stopping execution $EXEC_ARN (idle auto-termination ends the cluster)"
          printf '%s\n' "$DESC" >"$RAW_DIR/execution.json"
          sc_run aws stepfunctions stop-execution --region "$SC_REGION" --execution-arn "$EXEC_ARN" \
            --error ExperimentDeadline --cause "max_duration_minutes of $EXP_ID reached"
          EXECUTION_STATUS=STOPPED_AT_DEADLINE
          STOPPED_AT_DEADLINE=true
          break
        fi
        sleep "$POLL_SECONDS"
      done
      if [[ ! -e "$RAW_DIR/execution.json" ]]; then printf '%s\n' "$DESC" >"$RAW_DIR/execution.json"; fi
      # Expectation: the execution SUCCEEDED. Anything else (FAILED, TIMED_OUT, ABORTED, stopped at
      # the deadline) is a failed run; a single execution has no partial outcome.
      if [[ "$EXECUTION_STATUS" == SUCCEEDED ]]; then RUN_STATUS=completed; else RUN_STATUS=failed; fi
    fi
    ;;
  query-load)
    BODY_DIR="$(mktemp -d "$SC_TMP/bodies.XXXXXX")"
    HEADER_FILE=""
    if [[ "$MODE" == execute ]]; then
      HEADER_FILE="$(sc_tmpfile header)"
      chmod 600 "$HEADER_FILE"
      printf 'X-Api-Key: %s\n' "$SC_EXPERIMENT_API_KEY" >"$HEADER_FILE"
    fi
    if [[ "$MODE" == dry-run ]]; then
      for c in "${LEVELS[@]}"; do
        sc_dry_note "level concurrency=$c: $((WARMUP + PER_LEVEL)) x POST $API/v1/query headers: X-Api-Key: <redacted>; Content-Type: application/json body: {\"question\": <one of ${#QUESTIONS[@]} questions>, \"mode\": \"sync\"} (--max-time ${REQ_TIMEOUT}s; batches of $c; ${THINK_MS} ms between batches)"
      done
      sc_dry_note "first body: $(jq -cn --arg q "${QUESTIONS[0]}" '{question: $q, mode: "sync"}')"
      RUN_STATUS=dry-run
    else
      sc_dry_run_guard curl POST "$API/v1/query"
      TSV="$RAW_DIR/requests.tsv"
      printf 'seq\tlevel\twarmup\tbatch\thttp_status\ttime_total_s\tstarted_utc\tquestion_index\n' >"$TSV"
      seq=0
      REQ_PLANNED="$TOTAL"
      for c in "${LEVELS[@]}"; do
        n_level=$((WARMUP + PER_LEVEL))
        sent=0
        batch=0
        while (( sent < n_level )); do
          if (( $(date +%s) >= DEADLINE )); then
            sc_warn "max_duration_minutes reached: no further requests"
            STOPPED_AT_DEADLINE=true
            break 2
          fi
          batch=$((batch + 1))
          k=0
          pids=()
          metas=()
          while (( k < c && sent < n_level )); do
            seq=$((seq + 1))
            qi=$(( (seq - 1) % ${#QUESTIONS[@]} ))
            jq -n --arg q "${QUESTIONS[$qi]}" '{question: $q, mode: "sync"}' >"$BODY_DIR/req-$seq.json"
            warm=$(( sent < WARMUP ? 1 : 0 ))
            metas+=("$seq|$c|$warm|$batch|$(sc_utc)|$qi")
            curl -sS -X POST -H "@$HEADER_FILE" -H "Content-Type: application/json" \
              --data-binary "@$BODY_DIR/req-$seq.json" --max-time "$REQ_TIMEOUT" --max-filesize 1048576 \
              -o /dev/null -w '%{http_code}\t%{time_total}' "$API/v1/query" \
              >"$BODY_DIR/res-$seq.txt" 2>"$BODY_DIR/err-$seq.txt" &
            pids+=("$!")
            k=$((k + 1))
            sent=$((sent + 1))
          done
          for p in "${pids[@]}"; do wait "$p" || true; done
          for m in "${metas[@]}"; do
            s="${m%%|*}"
            res="$(cat -- "$BODY_DIR/res-$s.txt" 2>/dev/null || true)"
            if [[ -z "$res" ]]; then res=$'000\t'; fi
            IFS='|' read -r ms mc mw mb mu mq <<<"$m"
            IFS=$'\t' read -r code tt <<<"$res"
            printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$ms" "$mc" "$mw" "$mb" "${code:-000}" "${tt:-}" "$mu" "$mq" >>"$TSV"
          done
          sc_log "level $c batch $batch: $k request(s) done ($sent/$n_level)"
          if (( THINK_MS > 0 )); then sleep "$(awk -v ms="$THINK_MS" 'BEGIN { printf "%.3f", ms / 1000 }')"; fi
        done
      done
      rm -f -- "$HEADER_FILE"
      REQ_SENT="$seq"
      REQ_OK="$(awk -F'\t' 'NR > 1 && $5 == 200 { n++ } END { print n + 0 }' "$TSV")"
      # Expectation per request: HTTP 200. completed = every planned request was sent and answered
      # 200; failed = no request answered 200 (all failed, or none sent); partial = otherwise (some
      # failed, or the deadline stopped the run early).
      if (( REQ_OK == 0 )); then
        RUN_STATUS=failed
      elif (( REQ_OK < REQ_SENT || REQ_SENT < REQ_PLANNED )) || [[ "$STOPPED_AT_DEADLINE" == true ]]; then
        RUN_STATUS=partial
      else
        RUN_STATUS=completed
      fi
      sc_result "query-load: $REQ_SENT of $REQ_PLANNED request(s) sent and recorded in $TSV; $REQ_OK answered 200, $((REQ_SENT - REQ_OK)) failed; status $RUN_STATUS"
    fi
    ;;
  http-load)
    EXP_RAW="$RAW_DIR"
    EXP_MANIFEST_COPY="$RAW_DIR/manifest.json"
    EXP_DEADLINE="$DEADLINE"
    if [[ "$MODE" == dry-run ]]; then
      exp_http_dry_run
      RUN_STATUS=dry-run
    else
      cp -- "$MANIFEST" "$EXP_MANIFEST_COPY"
      if [[ "$(sc_sha256 "$EXP_MANIFEST_COPY")" != "$MANIFEST_SHA256" ]]; then
        sc_fail "the manifest copy differs from the approved manifest"
      fi
      LOAD_START="$(date +%s)"
      exp_http_run
      LOAD_END="$(date +%s)"
      END_UTC="$(sc_utc)"
      STOPPED_AT_DEADLINE="$EXP_STOPPED_AT_DEADLINE"
      sc_log "load ended (load generator exit $EXP_LOADGEN_RC, log $RAW_DIR/loadgen.log); waiting ${EXP_TAIL_SECONDS}s for the metric tail"
      RUN_STEP=collect
      exp_wait_tail "$((LOAD_END + EXP_TAIL_SECONDS))"
      exp_collect "$RAW_DIR" "$METRICS" "$LOAD_START" "$LOAD_END" "$EXP_CLUSTER" "${EXP_PREFIXED_SERVICES[@]}"
      HTTP_SUMMARY="$(exp_http_summary "$RAW_DIR" "$EXP_PHASES")"
      REQ_SENT="$(jq -r '.sent' <<<"$HTTP_SUMMARY")"
      REQ_OK="$(jq -r '.ok' <<<"$HTTP_SUMMARY")"
      RUN_STATUS="$(exp_http_status "$HTTP_SUMMARY")"
      HTTP_RECORD="$(exp_http_record "$HTTP_SUMMARY" "$(exp_raw_files "$RAW_DIR")")"
      sc_result "http-load: $HTTP_SUMMARY polls=$EXP_POLLS failed_polls=$EXP_POLL_ERRORS failed_reads=$EXP_COLLECT_ERRORS metrics_without_data=$EXP_METRICS_EMPTY actions_unconfirmed=$EXP_ACTIONS_UNCONFIRMED bound_exceeded=${EXP_BOUND_EXCEEDED:-none} status=$RUN_STATUS"
    fi
    ;;
esac
END_UTC="${END_UTC:-$(sc_utc)}"

# --- run record -----------------------------------------------------------------------------------
sc_step run-record
RUN_STEP="run-record"
DOC="$(build_record "$RUN_STATUS")"
if [[ "$MODE" == dry-run ]]; then
  sc_dry_note "write $RAW_DIR/run-record.json: $(jq -c '{experiment_id, kind, run_id, git_sha, manifest, approval_record, resource_limits, region, expectations, metric_locations}' <<<"$DOC")"
  sc_dry_note "status rule: completed only when every step met its recorded expectation; failed when every request failed (or the execution did not succeed), exit 1; partial when some requests failed, exit 0 with a WARN"
  sc_step_done
  sc_result "dry run complete: the manifest is approved and every local check passed; nothing was sent"
  exit 0
fi
sc_write_new_json "$RAW_DIR/run-record.json" "$DOC"
RECORD_WRITTEN=true
sc_step_done
sc_result "run record $RAW_DIR/run-record.json sha256=$(sc_sha256 "$RAW_DIR/run-record.json") status=$RUN_STATUS"
case "$RUN_STATUS" in
  completed) ;;
  partial)
    sc_warn "the run is partial: $((REQ_SENT - REQ_OK)) of $REQ_SENT request(s) failed$(if [[ "$STOPPED_AT_DEADLINE" == true ]]; then printf ', stopped at max_duration_minutes'; fi) (raw results in $RAW_DIR)" ;;
  *)
    sc_fail "the run failed: status $RUN_STATUS${EXECUTION_STATUS:+ (execution $EXECUTION_STATUS)} (raw results and run-record.json are in $RAW_DIR)" ;;
esac
