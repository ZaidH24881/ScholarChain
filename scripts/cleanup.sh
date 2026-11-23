#!/usr/bin/env bash
# scripts/cleanup.sh: delete every billable resource of one environment, after listing it.
#
# Owner (author): infra-engineer. Executors (docs/agents.md): none. Only the human runs it, in a
# terminal outside Claude Code: it deletes AWS resources, so it refuses to run when CLAUDECODE is
# set (P12-R7 as clarified by human-rulings-02 item 1). The human executes it; agents prepare the
# command line and read and verify the output (inventory, REMAINING lines, STEP verify).
#
# Order:
#   guards     approved environment (dev), us-east-2 only, exported temporary credentials (AKIA
#              refused), caller account == --confirm-account (checked before any listing and
#              again immediately before the first deletion; no deletion is reachable otherwise)
#   inventory  read-only, printed in full before anything changes:
#                - terraform plan -destroy (complete output; saved to a temporary plan file)
#                - leftovers outside Terraform: ECR images; S3 objects, all versions, and delete
#                  markers in every project bucket; the Neptune bulk-load staging prefix (Terraform
#                  output neptune_staging_prefix; the copies NeptuneLoadResult.stagedForCleanup
#                  names, storage-contract.md section 2); the Spark checkpoint attempt directories
#                  recorded under "checkpoints" in every _run-summary.json (SparkGraphJob,
#                  Checkpoints.Removal); S3 Vectors indexes and the vector bucket; EMR clusters of
#                  the project that are not terminated; service-created log groups (/aws/emr*,
#                  /aws/vendedlogs/states*, ECS, Lambda, API Gateway, Neptune, /scholarchain/<env>/);
#                  Neptune manual snapshots; EMR-created network resources in the project VPC
#                  (human-rulings-02 item 5): every VPC endpoint that is not a gateway endpoint
#                  (the EMR service interface endpoint; Terraform manages only the S3 and DynamoDB
#                  gateway endpoints) and every EMR-managed security group (ElasticMapReduce-*
#                  or an aws:elasticmapreduce:* tag key), found by VPC ID; IDs that the destroy
#                  plan manages are excluded
#              --list-only stops here (exit 0)
#   delete     1. empty every project bucket (all versions and delete markers)
#              2. delete every image in the ECR repository
#              3. terminate the project's EMR clusters and wait (a running cluster holds network
#                 interfaces in the VPC subnets and security groups that the destroy removes)
#              4. remove the EMR-created network resources before the network teardown: delete
#                 the non-Terraform VPC endpoints and wait (bounded) until they are gone; revoke
#                 every security-group rule that references an EMR-managed group or that such a
#                 group holds toward another group (EMR groups reference each other); delete the
#                 EMR-managed groups (bounded retry while their network interfaces are released)
#              5. terraform destroy: apply of exactly the saved destroy plan printed above (made
#                 with the same var file)
#              6. remove the leftovers: project log groups, Neptune manual snapshots, and a vector
#                 bucket or project bucket that is still there
#   verify     nothing billable remains: NAT gateways, Elastic IPs, Neptune clusters, ECS services,
#              EMR clusters, VPC endpoints (interface endpoints by project tag, and every endpoint
#              of any type in the project VPC), EMR-managed security groups and the project VPC
#              (not billable, but they block a clean teardown), vector buckets, buckets with the
#              project tag or name prefix, Secrets Manager secrets of the project, and (B08-7), by
#              the project name prefix: DynamoDB tables, the ECR repository and its image count,
#              Cloud Map namespaces, CloudWatch alarms (module and target-tracking alarms),
#              dashboards, and log groups, HTTP APIs and VPC links, and state machines. Prints STEP
#              verify OK, or the list of what remains (REMAINING lines) and STEP verify FAIL.
#
# The destroy plan passes the same deployment_trusted_role_arns as the applied plan (Terraform
# output; the caller's role, resolved read-only, when the output is missing).
#
# Without Terraform state (a rerun after a destroy), names follow the conventions of
# infra/terraform/locals.tf: scholarchain-<env> and buckets scholarchain-<env>-<account>-<area>.
#
# Local state and the tag fallback (human ruling Q3 (c)): the names come from the LOCAL dev state
# (terraform output -json; no agent reads the state). As a fallback, step inventory-tagged lists
# every resource still tagged Project=scholarchain and Environment=<env> through the Resource
# Groups Tagging API (aws resourcegroupstaggingapi get-resources, read-only, retried) as LEFTOVER
# tagged-resource lines, and step verify lists any that remain as REMAINING (the tagging API can
# lag a deletion by minutes; rerun the script to confirm).
#
# Cleanup policy (P13 work order 04, item 12; also in scripts/README.md):
#   1. Before anything is deleted (step state-backup, right after the confirmation), the local
#      state is copied to ~/scholarchain-tfstate-backups/<env>-<utc>-<sha12>-cleanup.tfstate
#      (mode 600, directory 700); RESULT state_backup=<path> sha256=<hex>. The destroy apply is
#      backed up again afterwards (<env>-<utc>-<sha12>-cleanup-destroy.tfstate), whether it
#      succeeded, failed, timed out, or was interrupted by INT or TERM (see Timeouts; P13-3-3).
#   2. The reports/ prefix of the reports bucket (reports/evidence/ included) is downloaded to
#      ~/scholarchain-cleanup-preserve/<utc>/ (aws s3 sync, a read) before the buckets are emptied
#      (step preserve-reports), unless --no-preserve-reports is given.
#   3. Log groups keep their 7-day retention until the cleanup. Record the export decision first
#      (export what is needed with scripts/archive-evidence.sh --export-metrics, or record that no
#      export is needed, under docs/agent-runs/); then cleanup.sh deletes the project log groups.
#      --keep-log-groups leaves them to expire by retention (they are then not counted as
#      REMAINING).
#   4. The local evidence/ directory is never touched.
#
# Confirmation: --env <env> --confirm-account <12 digits> (unchanged): the caller account must
# equal it, checked before the inventory and again immediately before the first deletion.
#
# --dry-run (P13-R2): makes NO AWS call and no terraform call. It checks the arguments, tools, and
# Region variables, then prints the ordered inventory, preserve, delete, and verify steps with
# their commands as STEP <name> DRY-RUN (names from the conventions of locals.tf). Exit 0, or 4.
# --list-only (real, read-only AWS calls) prints the real inventory and changes nothing.
#
# Timeouts: aws calls 120 s, aws s3 sync 1800 s, emr wait 3600 s, terraform plan 1800 s, apply
# of the destroy plan 3600 s (scripts/lib/common.sh; on expiry the apply gets SIGTERM only, never
# SIGKILL, so Terraform can write its state, P13-1-B08-7). The destroy apply goes through
# sc_tf_apply, so the state is also backed up after it (<env>-<utc>-<sha12>-cleanup-destroy.tfstate),
# whether it succeeded, failed, timed out, or was interrupted by INT or TERM (the signal is not
# forwarded; the script waits until Terraform has exited, then backs up; P13-3-3); a failed,
# timed-out, or interrupted destroy also
# retires a previous target/deploy/<env>-terraform-outputs.json to <file>.stale-<utc> (P13-3-1),
# and an interrupt exits 1 even when Terraform finished (WARN; remove-leftovers and verify do not
# run, so run cleanup.sh again). Retries: read-only calls only (describe, get, list, s3 sync
# download); no delete, terminate, revoke, or apply is retried (the security-group delete keeps
# its bounded wait while network interfaces are released).
#
# Exit codes: 0 success, 1 failure, 2 usage error (including a malformed SC_AWS_PROFILE),
# 3 missing prerequisite, 4 refused (CLAUDECODE, account or Region mismatch, static key, no session
# token in profile mode).
#
# Environment variables (names only): SC_AWS_PROFILE (profile mode, human ruling C1: a
# credential_process profile name, ^[A-Za-z0-9_.-]{1,64}$; AWS_PROFILE is exported for every aws
# and terraform call and any exported AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN,
# and AWS_CREDENTIAL_EXPIRATION are cleared for the run; a long destroy then outlives the about
# 15-minute lifetime of an exported set), or, without it (env mode), AWS_ACCESS_KEY_ID,
# AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN (not for --dry-run). Temporary credentials only in both
# modes; the log prints "[cleanup] credential mode: profile (<name>)" or
# "[cleanup] credential mode: env".

set -Eeuo pipefail
IFS=$'\n\t'

if [[ -n "${CLAUDECODE+x}" ]]; then
  printf 'STEP guard START\n'
  printf 'STEP guard FAIL CLAUDECODE is set: cleanup.sh is human-only (executors: none) and refuses agent-invoked runs in every mode, including --dry-run and --help (P12-R7, P13-R2)\n' >&2
  exit 4
fi

SC_SCRIPT=cleanup
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

readonly PROJECT_TAG_VALUE=scholarchain
readonly MAX_DELETE_PAGES=2000      # 2000 pages x <= 1000 versions per bucket
readonly MAX_SUMMARIES=50           # _run-summary.json files read for checkpoint entries
readonly LIST_SAMPLE=20             # keys printed per listing
readonly WAIT_ATTEMPTS=60           # endpoint and security-group waits: 60 x 10 s = 10 minutes
readonly WAIT_SECONDS=10

usage() {
  cat <<'EOF'
Usage: scripts/cleanup.sh --env <name> --confirm-account <12 digits> [options]

Required:
  --env <name>                 approved environment (dev)
  --confirm-account <id>       the 12-digit account to clean; must equal the caller account

Options:
  --dry-run                    no AWS call: print the ordered inventory, preserve, delete, and
                               verify steps
  --list-only                  print the real destroy plan and leftover inventory, change nothing
  --no-preserve-reports        do not download the reports/ prefix before emptying the buckets
  --keep-log-groups            do not delete the project log groups (they expire by retention)
  -h, --help                   this help

Human-only (executors: none in docs/agents.md). Refuses to run when CLAUDECODE is set (every mode).
Credentials: SC_AWS_PROFILE=<profile> (profile mode: a credential_process profile; exported keys
are cleared for the run) or exported temporary credentials (env mode). Temporary credentials only,
AKIA refused. Log line: credential mode: profile (<name>) | env.
Markers: STEP <name> START | OK | FAIL <reason> | DRY-RUN <action>; CMD, EVIDENCE, RESULT, LEFTOVER,
REMAINING, RETRY.
Exit codes: 0 OK, 1 failure, 2 usage, 3 missing prerequisite, 4 refused.
EOF
}

ENV_NAME=""
CONFIRM=""
LIST_ONLY=false
PRESERVE_REPORTS=true
KEEP_LOG_GROUPS=false
while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)                 [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    --confirm-account)     [[ $# -ge 2 ]] || { usage >&2; exit 2; }; CONFIRM="$2"; shift 2 ;;
    --list-only)           LIST_ONLY=true; shift ;;
    --dry-run)             SC_DRY_RUN=true; shift ;;
    --no-preserve-reports) PRESERVE_REPORTS=false; shift ;;
    --keep-log-groups)     KEEP_LOG_GROUPS=true; shift ;;
    -h|--help)             usage; exit 0 ;;
    *)                     usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init

sc_step args
sc_check_env "$ENV_NAME"
if [[ ! "$CONFIRM" =~ $SC_ACCOUNT_RE ]]; then
  usage >&2
  sc_fail "--confirm-account <12 digits> is required" 2
fi
if [[ "$SC_DRY_RUN" == true && "$LIST_ONLY" == true ]]; then
  sc_fail "--dry-run and --list-only are exclusive" 2
fi

sc_step tools
sc_require_tools jq git awk
if [[ "$SC_DRY_RUN" != true ]]; then sc_require_tools terraform aws; fi

sc_step region
sc_guard_region

sc_step credentials
if [[ "$SC_DRY_RUN" == true ]]; then sc_guard_credentials dry-run; else sc_guard_credentials; fi

# ---------------------------------------------------------------------------------------------
# Dry run: the ordered steps, printed; no AWS call and no terraform call.
# ---------------------------------------------------------------------------------------------
if [[ "$SC_DRY_RUN" == true ]]; then
  P="scholarchain-${ENV_NAME}"
  BP="${P}-${CONFIRM}-"
  GIT_SHA_DRY=""
  sc_git_sha GIT_SHA_DRY
  sc_step account
  sc_dry_cmd aws sts get-caller-identity --region "$SC_REGION" --query Account --output text
  sc_dry_note "check: the caller account equals --confirm-account $CONFIRM"
  sc_step names
  sc_dry_cmd terraform -chdir="$SC_TF_DIR" init -input=false -lockfile=readonly
  sc_dry_cmd terraform -chdir="$SC_TF_DIR" output -json
  sc_dry_note "fallback names (infra/terraform/locals.tf): prefix $P, buckets ${BP}<area>, ECR ${P}-services, vector bucket ${BP}vectors"
  sc_dry_cmd aws s3api list-buckets --region "$SC_REGION" --query "Buckets[?starts_with(Name, '${BP}')].Name" --output json
  sc_dry_cmd aws ec2 describe-vpcs --region "$SC_REGION" --filters "Name=tag:Project,Values=scholarchain" "Name=tag:Environment,Values=$ENV_NAME" --query 'Vpcs[].VpcId' --output json
  sc_step inventory-tagged
  sc_dry_cmd aws resourcegroupstaggingapi get-resources --region "$SC_REGION" --tag-filters "Key=Project,Values=scholarchain" "Key=Environment,Values=$ENV_NAME" --query 'ResourceTagMappingList[].ResourceARN' --output json
  sc_step inventory-destroy-plan
  sc_dry_cmd terraform -chdir="$SC_TF_DIR" plan -destroy -input=false "-var-file=environments/${ENV_NAME}.tfvars" -var "image_tag=<output image_tag>" -var "allowed_account_ids=[\"$CONFIRM\"]" -var "deployment_trusted_role_arns=<output deployment_trusted_role_arns>" "-out=<temporary destroy plan>"
  sc_step inventory-ecr
  sc_dry_cmd aws ecr list-images --region "$SC_REGION" --repository-name "${P}-services" --query imageIds --output json
  sc_step inventory-s3
  sc_dry_note "per project bucket: aws s3api list-object-versions (counts) and list-objects-v2 (first $LIST_SAMPLE keys)"
  sc_step inventory-neptune-staging
  sc_dry_cmd aws s3api list-objects-v2 --region "$SC_REGION" --bucket "${BP}graph" --prefix "<output neptune_staging_prefix>"
  sc_step inventory-spark-checkpoints
  sc_dry_note "per project bucket: the _run-summary.json keys (at most $MAX_SUMMARIES read with aws s3 cp ... -) and their checkpoints entries"
  sc_step inventory-s3-vectors
  sc_dry_cmd aws s3vectors get-vector-bucket --region "$SC_REGION" --vector-bucket-name "${BP}vectors" --output json
  sc_step inventory-emr
  sc_dry_cmd aws emr list-clusters --region "$SC_REGION" --active --query 'Clusters[].[Id,Name,Status.State]' --output json
  sc_step inventory-emr-network
  sc_dry_note "per project VPC: aws ec2 describe-vpc-endpoints and describe-security-groups (EMR-created endpoints and groups as LEFTOVER lines)"
  sc_step inventory-log-groups
  sc_dry_note "aws logs describe-log-groups for the prefixes /aws/emr /aws/vendedlogs/states /aws/ecs /ecs/ /aws/lambda /aws/apigateway /aws/neptune /scholarchain/${ENV_NAME}/"
  sc_step inventory-neptune-snapshots
  sc_dry_cmd aws neptune describe-db-cluster-snapshots --region "$SC_REGION" --snapshot-type manual --output json
  sc_step confirm
  sc_dry_cmd aws sts get-caller-identity --region "$SC_REGION" --query Account --output text
  sc_step state-backup
  sc_dry_note "copy $SC_STATE_FILE to ~/$SC_STATE_BACKUP_DIR_NAME/${ENV_NAME}-<utc>-${GIT_SHA_DRY:0:12}-cleanup.tfstate (mode 600, directory 700); RESULT state_backup=<path> sha256=<hex>"
  sc_step preserve-reports
  if [[ "$PRESERVE_REPORTS" == true ]]; then
    sc_dry_cmd aws s3 sync --region "$SC_REGION" "s3://${BP}reports/reports/" "$HOME/scholarchain-cleanup-preserve/<utc>/reports/"
  else
    sc_dry_note "skipped (--no-preserve-reports)"
  fi
  sc_step empty-buckets
  sc_dry_note "per project bucket (logs bucket last): aws s3api list-object-versions --max-items 500, then aws s3api delete-objects (all versions and delete markers), at most $MAX_DELETE_PAGES pages"
  sc_step delete-images
  sc_dry_cmd aws ecr batch-delete-image --region "$SC_REGION" --repository-name "${P}-services" --image-ids "<up to 100 image ids per call>"
  sc_step terminate-emr
  sc_dry_note "aws emr terminate-clusters --cluster-ids <project clusters>, then aws emr wait cluster-terminated (each)"
  sc_step remove-emr-network
  sc_dry_note "aws ec2 delete-vpc-endpoints (EMR-created), bounded wait; aws ec2 revoke-security-group-ingress|egress (cross-group rules); aws ec2 delete-security-group (EMR-managed; bounded retry on DependencyViolation)"
  sc_step terraform-destroy
  sc_dry_cmd terraform -chdir="$SC_TF_DIR" apply -input=false "<the destroy plan above>"
  sc_dry_note "on expiry SIGTERM only (no SIGKILL); then copy $SC_STATE_FILE to ~/$SC_STATE_BACKUP_DIR_NAME/${ENV_NAME}-<utc>-<sha12>-cleanup-destroy.tfstate, after a successful, failed, timed-out, or interrupted (INT or TERM, not forwarded; exit 1) apply"
  sc_step remove-leftovers
  if [[ "$KEEP_LOG_GROUPS" == true ]]; then
    sc_dry_note "log groups kept (--keep-log-groups; 7-day retention)"
  else
    sc_dry_note "aws logs delete-log-group for each project log group (after the export decision is recorded)"
  fi
  sc_dry_note "aws neptune delete-db-cluster-snapshot (manual project snapshots); aws s3vectors delete-index and delete-vector-bucket; aws s3api delete-bucket (leftover project buckets)"
  sc_step verify
  sc_dry_note "read-only checks that nothing billable remains: NAT gateways, Elastic IPs, Neptune clusters, ECS services, EMR clusters, VPC endpoints, EMR security groups and VPCs, vector buckets, buckets, secrets, DynamoDB tables, ECR repositories, Cloud Map namespaces, alarms, dashboards, log groups, HTTP APIs, VPC links, state machines, and resources tagged Project=scholarchain Environment=$ENV_NAME (REMAINING lines)"
  sc_step_done
  sc_result "dry run complete: no AWS call was made; the local evidence/ directory is never touched"
  exit 0
fi

sc_step account
sc_expect_account "$CONFIRM"
ACCOUNT="$CONFIRM"

# ---------------------------------------------------------------------------------------------
# Names: from the Terraform outputs, or from the naming conventions when no state is left.
# ---------------------------------------------------------------------------------------------
sc_step names
sc_tf_init
OUTPUTS="$(sc_tmpfile outputs)"
HAVE_STATE=false
if sc_try TF_OUT TF_ERR terraform -chdir="$SC_TF_DIR" output -json; then
  printf '%s\n' "$TF_OUT" >"$OUTPUTS"
  if jq -e 'type == "object" and length > 0' "$OUTPUTS" >/dev/null; then
    HAVE_STATE=true
  fi
else
  printf 'EVIDENCE %s\n' "$TF_ERR" >&2
  sc_fail "terraform output failed"
fi
NAME_PREFIX="scholarchain-${ENV_NAME}"
BUCKET_PREFIX="${NAME_PREFIX}-${ACCOUNT}-"
OUT_BUCKETS=""
ECR_REPO="${NAME_PREFIX}-services"
VECTOR_BUCKET="${BUCKET_PREFIX}vectors"
NEPTUNE_ID=""
STAGING_PREFIX=""
GRAPH_BUCKET="${BUCKET_PREFIX}graph"
ECS_CLUSTER="$NAME_PREFIX"
# Set by sc_caller_role_arn (printf -v).
CALLER_ROLE_ARN=""
VPC_ID=""
IMAGE_TAG=""
TRUST_ARNS_JSON=""
if [[ "$HAVE_STATE" == true ]]; then
  OUT_ENV="$(sc_out "$OUTPUTS" environment)"
  if [[ "$OUT_ENV" != "$ENV_NAME" ]]; then
    sc_fail "the Terraform state is for environment '$OUT_ENV', not '$ENV_NAME'"
  fi
  OUT_ACCOUNT="$(sc_out "$OUTPUTS" account_id)"
  if [[ "$OUT_ACCOUNT" != "$ACCOUNT" ]]; then
    sc_fail "the Terraform state is for account $OUT_ACCOUNT, not $ACCOUNT"
  fi
  OUT_BUCKETS="$(sc_out "$OUTPUTS" bucket_names '[.[]] | sort | .[]')"
  ECR_REPO="$(sc_out "$OUTPUTS" ecr_repository_name)"
  VECTOR_BUCKET="$(sc_out "$OUTPUTS" vector_bucket_name)"
  NEPTUNE_ID="$(sc_out "$OUTPUTS" neptune_cluster_identifier)"
  STAGING_PREFIX="$(sc_out "$OUTPUTS" neptune_staging_prefix)"
  GRAPH_BUCKET="$(sc_out "$OUTPUTS" bucket_names '.graph')"
  ECS_CLUSTER="$(sc_out "$OUTPUTS" ecs_cluster_name)"
  VPC_ID="$(sc_out "$OUTPUTS" vpc_id)"
  IMAGE_TAG="$(sc_out "$OUTPUTS" image_tag)"
  # The destroy plan needs the same deployment trust value (B08-1): from the applied output, else
  # the caller's role resolved read-only (state from before the output existed).
  TRUST_ARNS_JSON="$(jq -c '.deployment_trusted_role_arns.value // empty' "$OUTPUTS")"
  if [[ -z "$TRUST_ARNS_JSON" || "$TRUST_ARNS_JSON" == "[]" ]]; then
    sc_caller_role_arn CALLER_ROLE_ARN "$ACCOUNT"
    TRUST_ARNS_JSON="$(jq -cn --arg a "$CALLER_ROLE_ARN" '[$a]')"
  fi
  while IFS= read -r a; do
    sc_check_role_arn "$a" "$ACCOUNT"
  done < <(jq -r '.[]' <<<"$TRUST_ARNS_JSON")
  sc_log "names from Terraform outputs; deployment_trusted_role_arns=$TRUST_ARNS_JSON"
else
  sc_warn "no Terraform state with outputs: names follow the conventions of $SC_TF_DIR/locals.tf; no destroy plan"
fi
if [[ -z "$IMAGE_TAG" ]]; then
  sc_git_sha IMAGE_TAG
fi
sc_capture PREFIX_BUCKETS aws s3api list-buckets --region "$SC_REGION" \
  --query "Buckets[?starts_with(Name, '${BUCKET_PREFIX}')].Name" --output json
BUCKETS=()
while IFS= read -r b; do
  if [[ -n "$b" ]]; then BUCKETS+=("$b"); fi
done < <(printf '%s\n%s\n' "$OUT_BUCKETS" "$(jq -r '.[]?' <<<"$PREFIX_BUCKETS")" | LC_ALL=C sort -u)
# The logs bucket receives access logs from the others; empty it last.
ORDERED_BUCKETS=()
for b in ${BUCKETS[@]+"${BUCKETS[@]}"}; do
  if [[ "$b" != *-logs ]]; then ORDERED_BUCKETS+=("$b"); fi
done
for b in ${BUCKETS[@]+"${BUCKETS[@]}"}; do
  if [[ "$b" == *-logs ]]; then ORDERED_BUCKETS+=("$b"); fi
done
sc_log "name prefix=$NAME_PREFIX buckets=${ORDERED_BUCKETS[*]:-none} ecr=$ECR_REPO vector bucket=$VECTOR_BUCKET neptune=${NEPTUNE_ID:-unknown}"
# Project VPCs: the Terraform output, plus every VPC tagged Project/Environment (covers a rerun
# without state and a VPC that a failed destroy left behind).
sc_project_vpcs TAGGED_VPCS "$ENV_NAME" "$PROJECT_TAG_VALUE"
VPC_IDS=()
while IFS= read -r v; do
  if [[ -n "$v" ]]; then VPC_IDS+=("$v"); fi
done < <(printf '%s\n%s\n' "$VPC_ID" "$TAGGED_VPCS" | LC_ALL=C sort -u)
sc_log "project VPCs: ${VPC_IDS[*]:-none}"
REPORTS_BUCKET="${BUCKET_PREFIX}reports"
if [[ "$HAVE_STATE" == true ]]; then
  REPORTS_BUCKET="$(sc_out "$OUTPUTS" bucket_names '.reports')"
fi

# tagged_resources <var>: ARNs (one per line) of every resource the Resource Groups Tagging API
# still lists with Project=scholarchain and Environment=<env> (read-only; the fallback of Q3 (c)).
tagged_resources() {
  local __var="$1" out
  sc_capture out aws resourcegroupstaggingapi get-resources --region "$SC_REGION" \
    --tag-filters "Key=Project,Values=$PROJECT_TAG_VALUE" "Key=Environment,Values=$ENV_NAME" \
    --query 'ResourceTagMappingList[].ResourceARN' --output json
  printf -v "$__var" '%s' "$(jq -r '.[]?' <<<"$out")"
}

sc_step inventory-tagged
TAGGED=""
TAGGED_NOW=""
tagged_resources TAGGED
TAGGED_N=0
while IFS= read -r x; do
  if [[ -n "$x" ]]; then
    TAGGED_N=$((TAGGED_N + 1))
    printf 'LEFTOVER tagged-resource %s\n' "$x"
  fi
done <<<"$TAGGED"
sc_log "resources tagged Project=$PROJECT_TAG_VALUE Environment=$ENV_NAME: $TAGGED_N (managed by Terraform or left over; all are removed below)"

# ---------------------------------------------------------------------------------------------
# Inventory (read-only)
# ---------------------------------------------------------------------------------------------
sc_step inventory-destroy-plan
DESTROY_PLAN=""
TF_ENDPOINT_IDS=()
TF_SG_IDS=()
if [[ "$HAVE_STATE" == true ]]; then
  VAR_FILE="environments/${ENV_NAME}.tfvars"
  if [[ ! -f "$SC_TF_DIR/$VAR_FILE" ]]; then
    sc_fail "variable file $SC_TF_DIR/$VAR_FILE not found"
  fi
  DESTROY_PLAN="$SC_TMP/destroy.tfplan"
  sc_run terraform -chdir="$SC_TF_DIR" plan -destroy -input=false \
    "-var-file=$VAR_FILE" -var "image_tag=$IMAGE_TAG" -var "allowed_account_ids=[\"$ACCOUNT\"]" \
    -var "deployment_trusted_role_arns=$TRUST_ARNS_JSON" \
    "-out=$DESTROY_PLAN"
  sc_result "destroy plan sha256 $(sc_sha256 "$DESTROY_PLAN")"
  # IDs of the endpoints and security groups that the destroy plan manages: excluded from the
  # EMR-created leftovers, so this script never deletes a Terraform-managed one out of band.
  DESTROY_JSON="$(sc_tmpfile destroy-json)"
  sc_plan_json "$DESTROY_PLAN" "$DESTROY_JSON"
  while IFS= read -r x; do
    if [[ -n "$x" ]]; then TF_ENDPOINT_IDS+=("$x"); fi
  done < <(jq -r '.resource_changes[]? | select(.type == "aws_vpc_endpoint") | .change.before.id // empty' "$DESTROY_JSON")
  while IFS= read -r x; do
    if [[ -n "$x" ]]; then TF_SG_IDS+=("$x"); fi
  done < <(jq -r '.resource_changes[]? | select(.type == "aws_security_group" or .type == "aws_default_security_group") | .change.before.id // empty' "$DESTROY_JSON")
  sc_log "Terraform-managed: endpoints ${TF_ENDPOINT_IDS[*]:-none}; security groups ${TF_SG_IDS[*]:-none}"
else
  sc_log "no state: nothing for terraform to destroy"
fi

sc_step inventory-ecr
# Set by sc_try and sc_capture (printf -v).
ECR_IDS=""
ERR=""
# shellcheck disable=SC2034 # receives sc_try stdout that is not needed (existence checks)
OUT=""
BODY=""
ECR_EXISTS=false
if sc_try ECR_IDS ERR aws ecr list-images --region "$SC_REGION" --repository-name "$ECR_REPO" --query imageIds --output json; then
  ECR_EXISTS=true
  sc_log "ECR $ECR_REPO images: $(jq 'length' <<<"$ECR_IDS") $(jq -c '[.[].imageTag // "untagged"]' <<<"$ECR_IDS")"
elif [[ "$ERR" == *RepositoryNotFoundException* ]]; then
  sc_log "ECR repository $ECR_REPO does not exist"
else
  printf 'EVIDENCE %s\n' "$ERR" >&2
  sc_fail "ecr list-images failed"
fi

sc_step inventory-s3
for b in ${ORDERED_BUCKETS[@]+"${ORDERED_BUCKETS[@]}"}; do
  # shellcheck disable=SC2016 # backquotes are JMESPath literals, not shell expansions
  sc_capture COUNTS aws s3api list-object-versions --region "$SC_REGION" --bucket "$b" \
    --query '{versions: length(Versions || `[]`), deleteMarkers: length(DeleteMarkers || `[]`)}' --output json
  sc_log "bucket $b: $(jq -c '.' <<<"$COUNTS")"
  sc_capture SAMPLE aws s3api list-objects-v2 --region "$SC_REGION" --bucket "$b" --max-items "$LIST_SAMPLE" \
    --query 'Contents[].Key' --output json
  sc_log "bucket $b first keys: $(jq -c '. // []' <<<"$SAMPLE")"
done

sc_step inventory-neptune-staging
if [[ -n "$STAGING_PREFIX" ]] && sc_member "$GRAPH_BUCKET" ${ORDERED_BUCKETS[@]+"${ORDERED_BUCKETS[@]}"}; then
  # shellcheck disable=SC2016 # backquotes are JMESPath literals, not shell expansions
  sc_capture STAGED aws s3api list-objects-v2 --region "$SC_REGION" --bucket "$GRAPH_BUCKET" --prefix "$STAGING_PREFIX" \
    --query '{count: length(Contents || `[]`), keys: (Contents || `[]`)[:20].Key}' --output json
  sc_log "Neptune staging s3://$GRAPH_BUCKET/$STAGING_PREFIX: $(jq -c '.' <<<"$STAGED") (removed with the bucket contents)"
else
  sc_log "Neptune staging prefix: no graph bucket or no Terraform output"
fi

sc_step inventory-spark-checkpoints
for b in ${ORDERED_BUCKETS[@]+"${ORDERED_BUCKETS[@]}"}; do
  sc_capture SUMMARIES aws s3api list-objects-v2 --region "$SC_REGION" --bucket "$b" \
    --query "Contents[?ends_with(Key, '_run-summary.json')].Key" --output json
  n=0
  while IFS= read -r key; do
    if [[ -z "$key" ]]; then continue; fi
    n=$((n + 1))
    if (( n > MAX_SUMMARIES )); then
      sc_warn "more than $MAX_SUMMARIES run summaries in $b; the rest are not read"
      break
    fi
    sc_capture BODY aws s3 cp --region "$SC_REGION" "s3://$b/$key" -
    CK="$(jq -c '.checkpoints // empty' <<<"$BODY" 2>/dev/null || true)"
    if [[ -n "$CK" ]]; then
      sc_log "checkpoints in s3://$b/$key: $CK"
      DIR="$(jq -r '.attemptDir // empty' <<<"$CK")"
      DIR_BUCKET="${DIR#*://}"
      DIR_BUCKET="${DIR_BUCKET%%/*}"
      if [[ -n "$DIR" ]] && ! sc_member "$DIR_BUCKET" ${ORDERED_BUCKETS[@]+"${ORDERED_BUCKETS[@]}"}; then
        sc_warn "checkpoint directory $DIR is outside the project buckets; this script does not delete it"
      fi
    fi
  done < <(jq -r '.[]?' <<<"$SUMMARIES")
done

sc_step inventory-s3-vectors
if sc_try OUT ERR aws s3vectors get-vector-bucket --region "$SC_REGION" --vector-bucket-name "$VECTOR_BUCKET" --output json; then
  sc_capture VIDX aws s3vectors list-indexes --region "$SC_REGION" --vector-bucket-name "$VECTOR_BUCKET" \
    --query 'indexes[].indexName' --output json
  sc_log "vector bucket $VECTOR_BUCKET indexes: $(jq -c '.' <<<"$VIDX")"
elif [[ "$ERR" == *NotFound* ]]; then
  sc_log "vector bucket $VECTOR_BUCKET does not exist"
else
  printf 'EVIDENCE %s\n' "$ERR" >&2
  sc_fail "s3vectors get-vector-bucket failed"
fi

# project_emr_clusters <var>: IDs of non-terminated clusters tagged Project/Environment or named
# with the project prefix.
project_emr_clusters() {
  sc_project_emr_clusters "$1" "$ENV_NAME" "$NAME_PREFIX" "$PROJECT_TAG_VALUE"
}

sc_step inventory-emr
project_emr_clusters EMR_IDS
if [[ -z "$EMR_IDS" ]]; then sc_log "no active project EMR clusters"; fi

# emr_network_leftovers <vpc id> <endpoints var> <groups var>: the EMR-created endpoints and
# EMR-managed security groups in the VPC, minus the Terraform-managed IDs of the destroy plan.
# Prints one LEFTOVER line per resource.
emr_network_leftovers() {
  # Local names differ from every caller's variable names, so printf -v reaches the caller.
  local _nl_vpc="$1" _nl_epvar="$2" _nl_sgvar="$3" _nl_eps _nl_sgs
  sc_vpc_emr_endpoints _nl_eps "$_nl_vpc" ${TF_ENDPOINT_IDS[@]+"${TF_ENDPOINT_IDS[@]}"}
  sc_vpc_emr_security_groups _nl_sgs "$_nl_vpc" ${TF_SG_IDS[@]+"${TF_SG_IDS[@]}"}
  while IFS= read -r x; do
    if [[ -n "$x" ]]; then printf 'LEFTOVER vpc-endpoint %s (vpc %s)\n' "$x" "$_nl_vpc"; fi
  done < <(jq -r '.[] | "\(.id) type=\(.type) service=\(.service) state=\(.state)"' <<<"$_nl_eps")
  while IFS= read -r x; do
    if [[ -n "$x" ]]; then printf 'LEFTOVER emr-security-group %s (vpc %s)\n' "$x" "$_nl_vpc"; fi
  done < <(jq -r '.[] | "\(.id) name=\(.name)"' <<<"$_nl_sgs")
  printf -v "$_nl_epvar" '%s' "$_nl_eps"
  printf -v "$_nl_sgvar" '%s' "$_nl_sgs"
}

sc_step inventory-emr-network
for v in ${VPC_IDS[@]+"${VPC_IDS[@]}"}; do
  emr_network_leftovers "$v" INV_EPS INV_SGS
  sc_log "vpc $v: $(jq 'length' <<<"$INV_EPS") EMR-created endpoint(s), $(jq 'length' <<<"$INV_SGS") EMR-managed security group(s) (deleted before the network teardown)"
done
if [[ "${#VPC_IDS[@]}" -eq 0 ]]; then sc_log "no project VPC: no EMR-created network resources to list"; fi

# project_log_groups <var>: project log groups under the service-created prefixes.
LOG_PREFIXES=(/aws/emr /aws/vendedlogs/states /aws/ecs /ecs/ /aws/lambda /aws/apigateway /aws/neptune "/scholarchain/${ENV_NAME}/")
project_log_groups() {
  local __var="$1" p names n out=""
  for p in "${LOG_PREFIXES[@]}"; do
    sc_capture names aws logs describe-log-groups --region "$SC_REGION" --log-group-name-prefix "$p" \
      --query 'logGroups[].logGroupName' --output json
    while IFS= read -r n; do
      if [[ -z "$n" ]]; then continue; fi
      if [[ "$n" == *"$NAME_PREFIX"* || "$n" == "/scholarchain/${ENV_NAME}/"* || ( -n "$NEPTUNE_ID" && "$n" == *"$NEPTUNE_ID"* ) ]]; then
        out+="$n"$'\n'
      else
        sc_log "log group $n (not a project log group; not deleted)"
      fi
    done < <(jq -r '.[]?' <<<"$names")
  done
  printf -v "$__var" '%s' "$out"
}

sc_step inventory-log-groups
project_log_groups LOG_GROUPS
while IFS= read -r g; do
  if [[ -n "$g" ]]; then sc_log "project log group $g"; fi
done <<<"$LOG_GROUPS"

# project_snapshots <var>: manual Neptune cluster snapshots of the project.
project_snapshots() {
  local __var="$1" out
  sc_capture out aws neptune describe-db-cluster-snapshots --region "$SC_REGION" --snapshot-type manual \
    --query "DBClusterSnapshots[?starts_with(DBClusterSnapshotIdentifier, '${NAME_PREFIX}') || starts_with(DBClusterIdentifier, '${NAME_PREFIX}')].DBClusterSnapshotIdentifier" \
    --output json
  printf -v "$__var" '%s' "$(jq -r '.[]?' <<<"$out")"
}

sc_step inventory-neptune-snapshots
project_snapshots SNAPSHOTS
if [[ -n "$SNAPSHOTS" ]]; then sc_log "manual Neptune snapshots: ${SNAPSHOTS//$'\n'/ }"; else sc_log "no manual Neptune snapshots"; fi
sc_step_done

if [[ "$LIST_ONLY" == true ]]; then
  sc_result "list only: nothing was changed"
  exit 0
fi

# ---------------------------------------------------------------------------------------------
# Delete. The account is checked again here: the deletion is unreachable unless the caller
# account equals --confirm-account at this moment.
# ---------------------------------------------------------------------------------------------
sc_step confirm
sc_expect_account "$CONFIRM"

sc_step state-backup
# Before anything is deleted (human ruling Q3; orchestrator default).
STATE_SHA=""
sc_git_sha STATE_SHA
sc_backup_state "$ENV_NAME" "$STATE_SHA" cleanup

sc_step preserve-reports
if [[ "$PRESERVE_REPORTS" != true ]]; then
  sc_log "skipped (--no-preserve-reports): the reports/ prefix is not downloaded"
elif sc_member "$REPORTS_BUCKET" ${ORDERED_BUCKETS[@]+"${ORDERED_BUCKETS[@]}"}; then
  PRESERVE_DIR="${HOME}/scholarchain-cleanup-preserve/$(sc_utc_compact)"
  if [[ -e "$PRESERVE_DIR" ]]; then sc_fail "$PRESERVE_DIR already exists"; fi
  mkdir -p -- "$PRESERVE_DIR/reports"
  chmod 700 "$PRESERVE_DIR"
  # A download (read; idempotent: sync copies only what is missing), so it is retried on transient
  # errors.
  SYNC_OUT=""
  sc_capture SYNC_OUT aws s3 sync --region "$SC_REGION" --no-progress "s3://${REPORTS_BUCKET}/reports/" "$PRESERVE_DIR/reports/"
  printf '%s\n' "$SYNC_OUT"
  sc_result "preserved s3://${REPORTS_BUCKET}/reports/ (reports/evidence/ included) in $PRESERVE_DIR/reports ($(find "$PRESERVE_DIR/reports" -type f | wc -l | tr -d ' ') file(s))"
else
  sc_log "the reports bucket $REPORTS_BUCKET does not exist: nothing to preserve"
fi

empty_bucket() {
  local b="$1" i page del n f res
  for ((i = 1; i <= MAX_DELETE_PAGES; i++)); do
    sc_capture page aws s3api list-object-versions --region "$SC_REGION" --bucket "$b" --max-items 500 --output json
    del="$(jq -c '{Objects: ([(.Versions // [])[], (.DeleteMarkers // [])[]] | map({Key, VersionId})), Quiet: true}' <<<"$page")"
    n="$(jq '.Objects | length' <<<"$del")"
    if [[ -z "$n" || "$n" == 0 ]]; then
      sc_log "bucket $b is empty"
      return 0
    fi
    f="$(sc_tmpfile delete)"
    printf '%s' "$del" >"$f"
    sc_capture res aws s3api delete-objects --region "$SC_REGION" --bucket "$b" --delete "file://$f" --output json
    if [[ -n "$res" ]] && jq -e '(.Errors // []) | length > 0' <<<"$res" >/dev/null; then
      printf 'EVIDENCE %s\n' "$(jq -c '.Errors' <<<"$res")" >&2
      sc_fail "delete-objects reported errors in bucket $b"
    fi
    sc_log "bucket $b: deleted $n object versions or delete markers (page $i)"
  done
  sc_fail "bucket $b still holds objects after $MAX_DELETE_PAGES pages"
}

sc_step empty-buckets
for b in ${ORDERED_BUCKETS[@]+"${ORDERED_BUCKETS[@]}"}; do
  empty_bucket "$b"
done

sc_step delete-images
if [[ "$ECR_EXISTS" == true ]]; then
  for ((i = 1; i <= 100; i++)); do
    sc_capture ECR_IDS aws ecr list-images --region "$SC_REGION" --repository-name "$ECR_REPO" --query 'imageIds[:100]' --output json
    if [[ "$(jq 'length' <<<"$ECR_IDS")" == 0 ]]; then
      sc_log "ECR $ECR_REPO is empty"
      break
    fi
    sc_capture RES aws ecr batch-delete-image --region "$SC_REGION" --repository-name "$ECR_REPO" --image-ids "$ECR_IDS" --output json
    if jq -e '(.failures // []) | length > 0' <<<"$RES" >/dev/null; then
      printf 'EVIDENCE %s\n' "$(jq -c '.failures' <<<"$RES")" >&2
      sc_fail "batch-delete-image reported failures"
    fi
    sc_log "ECR: deleted $(jq '.imageIds | length' <<<"$RES") image(s)"
  done
fi

sc_step terminate-emr
project_emr_clusters EMR_IDS
if [[ -n "$EMR_IDS" ]]; then
  IDS=()
  while IFS= read -r id; do
    if [[ -n "$id" ]]; then IDS+=("$id"); fi
  done <<<"$EMR_IDS"
  sc_run aws emr terminate-clusters --region "$SC_REGION" --cluster-ids "${IDS[@]}"
  for id in "${IDS[@]}"; do
    sc_run aws emr wait cluster-terminated --region "$SC_REGION" --cluster-id "$id"
  done
fi

# remove_emr_network <vpc id>: delete the EMR-created endpoints and wait until they are gone, then
# revoke the cross-group rules and delete the EMR-managed security groups. Every call is printed;
# every failure stops the script with evidence.
remove_emr_network() {
  local vpc="$1" eps sgs res i n left gid all_gids rules rule_lines line g dir ids attempt out err
  local -a ep_ids=() sg_ids=() vpc_gids=()
  emr_network_leftovers "$vpc" eps sgs
  while IFS= read -r x; do if [[ -n "$x" ]]; then ep_ids+=("$x"); fi; done < <(jq -r '.[].id' <<<"$eps")
  while IFS= read -r x; do if [[ -n "$x" ]]; then sg_ids+=("$x"); fi; done < <(jq -r '.[].id' <<<"$sgs")

  # 1. Endpoints, then a bounded wait until none of them is left.
  if [[ "${#ep_ids[@]}" -gt 0 ]]; then
    sc_capture res aws ec2 delete-vpc-endpoints --region "$SC_REGION" --vpc-endpoint-ids "${ep_ids[@]}" --output json
    if jq -e '(.Unsuccessful // []) | length > 0' <<<"$res" >/dev/null; then
      printf 'EVIDENCE %s\n' "$(jq -c '.Unsuccessful' <<<"$res")" >&2
      sc_fail "delete-vpc-endpoints reported failures in vpc $vpc"
    fi
    for ((i = 1; i <= WAIT_ATTEMPTS; i++)); do
      sc_vpc_emr_endpoints left "$vpc" ${TF_ENDPOINT_IDS[@]+"${TF_ENDPOINT_IDS[@]}"}
      n="$(jq --argjson want "$(jq -cn '$ARGS.positional' --args "${ep_ids[@]}")" '[.[] | select(.id as $i | $want | index($i))] | length' <<<"$left")"
      sc_log "vpc $vpc: $n of ${#ep_ids[@]} endpoint(s) still present (attempt $i/$WAIT_ATTEMPTS)"
      if [[ "$n" == 0 ]]; then break; fi
      if (( i == WAIT_ATTEMPTS )); then
        printf 'EVIDENCE %s\n' "$left" >&2
        sc_fail "VPC endpoints in $vpc were not gone after $((WAIT_ATTEMPTS * WAIT_SECONDS)) s"
      fi
      sleep "$WAIT_SECONDS"
    done
    sc_result "vpc $vpc: deleted endpoint(s) ${ep_ids[*]}"
  fi

  if [[ "${#sg_ids[@]}" -eq 0 ]]; then
    return 0
  fi
  # 2. Cross-group rules: every rule in the VPC that references an EMR-managed group, and every
  #    rule an EMR-managed group holds toward another group.
  sc_capture all_gids aws ec2 describe-security-groups --region "$SC_REGION" --filters "Name=vpc-id,Values=$vpc" \
    --query 'SecurityGroups[].GroupId' --output json
  while IFS= read -r x; do if [[ -n "$x" ]]; then vpc_gids+=("$x"); fi; done < <(jq -r '.[]?' <<<"$all_gids")
  local gid_csv
  gid_csv="$(IFS=,; printf '%s' "${vpc_gids[*]}")"
  sc_capture rules aws ec2 describe-security-group-rules --region "$SC_REGION" \
    --filters "Name=group-id,Values=$gid_csv" --output json
  rule_lines="$(jq -r --argjson emr "$(jq -cn '$ARGS.positional' --args "${sg_ids[@]}")" '
    [.SecurityGroupRules[]?
      | select(.ReferencedGroupInfo.GroupId != null)
      | select((.GroupId as $g | $emr | index($g)) or (.ReferencedGroupInfo.GroupId as $r | $emr | index($r)))]
    | group_by([.GroupId, .IsEgress])[]
    | "\(.[0].GroupId) \(if .[0].IsEgress then "egress" else "ingress" end) \([.[].SecurityGroupRuleId] | join(","))"' <<<"$rules")"
  while IFS= read -r line; do
    if [[ -z "$line" ]]; then continue; fi
    g="${line%% *}"
    dir="${line#* }"
    ids="${dir#* }"
    dir="${dir%% *}"
    local -a rule_ids=()
    IFS=, read -r -a rule_ids <<<"$ids"
    sc_run aws ec2 "revoke-security-group-$dir" --region "$SC_REGION" --group-id "$g" --security-group-rule-ids "${rule_ids[@]}"
  done <<<"$rule_lines"

  # 3. Delete each EMR-managed group; retry while its network interfaces are being released.
  for gid in "${sg_ids[@]}"; do
    for ((attempt = 1; attempt <= WAIT_ATTEMPTS; attempt++)); do
      if sc_try out err aws ec2 delete-security-group --region "$SC_REGION" --group-id "$gid"; then
        sc_result "vpc $vpc: deleted EMR-managed security group $gid"
        break
      fi
      if [[ "$err" == *InvalidGroup.NotFound* ]]; then
        sc_log "security group $gid is already gone"
        break
      fi
      if [[ "$err" != *DependencyViolation* || "$attempt" -eq "$WAIT_ATTEMPTS" ]]; then
        printf 'EVIDENCE %s\n' "$err" >&2
        sc_fail "could not delete security group $gid in $vpc"
      fi
      sc_log "security group $gid still in use (attempt $attempt/$WAIT_ATTEMPTS); waiting"
      sleep "$WAIT_SECONDS"
    done
  done
}

sc_step remove-emr-network
for v in ${VPC_IDS[@]+"${VPC_IDS[@]}"}; do
  remove_emr_network "$v"
done

sc_step terraform-destroy
if [[ -n "$DESTROY_PLAN" ]]; then
  # Exactly the destroy plan printed in the inventory (same var file and variables). sc_tf_apply:
  # SIGTERM-only timeout, and the state is backed up after the apply, even a failed or timed-out one.
  sc_tf_apply "$DESTROY_PLAN" "$ENV_NAME" "$STATE_SHA" cleanup-destroy
else
  sc_log "no state: terraform destroy skipped"
fi

sc_step remove-leftovers
project_log_groups LOG_GROUPS
if [[ "$KEEP_LOG_GROUPS" == true ]]; then
  sc_log "--keep-log-groups: the project log groups are kept and expire by their retention: ${LOG_GROUPS//$'\n'/ }"
else
  while IFS= read -r g; do
    if [[ -n "$g" ]]; then
      sc_run aws logs delete-log-group --region "$SC_REGION" --log-group-name "$g"
    fi
  done <<<"$LOG_GROUPS"
fi
project_snapshots SNAPSHOTS
while IFS= read -r s; do
  if [[ -n "$s" ]]; then
    sc_run aws neptune delete-db-cluster-snapshot --region "$SC_REGION" --db-cluster-snapshot-identifier "$s"
  fi
done <<<"$SNAPSHOTS"
if sc_try OUT ERR aws s3vectors get-vector-bucket --region "$SC_REGION" --vector-bucket-name "$VECTOR_BUCKET" --output json; then
  sc_capture VIDX aws s3vectors list-indexes --region "$SC_REGION" --vector-bucket-name "$VECTOR_BUCKET" \
    --query 'indexes[].indexName' --output json
  while IFS= read -r ix; do
    if [[ -n "$ix" ]]; then
      sc_run aws s3vectors delete-index --region "$SC_REGION" --vector-bucket-name "$VECTOR_BUCKET" --index-name "$ix"
    fi
  done < <(jq -r '.[]?' <<<"$VIDX")
  sc_run aws s3vectors delete-vector-bucket --region "$SC_REGION" --vector-bucket-name "$VECTOR_BUCKET"
fi
sc_capture LEFT_BUCKETS aws s3api list-buckets --region "$SC_REGION" \
  --query "Buckets[?starts_with(Name, '${BUCKET_PREFIX}')].Name" --output json
while IFS= read -r b; do
  if [[ -n "$b" ]]; then
    empty_bucket "$b"
    sc_run aws s3api delete-bucket --region "$SC_REGION" --bucket "$b"
  fi
done < <(jq -r '.[]?' <<<"$LEFT_BUCKETS")

# ---------------------------------------------------------------------------------------------
# Verify: nothing billable remains.
# ---------------------------------------------------------------------------------------------
sc_step verify
REMAINING=()
remain() { REMAINING+=("$1"); printf 'REMAINING %s\n' "$1"; }
TAG_FILTERS=("Name=tag:Project,Values=$PROJECT_TAG_VALUE" "Name=tag:Environment,Values=$ENV_NAME")

sc_capture V aws ec2 describe-nat-gateways --region "$SC_REGION" \
  --filter "${TAG_FILTERS[@]}" "Name=state,Values=pending,available,deleting,failed" \
  --query 'NatGateways[].[NatGatewayId,State]' --output json
while IFS= read -r x; do if [[ -n "$x" ]]; then remain "nat-gateway $x"; fi; done < <(jq -r '.[]? | join(" ")' <<<"$V")

sc_capture V aws ec2 describe-addresses --region "$SC_REGION" --filters "${TAG_FILTERS[@]}" \
  --query 'Addresses[].[AllocationId,PublicIp]' --output json
while IFS= read -r x; do if [[ -n "$x" ]]; then remain "elastic-ip $x"; fi; done < <(jq -r '.[]? | join(" ")' <<<"$V")

sc_capture V aws neptune describe-db-clusters --region "$SC_REGION" \
  --query "DBClusters[?starts_with(DBClusterIdentifier, '${NAME_PREFIX}')].[DBClusterIdentifier,Status]" --output json
while IFS= read -r x; do if [[ -n "$x" ]]; then remain "neptune-cluster $x"; fi; done < <(jq -r '.[]? | join(" ")' <<<"$V")

# shellcheck disable=SC2016 # backquotes are JMESPath literals, not shell expansions
if sc_try V ERR aws ecs describe-clusters --region "$SC_REGION" --clusters "$ECS_CLUSTER" \
  --query 'clusters[?status==`ACTIVE`].clusterName' --output json; then
  if [[ "$(jq 'length' <<<"$V")" != 0 ]]; then
    sc_capture S aws ecs list-services --region "$SC_REGION" --cluster "$ECS_CLUSTER" --query serviceArns --output json
    while IFS= read -r x; do if [[ -n "$x" ]]; then remain "ecs-service $x"; fi; done < <(jq -r '.[]?' <<<"$S")
    remain "ecs-cluster $ECS_CLUSTER (ACTIVE)"
  fi
else
  printf 'EVIDENCE %s\n' "$ERR" >&2
  remain "ecs-cluster $ECS_CLUSTER (describe failed; check by hand)"
fi

project_emr_clusters EMR_IDS
while IFS= read -r x; do if [[ -n "$x" ]]; then remain "emr-cluster $x"; fi; done <<<"$EMR_IDS"

EP_FILTERS=("Name=vpc-endpoint-type,Values=Interface" "Name=vpc-endpoint-state,Values=pendingAcceptance,pending,available,deleting,failed")
sc_capture V aws ec2 describe-vpc-endpoints --region "$SC_REGION" --filters "${EP_FILTERS[@]}" "${TAG_FILTERS[@]}" \
  --query 'VpcEndpoints[].[VpcEndpointId,ServiceName]' --output json
while IFS= read -r x; do if [[ -n "$x" ]]; then remain "interface-endpoint $x"; fi; done < <(jq -r '.[]? | join(" ")' <<<"$V")
# Every endpoint of any type (the EMR-created interface endpoint included, which carries no
# project tag) in every project VPC: the Terraform output VPC, the VPCs found by tag at the start,
# and any VPC still tagged now.
sc_project_vpcs NOW_VPCS "$ENV_NAME" "$PROJECT_TAG_VALUE"
VERIFY_VPCS=()
while IFS= read -r v; do
  if [[ -n "$v" ]]; then VERIFY_VPCS+=("$v"); fi
done < <(printf '%s\n%s\n' "$(printf '%s\n' ${VPC_IDS[@]+"${VPC_IDS[@]}"})" "$NOW_VPCS" | LC_ALL=C sort -u)
for v in ${VERIFY_VPCS[@]+"${VERIFY_VPCS[@]}"}; do
  sc_capture V aws ec2 describe-vpc-endpoints --region "$SC_REGION" \
    --filters "Name=vpc-id,Values=$v" "Name=vpc-endpoint-state,Values=pendingAcceptance,pending,available,deleting,failed,partial" \
    --query 'VpcEndpoints[].[VpcEndpointId,VpcEndpointType,ServiceName,State]' --output json
  while IFS= read -r x; do if [[ -n "$x" ]]; then remain "vpc-endpoint $x (vpc $v)"; fi; done < <(jq -r '.[]? | join(" ")' <<<"$V")
  sc_capture V aws ec2 describe-vpcs --region "$SC_REGION" --filters "Name=vpc-id,Values=$v" --query 'Vpcs[].VpcId' --output json
  if [[ "$(jq 'length' <<<"$V")" != 0 ]]; then
    sc_vpc_emr_security_groups SGV "$v"
    while IFS= read -r x; do if [[ -n "$x" ]]; then remain "emr-security-group $x (vpc $v; not billable, blocks the VPC delete)"; fi; done < <(jq -r '.[] | "\(.id) \(.name)"' <<<"$SGV")
    remain "vpc $v (not billable; the destroy did not remove it)"
  fi
done

sc_capture V aws s3vectors list-vector-buckets --region "$SC_REGION" \
  --query "vectorBuckets[?starts_with(vectorBucketName, '${NAME_PREFIX}')].vectorBucketName" --output json
while IFS= read -r x; do if [[ -n "$x" ]]; then remain "vector-bucket $x"; fi; done < <(jq -r '.[]?' <<<"$V")

sc_capture V aws s3api list-buckets --region "$SC_REGION" --query 'Buckets[].Name' --output json
while IFS= read -r x; do
  if [[ -z "$x" ]]; then continue; fi
  if [[ "$x" == "$BUCKET_PREFIX"* ]]; then
    remain "bucket $x (project name prefix)"
    continue
  fi
  if sc_try T ERR aws s3api get-bucket-tagging --region "$SC_REGION" --bucket "$x" --output json; then
    if jq -e --arg p "$PROJECT_TAG_VALUE" --arg e "$ENV_NAME" \
      '(.TagSet // []) | (any(.Key == "Project" and .Value == $p) and any(.Key == "Environment" and .Value == $e))' <<<"$T" >/dev/null; then
      remain "bucket $x (tagged Project=$PROJECT_TAG_VALUE Environment=$ENV_NAME)"
    fi
  elif [[ "$ERR" != *NoSuchTagSet* ]]; then
    sc_warn "could not read the tags of bucket $x (not counted): ${ERR//$'\n'/ }"
  fi
done < <(jq -r '.[]?' <<<"$V")

sc_capture V aws secretsmanager list-secrets --region "$SC_REGION" --filters "Key=name,Values=$NAME_PREFIX" \
  --query 'SecretList[].Name' --output json
while IFS= read -r x; do if [[ -n "$x" ]]; then remain "secret $x"; fi; done < <(jq -r '.[]?' <<<"$V")

# B08-7: the other project resources, found by the project name prefix (read-only verbs only).
IMGS=""
sc_capture V aws dynamodb list-tables --region "$SC_REGION" \
  --query "TableNames[?starts_with(@, '${NAME_PREFIX}')]" --output json
while IFS= read -r x; do if [[ -n "$x" ]]; then remain "dynamodb-table $x"; fi; done < <(jq -r '.[]?' <<<"$V")

sc_capture V aws ecr describe-repositories --region "$SC_REGION" \
  --query "repositories[?starts_with(repositoryName, '${NAME_PREFIX}')].repositoryName" --output json
while IFS= read -r x; do
  if [[ -z "$x" ]]; then continue; fi
  sc_capture IMGS aws ecr list-images --region "$SC_REGION" --repository-name "$x" --query 'length(imageIds)' --output text
  remain "ecr-repository $x ($IMGS image(s))"
done < <(jq -r '.[]?' <<<"$V")

sc_capture V aws servicediscovery list-namespaces --region "$SC_REGION" \
  --query "Namespaces[?starts_with(Name, '${NAME_PREFIX}')].[Id,Name,Type]" --output json
while IFS= read -r x; do if [[ -n "$x" ]]; then remain "cloud-map-namespace $x (a private DNS namespace is a billed hosted zone)"; fi; done < <(jq -r '.[]? | join(" ")' <<<"$V")

# Alarm names contain the prefix (the module alarms start with it; the target-tracking alarms
# that Application Auto Scaling creates contain service/<cluster>/<service>).
sc_capture V aws cloudwatch describe-alarms --region "$SC_REGION" \
  --query "[MetricAlarms[?contains(AlarmName, '${NAME_PREFIX}')].AlarmName, CompositeAlarms[?contains(AlarmName, '${NAME_PREFIX}')].AlarmName][]" --output json
while IFS= read -r x; do if [[ -n "$x" ]]; then remain "cloudwatch-alarm $x"; fi; done < <(jq -r '.[]?' <<<"$V")

sc_capture V aws cloudwatch list-dashboards --region "$SC_REGION" --dashboard-name-prefix "$NAME_PREFIX" \
  --query 'DashboardEntries[].DashboardName' --output json
while IFS= read -r x; do if [[ -n "$x" ]]; then remain "cloudwatch-dashboard $x"; fi; done < <(jq -r '.[]?' <<<"$V")

project_log_groups LOG_GROUPS
if [[ "$KEEP_LOG_GROUPS" == true ]]; then
  while IFS= read -r x; do if [[ -n "$x" ]]; then sc_warn "log group $x kept (--keep-log-groups; 7-day retention; not counted)"; fi; done <<<"$LOG_GROUPS"
else
  while IFS= read -r x; do if [[ -n "$x" ]]; then remain "log-group $x"; fi; done <<<"$LOG_GROUPS"
fi

# Fallback of Q3 (c): anything still tagged Project/Environment (the tagging API can lag a
# deletion by minutes; a rerun confirms).
tagged_resources TAGGED_NOW
while IFS= read -r x; do
  if [[ -z "$x" ]]; then continue; fi
  if [[ "$KEEP_LOG_GROUPS" == true && "$x" == *":logs:"* ]]; then continue; fi
  remain "tagged-resource $x"
done <<<"$TAGGED_NOW"

sc_capture V aws apigatewayv2 get-apis --region "$SC_REGION" \
  --query "Items[?starts_with(Name, '${NAME_PREFIX}')].[ApiId,Name]" --output json
while IFS= read -r x; do if [[ -n "$x" ]]; then remain "http-api $x"; fi; done < <(jq -r '.[]? | join(" ")' <<<"$V")

sc_capture V aws apigatewayv2 get-vpc-links --region "$SC_REGION" \
  --query "Items[?starts_with(Name, '${NAME_PREFIX}')].[VpcLinkId,Name,VpcLinkStatus]" --output json
while IFS= read -r x; do if [[ -n "$x" ]]; then remain "vpc-link $x"; fi; done < <(jq -r '.[]? | join(" ")' <<<"$V")

sc_capture V aws stepfunctions list-state-machines --region "$SC_REGION" \
  --query "stateMachines[?starts_with(name, '${NAME_PREFIX}')].stateMachineArn" --output json
while IFS= read -r x; do if [[ -n "$x" ]]; then remain "state-machine $x"; fi; done < <(jq -r '.[]?' <<<"$V")

if [[ "${#REMAINING[@]}" -gt 0 ]]; then
  sc_fail "${#REMAINING[@]} billable resource(s) remain (listed above as REMAINING)"
fi
sc_step_done
sc_result "cleanup complete: nothing billable of $NAME_PREFIX remains in $ACCOUNT $SC_REGION"
