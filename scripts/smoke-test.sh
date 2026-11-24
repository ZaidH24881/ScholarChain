#!/usr/bin/env bash
# scripts/smoke-test.sh: smoke test of a deployed environment (work order item 5).
#
# Owner (author): infra-engineer. Executors (docs/agents.md): infra-engineer, deploy-engineer,
# incident-responder, with --env. The read-only checks (AWS describe, list, and get calls; GET
# /healthz and /readyz) and the unauthenticated error-path request have no CLAUDECODE refusal, so
# agents may run them. The paid steps (query, evidence, idempotency: POST /v1/query runs the LLM
# and embedding calls) are refused when CLAUDECODE is set (B08-5, human-rulings-03): with
# SC_SMOKE_API_KEY set under CLAUDECODE the step prints "STEP query FAIL refused under CLAUDECODE
# ...", sends nothing, and the script exits non-zero. Only the human runs the paid steps.
#
# Steps (markers STEP <name> START | OK | FAIL <reason> | DRY-RUN <request>):
#   args, tools, region, credentials, outputs
#   http-healthz, http-readyz  GET /healthz answers 200 (3 attempts, 10 s each). GET /readyz
#                is polled (P14-1-1: the listener binds first, and /readyz is 503 until the
#                background data verification and LocalRuntime.open finish, estimated 30-120 s):
#                one attempt every 10 s until 200 or --readyz-wait <seconds> (default 300,
#                0 to 900, exit 2 otherwise) have passed since the first attempt; every further
#                attempt is a RETRY line; success prints RESULT readyz=200 after <n> attempt(s);
#                the deadline fails the step (a failed open keeps /readyz 503 for the task's life).
#                With --expect-unready (Phase 14, Stage C: the service may be deployed before its
#                data is ready), /readyz 503 is the expected answer: it passes with
#                RESULT readyz=503 expected, and the result is partial ("readyz unready
#                (expected)"); a 200 passes too (RESULT readyz=200); any other status fails.
#                Without the flag a 503 fails as before
#   http-graph-readyz, http-evidence-readyz  (Phase 15) GET /svc/graph/readyz and
#                /svc/evidence/readyz (API Gateway forwards them to the reader services as /readyz):
#                the same poll, bound (--readyz-wait, per service), and --expect-unready rule
#   ecs, neptune, dynamodb, s3-vectors  read-only AWS checks (timed, retried reads). ecs: the
#                query, graph, and evidence services, each ACTIVE with a running task; with
#                --expect-sha every running container has that image tag, and with
#                --expect-digest sha256:<64-hex> (the pushed_digest of the deployment record)
#                every running container also reports exactly that imageDigest
#   alarms       (Phase 14) read-only: aws cloudwatch describe-alarms --alarm-names <the
#                alarm_names output> --alarm-types MetricAlarm CompositeAlarm (retried read;
#                AWS-created target-tracking alarms, TargetTracking-*, are excluded: the CPU
#                target tracking at min = max keeps its low alarm in ALARM). One ALARM-STATE
#                <name> <state> line per alarm, then RESULT alarms=PASS no critical alarm active
#                (<n> alarms; <k> INSUFFICIENT_DATA) or RESULT alarms=FAIL critical alarm(s)
#                active: <names> (STEP alarms FAIL); an alarm in the output that does not exist
#                also fails. Phase 15: while the ONLY problem is running-task alarms (names ending
#                -running-tasks) in ALARM, the check is repeated every 30 s for at most --alarm-wait
#                seconds (default 300, 0 to 900; a new service has no samples for a few minutes);
#                each repeat prints the alarms. Still in ALARM at the bound is RESULT alarms=FAIL.
#                Nothing is suppressed; any other active or missing alarm fails at once
#   graph-route  (Phase 15; human only, needs SC_SMOKE_API_KEY; no LLM call) one authenticated GET
#                /v1/graph/nodes/<id> answers 200 with that nodeId. The id is --graph-node, or
#                --researcher when it is an ID. The route goes to the graph service; the query role
#                would answer 404
#   query        (paid; human only; needs SC_SMOKE_API_KEY and --researcher) one authenticated
#                POST /v1/query, mode sync, with the request model of
#                modules/services/.../QueryService.scala (top-level keys question, mode,
#                sessionId, constraints only). The researcher goes into the question text; the API
#                has no client-side result-count or depth field (unknown fields are a 400), so the
#                bounds are the server's configured graph depth, result limits, and synchronous
#                deadline; the client bounds are one request, --max-time 90 s, and a 1 MiB
#                response. Header Idempotency-Key: smoke-<utc>-<random>. A 200 with status
#                ANSWERED and at least one evidence ID passes; a 504 DEADLINE_EXCEEDED is followed
#                by at most 12 GETs of /v1/jobs/<jobId>/result (5 s apart)
#   evidence     (paid run's evidence) GET /v1/evidence/<first evidence ID of the answer>
#                answers 200 and names that ID. API Gateway sends the route to the evidence service
#                (Phase 15), which reads the records the query service wrote; the query role alone
#                would answer 404
#   idempotency  the same POST with the same Idempotency-Key and body: the API replays the stored
#                response (QueryService.idempotent: same status, the same body byte for byte for a
#                success, header Idempotent-Replayed: true), so the status, jobId, and queryId
#                must match and the header must be present
#   error-path   POST /v1/query with no API key and the body {} answers 401 with the typed error
#                body {"error": {"code": "UNAUTHORIZED", ..., "requestId", "traceId"}} and an
#                X-Trace-Id header. Authentication runs before the body is read, so no workflow
#                and no LLM or embedding call can start; it costs one API Gateway request. So it
#                runs under agents too (decision: it is as cheap and side-effect free as /healthz)
#   emr-network-leftovers  (human-rulings-02 item 5) EMR-created VPC endpoints and security
#                groups left while no project cluster is active: WARN and LEFTOVER lines and
#                RESULT emr_network_leftovers=<n>; it does not change the exit status
#   result
#
# Inputs: names from --terraform-outputs <file>: the sanctioned source is
# target/deploy/<env>-terraform-outputs.json, which deploy.sh and rollback.sh (human-run) write
# after every successful apply with the non-sensitive outputs only (P13-1-B08-4). --api-endpoint
# <url> overrides the endpoint. Without --terraform-outputs, the human's run reads
# terraform -chdir=infra/terraform output -json (local state, timed). Under CLAUDECODE (an agent)
# that path is refused with exit 4 before any terraform command (human ruling Q3 (a): no agent
# reads the state): agents pass --terraform-outputs target/deploy/<env>-terraform-outputs.json or
# --api-endpoint <url>. With --api-endpoint and no outputs file, the AWS checks (ecs, neptune,
# dynamodb, s3-vectors, emr-network-leftovers) are not run and the result is partial.
#
# --http-only (Phase 14 carry-forward 6; agents may run it): HTTP steps only (healthz, the three
# readyz checks, error-path). It needs no AWS credentials, skips the credential guard, and runs no
# aws or terraform command; it needs --terraform-outputs or --api-endpoint. SC_SMOKE_API_KEY is
# ignored for a human run (no authenticated or paid request) and still refused under CLAUDECODE.
# Not with --require-query, --expect-sha, or --expect-digest (exit 2). The last line of a passing run
# is RESULT smoke=http-only (<what was not run>), never smoke=full or smoke=partial.
#
# Result (P13-1-B08-13): the last line is RESULT smoke=full only when the graph-route, query,
# evidence, and idempotency steps all ran and passed, the AWS checks (alarms included) ran, and
# /readyz of all three services answered 200; otherwise RESULT smoke=partial (<what was not run>), for example RESULT smoke=partial
# (query not run) or RESULT smoke=partial (readyz unready (expected); query not run).
# --require-query makes a partial result a failure (exit 1); docs/reproduce.md uses it for the
# release gate; it cannot be combined with --expect-unready (exit 2). A dry run ends
# RESULT smoke=dry-run.
#
# --dry-run: validates the inputs (endpoint from --terraform-outputs <file> or --api-endpoint,
# whether SC_SMOKE_API_KEY is present (never its value), --researcher) and prints every request it
# would send (method, URL, headers with the key redacted, body) and every AWS call as STEP <name>
# DRY-RUN. It sends nothing and runs no terraform command. Exit 0, or 2 on bad input.
#
# Exit codes: 0 all checks that ran passed (RESULT smoke=full, smoke=partial, or smoke=http-only); 1 a check failed
# (including the CLAUDECODE refusal of the paid query) or, with --require-query, the result is
# partial; 2 usage (including --require-query without SC_SMOKE_API_KEY); 3 missing prerequisite;
# 4 refused (environment, Region, static key, or the terraform output path under CLAUDECODE).
# Environment variables (names only): SC_SMOKE_API_KEY (optional; enables the paid steps; never
# printed); SC_AWS_PROFILE (profile mode, human ruling C1: a credential_process profile name,
# ^[A-Za-z0-9_.-]{1,64}$; AWS_PROFILE is exported and any exported keys are cleared for the run;
# human runs only: refused with exit 4 under CLAUDECODE, because the aws CLI would read the
# human's AWS configuration), or, without it (env mode), AWS_ACCESS_KEY_ID,
# AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN (not for --dry-run). Both modes: temporary credentials
# only (AKIA refused, exit 4; a malformed SC_AWS_PROFILE exits 2), and the log prints
# "[smoke-test] credential mode: profile (<name>)" or "[smoke-test] credential mode: env".

set -Eeuo pipefail
IFS=$'\n\t'

SC_SCRIPT=smoke-test
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

readonly QUERY_MAX_TIME=90
readonly MAX_RESPONSE_BYTES=1048576
readonly RESULT_POLLS=12
readonly RESULT_POLL_SECONDS=5
# /readyz poll (P14-1-1): the listener binds first and /readyz stays 503 until the background
# data verification and LocalRuntime.open finish (estimated 30-120 s, unmeasured).
readonly READYZ_WAIT_MAX=900
readonly READYZ_POLL_SECONDS=10
# Running-task alarms settle a few minutes after a new service starts (bounded wait).
readonly ALARM_WAIT_MAX=900
readonly ALARM_POLL_SECONDS=30
readonly RUNNING_TASKS_ALARM_SUFFIX=-running-tasks
readonly GRAPH_NODE_RE='^(orcid|sc):[A-Za-z0-9:-]{1,120}$'
readonly RESEARCHER_RE="^[A-Za-z0-9][A-Za-z0-9 .,'_:/()-]{0,119}$"
readonly API_RE='^https://[A-Za-z0-9.-]+(:[0-9]+)?(/[A-Za-z0-9._~/-]*)?$'

usage() {
  cat <<'EOF'
Usage: scripts/smoke-test.sh --env <name> [options]

Required:
  --env <name>                approved environment (dev)

Options:
  --terraform-outputs <file>  saved "terraform output -json": target/deploy/<env>-terraform-outputs.json
                              (written by deploy.sh and rollback.sh). Without it the human's run
                              reads the local state; under CLAUDECODE that is refused (exit 4)
  --api-endpoint <url>        HTTPS base URL of the API (overrides the output api_endpoint);
                              without an outputs file the AWS checks are not run (partial)
  --researcher <id-or-name>   the researcher of the bounded collaboration query (required for the
                              paid query step, that is when SC_SMOKE_API_KEY is set)
  --expect-sha <sha>          the image tag the query service must run
  --expect-digest <digest>    sha256:<64-hex>: the image digest every running container must
                              report (the deployment record's image.pushed_digest)
  --expect-unready            /readyz 503 is expected (service deployed before its data is
                              ready): RESULT readyz=503 expected, result partial; 200 also passes
  --readyz-wait <seconds>     how long to poll /readyz for 200, every 10 s (default 300,
                              0 to 900; 0 = one attempt); not used with --expect-unready
  --graph-node <id>           researcher node ID of the graph-route step (orcid:... or sc:r:v1:...);
                              default: --researcher when it is an ID. With --require-query an ID is
                              required (exit 2)
  --alarm-wait <seconds>      bounded wait, every 30 s, while only running-task alarms are in ALARM
                              (default 300, 0 to 900; 0 = one check); then alarms=FAIL
  --http-only                 HTTP steps only (healthz, readyz of the three services, error-path):
                              no AWS credentials, no aws or terraform command; RESULT
                              smoke=http-only; needs --terraform-outputs or --api-endpoint; not
                              with --require-query, --expect-sha, or --expect-digest
  --require-query             a partial result (graph route, query, evidence, idempotency, or the
                              AWS checks not run) is a failure (exit 1); use it for the release gate; not
                              with --expect-unready
  --dry-run                   validate the inputs and print every request; send nothing
  -h, --help                  this help

Environment:
  SC_SMOKE_API_KEY            optional; enables the paid query, evidence, and idempotency steps
                              (never printed). Refused (STEP query FAIL, non-zero exit) when
                              CLAUDECODE is set.
  SC_AWS_PROFILE              optional; profile mode: a credential_process profile (AWS_PROFILE is
                              exported, exported keys are cleared); refused under CLAUDECODE.
                              Without it, exported temporary credentials (env mode).
                              Log line: credential mode: profile (<name>) | env.

Markers: STEP <name> START | OK | FAIL <reason> | DRY-RUN <request>; RESULT lines; the last
line is RESULT smoke=full, RESULT smoke=partial (<what was not run>), RESULT smoke=http-only
(<what was not run>), or RESULT smoke=dry-run.
Exit codes: 0 OK, 1 a check failed (or partial with --require-query), 2 usage, 3 missing
prerequisite, 4 refused.
EOF
}

ENV_NAME=""
EXPECT_SHA=""
OUTPUTS_ARG=""
API_ARG=""
RESEARCHER=""
REQUIRE_QUERY=false
EXPECT_DIGEST=""
EXPECT_UNREADY=false
READYZ_WAIT=300
ALARM_WAIT=300
GRAPH_NODE=""
HTTP_ONLY=false

while [[ $# -gt 0 ]]; do
  case "$1" in
    --require-query)     REQUIRE_QUERY=true; shift ;;
    --expect-unready)    EXPECT_UNREADY=true; shift ;;
    --http-only)         HTTP_ONLY=true; shift ;;
    --graph-node)        [[ $# -ge 2 ]] || { usage >&2; exit 2; }; GRAPH_NODE="$2"; shift 2 ;;
    --alarm-wait)        [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ALARM_WAIT="$2"; shift 2 ;;
    --env)               [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    --expect-sha)        [[ $# -ge 2 ]] || { usage >&2; exit 2; }; EXPECT_SHA="$2"; shift 2 ;;
    --expect-digest)     [[ $# -ge 2 ]] || { usage >&2; exit 2; }; EXPECT_DIGEST="$2"; shift 2 ;;
    --readyz-wait)       [[ $# -ge 2 ]] || { usage >&2; exit 2; }; READYZ_WAIT="$2"; shift 2 ;;
    --terraform-outputs) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; OUTPUTS_ARG="$2"; shift 2 ;;
    --api-endpoint)      [[ $# -ge 2 ]] || { usage >&2; exit 2; }; API_ARG="$2"; shift 2 ;;
    --researcher)        [[ $# -ge 2 ]] || { usage >&2; exit 2; }; RESEARCHER="$2"; shift 2 ;;
    --dry-run)           SC_DRY_RUN=true; shift ;;
    -h|--help)           usage; exit 0 ;;
    *)                   usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init

KEY_SET=false
if [[ -n "${SC_SMOKE_API_KEY:-}" ]]; then KEY_SET=true; fi
UNDER_AGENT=false
if [[ -n "${CLAUDECODE+x}" ]]; then UNDER_AGENT=true; fi

sc_step args
sc_check_env "$ENV_NAME"
if [[ -n "$EXPECT_SHA" && ! "$EXPECT_SHA" =~ $SC_SHA_RE ]]; then
  sc_fail "--expect-sha must be a full 40-character lower-case Git SHA" 2
fi
if [[ -n "$EXPECT_DIGEST" && ! "$EXPECT_DIGEST" =~ ^sha256:[0-9a-f]{64}$ ]]; then
  sc_fail "--expect-digest must be sha256:<64 lower-case hex>" 2
fi
if [[ ! "$READYZ_WAIT" =~ ^[0-9]{1,4}$ ]] || (( 10#$READYZ_WAIT > READYZ_WAIT_MAX )); then
  sc_fail "--readyz-wait must be a whole number of seconds from 0 to $READYZ_WAIT_MAX, was '$READYZ_WAIT'" 2
fi
READYZ_WAIT=$((10#$READYZ_WAIT))
if [[ ! "$ALARM_WAIT" =~ ^[0-9]{1,4}$ ]] || (( 10#$ALARM_WAIT > ALARM_WAIT_MAX )); then
  sc_fail "--alarm-wait must be a whole number of seconds from 0 to $ALARM_WAIT_MAX, was '$ALARM_WAIT'" 2
fi
ALARM_WAIT=$((10#$ALARM_WAIT))
if [[ "$HTTP_ONLY" == true ]]; then
  if [[ "$REQUIRE_QUERY" == true || -n "$EXPECT_SHA" || -n "$EXPECT_DIGEST" ]]; then
    sc_fail "--http-only cannot be combined with --require-query, --expect-sha, or --expect-digest (they need AWS or paid steps)" 2
  fi
  if [[ -z "$OUTPUTS_ARG" && -z "$API_ARG" ]]; then
    sc_fail "--http-only needs --terraform-outputs <file> or --api-endpoint <url> (it runs no terraform command)" 2
  fi
  # A human's key is ignored: this mode sends no authenticated request. Under CLAUDECODE the key
  # stays refused at step query, as in every other mode.
  if [[ "$KEY_SET" == true && "$UNDER_AGENT" != true ]]; then
    sc_warn "--http-only: SC_SMOKE_API_KEY is ignored; no authenticated or paid request is sent"
    KEY_SET=false
  fi
fi
if [[ -n "$GRAPH_NODE" && ! "$GRAPH_NODE" =~ $GRAPH_NODE_RE ]]; then
  sc_fail "--graph-node must be a researcher node ID (orcid:... or sc:r:v1:...)" 2
fi
if [[ -z "$GRAPH_NODE" && "$RESEARCHER" =~ $GRAPH_NODE_RE ]]; then
  GRAPH_NODE="$RESEARCHER"
fi
if [[ "$REQUIRE_QUERY" == true && -z "$GRAPH_NODE" ]]; then
  sc_fail "--require-query needs --graph-node <id> (or --researcher <id>): without it the graph-route step cannot run and the result would be partial" 2
fi
if [[ "$EXPECT_UNREADY" == true && "$REQUIRE_QUERY" == true ]]; then
  sc_fail "--expect-unready and --require-query cannot be combined: an unready service cannot answer the release-gate query" 2
fi
if [[ -n "$RESEARCHER" && ! "$RESEARCHER" =~ $RESEARCHER_RE ]]; then
  sc_fail "--researcher must be 1 to 120 characters of letters, digits, spaces, and . , ' _ : / ( ) -" 2
fi
if [[ "$KEY_SET" == true && "$UNDER_AGENT" != true && -z "$RESEARCHER" ]]; then
  sc_fail "SC_SMOKE_API_KEY is set: --researcher <id-or-name> is required for the bounded query" 2
fi
if [[ -n "$API_ARG" && ! "$API_ARG" =~ $API_RE ]]; then
  sc_fail "--api-endpoint must be an https:// URL" 2
fi
if [[ "$SC_DRY_RUN" == true && -z "$OUTPUTS_ARG" && -z "$API_ARG" ]]; then
  sc_fail "--dry-run needs --terraform-outputs <file> or --api-endpoint <url> (a dry run runs no terraform command)" 2
fi
# B08-4, Q3 (a): an agent never reaches the terraform output path (no agent reads the state).
if [[ "$UNDER_AGENT" == true && -z "$OUTPUTS_ARG" && -z "$API_ARG" ]]; then
  sc_fail "refused under CLAUDECODE: without --terraform-outputs or --api-endpoint this script would read the local Terraform state (terraform output -json), which no agent may do (human ruling Q3 (a)); pass --terraform-outputs $(sc_outputs_file_path "${ENV_NAME:-dev}") (written by deploy.sh) or --api-endpoint <url>" 4
fi
if [[ "$REQUIRE_QUERY" == true && "$KEY_SET" != true ]]; then
  sc_fail "--require-query needs SC_SMOKE_API_KEY: without it the query, evidence, and idempotency steps cannot run and the result would be partial" 2
fi
sc_log "dry_run=$SC_DRY_RUN require_query=$REQUIRE_QUERY api_key=$(if [[ "$KEY_SET" == true ]]; then printf 'present (value not printed)'; else printf absent; fi) researcher=${RESEARCHER:-none}"

# Whether the AWS checks run: they need the resource names from Terraform outputs. A human run
# without --terraform-outputs reads them from the local state; with only --api-endpoint they are
# not run under an agent.
AWS_CHECKS=true
if [[ "$HTTP_ONLY" == true ]] || [[ -z "$OUTPUTS_ARG" && ( "$UNDER_AGENT" == true || "$SC_DRY_RUN" == true ) ]]; then
  AWS_CHECKS=false
fi

sc_step tools
sc_require_tools jq curl
if [[ "$SC_DRY_RUN" != true ]]; then
  if [[ "$AWS_CHECKS" == true ]]; then sc_require_tools aws; fi
  if [[ -z "$OUTPUTS_ARG" && "$UNDER_AGENT" != true && "$HTTP_ONLY" != true ]]; then sc_require_tools terraform; fi
fi

sc_step region
sc_guard_region

sc_step credentials
if [[ "$HTTP_ONLY" == true ]]; then
  sc_log "--http-only: no AWS credential is needed or read; no aws or terraform command runs"
elif [[ "$SC_DRY_RUN" == true ]]; then
  sc_guard_credentials dry-run
else
  sc_guard_credentials
fi

sc_step outputs
OUTPUTS="$(sc_tmpfile outputs)"
HAVE_OUTPUTS=false
if [[ -n "$OUTPUTS_ARG" ]]; then
  sc_outputs_file "$OUTPUTS_ARG" "$OUTPUTS"
  HAVE_OUTPUTS=true
elif [[ "$HTTP_ONLY" == true ]]; then
  sc_log "--http-only with --api-endpoint: no outputs are read"
elif [[ "$UNDER_AGENT" == true ]]; then
  # Never terraform output under an agent (B08-4); only --api-endpoint was given.
  sc_warn "no --terraform-outputs under CLAUDECODE: the AWS checks are not run (pass $(sc_outputs_file_path "$ENV_NAME") to run them)"
elif [[ "$SC_DRY_RUN" != true ]]; then
  if [[ ! -d "$SC_TF_DIR/.terraform" ]]; then
    sc_fail "$SC_TF_DIR is not initialized; run scripts/plan.sh first, or pass --terraform-outputs <file>"
  fi
  sc_tf_outputs "$OUTPUTS"
  HAVE_OUTPUTS=true
fi
if [[ "$HAVE_OUTPUTS" == true ]]; then
  OUT_ENV="$(sc_out "$OUTPUTS" environment)"
  if [[ "$OUT_ENV" != "$ENV_NAME" ]]; then
    sc_fail "the Terraform outputs are for environment '$OUT_ENV', not '$ENV_NAME'" 4
  fi
fi
if [[ -n "$API_ARG" ]]; then
  API="$API_ARG"
else
  API="$(sc_out "$OUTPUTS" api_endpoint)"
fi
if [[ ! "$API" =~ $API_RE ]]; then
  sc_fail "the API endpoint '$API' is not an https:// URL" 2
fi
API="${API%/}"
NAMES_OK=false
if [[ "$HTTP_ONLY" == true ]]; then
  sc_log "api=$API (--http-only: no AWS resource name is needed)"
elif [[ "$HAVE_OUTPUTS" == true ]]; then
  CLUSTER="$(sc_out "$OUTPUTS" ecs_cluster_name)"
  SERVICE="$(sc_out "$OUTPUTS" query_service_name)"
  GRAPH_SERVICE="$(sc_out "$OUTPUTS" graph_service_name)"
  EVIDENCE_SERVICE="$(sc_out "$OUTPUTS" evidence_service_name)"
  NEPTUNE_ID="$(sc_out "$OUTPUTS" neptune_cluster_identifier)"
  VECTOR_BUCKET="$(sc_out "$OUTPUTS" vector_bucket_name)"
  TABLES="$(sc_out "$OUTPUTS" dynamodb_table_names '[.[]] | sort | .[]')"
  INDEXES="$(sc_out "$OUTPUTS" vector_index_names '[.[]] | sort | .[]')"
  VPC_ID="$(sc_out "$OUTPUTS" vpc_id)"
  TF_EMR_SGS="$(sc_out "$OUTPUTS" emr_security_group_ids '[.[]] | sort | .[]')"
  ALARM_NAMES="$(sc_out "$OUTPUTS" alarm_names '[.[] | select(startswith("TargetTracking-") | not)] | sort | .[]')"
  NAMES_OK=true
  sc_log "api=$API cluster=$CLUSTER service=$SERVICE graph=$GRAPH_SERVICE evidence=$EVIDENCE_SERVICE neptune=$NEPTUNE_ID vector bucket=$VECTOR_BUCKET"
else
  sc_log "api=$API (no Terraform outputs: the AWS checks are shown with placeholders)"
fi
sc_step_done

FAILED=()
check_fail() {
  printf 'STEP %s FAIL %s\n' "$1" "$2" >&2
  FAILED+=("$1")
  SC_STEP=""
}

# Request material. The key is written only to a mode-600 header file in the script's temporary
# directory (removed at exit) and passed to curl with -H @file, so it is never in a command line,
# a log line, or the dry-run output.
HEADER_FILE=""
if [[ "$KEY_SET" == true && "$UNDER_AGENT" != true && "$SC_DRY_RUN" != true ]]; then
  HEADER_FILE="$(sc_tmpfile header)"
  chmod 600 "$HEADER_FILE"
  printf 'X-Api-Key: %s\n' "$SC_SMOKE_API_KEY" >"$HEADER_FILE"
fi
RAND="$(od -An -N8 -tx1 /dev/urandom | tr -d ' \n')"
IDEMPOTENCY_KEY="smoke-$(sc_utc_compact)-${RAND}"
QUERY_BODY="$(sc_tmpfile query-body)"
QUESTION="Who are the five most frequent direct coauthors of ${RESEARCHER:-<researcher>}, and how many joint publications does each share with them?"
jq -n --arg q "$QUESTION" '{question: $q, mode: "sync"}' >"$QUERY_BODY"
ERROR_BODY="$(sc_tmpfile error-body)"
printf '{}' >"$ERROR_BODY"

# show_request <method> <url> <auth: key|none> [body file] [extra header]: the dry-run form.
show_request() {
  local m="$1" u="$2" auth="$3" body="${4:-}" extra="${5:-}" hdr=""
  if [[ "$auth" == key ]]; then hdr="X-Api-Key: <redacted>; "; fi
  if [[ -n "$body" ]]; then hdr+="Content-Type: application/json; "; fi
  if [[ -n "$extra" ]]; then hdr+="$extra; "; fi
  sc_dry_note "$m $u headers: ${hdr:-none}${body:+ body: $(jq -c . "$body")}"
}

# http <method> <url> <auth: key|none> <body file or ""> <response body file> <response headers
# file> [extra header]: one request; prints the status code (000 on a client error). Bounded:
# --max-time, --max-filesize. Never prints the key.
http() {
  local m="$1" u="$2" auth="$3" body="$4" out="$5" hdrs="$6" extra="${7:-}"
  local -a args=(-sS -X "$m" -o "$out" -D "$hdrs" -w '%{http_code}' --max-time "$QUERY_MAX_TIME" --max-filesize "$MAX_RESPONSE_BYTES")
  local -a shown=("${args[@]}")
  sc_dry_run_guard curl "$m" "$u"
  if [[ "$auth" == key ]]; then
    args+=(-H "@$HEADER_FILE")
    shown+=(-H "@<header file: X-Api-Key redacted>")
  fi
  if [[ -n "$body" ]]; then
    args+=(-H "Content-Type: application/json" --data-binary "@$body")
    shown+=(-H "Content-Type: application/json" --data-binary "@$body")
  fi
  if [[ -n "$extra" ]]; then
    args+=(-H "$extra")
    shown+=(-H "$extra")
  fi
  sc_cmd_line curl "${shown[@]}" "$u" >&2
  curl "${args[@]}" "$u" || printf '000'
}

# header_value <headers file> <name>: the last value of a response header (case-insensitive).
header_value() {
  awk -v n="$(tr '[:upper:]' '[:lower:]' <<<"$2")" -F': *' '{ k = tolower($1); sub(/\r$/, "", $2) } k == n { v = $2 } END { print v }' "$1"
}

# readyz_unready_ok <url>: GET with at most 3 attempts (10 s each); 200 or 503 ends the loop and
# sets READYZ_CODE; any other status is retried. Read-only.
READYZ_CODE=""
readyz_unready_ok() {
  local url="$1" body code="" i
  sc_dry_run_guard curl GET "$url"
  body="$(sc_tmpfile http)"
  for ((i = 1; i <= 3; i++)); do
    sc_cmd_line curl -sS -o "$body" -w '%{http_code}' --max-time 10 "$url" >&2
    code="$(curl -sS -o "$body" -w '%{http_code}' --max-time 10 "$url" || true)"
    sc_log "GET $url attempt $i/3 status=$code (--expect-unready: 503 or 200 accepted)"
    if [[ "$code" == 503 || "$code" == 200 ]]; then
      READYZ_CODE="$code"
      cat -- "$body"
      printf '\n'
      return 0
    fi
    if (( i < 3 )); then
      printf 'RETRY %s/3 %s GET %s status %s\n' "$((i + 1))" "$(sc_current_step)" "$url" "$code" >&2
      sleep 6
    fi
  done
  READYZ_CODE="$code"
  printf 'EVIDENCE last response body of %s:\n' "$url" >&2
  cat -- "$body" >&2
  printf '\n' >&2
  return 1
}

# readyz_poll <url>: GET /readyz until it answers 200 or READYZ_WAIT seconds have passed since the
# first attempt, one attempt every READYZ_POLL_SECONDS (each attempt bounded by --max-time 10, so
# the step ends at most READYZ_WAIT + 10 s after it started). Every attempt after the first is a
# RETRY line on stderr. Read-only. Sets READYZ_CODE and READYZ_ATTEMPTS.
READYZ_ATTEMPTS=0
readyz_poll() {
  local url="$1" body code="" start now n=0
  sc_dry_run_guard curl GET "$url"
  body="$(sc_tmpfile http)"
  start="$(date +%s)"
  while :; do
    n=$((n + 1))
    sc_cmd_line curl -sS -o "$body" -w '%{http_code}' --max-time 10 "$url" >&2
    code="$(curl -sS -o "$body" -w '%{http_code}' --max-time 10 "$url" || true)"
    now="$(date +%s)"
    sc_log "GET $url attempt $n status=$code elapsed=$((now - start))s (wait up to ${READYZ_WAIT}s)"
    READYZ_CODE="$code"
    READYZ_ATTEMPTS="$n"
    if [[ "$code" == 200 ]]; then
      cat -- "$body"
      printf '\n'
      return 0
    fi
    if (( now - start + READYZ_POLL_SECONDS > READYZ_WAIT )); then
      break
    fi
    printf 'RETRY %s %s GET %s status %s elapsed %ss of %ss\n' "$((n + 1))" "$(sc_current_step)" "$url" "$code" "$((now - start))" "$READYZ_WAIT" >&2
    sleep "$READYZ_POLL_SECONDS"
  done
  printf 'EVIDENCE last response body of %s (status %s after %s attempt(s)):\n' "$url" "$code" "$n" >&2
  cat -- "$body" >&2
  printf '\n' >&2
  return 1
}

# --- HTTP -----------------------------------------------------------------------------------
READYZ_READY=true
for path in healthz readyz svc/graph/readyz svc/evidence/readyz; do
  # step: the marker name; label: the RESULT key (readyz, graph_readyz, evidence_readyz).
  case "$path" in
    svc/graph/readyz)    step=http-graph-readyz;    label=graph_readyz ;;
    svc/evidence/readyz) step=http-evidence-readyz; label=evidence_readyz ;;
    *)                   step="http-$path";         label="$path" ;;
  esac
  sc_step "$step"
  if [[ "$SC_DRY_RUN" == true ]]; then
    show_request GET "$API/$path" none
    if [[ "$path" != healthz && "$EXPECT_UNREADY" == true ]]; then
      sc_dry_note "--expect-unready: 503 passes (RESULT $label=503 expected; result partial), 200 passes (RESULT $label=200)"
    elif [[ "$path" != healthz ]]; then
      sc_dry_note "poll every ${READYZ_POLL_SECONDS}s until 200 or ${READYZ_WAIT}s have passed (--readyz-wait); each further attempt is a RETRY line"
    fi
    sc_step_done
  elif [[ "$path" != healthz && "$EXPECT_UNREADY" == true ]]; then
    if readyz_unready_ok "$API/$path"; then
      if [[ "$READYZ_CODE" == 503 ]]; then
        READYZ_READY=false
        sc_result "$label=503 expected"
      else
        sc_result "$label=200 (ready; --expect-unready was not needed)"
      fi
      sc_step_done
    else
      READYZ_READY=false
      check_fail "$step" "GET /$path answered ${READYZ_CODE:-no status}, neither the expected 503 nor 200"
    fi
  elif [[ "$path" != healthz ]]; then
    if readyz_poll "$API/$path"; then
      sc_result "$label=200 after $READYZ_ATTEMPTS attempt(s)"
      sc_step_done
    else
      READYZ_READY=false
      check_fail "$step" "GET /$path did not answer 200 within ${READYZ_WAIT}s ($READYZ_ATTEMPTS attempt(s), last status ${READYZ_CODE:-none}); the data verification or LocalRuntime.open did not finish or failed (see the service log)"
    fi
  elif sc_http_expect "$API/$path" 200 3; then
    sc_step_done
  else
    check_fail "$step" "GET /$path did not answer 200"
  fi
done

# --- Read-only AWS checks -------------------------------------------------------------------
dry_aws_checks() {
  local c="${CLUSTER:-<ecs_cluster_name>}" s="${SERVICE:-<query_service_name>}" g="${GRAPH_SERVICE:-<graph_service_name>}" e="${EVIDENCE_SERVICE:-<evidence_service_name>}" n="${NEPTUNE_ID:-<neptune_cluster_identifier>}" v="${VECTOR_BUCKET:-<vector_bucket_name>}"
  sc_step ecs
  sc_dry_cmd aws ecs describe-services --region "$SC_REGION" --cluster "$c" --services "$s" --output json
  sc_dry_note "the same for the graph service $g and the evidence service $e"
  sc_dry_note "for each service: aws ecs describe-task-definition, list-tasks, describe-tasks (image tag ${EXPECT_SHA:-not checked}; image digest ${EXPECT_DIGEST:-not checked})"
  sc_step neptune
  sc_dry_cmd aws neptune describe-db-clusters --region "$SC_REGION" --db-cluster-identifier "$n" --query 'DBClusters[0].Status' --output text
  sc_dry_cmd aws neptune describe-db-instances --region "$SC_REGION" --filters "Name=db-cluster-id,Values=$n" --output json
  sc_step dynamodb
  sc_dry_note "aws dynamodb describe-table --region $SC_REGION --table-name <each of dynamodb_table_names: ${TABLES//$'\n'/ }>"
  sc_step s3-vectors
  sc_dry_cmd aws s3vectors get-vector-bucket --region "$SC_REGION" --vector-bucket-name "$v" --output json
  sc_dry_note "aws s3vectors list-indexes and get-index for each of vector_index_names: ${INDEXES//$'\n'/ }"
  sc_step alarms
  sc_dry_note "aws cloudwatch describe-alarms --region $SC_REGION --alarm-names <each of alarm_names without TargetTracking-*: ${ALARM_NAMES//$'\n'/ }> --alarm-types MetricAlarm CompositeAlarm --output json; RESULT alarms=PASS when none is in ALARM and every name exists; repeated every ${ALARM_POLL_SECONDS}s for at most ${ALARM_WAIT}s while only *${RUNNING_TASKS_ALARM_SUFFIX} alarms are in ALARM, then FAIL"
  sc_step_done
}
TABLES="${TABLES:-}"
INDEXES="${INDEXES:-}"
ALARM_NAMES="${ALARM_NAMES:-}"

# alarm_check: read-only alarm state of the module alarms (the alarm_names output). Prints one
# ALARM-STATE line per alarm and the RESULT alarms=PASS or FAIL line; returns 1 on FAIL.
alarm_check() {
  local out err active missing n insufficient other start now
  local -a names=()
  local a
  while IFS= read -r a; do
    if [[ -n "$a" ]]; then names+=("$a"); fi
  done <<<"$ALARM_NAMES"
  if [[ "${#names[@]}" -eq 0 ]]; then
    sc_result "alarms=FAIL the alarm_names output lists no alarm"
    return 1
  fi
  if [[ "${#names[@]}" -gt 100 ]]; then
    sc_result "alarms=FAIL more than 100 alarm names (describe-alarms accepts at most 100)"
    return 1
  fi
  start="$(date +%s)"
  while :; do
  if ! sc_try out err aws cloudwatch describe-alarms --region "$SC_REGION" --alarm-names "${names[@]}" \
    --alarm-types MetricAlarm CompositeAlarm --output json; then
    printf 'EVIDENCE %s\n' "$err" >&2
    sc_result "alarms=FAIL describe-alarms failed"
    return 1
  fi
  jq -r '[(.MetricAlarms // [])[], (.CompositeAlarms // [])[]] | sort_by(.AlarmName)[] | "ALARM-STATE \(.AlarmName) \(.StateValue)"' <<<"$out"
  n="$(jq -r '[(.MetricAlarms // [])[], (.CompositeAlarms // [])[]] | length' <<<"$out")"
  active="$(jq -r '[(.MetricAlarms // [])[], (.CompositeAlarms // [])[]] | map(select(.StateValue == "ALARM") | .AlarmName) | sort | join(" ")' <<<"$out")"
  insufficient="$(jq -r '[(.MetricAlarms // [])[], (.CompositeAlarms // [])[]] | map(select(.StateValue == "INSUFFICIENT_DATA")) | length' <<<"$out")"
  missing="$(jq -r --args '[(.MetricAlarms // [])[], (.CompositeAlarms // [])[]] | map(.AlarmName) as $found | [$ARGS.positional[] | select(. as $x | $found | index($x) | not)] | join(" ")' "${names[@]}" <<<"$out")"
  # Wait only while every active alarm is a running-task alarm and none is missing.
  other="$(jq -r --arg s "$RUNNING_TASKS_ALARM_SUFFIX" '[(.MetricAlarms // [])[], (.CompositeAlarms // [])[]] | map(select(.StateValue == "ALARM" and (.AlarmName | endswith($s) | not))) | length' <<<"$out")"
  now="$(date +%s)"
  if [[ -z "$active" || -n "$missing" || "$other" != 0 ]] || (( now - start + ALARM_POLL_SECONDS > ALARM_WAIT )); then
    break
  fi
  printf 'RETRY %s running-task alarm(s) in ALARM: %s (elapsed %ss, wait up to %ss)\n' "$(sc_current_step)" "$active" "$((now - start))" "$ALARM_WAIT" >&2
  sleep "$ALARM_POLL_SECONDS"
  done
  if [[ -n "$active" || -n "$missing" ]]; then
    sc_result "alarms=FAIL critical alarm(s) active: ${active:-none}; missing: ${missing:-none}"
    return 1
  fi
  sc_result "alarms=PASS no critical alarm active ($n alarms; $insufficient INSUFFICIENT_DATA; target-tracking alarms excluded)"
  return 0
}

if [[ "$HTTP_ONLY" == true ]]; then
  sc_log "--http-only: the ecs, neptune, dynamodb, s3-vectors, and alarms checks are not run"
elif [[ "$SC_DRY_RUN" == true ]]; then
  dry_aws_checks
elif [[ "$NAMES_OK" != true ]]; then
  AWS_CHECKS=false
  sc_log "no Terraform outputs: the ecs, neptune, dynamodb, and s3-vectors checks are not run (result: partial)"
else
  sc_step ecs
  # ecs_check <service name>
  ecs_check() {
    local SERVICE="$1"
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
    sc_log "running task digests: $(jq -c '[.tasks[].containers[].imageDigest]' <<<"$tasks")"
    if [[ -n "$EXPECT_DIGEST" ]]; then
      bad="$(jq -r --arg d "$EXPECT_DIGEST" '[.tasks[].containers[] | select(.imageDigest != $d)] | length' <<<"$tasks")"
      if [[ "$bad" != 0 ]]; then
        printf 'EVIDENCE %s container(s) do not report the image digest %s\n' "$bad" "$EXPECT_DIGEST" >&2
        return 1
      fi
    fi
    return 0
  }
  ECS_BAD=""
  for s in "$SERVICE" "$GRAPH_SERVICE" "$EVIDENCE_SERVICE"; do
    if ! ecs_check "$s"; then ECS_BAD="${ECS_BAD:+$ECS_BAD }$s"; fi
  done
  if [[ -z "$ECS_BAD" ]]; then sc_step_done; else check_fail ecs "not ACTIVE on the expected image with a running task: $ECS_BAD"; fi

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

  sc_step s3-vectors
  VEC_BAD=0
  out=""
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

  sc_step alarms
  if alarm_check; then sc_step_done; else check_fail alarms "a critical alarm is active or an alarm is missing (see ALARM-STATE lines)"; fi
fi

# --- Graph route (human only: needs the API key; no LLM call) -----------------------------------
GRAPH_DONE=false
if [[ "$KEY_SET" == true && "$UNDER_AGENT" != true && -n "$GRAPH_NODE" ]]; then
  sc_step graph-route
  if [[ "$SC_DRY_RUN" == true ]]; then
    show_request GET "$API/v1/graph/nodes/$GRAPH_NODE" key
    sc_step_done
  else
    RG="$(sc_tmpfile graph-node)"
    HG="$(sc_tmpfile graph-headers)"
    GC="$(http GET "$API/v1/graph/nodes/$GRAPH_NODE" key "" "$RG" "$HG")"
    sc_log "GET /v1/graph/nodes/$GRAPH_NODE status=$GC trace_id=$(header_value "$HG" X-Trace-Id)"
    cat -- "$RG"
    printf '\n'
    if [[ "$GC" == 200 ]] && jq -e --arg id "$GRAPH_NODE" '.nodeId == $id' "$RG" >/dev/null 2>&1; then
      GRAPH_DONE=true
      sc_step_done
    else
      check_fail graph-route "GET /v1/graph/nodes/$GRAPH_NODE answered $GC or did not return that nodeId"
    fi
  fi
else
  sc_log "the graph-route step is skipped (needs SC_SMOKE_API_KEY outside CLAUDECODE and a node ID)"
fi

# --- Paid steps: query, evidence, idempotency (human only, B08-5) -----------------------------
QUERY_DONE=false
EVIDENCE_DONE=false
IDEMPOTENCY_DONE=false
if [[ "$KEY_SET" == true && "$UNDER_AGENT" == true ]]; then
  sc_step query
  check_fail query "refused under CLAUDECODE: POST /v1/query spends LLM and embedding money; only the human runs it, outside Claude Code (B08-5); no request was sent"
elif [[ "$KEY_SET" == true && "$SC_DRY_RUN" == true ]]; then
  sc_step query
  show_request POST "$API/v1/query" key "$QUERY_BODY" "Idempotency-Key: $IDEMPOTENCY_KEY"
  sc_dry_note "on 504 DEADLINE_EXCEEDED: at most $RESULT_POLLS x GET $API/v1/jobs/<jobId>/result (X-Api-Key: <redacted>), $RESULT_POLL_SECONDS s apart"
  sc_step evidence
  show_request GET "$API/v1/evidence/<first evidence ID of the answer>" key
  sc_step idempotency
  show_request POST "$API/v1/query" key "$QUERY_BODY" "Idempotency-Key: $IDEMPOTENCY_KEY"
  sc_dry_note "expect the same status, jobId, and queryId, and the header Idempotent-Replayed: true"
  sc_step_done
elif [[ "$KEY_SET" == true ]]; then
  sc_step query
  R1="$(sc_tmpfile query-response)"
  H1="$(sc_tmpfile query-headers)"
  CODE="$(http POST "$API/v1/query" key "$QUERY_BODY" "$R1" "$H1" "Idempotency-Key: $IDEMPOTENCY_KEY")"
  sc_log "POST /v1/query status=$CODE request_id=$(header_value "$H1" X-Request-Id) trace_id=$(header_value "$H1" X-Trace-Id)"
  cat -- "$R1"
  printf '\n'
  JOB_ID="$(jq -r '.jobId // .error.details.jobId // empty' "$R1" 2>/dev/null || true)"
  FIRST_CODE="$CODE"
  RESULT_BODY="$R1"
  if [[ "$CODE" == 504 && -n "$JOB_ID" ]]; then
    sc_log "the synchronous deadline passed; polling the job result (bounded)"
    RP="$(sc_tmpfile job-result)"
    HP="$(sc_tmpfile job-headers)"
    for ((p = 1; p <= RESULT_POLLS; p++)); do
      sleep "$RESULT_POLL_SECONDS"
      PC="$(http GET "$API/v1/jobs/$JOB_ID/result" key "" "$RP" "$HP")"
      sc_log "GET /v1/jobs/$JOB_ID/result poll $p/$RESULT_POLLS status=$PC"
      if [[ "$PC" == 200 ]]; then RESULT_BODY="$RP"; CODE=200; break; fi
    done
  fi
  EVIDENCE_ID="$(jq -r '.evidenceIds[0] // empty' "$RESULT_BODY" 2>/dev/null || true)"
  STATUS="$(jq -r '.status // empty' "$RESULT_BODY" 2>/dev/null || true)"
  if [[ "$CODE" == 200 && "$STATUS" == ANSWERED && -n "$EVIDENCE_ID" ]]; then
    QUERY_DONE=true
    sc_result "query answered: jobId=$JOB_ID queryId=$(jq -r '.queryId' "$RESULT_BODY") evidence_ids=$(jq -r '.evidenceIds | length' "$RESULT_BODY") verification=$(jq -r '.verificationStatus' "$RESULT_BODY")"
    sc_step_done
  else
    check_fail query "POST /v1/query did not return an ANSWERED 200 with evidence (status $CODE, answer status ${STATUS:-none})"
  fi

  sc_step evidence
  if [[ "$QUERY_DONE" == true ]]; then
    RE="$(sc_tmpfile evidence)"
    HE="$(sc_tmpfile evidence-headers)"
    EC="$(http GET "$API/v1/evidence/$EVIDENCE_ID" key "" "$RE" "$HE")"
    sc_log "GET /v1/evidence/$EVIDENCE_ID status=$EC"
    cat -- "$RE"
    printf '\n'
    if [[ "$EC" == 200 ]] && grep -qF -- "$EVIDENCE_ID" "$RE"; then
      EVIDENCE_DONE=true
      sc_step_done
    else
      check_fail evidence "GET /v1/evidence/$EVIDENCE_ID answered $EC or did not name the evidence ID"
    fi
  else
    check_fail evidence "no claim with evidence was returned by the query step"
  fi

  sc_step idempotency
  # Only a stored response is replayed for free; a first request that was not stored (an error
  # other than the 504 deadline) would make a replay run the paid workflow again, so it is skipped.
  if [[ "$FIRST_CODE" == 200 || "$FIRST_CODE" == 202 || "$FIRST_CODE" == 504 ]]; then
    R2="$(sc_tmpfile replay-response)"
    H2="$(sc_tmpfile replay-headers)"
    CODE2="$(http POST "$API/v1/query" key "$QUERY_BODY" "$R2" "$H2" "Idempotency-Key: $IDEMPOTENCY_KEY")"
    REPLAYED="$(header_value "$H2" Idempotent-Replayed)"
    J1="$(jq -r '.jobId // .error.details.jobId // empty' "$R1" 2>/dev/null || true)"
    J2="$(jq -r '.jobId // .error.details.jobId // empty' "$R2" 2>/dev/null || true)"
    Q1="$(jq -r '.queryId // .error.details.queryId // empty' "$R1" 2>/dev/null || true)"
    Q2="$(jq -r '.queryId // .error.details.queryId // empty' "$R2" 2>/dev/null || true)"
    sc_log "replay status=$CODE2 (first $FIRST_CODE) Idempotent-Replayed=${REPLAYED:-absent} jobId=$J2 (first $J1) queryId=$Q2 (first $Q1)"
    if [[ "$CODE2" == "$FIRST_CODE" && "$REPLAYED" == true && -n "$J1" && "$J1" == "$J2" && "$Q1" == "$Q2" ]]; then
      IDEMPOTENCY_DONE=true
      sc_step_done
    else
      check_fail idempotency "the replay with the same Idempotency-Key did not return the stored response"
    fi
  else
    check_fail idempotency "not run: the first response (status $FIRST_CODE) was not stored, so a replay would run the paid workflow again"
  fi
else
  sc_log "SC_SMOKE_API_KEY is not set: the paid query, evidence, and idempotency steps are skipped"
fi

# --- Error path (no API key; no workflow starts) ----------------------------------------------
sc_step error-path
if [[ "$SC_DRY_RUN" == true ]]; then
  show_request POST "$API/v1/query" none "$ERROR_BODY"
  sc_dry_note "expect 401 with error.code UNAUTHORIZED, error.requestId, error.traceId, and an X-Trace-Id header"
  sc_step_done
else
  RX="$(sc_tmpfile error-response)"
  HX="$(sc_tmpfile error-headers)"
  XC="$(http POST "$API/v1/query" none "$ERROR_BODY" "$RX" "$HX")"
  cat -- "$RX"
  printf '\n'
  XT="$(header_value "$HX" X-Trace-Id)"
  if [[ "$XC" == 401 ]] && jq -e '.error.code == "UNAUTHORIZED" and (.error.traceId | type == "string" and length > 0) and (.error.requestId | type == "string")' "$RX" >/dev/null 2>&1 && [[ -n "$XT" ]]; then
    sc_log "error path: 401 UNAUTHORIZED trace_id=$XT"
    sc_step_done
  else
    check_fail error-path "POST /v1/query without a key answered $XC, not the typed 401 UNAUTHORIZED with a trace ID"
  fi
fi

# --- EMR-created network resources (read-only; human-rulings-02 item 5) ------------------------
sc_step emr-network-leftovers
LEFTOVERS=0
if [[ "$HTTP_ONLY" == true ]]; then
  LEFTOVERS="not-checked"
  sc_log "--http-only: the EMR network leftover check is not run"
  sc_step_done
elif [[ "$SC_DRY_RUN" == true ]]; then
  sc_dry_cmd aws emr list-clusters --region "$SC_REGION" --active --query 'Clusters[].[Id,Name,Status.State]' --output json
  sc_dry_cmd aws ec2 describe-vpc-endpoints --region "$SC_REGION" --filters "Name=vpc-id,Values=${VPC_ID:-<vpc_id>}" --output json
  sc_dry_cmd aws ec2 describe-security-groups --region "$SC_REGION" --filters "Name=vpc-id,Values=${VPC_ID:-<vpc_id>}" --output json
  sc_step_done
elif [[ "$NAMES_OK" == true ]]; then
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
else
  sc_log "no Terraform outputs: the EMR network leftover check is not run"
  sc_step_done
fi

sc_step result
if [[ "${#FAILED[@]}" -gt 0 ]]; then
  sc_fail "failed checks: ${FAILED[*]} (emr_network_leftovers=$LEFTOVERS)"
fi
if [[ "$SC_DRY_RUN" == true ]]; then
  sc_step_done
  sc_result "dry run complete: inputs valid; no request was sent and no AWS call was made"
  sc_result "smoke=dry-run"
  exit 0
fi
# B08-13: full only when the paid steps all ran and passed and the AWS checks ran.
NOT_RUN=()
if [[ "$READYZ_READY" != true ]]; then
  NOT_RUN+=("readyz unready (expected)")
fi
if [[ "$GRAPH_DONE" != true ]]; then
  NOT_RUN+=("graph route not run")
fi
if [[ "$QUERY_DONE" != true || "$EVIDENCE_DONE" != true || "$IDEMPOTENCY_DONE" != true ]]; then
  NOT_RUN+=("query not run")
fi
if [[ "$AWS_CHECKS" != true ]]; then
  NOT_RUN+=("aws checks not run")
fi
SUMMARY="env=$ENV_NAME api=$API${EXPECT_SHA:+ sha=$EXPECT_SHA}${EXPECT_DIGEST:+ digest=$EXPECT_DIGEST} readyz_ready=$READYZ_READY graph_route=$GRAPH_DONE query=$QUERY_DONE evidence=$EVIDENCE_DONE idempotency=$IDEMPOTENCY_DONE aws_checks=$AWS_CHECKS emr_network_leftovers=$LEFTOVERS"
if [[ "${#NOT_RUN[@]}" -gt 0 ]]; then
  PARTIAL="$(printf '%s; ' "${NOT_RUN[@]}")"
  PARTIAL="${PARTIAL%; }"
  if [[ "$HTTP_ONLY" == true ]]; then
    sc_step_done
    sc_result "smoke test (HTTP only) passed the checks that ran: $SUMMARY"
    sc_result "smoke=http-only ($PARTIAL)"
    exit 0
  fi
  if [[ "$REQUIRE_QUERY" == true ]]; then
    sc_result "$SUMMARY"
    sc_result "smoke=partial ($PARTIAL)"
    sc_fail "--require-query: the smoke test is partial ($PARTIAL)" 1
  fi
  sc_step_done
  sc_result "smoke test passed the checks that ran: $SUMMARY"
  sc_result "smoke=partial ($PARTIAL)"
  exit 0
fi
sc_step_done
sc_result "smoke test passed: $SUMMARY"
sc_result "smoke=full"
