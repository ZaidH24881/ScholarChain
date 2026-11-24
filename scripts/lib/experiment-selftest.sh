# shellcheck shell=bash
# shellcheck disable=SC2034 # the EXP_* inputs are read by scripts/lib/experiment-http-load.sh
# scripts/lib/experiment-selftest.sh: self-test of the http-load kind of scripts/run-experiment.sh
# (Phase 15 work order 05): parameter checks, load generator path rule, placeholder resolution,
# dry-run output, poller line format, a complete stubbed run, status rules, and collection.
#
# Owner: infra-engineer. Sourced (never executed) by "scripts/check.sh --experiment-selftest". It
# needs scripts/lib/common.sh and scripts/lib/experiment-http-load.sh sourced, and sc_init.
#
# No AWS, network, or real load generator call: a stub "aws" and a stub "python3" under $SC_TMP come
# first in PATH. Nothing in the repository is written. run-experiment.sh itself is human-only and is
# never started here, so its argument parser is covered by shellcheck and by the human's dry run.

_SC_X_PASS=0
_SC_X_FAIL=0
_SC_X_DIR=""
readonly _SC_X_KEY=stubApiKeyValue0123456789abcdefghijklmnop

_sc_x_check() {
  if [[ "$2" == 0 ]]; then
    _SC_X_PASS=$((_SC_X_PASS + 1))
    sc_log "PASS $1"
  else
    _SC_X_FAIL=$((_SC_X_FAIL + 1))
    printf 'EVIDENCE FAIL %s\n%s\n' "$1" "$3" >&2
  fi
}
_sc_x_eq() { if [[ "$2" == "$3" ]]; then _sc_x_check "$1" 0 ""; else _sc_x_check "$1" 1 "  expected: $3
  actual:   $2"; fi; }
_sc_x_has() { if [[ "$2" == *"$3"* ]]; then _sc_x_check "$1" 0 ""; else _sc_x_check "$1" 1 "  expected to contain: $3
  actual: $2"; fi; }
_sc_x_lacks() { if [[ "$2" != *"$3"* ]]; then _sc_x_check "$1" 0 ""; else _sc_x_check "$1" 1 "  must not contain: $3"; fi; }
# _sc_x_jq <name> <json text> <jq condition>
_sc_x_jq() { if jq -e "$3" <<<"$2" >/dev/null 2>&1; then _sc_x_check "$1" 0 ""; else _sc_x_check "$1" 1 "  condition: $3
  json: $2"; fi; }

_sc_x_write_stubs() {
  cat >"$_SC_X_DIR/bin/aws" <<'STUB'
#!/bin/bash
printf '%s\n' "$*" >>"${SC_STUB_LOG:?}"
if [[ "${SC_STUB_FAIL:-}" == "$2" ]]; then
  printf 'An error occurred (AccessDenied) stub failure\n' >&2
  exit 254
fi
case "$1 $2" in
  "ecs describe-services")
    if [[ "${SC_STUB_BAD:-}" == 1 ]]; then printf 'not json\n'; exit 0; fi
    list="" ; on=0
    for a in "$@"; do
      case "$a" in
        --services) on=1 ;;
        --*) on=0 ;;
        *) if [[ "$on" == 1 ]]; then
             list="${list:+$list,}{\"serviceName\":\"$a\",\"desiredCount\":2,\"runningCount\":1,\"pendingCount\":1,\"status\":\"ACTIVE\",\"events\":[]}"
             if [[ "${SC_STUB_MISSING:-}" == 1 ]]; then on=2; fi
           fi ;;
      esac
    done
    printf '{"services":[%s],"failures":[]}\n' "$list" ;;
  "ecs list-tasks") printf '{"taskArns":["arn:aws:ecs:us-east-2:123456789012:task/c/stubtask"]}\n' ;;
  "application-autoscaling describe-scaling-activities") printf '{"ScalingActivities":[]}\n' ;;
  "cloudwatch get-metric-data") printf '{"MetricDataResults":[{"Id":"m1","Timestamps":["2026-11-24T00:00:00Z"],"Values":[1]}]}\n' ;;
  *) printf 'stub aws: unexpected call\n' >&2; exit 64 ;;
esac
STUB
  cat >"$_SC_X_DIR/bin/python3" <<'STUB'
#!/bin/bash
printf 'argv=%s|key=%s|aws=%s\n' "$*" "${SC_EXPERIMENT_API_KEY:+set}" "${AWS_ACCESS_KEY_ID:+set}${AWS_PROFILE:+set}" >>"${SC_STUB_LOG:?}"
out=""
while [[ $# -gt 0 ]]; do
  if [[ "$1" == --out-dir ]]; then out="$2"; fi
  shift
done
i=0
while (( i < ${SC_STUB_LINES:-3} )); do
  printf '{"ts_start":"2026-11-24T00:00:00.000Z","route":"%s","status":%s}\n' "${SC_STUB_ROUTE:-graph-node}" "${SC_STUB_STATUS:-200}" >>"$out/requests.jsonl"
  i=$((i + 1))
done
if [[ -n "${SC_STUB_SLEEP:-}" ]]; then sleep "$SC_STUB_SLEEP"; fi
printf '{"phases":[{"name":"load","aborted":false},{"name":"cool","aborted":false}]}\n' >"$out/phases.json"
exit "${SC_STUB_RC:-0}"
STUB
  chmod 700 "$_SC_X_DIR/bin/aws" "$_SC_X_DIR/bin/python3"
}

# _sc_x_bad <name> <jq edit of the valid manifest> <expected error substring>
_sc_x_bad() {
  local f="$_SC_X_DIR/bad.json" out rc=0
  jq "$2" "$_SC_X_DIR/good.json" >"$f"
  out="$(trap - ERR; exp_http_check "$f" 2>&1)" || rc=$?
  _sc_x_eq "check-refuses-$1" "$rc" 1
  _sc_x_has "check-message-$1" "$out" "$3"
}

# _sc_x_run <name> [actions json]: one stubbed exp_http_run in a subshell; prints the state as JSON.
_sc_x_run() {
  local raw="$_SC_X_DIR/raw-$1"
  mkdir "$raw"
  (
    trap - ERR
    set +e
    export SC_EXPERIMENT_API_KEY="$_SC_X_KEY" AWS_ACCESS_KEY_ID=ASIASTUB AWS_SECRET_ACCESS_KEY=stub AWS_SESSION_TOKEN=stub
    EXP_RAW="$raw"
    EXP_MANIFEST_COPY="$_SC_X_DIR/good.json"
    EXP_BASE_URL=https://stub.example
    EXP_LOADGEN=load-tests/loadgen.py
    EXP_MAX_SECONDS=60
    EXP_DEADLINE=$(( $(date +%s) + ${SC_X_DEADLINE:-60} ))
    EXP_CLUSTER=stub-cluster
    EXP_PREFIXED_SERVICES=(s-query s-graph s-evidence)
    EXP_MAX_REQUESTS="${SC_X_MAX_REQUESTS:-100}"
    EXP_MAX_LLM=1
    EXP_ACTIONS="${2:-[]}"
    EXP_EVERY=15
    exp_http_run >"$raw.out" 2>&1 </dev/null
    s="$(exp_http_summary "$raw" 2)"
    jq -cn --argjson s "$s" --arg st "$(exp_http_status "$s")" --arg rc "$EXP_LOADGEN_RC" --arg b "$EXP_BOUND_EXCEEDED" \
      --arg d "$EXP_STOPPED_AT_DEADLINE" --argjson u "$EXP_ACTIONS_UNCONFIRMED" --argjson p "$EXP_POLLS" --argjson pe "$EXP_POLL_ERRORS" \
      --arg left "$EXP_LOADGEN_PID$EXP_POLLER_PID" \
      '{summary: $s, status: $st, rc: $rc, bound: $b, deadline: $d, unconfirmed: $u, polls: $p, poll_errors: $pe, left: $left}'
  )
}

sc_selftest_experiment() {
  local out rc line f
  _SC_X_DIR="$(mktemp -d "$SC_TMP/experiment-selftest.XXXXXX")"
  mkdir "$_SC_X_DIR/bin"
  _sc_x_write_stubs
  local PATH="$_SC_X_DIR/bin:$PATH"
  export PATH
  export SC_STUB_LOG="$_SC_X_DIR/stub.log"
  : >"$SC_STUB_LOG"
  # The shared manifest validator (SC_JQ_MANIFEST): every repository manifest, then the http-load
  # extensions, which the other kinds must not get.
  for f in experiments/manifests/*.json; do
    rc=0
    sc_validate_experiment_manifest "$f" structure || rc=$?
    _sc_x_check "manifest-structure-${f##*/}" "$rc" "$SC_MANIFEST_ERRORS"
  done
  f="$_SC_X_DIR/d-query-load.json"
  jq '.resource_limits.max_ecs_tasks = 8 | .resource_limits.max_requests = 300000 | .resource_limits.max_llm_calls = 20' experiments/manifests/d-query-load.json >"$f"
  rc=0
  sc_validate_experiment_manifest "$f" structure || rc=$?
  _sc_x_check "manifest-http-load-upper-limits" "$rc" "$SC_MANIFEST_ERRORS"
  jq '.resource_limits.max_ecs_tasks = 9 | .resource_limits.max_requests = 300001 | .resource_limits.max_llm_calls = 21 | .parameters.other = [{a: 1}]' experiments/manifests/d-query-load.json >"$f"
  rc=0
  sc_validate_experiment_manifest "$f" structure || rc=$?
  _sc_x_eq "manifest-http-load-over-limits" "$rc $(awk 'END { print NR }' <<<"$SC_MANIFEST_ERRORS")" "1 4"
  jq '.kind = "query-load" | .resource_limits.max_ecs_tasks = 3 | .resource_limits.max_requests = 20001 | .resource_limits.max_llm_calls = 20' experiments/manifests/d-query-load.json >"$f"
  rc=0
  sc_validate_experiment_manifest "$f" structure || rc=$?
  _sc_x_has "manifest-other-kind-no-phases" "$rc $SC_MANIFEST_ERRORS" "parameters.phases must be"
  _sc_x_has "manifest-other-kind-phases-message" "$SC_MANIFEST_ERRORS" "only for kind http-load"
  _sc_x_has "manifest-other-kind-tasks" "$SC_MANIFEST_ERRORS" "max_ecs_tasks must be an integer from 0 to 2"
  _sc_x_has "manifest-other-kind-requests" "$SC_MANIFEST_ERRORS" "max_requests must be an integer from 0 to 20000"
  jq -n '{kind: "http-load",
    resource_limits: {max_duration_minutes: 10, max_emr_instances: 0, max_ecs_tasks: 7, max_concurrency: 5, max_requests: 1000, max_llm_calls: 2, max_cost_usd: 1},
    parameters: {phases: [
      {name: "load", concurrency: 5, duration_seconds: 60, mix: [{route: "graph-node", weight: 4, ids: ["r1"]}, {route: "query", weight: 1, ids: ["q?"]}]},
      {name: "cool", concurrency: 0, duration_seconds: 60, mix: []}]},
    metrics: [
      {namespace: "AWS/ECS", metric_name: "CPUUtilization", dimensions: {ClusterName: "UNRESOLVED-cluster", ServiceName: "UNRESOLVED-graph-service"}, stat: "SampleCount", period_seconds: 60},
      {namespace: "AWS/Neptune", metric_name: "CPUUtilization", dimensions: {DBClusterIdentifier: "UNRESOLVED-neptune"}, stat: "p95", period_seconds: 60},
      {namespace: "AWS/ApiGateway", metric_name: "Latency", dimensions: {ApiId: "UNRESOLVED-api"}, stat: "p50", period_seconds: 60}]}' >"$_SC_X_DIR/good.json"

  # Parameter checks.
  rc=0
  out="$(trap - ERR; exp_http_check "$_SC_X_DIR/good.json" 2>&1)" || rc=$?
  _sc_x_eq check-accepts-valid "$rc:$out" "0:"
  _sc_x_bad requests-over-cap '.resource_limits.max_requests = 300001' "max_requests must be"
  _sc_x_bad llm-over-cap '.resource_limits.max_llm_calls = 21' "max_llm_calls must be"
  _sc_x_bad tasks-over-cap '.resource_limits.max_ecs_tasks = 9' "max_ecs_tasks must be"
  _sc_x_bad concurrency-over-cap '.resource_limits.max_concurrency = 101' "max_concurrency must be"
  _sc_x_bad concurrency-over-limit '.parameters.phases[0].concurrency = 6' "concurrency must be"
  _sc_x_bad route '.parameters.phases[0].mix[0].route = "graph"' "route must be"
  _sc_x_bad weight '.parameters.phases[0].mix[0].weight = 0' "weight must be"
  _sc_x_bad placeholder-id '.parameters.phases[0].mix[0].ids = ["FILL-x"]' "placeholder"
  _sc_x_bad duplicate-phase '.parameters.phases[1].name = "load"' "must be unique"
  _sc_x_bad too-long '.parameters.phases[1].duration_seconds = 600' "more than max_duration_minutes"
  _sc_x_bad query-without-llm '.resource_limits.max_llm_calls = 0' "max_llm_calls is 0"
  _sc_x_bad no-phases 'del(.parameters.phases)' "parameters.phases must be"
  _sc_x_bad phase-unknown-field '.parameters.phases[0].extra = 1' "must have exactly name"
  _sc_x_bad mix-unknown-field '.parameters.phases[0].mix[0].extra = 1' "must have exactly route"
  _sc_x_bad mix-too-long '.parameters.phases[0].mix = [range(21) | {route: "graph-node", weight: 1, ids: ["r"]}]' "1 to 20 entries"
  _sc_x_bad cooldown-with-mix '.parameters.phases[1].mix = [{route: "graph-node", weight: 1, ids: ["r"]}]' "must be an empty array"
  _sc_x_bad cooldown-without-mix 'del(.parameters.phases[1].mix)' "must be an empty array"
  _sc_x_bad actions-empty '.parameters.actions = []' "array of 1 to 5 actions"
  _sc_x_bad actions-null '.parameters.actions = null' "array of 1 to 5 actions"
  _sc_x_bad think-time '.parameters.think_time_ms = 60001' "think_time_ms must be"
  _sc_x_bad request-timeout '.parameters.request_timeout_seconds = 0' "request_timeout_seconds must be"
  _sc_x_bad seed '.parameters.seed = 7' "seed must be"
  _sc_x_bad query-replay '.parameters.query_replay = "yes"' "query_replay must be"
  _sc_x_bad parameter-max-requests '.parameters.max_requests = 300001' "parameters.max_requests must be"
  _sc_x_bad parameter-max-llm '.parameters.max_llm_calls = 21' "parameters.max_llm_calls must be"
  _sc_x_bad period '.metrics[0].period_seconds = 300' "period_seconds must be 60"
  _sc_x_bad action-type '.parameters.actions = [{name: "a", type: "reboot", service: "graph", offset_seconds: 5}]' "type must be ecs-stop-task"
  _sc_x_bad action-query '.parameters.actions = [{name: "a", type: "ecs-stop-task", service: "query", offset_seconds: 5}]' "must be graph or evidence"
  _sc_x_bad action-late '.parameters.actions = [{name: "a", type: "ecs-stop-task", service: "graph", offset_seconds: 500}]' "after the end"
  jq '.parameters.actions = [{name: "a", type: "ecs-stop-task", service: "graph", offset_seconds: 5}]' "$_SC_X_DIR/good.json" >"$_SC_X_DIR/act.json"
  rc=0
  out="$(trap - ERR; exp_http_check "$_SC_X_DIR/act.json" 2>&1)" || rc=$?
  _sc_x_eq check-accepts-action "$rc:$out" "0:"
  _sc_x_jq actions-default-timeout "$(exp_http_actions "$_SC_X_DIR/act.json")" '.[0].confirm_timeout_seconds == 300'

  # Load generator path rule.
  for f in load-tests/loadgen.py load-tests/a_b-1.py; do
    if exp_loadgen_path_ok "$f"; then _sc_x_check "loadgen-path-ok-$f" 0 ""; else _sc_x_check "loadgen-path-ok-$f" 1 "refused"; fi
  done
  for f in /tmp/loadgen.py scripts/loadgen.py load-tests/../x.py load-tests/sub/x.py load-tests/x.sh; do
    if exp_loadgen_path_ok "$f"; then _sc_x_check "loadgen-path-refused-$f" 1 "accepted"; else _sc_x_check "loadgen-path-refused-$f" 0 ""; fi
  done
  rc=0
  out="$( (exp_check_loadgen scripts/plan.sh) 2>&1 )" || rc=$?
  _sc_x_eq loadgen-outside-exit-4 "$rc" 4

  # Max counts: tfvars first, then the variable default.
  printf 'query_max_count = 3\n' >"$_SC_X_DIR/t.tfvars"
  printf 'variable "reader_max_count" {\n  type    = number\n  default = 2\n}\nvariable "x" {\n  default = 9\n}\n' >"$_SC_X_DIR/v.tf"
  _sc_x_eq max-count-tfvars "$(exp_max_count "$_SC_X_DIR/t.tfvars" "$_SC_X_DIR/v.tf" query)" 3
  _sc_x_eq max-count-default "$(exp_max_count "$_SC_X_DIR/t.tfvars" "$_SC_X_DIR/v.tf" reader)" 2
  _sc_x_eq max-count-missing "$(exp_max_count "$_SC_X_DIR/t.tfvars" "$_SC_X_DIR/v.tf" worker)" ""

  # Placeholders.
  printf '{"ecs_cluster_name":{"value":"c1"},"graph_service_name":{"value":"c1-graph"},"neptune_cluster_identifier":{"value":"n1"}}\n' >"$_SC_X_DIR/outputs.json"
  out="$(exp_resolve_metrics "$_SC_X_DIR/good.json" "$_SC_X_DIR/outputs.json" abc123)"
  _sc_x_jq placeholders-resolved "$out" '.[0].dimensions == {ClusterName: "c1", ServiceName: "c1-graph"} and .[1].dimensions.DBClusterIdentifier == "n1" and .[2].dimensions.ApiId == "abc123"'
  jq '.metrics[0].dimensions.ServiceName = "UNRESOLVED-evidence" | .metrics[1].dimensions = {TableName: "UNRESOLVED-t"}' "$_SC_X_DIR/good.json" >"$_SC_X_DIR/unres.json"
  out="$(exp_resolve_metrics "$_SC_X_DIR/unres.json" "$_SC_X_DIR/outputs.json" "")"
  _sc_x_jq placeholders-unresolvable "$out" '[.[].dimensions[] | select(startswith("UNRESOLVABLE:"))] | length == 3'

  # Dry run: every line is a marker, the key is redacted, no stub is called.
  out="$( (
    SC_DRY_RUN=true
    EXP_MANIFEST="$_SC_X_DIR/act.json" EXP_MANIFEST_COPY=raw/manifest.json EXP_LOADGEN=load-tests/loadgen.py
    EXP_BASE_URL=https://stub.example EXP_RAW=raw EXP_MAX_SECONDS=420 EXP_CLUSTER=c1
    EXP_PREFIXED_SERVICES=(s-query s-graph s-evidence)
    EXP_ACTIONS="$(exp_http_actions "$_SC_X_DIR/act.json")" EXP_MAX_REQUESTS=1000 EXP_MAX_LLM=2
    SC_EXPERIMENT_API_KEY="$_SC_X_KEY"
    exp_http_dry_run
  ) 2>&1 )"
  _sc_x_has dry-run-loadgen "$out" "DRY-RUN python3 load-tests/loadgen.py --manifest raw/manifest.json --base-url https://stub.example --out-dir raw --api-key-env SC_EXPERIMENT_API_KEY --max-seconds 420"
  _sc_x_has dry-run-poller "$out" "--services s-query s-graph s-evidence -> ecs-services.jsonl"
  _sc_x_has dry-run-action "$out" "PRINT the stop-task command"
  _sc_x_lacks dry-run-no-key "$out" "$_SC_X_KEY"
  _sc_x_eq dry-run-no-call "$(cat -- "$SC_STUB_LOG")" ""

  # Poller line format.
  line="$(exp_poll_once 7 c1 s-query s-graph)"
  _sc_x_eq poll-one-line "$(awk 'END { print NR }' <<<"$line")" 1
  _sc_x_jq poll-format "$line" '.seq == 7 and .ok and .error == null and (.ts | test("^[0-9-]{10}T[0-9:]{8}Z$")) and (.ts_end | test("Z$")) and .services == [{service: "s-query", desired: 2, running: 1, pending: 1, status: "ACTIVE"}, {service: "s-graph", desired: 2, running: 1, pending: 1, status: "ACTIVE"}]'
  line="$(SC_STUB_FAIL=describe-services exp_poll_once 8 c1 s-query)"
  _sc_x_jq poll-failure-is-a-line "$line" '.seq == 8 and .ok == false and (.error | contains("AccessDenied")) and .services == [] and (.ts | test("Z$"))'
  line="$(SC_STUB_BAD=1 exp_poll_once 9 c1 s-query)"
  _sc_x_jq poll-bad-json-is-a-line "$line" '.ok == false and (.error | contains("not the expected JSON"))'
  line="$(SC_STUB_MISSING=1 exp_poll_once 10 c1 s-query s-graph)"
  _sc_x_jq poll-missing-service "$line" '.ok == false and (.error | contains("expected 2 services, got 1")) and (.services | length) == 1'

  # A complete stubbed run.
  : >"$SC_STUB_LOG"
  out="$(SC_STUB_SLEEP=3 _sc_x_run ok)"
  _sc_x_jq run-completed "$out" '.status == "completed" and .rc == "0" and .summary.ok == 3 and .summary.phases_done == 2 and .polls >= 1 and .poll_errors == 0 and .left == ""'
  _sc_x_has run-key-by-environment "$(cat -- "$SC_STUB_LOG")" "--api-key-env SC_EXPERIMENT_API_KEY --max-seconds 60|key=set|aws="
  _sc_x_lacks run-loadgen-without-aws-credentials "$(cat -- "$SC_STUB_LOG")" "|aws=set"
  _sc_x_lacks run-key-not-in-argv-or-output "$(cat -- "$SC_STUB_LOG" "$_SC_X_DIR"/raw-ok.out "$_SC_X_DIR"/raw-ok/*)" "$_SC_X_KEY"
  out="$(SC_STUB_STATUS=503 SC_STUB_SLEEP=2 _sc_x_run allfail)"
  _sc_x_jq run-all-failed "$out" '.status == "failed" and .summary.by_status["503"] == 3'
  out="$(SC_STUB_RC=1 SC_STUB_SLEEP=2 _sc_x_run loadgen-rc)"
  _sc_x_jq run-loadgen-error-is-partial "$out" '.status == "partial" and .rc == "1"'
  out="$(SC_STUB_FAIL=describe-services SC_STUB_SLEEP=2 _sc_x_run pollfail)"
  _sc_x_jq run-poll-error-is-partial "$out" '.status == "partial" and .polls >= 1 and .poll_errors == .polls'
  out="$(SC_STUB_ROUTE=query SC_STUB_SLEEP=2 _sc_x_run llm)"
  _sc_x_jq run-llm-bound "$out" '.status == "failed" and (.bound | contains("max_llm_calls"))'
  out="$(SC_X_MAX_REQUESTS=2 SC_STUB_SLEEP=2 _sc_x_run reqs)"
  _sc_x_jq run-request-bound "$out" '.status == "failed" and (.bound | contains("max_requests"))'
  out="$(SC_X_DEADLINE=2 SC_STUB_SLEEP=20 _sc_x_run deadline)"
  _sc_x_jq run-deadline "$out" '.status == "partial" and .deadline == "true" and .left == ""'

  # Action: printed with a real task ARN, never run; unconfirmed here (no terminal).
  : >"$SC_STUB_LOG"
  out="$(SC_STUB_SLEEP=6 _sc_x_run action '[{"name":"stop-graph","type":"ecs-stop-task","service":"graph","offset_seconds":1,"confirm_timeout_seconds":2}]')"
  _sc_x_jq action-unconfirmed-is-partial "$out" '.status == "partial" and .unconfirmed == 1'
  _sc_x_has action-command-printed "$(cat -- "$_SC_X_DIR/raw-action.out")" "ecs stop-task --region us-east-2 --cluster stub-cluster --task arn:aws:ecs:us-east-2:123456789012:task/c/stubtask --reason experiment-stop-graph"
  _sc_x_lacks action-never-runs-stop-task "$(cat -- "$SC_STUB_LOG")" "stop-task"
  out="$(jq -sc '[.[].event]' "$_SC_X_DIR/raw-action/actions.jsonl")"
  _sc_x_eq action-log "$out" '["printed","confirm-timeout"]'

  # Collection.
  : >"$SC_STUB_LOG"
  mkdir "$_SC_X_DIR/collect"
  EXP_COLLECT_ERRORS=0
  EXP_METRICS_EMPTY=0
  exp_collect "$_SC_X_DIR/collect" "$(exp_resolve_metrics "$_SC_X_DIR/good.json" "$_SC_X_DIR/outputs.json" abc123)" 1764000030 1764000090 c1 s-query s-graph 2>/dev/null
  _sc_x_eq collect-no-errors "$EXP_COLLECT_ERRORS:$EXP_METRICS_EMPTY" "0:0"
  _sc_x_jq collect-activities "$(cat -- "$_SC_X_DIR/collect/scaling-activities.json")" '[.services[].resource_id] == ["service/c1/s-query", "service/c1/s-graph"] and all(.services[]; .ok) and (.collected_utc | test("Z$"))'
  _sc_x_jq collect-events "$(cat -- "$_SC_X_DIR/collect/ecs-service-events.json")" '(.services | length) == 2 and .services[1].response.services[0].serviceName == "s-graph"'
  _sc_x_jq collect-metric "$(cat -- "$_SC_X_DIR/collect/metrics/01-CPUUtilization-SampleCount.json")" '.ok and .metric.period_seconds == 60 and .window == {start_utc: "2025-11-24T16:00:00Z", end_utc: "2025-11-24T16:07:00Z"}'
  _sc_x_eq collect-metric-count "$(find "$_SC_X_DIR/collect/metrics" -type f | awk 'END { print NR }')" 3
  mkdir "$_SC_X_DIR/collect2"
  export SC_STUB_FAIL=get-metric-data
  exp_collect "$_SC_X_DIR/collect2" "$(exp_resolve_metrics "$_SC_X_DIR/good.json" "$_SC_X_DIR/outputs.json" abc123)" 1764000030 1764000090 c1 s-query 2>/dev/null
  unset SC_STUB_FAIL
  _sc_x_eq collect-failed-reads-counted "$EXP_COLLECT_ERRORS" 3
  _sc_x_jq collect-failed-read-recorded "$(cat -- "$_SC_X_DIR/collect2/metrics/02-CPUUtilization-p95.json")" '.ok == false and (.error | contains("AccessDenied")) and .response == null'
  _sc_x_jq raw-files "$(exp_raw_files "$_SC_X_DIR/collect")" 'length == 5 and all(.[]; (.sha256 | length) == 64 and .bytes > 0)'
  EXP_COLLECT_ERRORS=0
  _sc_x_jq record-shape "$(EXP_LOADGEN_RC=0 exp_http_record '{"sent":1}' '[]')" '.loadgen.exit_code == 0 and .poller.interval_seconds == 15 and .raw_files == []'

  sc_result "experiment self-test: passed=$_SC_X_PASS failed=$_SC_X_FAIL (bash $BASH_VERSION)"
  [[ "$_SC_X_FAIL" -eq 0 ]]
}
