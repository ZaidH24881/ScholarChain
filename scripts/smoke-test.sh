#!/usr/bin/env bash
# scripts/smoke-test.sh: read-only smoke test of a deployed environment.
#
# Owner (author): infra-engineer. Executors (docs/agents.md): infra-engineer, deploy-engineer,
# incident-responder, with --env. The read-only checks (describe, list, get, and HTTP GETs) have
# no CLAUDECODE refusal (P12-R7 as clarified by human-rulings-02 item 1), so agents may run them.
# The one paid step, the optional POST /v1/query (LLM and embedding calls), is refused when
# CLAUDECODE is set (B08-5, human-rulings-03): with SC_SMOKE_API_KEY set under CLAUDECODE the step
# prints "STEP query FAIL refused under CLAUDECODE ...", sends nothing, and the script exits
# non-zero. Only the human runs the query step, outside Claude Code.
#
# Checks (every check runs; the script exits 0 only when all pass):
#   http-healthz, http-readyz   GET /healthz and /readyz through the API endpoint answer 200
#   ecs                          the query service is ACTIVE with at least 1 running task; its task
#                                definition image tag (and every running task's image) equals
#                                --expect-sha when given
#   neptune                      the Neptune cluster and its instances are "available"
#   dynamodb                     every table of the Terraform output dynamodb_table_names is ACTIVE
#   s3-vectors                   the vector bucket exists and every index of vector_index_names
#                                exists (list-indexes and get-index only)
#   query (optional, paid)       when SC_SMOKE_API_KEY is set: one authenticated POST /v1/query
#                                with a fixed, bounded question answers 200; the key is passed in a
#                                temporary header file and never printed. Under CLAUDECODE the step
#                                fails without sending the request (B08-5)
#   emr-network-leftovers        (human-rulings-02 item 5) when no project EMR cluster is active:
#                                every VPC endpoint in the project VPC that is not a gateway
#                                endpoint (the EMR-created service endpoint) and every EMR-managed
#                                security group (ElasticMapReduce-* or an aws:elasticmapreduce:*
#                                tag key; the three Terraform EMR groups excluded). Each is printed
#                                as WARN and LEFTOVER; the step ends with
#                                "STEP emr-network-leftovers WARN <n> leftover(s)" and the summary
#                                flag "RESULT emr_network_leftovers=<n>" (non-zero means cleanup.sh
#                                must remove them). It does not change the exit status. While a
#                                project cluster is active the step only lists them (expected).
#
# Names come from terraform output -json (local state; run scripts/plan.sh's init first).

set -Eeuo pipefail
IFS=$'\n\t'

SC_SCRIPT=smoke-test
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

readonly SMOKE_QUESTION="Which researchers have the most distinct coauthors?"
readonly QUERY_TIMEOUT_SECONDS=60

usage() {
  cat <<'EOF'
Usage: scripts/smoke-test.sh --env <name> [--expect-sha <40-hex>]

Required:
  --env <name>          approved environment (dev)

Options:
  --expect-sha <sha>    the image tag the query service must run
  -h, --help            this help

Environment:
  SC_SMOKE_API_KEY      optional; enables one authenticated, paid POST /v1/query (never
                        printed). Refused (STEP query FAIL, non-zero exit) when CLAUDECODE is set.

Markers: STEP <name> START | STEP <name> OK | STEP <name> FAIL <reason>; RESULT lines.
Read-only except the optional query step.
EOF
}

ENV_NAME=""
EXPECT_SHA=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)        [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    --expect-sha) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; EXPECT_SHA="$2"; shift 2 ;;
    -h|--help)    usage; exit 0 ;;
    *)            usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init

sc_step args
sc_check_env "$ENV_NAME"
if [[ -n "$EXPECT_SHA" && ! "$EXPECT_SHA" =~ $SC_SHA_RE ]]; then
  sc_fail "--expect-sha must be a full 40-character lower-case Git SHA" 2
fi

sc_step tools
sc_require_tools terraform jq aws curl

sc_step region
sc_guard_region

sc_step credentials
sc_guard_credentials

sc_step outputs
if [[ ! -d "$SC_TF_DIR/.terraform" ]]; then
  sc_fail "$SC_TF_DIR is not initialized; run scripts/plan.sh first"
fi
OUTPUTS="$(sc_tmpfile outputs)"
sc_tf_outputs "$OUTPUTS"
OUT_ENV="$(sc_out "$OUTPUTS" environment)"
if [[ "$OUT_ENV" != "$ENV_NAME" ]]; then
  sc_fail "the Terraform state is for environment '$OUT_ENV', not '$ENV_NAME'"
fi
API="$(sc_out "$OUTPUTS" api_endpoint)"
CLUSTER="$(sc_out "$OUTPUTS" ecs_cluster_name)"
SERVICE="$(sc_out "$OUTPUTS" query_service_name)"
NEPTUNE_ID="$(sc_out "$OUTPUTS" neptune_cluster_identifier)"
VECTOR_BUCKET="$(sc_out "$OUTPUTS" vector_bucket_name)"
TABLES="$(sc_out "$OUTPUTS" dynamodb_table_names '[.[]] | sort | .[]')"
INDEXES="$(sc_out "$OUTPUTS" vector_index_names '[.[]] | sort | .[]')"
VPC_ID="$(sc_out "$OUTPUTS" vpc_id)"
TF_EMR_SGS="$(sc_out "$OUTPUTS" emr_security_group_ids '[.[]] | sort | .[]')"
sc_log "api=$API cluster=$CLUSTER service=$SERVICE neptune=$NEPTUNE_ID vector bucket=$VECTOR_BUCKET"
sc_step_done

FAILED=()
check_fail() {
  printf 'STEP %s FAIL %s\n' "$1" "$2" >&2
  FAILED+=("$1")
  SC_STEP=""
}

# --- HTTP -----------------------------------------------------------------------------------
for path in healthz readyz; do
  sc_step "http-$path"
  if sc_http_expect "${API%/}/$path" 200 3; then
    sc_step_done
  else
    check_fail "http-$path" "GET /$path did not answer 200"
  fi
done

# --- ECS ------------------------------------------------------------------------------------
sc_step ecs
ecs_check() {
  local svc out err td image status running tasks bad
  if ! sc_try svc err aws ecs describe-services --region "$SC_REGION" --cluster "$CLUSTER" --services "$SERVICE" --output json; then
    printf 'EVIDENCE %s\n' "$err" >&2
    return 1
  fi
  status="$(jq -r '.services[0].status // "MISSING"' <<<"$svc")"
  running="$(jq -r '.services[0].runningCount // 0' <<<"$svc")"
  td="$(jq -r '.services[0].taskDefinition // empty' <<<"$svc")"
  sc_log "service $SERVICE status=$status running=$running taskDefinition=$td"
  if [[ "$status" != ACTIVE || "$running" -lt 1 || -z "$td" ]]; then
    printf 'EVIDENCE service status=%s running=%s taskDefinition=%s\n' "$status" "$running" "$td" >&2
    return 1
  fi
  if ! sc_try image err aws ecs describe-task-definition --region "$SC_REGION" --task-definition "$td" \
    --query 'taskDefinition.containerDefinitions[0].image' --output text; then
    printf 'EVIDENCE %s\n' "$err" >&2
    return 1
  fi
  sc_log "task definition image=$image"
  if [[ -n "$EXPECT_SHA" && "$image" != *":$EXPECT_SHA" ]]; then
    printf 'EVIDENCE task definition image %s does not have tag %s\n' "$image" "$EXPECT_SHA" >&2
    return 1
  fi
  if ! sc_try out err aws ecs list-tasks --region "$SC_REGION" --cluster "$CLUSTER" --service-name "$SERVICE" \
    --desired-status RUNNING --query taskArns --output json; then
    printf 'EVIDENCE %s\n' "$err" >&2
    return 1
  fi
  local -a arns=()
  local a
  while IFS= read -r a; do
    if [[ -n "$a" ]]; then arns+=("$a"); fi
  done < <(jq -r '.[]' <<<"$out")
  if [[ "${#arns[@]}" -lt 1 ]]; then
    printf 'EVIDENCE no RUNNING task\n' >&2
    return 1
  fi
  if ! sc_try tasks err aws ecs describe-tasks --region "$SC_REGION" --cluster "$CLUSTER" --tasks "${arns[@]}" --output json; then
    printf 'EVIDENCE %s\n' "$err" >&2
    return 1
  fi
  sc_log "running task images: $(jq -c '[.tasks[].containers[].image]' <<<"$tasks")"
  if [[ -n "$EXPECT_SHA" ]]; then
    bad="$(jq -r --arg sha "$EXPECT_SHA" '[.tasks[].containers[] | select((.image | endswith(":" + $sha)) | not)] | length' <<<"$tasks")"
    if [[ "$bad" != 0 ]]; then
      printf 'EVIDENCE %s container(s) do not run tag %s\n' "$bad" "$EXPECT_SHA" >&2
      return 1
    fi
  fi
  return 0
}
if ecs_check; then sc_step_done; else check_fail ecs "the query service is not ACTIVE on the expected image with a running task"; fi

# --- Neptune --------------------------------------------------------------------------------
sc_step neptune
neptune_check() {
  local out err status bad
  if ! sc_try status err aws neptune describe-db-clusters --region "$SC_REGION" \
    --db-cluster-identifier "$NEPTUNE_ID" --query 'DBClusters[0].Status' --output text; then
    printf 'EVIDENCE %s\n' "$err" >&2
    return 1
  fi
  sc_log "neptune cluster $NEPTUNE_ID status=$status"
  if [[ "$status" != available ]]; then
    return 1
  fi
  if ! sc_try out err aws neptune describe-db-instances --region "$SC_REGION" \
    --filters "Name=db-cluster-id,Values=$NEPTUNE_ID" --output json; then
    printf 'EVIDENCE %s\n' "$err" >&2
    return 1
  fi
  sc_log "neptune instances: $(jq -c '[.DBInstances[] | {id: .DBInstanceIdentifier, status: .DBInstanceStatus, class: .DBInstanceClass}]' <<<"$out")"
  bad="$(jq -r '[.DBInstances[] | select(.DBInstanceStatus != "available")] | length' <<<"$out")"
  if [[ "$(jq -r '.DBInstances | length' <<<"$out")" == 0 || "$bad" != 0 ]]; then
    return 1
  fi
  return 0
}
if neptune_check; then sc_step_done; else check_fail neptune "the Neptune cluster or an instance is not available (a stopped cluster also fails)"; fi

# --- DynamoDB -------------------------------------------------------------------------------
sc_step dynamodb
DDB_BAD=0
st=""
err=""
while IFS= read -r t; do
  if [[ -z "$t" ]]; then continue; fi
  if sc_try st err aws dynamodb describe-table --region "$SC_REGION" --table-name "$t" \
    --query Table.TableStatus --output text; then
    sc_log "table $t status=$st"
    if [[ "$st" != ACTIVE ]]; then DDB_BAD=$((DDB_BAD + 1)); fi
  else
    printf 'EVIDENCE %s\n' "$err" >&2
    DDB_BAD=$((DDB_BAD + 1))
  fi
done <<<"$TABLES"
if [[ "$DDB_BAD" == 0 ]]; then sc_step_done; else check_fail dynamodb "$DDB_BAD table(s) missing or not ACTIVE"; fi

# --- S3 Vectors -----------------------------------------------------------------------------
sc_step s3-vectors
VEC_BAD=0
if sc_try out err aws s3vectors get-vector-bucket --region "$SC_REGION" --vector-bucket-name "$VECTOR_BUCKET" --output json; then
  sc_log "vector bucket $VECTOR_BUCKET exists"
else
  printf 'EVIDENCE %s\n' "$err" >&2
  VEC_BAD=$((VEC_BAD + 1))
fi
if sc_try out err aws s3vectors list-indexes --region "$SC_REGION" --vector-bucket-name "$VECTOR_BUCKET" \
  --query 'indexes[].indexName' --output json; then
  sc_log "listed indexes: $(jq -c '.' <<<"$out")"
else
  printf 'EVIDENCE %s\n' "$err" >&2
  VEC_BAD=$((VEC_BAD + 1))
fi
while IFS= read -r ix; do
  if [[ -z "$ix" ]]; then continue; fi
  if sc_try out err aws s3vectors get-index --region "$SC_REGION" --vector-bucket-name "$VECTOR_BUCKET" \
    --index-name "$ix" --output json; then
    sc_log "index $ix dimension=$(jq -r '.index.dimension' <<<"$out") metric=$(jq -r '.index.distanceMetric' <<<"$out")"
  else
    printf 'EVIDENCE %s\n' "$err" >&2
    VEC_BAD=$((VEC_BAD + 1))
  fi
done <<<"$INDEXES"
if [[ "$VEC_BAD" == 0 ]]; then sc_step_done; else check_fail s3-vectors "$VEC_BAD vector bucket or index check(s) failed"; fi

# --- Optional authenticated query (paid; human only) ------------------------------------------
if [[ -n "${SC_SMOKE_API_KEY:-}" && -n "${CLAUDECODE+x}" ]]; then
  sc_step query
  check_fail query "refused under CLAUDECODE: POST /v1/query spends LLM and embedding money; only the human runs it, outside Claude Code (B08-5); no request was sent"
elif [[ -n "${SC_SMOKE_API_KEY:-}" ]]; then
  sc_step query
  HEADER_FILE="$(sc_tmpfile header)"
  BODY_FILE="$(sc_tmpfile body)"
  RESP_FILE="$(sc_tmpfile response)"
  printf 'X-Api-Key: %s\n' "$SC_SMOKE_API_KEY" >"$HEADER_FILE"
  jq -n --arg q "$SMOKE_QUESTION" '{question: $q, mode: "sync"}' >"$BODY_FILE"
  sc_cmd_line curl -sS -X POST -H @"<header file: X-Api-Key redacted>" -H "Content-Type: application/json" \
    --data-binary @"$BODY_FILE" --max-time "$QUERY_TIMEOUT_SECONDS" -o "$RESP_FILE" -w '%{http_code}' "${API%/}/v1/query"
  CODE="$(curl -sS -X POST -H @"$HEADER_FILE" -H "Content-Type: application/json" \
    --data-binary @"$BODY_FILE" --max-time "$QUERY_TIMEOUT_SECONDS" -o "$RESP_FILE" -w '%{http_code}' "${API%/}/v1/query" || true)"
  rm -f -- "$HEADER_FILE"
  sc_log "POST /v1/query status=$CODE"
  cat -- "$RESP_FILE"
  printf '\n'
  if [[ "$CODE" == 200 ]]; then sc_step_done; else check_fail query "POST /v1/query answered $CODE, expected 200"; fi
else
  sc_log "SC_SMOKE_API_KEY is not set: the authenticated query check is skipped"
fi

# --- EMR-created network resources (read-only; human-rulings-02 item 5) ------------------------
sc_step emr-network-leftovers
LEFTOVERS=0
TF_SG_ARGS=()
while IFS= read -r g; do
  if [[ -n "$g" ]]; then TF_SG_ARGS+=("$g"); fi
done <<<"$TF_EMR_SGS"
sc_project_emr_clusters ACTIVE_EMR "$ENV_NAME" "scholarchain-${ENV_NAME}" scholarchain
sc_vpc_emr_endpoints EMR_EPS "$VPC_ID"
sc_vpc_emr_security_groups EMR_SGS "$VPC_ID" ${TF_SG_ARGS[@]+"${TF_SG_ARGS[@]}"}
if [[ -n "$ACTIVE_EMR" ]]; then
  sc_log "an EMR cluster of the project is active (${ACTIVE_EMR//$'\n'/ }): its endpoint and groups are expected; listing only"
  sc_log "vpc $VPC_ID: endpoints $(jq -c '.' <<<"$EMR_EPS"); EMR-managed groups $(jq -c '.' <<<"$EMR_SGS")"
  sc_step_done
  sc_result "emr_network_leftovers=0 (not judged: cluster active)"
else
  while IFS= read -r x; do
    if [[ -z "$x" ]]; then continue; fi
    LEFTOVERS=$((LEFTOVERS + 1))
    sc_warn "EMR-created VPC endpoint left after the cluster ended (billed per hour): $x"
    printf 'LEFTOVER vpc-endpoint %s (vpc %s)\n' "$x" "$VPC_ID"
  done < <(jq -r '.[] | "\(.id) type=\(.type) service=\(.service) state=\(.state)"' <<<"$EMR_EPS")
  while IFS= read -r x; do
    if [[ -z "$x" ]]; then continue; fi
    LEFTOVERS=$((LEFTOVERS + 1))
    sc_warn "EMR-managed security group left in the project VPC (blocks the VPC delete): $x"
    printf 'LEFTOVER emr-security-group %s (vpc %s)\n' "$x" "$VPC_ID"
  done < <(jq -r '.[] | "\(.id) name=\(.name)"' <<<"$EMR_SGS")
  if [[ "$LEFTOVERS" -eq 0 ]]; then
    sc_step_done
  else
    printf 'STEP emr-network-leftovers WARN %s leftover(s); scripts/cleanup.sh removes them before the network teardown\n' "$LEFTOVERS"
    SC_STEP=""
  fi
  sc_result "emr_network_leftovers=$LEFTOVERS"
fi

sc_step result
if [[ "${#FAILED[@]}" -gt 0 ]]; then
  sc_fail "failed checks: ${FAILED[*]} (emr_network_leftovers=$LEFTOVERS)"
fi
sc_step_done
sc_result "smoke test passed: env=$ENV_NAME api=$API${EXPECT_SHA:+ sha=$EXPECT_SHA} emr_network_leftovers=$LEFTOVERS"
