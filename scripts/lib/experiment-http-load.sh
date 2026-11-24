# shellcheck shell=bash
# shellcheck disable=SC2034 # the EXP_* result globals are read by scripts/run-experiment.sh
# scripts/lib/experiment-http-load.sh: the http-load kind of scripts/run-experiment.sh (Phase 15
# work order 05; contract: docs/agent-runs/phase-15/prep-interfaces.md sections 7 and 8).
#
# Owner: infra-engineer. Sourced (never executed) by scripts/run-experiment.sh and by the self-test
# scripts/lib/experiment-selftest.sh. It needs scripts/lib/common.sh sourced and initialized.
#
# Every AWS call here is a read (describe-services, list-tasks, describe-scaling-activities,
# get-metric-data). Nothing here changes AWS state: an action only PRINTS the command that the human
# runs in another terminal. Poller reads are bounded by EXP_POLL_TIMEOUT and are not retried (the
# next poll is the retry; a failed poll is written as a line). Collection reads use the bounded
# retries of common.sh. All timestamps are UTC ISO-8601 from this machine's clock, the same clock
# that the load generator uses.
#
# Raw files of one run (experiments/<experiment_id>/raw/<run-id>/):
#   manifest.json            byte copy of the approved manifest (input of the load generator)
#   requests.jsonl           load generator: one line per request
#   phases.json              load generator: phase start and end
#   loadgen.log              load generator: standard output and error
#   ecs-services.jsonl       poller, one line per poll (every 15 s):
#                              {"ts","ts_end","seq","ok":true,"error":null,"services":[{"service",
#                               "desired","running","pending","status"}]}
#                            a failed poll: {"ts","ts_end","seq","ok":false,"error":"...","services":[]}
#   actions.jsonl            only with actions: {"ts","action","event","service",...}
#   scaling-activities.json  {"collected_utc","services":[{"service","resource_id","ok","error",
#                              "collected_utc","response"}]}
#   ecs-service-events.json  {"collected_utc","services":[{"service","ok","error","collected_utc",
#                              "response"}]} (response.services[0].events, newest first, at most 100)
#   metrics/<NN>-<metric>-<stat>.json  {"metric","window","ok","error","collected_utc","response"}
#   run-record.json          written last by run-experiment.sh

readonly EXP_LOADGEN_PATH=load-tests/loadgen.py
readonly EXP_KEY_ENV=SC_EXPERIMENT_API_KEY
readonly EXP_POLL_INTERVAL=15
readonly EXP_POLL_TIMEOUT=12
readonly EXP_TAIL_SECONDS=300
readonly EXP_STOP_GRACE=45
readonly EXP_CONFIRM_TIMEOUT=300
readonly EXP_BOUNDS_EVERY=5
# Hard bounds of the kind (work order 05 item 3), on top of the manifest schema.
readonly EXP_CAP_REQUESTS=300000
readonly EXP_CAP_LLM=20
readonly EXP_CAP_TASKS=8
readonly EXP_CAP_CONCURRENCY=100
# Environment credentials last about 15 minutes: a longer http-load run needs profile mode.
readonly EXP_ENV_MODE_MAX_SECONDS=600

# Run bounds (set by run-experiment.sh from the manifest; 0 refuses every request).
EXP_MAX_REQUESTS=0
EXP_MAX_LLM=0
# State of the running load (the EXIT hook of run-experiment.sh stops the children with it).
EXP_LOADGEN_PID=""
EXP_POLLER_PID=""
EXP_STOP_FILE=""
EXP_LOADGEN_RC=""
EXP_STOPPED_AT_DEADLINE=false
EXP_BOUND_EXCEEDED=""
EXP_ACTIONS_UNCONFIRMED=0
EXP_COLLECT_ERRORS=0
EXP_METRICS_EMPTY=0
EXP_POLLS=0
EXP_POLL_ERRORS=0

# jq program: one error line per violation of the http-load parameter shape. Input: the manifest.
# $reqcap, $llmcap, $taskcap, $conccap: the hard bounds.
# shellcheck disable=SC2016 # jq program, not a shell expansion
readonly EXP_JQ_CHECK='
def need(cond; msg): if cond then empty else msg end;
def int($lo; $hi): type == "number" and . == floor and . >= $lo and . <= $hi;
def str($lo; $hi): type == "string" and length >= $lo and length <= $hi;
. as $m
| (.resource_limits) as $r
| (.parameters.phases) as $phases
| (if .parameters | has("actions") then .parameters.actions else [] end) as $actions
| need($r.max_requests | int(1; $reqcap); "resource_limits.max_requests must be an integer from 1 to \($reqcap) for http-load"),
  need($r.max_llm_calls | int(0; $llmcap); "resource_limits.max_llm_calls must be an integer from 0 to \($llmcap) for http-load"),
  need($r.max_ecs_tasks | int(1; $taskcap); "resource_limits.max_ecs_tasks must be an integer from 1 to \($taskcap) for http-load"),
  need($r.max_concurrency | int(1; $conccap); "resource_limits.max_concurrency must be an integer from 1 to \($conccap) for http-load"),
  ( if ($phases | type) != "array" or ($phases | length) < 1 or ($phases | length) > 20 then "parameters.phases must be an array of 1 to 20 phases"
    else
      ( $phases | to_entries[] | .key as $i | .value
        | if type != "object" then "parameters.phases[\($i)] must be an object" else
            need(keys == ["concurrency","duration_seconds","mix","name"]; "parameters.phases[\($i)] must have exactly name, concurrency, duration_seconds, mix"),
            need(.name | type == "string" and test("^[a-z0-9][a-z0-9-]{0,63}$"); "parameters.phases[\($i)].name must match ^[a-z0-9][a-z0-9-]{0,63}$"),
            need(.concurrency | int(0; $r.max_concurrency); "parameters.phases[\($i)].concurrency must be an integer from 0 to max_concurrency"),
            need(.duration_seconds | int(1; 14400); "parameters.phases[\($i)].duration_seconds must be an integer from 1 to 14400"),
            ( if .concurrency == 0 then need(.mix == []; "parameters.phases[\($i)].mix must be an empty array (concurrency 0 is a cooldown)")
              elif (.mix | type) != "array" or (.mix | length) < 1 or (.mix | length) > 20 then "parameters.phases[\($i)].mix must be an array of 1 to 20 entries"
              else
                ( .mix | to_entries[] | .key as $j | .value
                  | if type != "object" then "parameters.phases[\($i)].mix[\($j)] must be an object" else
                      need(keys == ["ids","route","weight"]; "parameters.phases[\($i)].mix[\($j)] must have exactly route, weight, ids"),
                      need(.route | IN("graph-node","graph-neighbors","evidence","explain","query"); "parameters.phases[\($i)].mix[\($j)].route must be graph-node, graph-neighbors, evidence, explain, or query"),
                      need(.weight | type == "number" and . > 0 and . <= 1000; "parameters.phases[\($i)].mix[\($j)].weight must be a number greater than 0 and at most 1000"),
                      need((.ids | type) == "array" and (.ids | length) >= 1 and (.ids | length) <= 1000 and all(.ids[]; str(1; 1000)); "parameters.phases[\($i)].mix[\($j)].ids must be 1 to 1000 non-empty strings"),
                      need(((.ids | type) != "array") or all(.ids[]; (type != "string") or (test("^(UNRESOLVED|FILL)-") | not)); "parameters.phases[\($i)].mix[\($j)].ids still holds an UNRESOLVED- or FILL- placeholder")
                    end )
              end )
          end ),
      need(([$phases[] | objects | .name] | length) == ([$phases[] | objects | .name] | unique | length); "parameters.phases: the phase names must be unique"),
      need(([$phases[] | objects | .duration_seconds | numbers] | add // 0) <= ($r.max_duration_minutes * 60); "the phases last \([$phases[] | objects | .duration_seconds | numbers] | add // 0) s, more than max_duration_minutes"),
      need(any($phases[]; type == "object" and (.concurrency | type) == "number" and .concurrency > 0); "parameters.phases: at least one phase must have concurrency greater than 0"),
      need(($r.max_llm_calls >= 1) or (any($phases[] | objects | select(.concurrency != 0) | .mix[]?; .route == "query") | not); "a phase sends query requests but max_llm_calls is 0")
    end ),
  need(all($m.metrics[]; .period_seconds == 60); "metrics: period_seconds must be 60 for http-load"),
  need((.parameters | has("actions") | not) or (($actions | type) == "array" and ($actions | length) >= 1 and ($actions | length) <= 5); "parameters.actions must be an array of 1 to 5 actions (leave it out for none)"),
  ( .parameters
    | need((has("think_time_ms") | not) or (.think_time_ms | int(0; 60000)); "parameters.think_time_ms must be an integer from 0 to 60000"),
      need((has("request_timeout_seconds") | not) or (.request_timeout_seconds | int(1; 120)); "parameters.request_timeout_seconds must be an integer from 1 to 120"),
      need((has("seed") | not) or (.seed | str(1; 64)); "parameters.seed must be a string of 1 to 64 characters"),
      need((has("query_replay") | not) or (.query_replay | type == "boolean"); "parameters.query_replay must be true or false"),
      need((has("max_requests") | not) or (.max_requests | int(0; $reqcap)); "parameters.max_requests must be an integer from 0 to \($reqcap)"),
      need((has("max_llm_calls") | not) or (.max_llm_calls | int(0; $llmcap)); "parameters.max_llm_calls must be an integer from 0 to \($llmcap)") ),
  ( $actions | arrays | to_entries[] | .key as $i | .value
    | if type != "object" then "parameters.actions[\($i)] must be an object" else
        need(keys == ["name","offset_seconds","service","type"]; "parameters.actions[\($i)] must have exactly name, type, service, offset_seconds"),
        need(.name | type == "string" and test("^[a-z0-9][a-z0-9-]{0,63}$"); "parameters.actions[\($i)].name must match ^[a-z0-9][a-z0-9-]{0,63}$"),
        need(.type == "ecs-stop-task"; "parameters.actions[\($i)].type must be ecs-stop-task"),
        need(.service | IN("graph","evidence"); "parameters.actions[\($i)].service must be graph or evidence"),
        need(.offset_seconds | int(0; 14400); "parameters.actions[\($i)].offset_seconds must be an integer from 0 to 14400"),
        need((.offset_seconds | type) != "number" or .offset_seconds < ([$phases[]? | objects | .duration_seconds | numbers] | add // 0); "parameters.actions[\($i)].offset_seconds is after the end of the phases")
      end )'

# exp_http_check <manifest>: prints one line per violation; returns 0 when there is none.
exp_http_check() {
  local errs
  if ! errs="$(trap - ERR; jq -r --argjson reqcap "$EXP_CAP_REQUESTS" --argjson llmcap "$EXP_CAP_LLM" \
    --argjson taskcap "$EXP_CAP_TASKS" --argjson conccap "$EXP_CAP_CONCURRENCY" "$EXP_JQ_CHECK" "$1" 2>&1)"; then
    printf 'the http-load validator could not read the manifest parameters: %s\n' "${errs:0:300}"
    return 1
  fi
  if [[ -n "$errs" ]]; then
    printf '%s\n' "$errs"
    return 1
  fi
}

# exp_http_actions <manifest>: parameters.actions ordered by offset_seconds, as JSON, each with the
# fixed confirmation timeout.
exp_http_actions() {
  jq -c --argjson t "$EXP_CONFIRM_TIMEOUT" '[(.parameters.actions // [])[] | .confirm_timeout_seconds = $t] | sort_by(.offset_seconds)' "$1"
}

# exp_loadgen_path_ok <path>: true for a *.py file directly under load-tests/ (no other directory,
# no ".." segment).
exp_loadgen_path_ok() {
  [[ "$1" =~ ^load-tests/[A-Za-z0-9_-]+\.py$ ]]
}

# exp_check_loadgen <path>: refuse (exit 4) a path outside load-tests/ and a file that is not
# committed at HEAD and unmodified.
exp_check_loadgen() {
  if ! exp_loadgen_path_ok "$1"; then
    sc_fail "the load generator '$1' is not a .py file directly under load-tests/" 4
  fi
  if [[ -L "$SC_ROOT/load-tests" ]] || ! sc_git_committed_unmodified "$1"; then
    sc_fail "the load generator $1 is missing, not committed at HEAD, or modified" 4
  fi
}

# exp_max_count <tfvars file> <variables.tf> <query|reader>: <name>_max_count from the tfvars file,
# else the default in variables.tf; empty when neither has it. reader_max_count bounds the graph and
# the evidence service each.
exp_max_count() {
  local v
  v="$(awk -v k="$3_max_count" '$1 == k && $2 == "=" { print $3; exit }' "$1")"
  if [[ -z "$v" ]]; then
    v="$(awk -v k="\"$3_max_count\"" '$1 == "variable" { inb = ($2 == k) } inb && $1 == "default" { print $3; exit }' "$2")"
  fi
  printf '%s' "$v"
}

# exp_resolve_metrics <manifest> <outputs file> <api id>: the manifest metrics with every
# UNRESOLVED-<...> dimension value resolved from the Terraform outputs: ApiId; ClusterName;
# ServiceName (the placeholder names exactly one of query, graph, evidence); DBClusterIdentifier.
# Any other placeholder becomes UNRESOLVABLE:<value> (the caller refuses it).
exp_resolve_metrics() {
  jq -c --arg api "$3" --slurpfile out "$2" '
    ($out[0]) as $o
    | def outv($n): ($o[$n].value // "") | if type == "string" then . else "" end;
      def svc: . as $p | [("query","graph","evidence") | select(. as $s | $p | contains($s))]
        | if length == 1 then outv(.[0] + "_service_name") else "" end;
      [.metrics[] | .dimensions |= with_entries(
        if (.value | startswith("UNRESOLVED-")) then
          ( .value as $p
            | (if .key == "ApiId" then $api
               elif .key == "ClusterName" then outv("ecs_cluster_name")
               elif .key == "ServiceName" then ($p | svc)
               elif .key == "DBClusterIdentifier" then outv("neptune_cluster_identifier")
               else "" end) as $v
            | .value = (if $v == "" then "UNRESOLVABLE:" + $p else $v end) )
        else . end)]' "$1"
}

# exp_error_text <rc> <stderr file>: a short, single-line error text.
exp_error_text() {
  if [[ "$1" == 124 ]]; then
    printf 'timeout'
  else
    printf 'exit %s: %s' "$1" "$(_sc_first_line "$2")"
  fi
}

# exp_poll_once <seq> <cluster> <service...>: one poll line on stdout, whatever happens.
exp_poll_once() {
  local seq="$1" cluster="$2" o e rc=0 ts te line="" err=""
  shift 2
  o="$(sc_tmpfile poll-out)"
  e="$(sc_tmpfile poll-err)"
  ts="$(sc_utc)"
  sc_timeout "$EXP_POLL_TIMEOUT" aws ecs describe-services --region "$SC_REGION" --cluster "$cluster" \
    --services "$@" --cli-connect-timeout 4 --cli-read-timeout 8 --output json >"$o" 2>"$e" || rc=$?
  te="$(sc_utc)"
  if [[ "$rc" -ne 0 ]]; then
    err="$(exp_error_text "$rc" "$e")"
  elif ! line="$(trap - ERR; jq -ce --arg ts "$ts" --arg te "$te" --argjson seq "$seq" --argjson want "$#" '
      [.services[] | {service: .serviceName, desired: .desiredCount, running: .runningCount, pending: .pendingCount, status: .status}] as $s
      | {ts: $ts, ts_end: $te, seq: $seq, ok: (($s | length) == $want),
         error: (if ($s | length) == $want then null else "expected \($want) services, got \($s | length): \([.failures[]? | "\(.arn) \(.reason)"] | join("; "))" end),
         services: $s}' "$o" 2>/dev/null)"; then
    line=""
    err="the describe-services response is not the expected JSON"
  fi
  if [[ -z "$line" ]]; then
    line="$(jq -cn --arg ts "$ts" --arg te "$te" --argjson seq "$seq" --arg err "$err" \
      '{ts: $ts, ts_end: $te, seq: $seq, ok: false, error: $err, services: []}')"
  fi
  rm -f -- "$o" "$e"
  printf '%s\n' "$line"
}

# exp_poller <out file> <stop file> <interval s> <max s> <cluster> <service...>: poll on a fixed grid
# until the stop file exists, the script is gone, or <max s> passed. Run it in the background.
exp_poller() {
  local out="$1" stop="$2" every="$3" max="$4" cluster="$5" t0 now next seq=0
  shift 5
  trap - ERR
  set +e
  unset "$EXP_KEY_ENV"
  sc_dry_run_guard "aws ecs describe-services"
  t0="$(date +%s)"
  while [[ ! -e "$stop" && -d "$SC_TMP" ]] && kill -0 "$$" 2>/dev/null; do
    now="$(date +%s)"
    if (( now - t0 >= max )); then break; fi
    seq=$((seq + 1))
    exp_poll_once "$seq" "$cluster" "$@" >>"$out"
    now="$(date +%s)"
    next=$(( t0 + ((now - t0) / every + 1) * every ))
    while [[ ! -e "$stop" && -d "$SC_TMP" ]] && kill -0 "$$" 2>/dev/null && (( $(date +%s) < next )); do
      sleep 1
    done
  done
  exit 0
}

# exp_stop_child <pid> <grace s>: SIGTERM, then SIGKILL after the grace. Never fails.
exp_stop_child() {
  local pid="$1" n=0
  if [[ -z "$pid" ]]; then return 0; fi
  kill -TERM "$pid" 2>/dev/null || return 0
  while (( n < $2 )) && kill -0 "$pid" 2>/dev/null; do
    sleep 1
    n=$((n + 1))
  done
  kill -KILL "$pid" 2>/dev/null || true
  return 0
}

# exp_http_stop_children: stop the load generator and the poller (idempotent; also the EXIT hook).
exp_http_stop_children() {
  if [[ -n "$EXP_STOP_FILE" ]]; then : >"$EXP_STOP_FILE" || true; fi
  exp_stop_child "$EXP_LOADGEN_PID" "$EXP_STOP_GRACE"
  EXP_LOADGEN_PID=""
  if [[ -n "$EXP_POLLER_PID" ]]; then
    local n=0
    while (( n < EXP_POLL_TIMEOUT + 5 )) && kill -0 "$EXP_POLLER_PID" 2>/dev/null; do
      sleep 1
      n=$((n + 1))
    done
    exp_stop_child "$EXP_POLLER_PID" 5
    wait "$EXP_POLLER_PID" 2>/dev/null || true
    EXP_POLLER_PID=""
  fi
  return 0
}

# exp_count_requests <file> / exp_count_llm <file>: cheap line counts for the bound checks. A query
# and its idempotent replay both count as LLM calls, as in the load generator.
exp_count_requests() {
  if [[ -f "$1" ]]; then awk 'END { print NR }' "$1"; else printf '0\n'; fi
}
exp_count_llm() {
  if [[ -f "$1" ]]; then awk '/"route": ?"query(-replay)?"/ { n++ } END { print n + 0 }' "$1"; else printf '0\n'; fi
}

# exp_check_bounds <requests file>: sets EXP_BOUND_EXCEEDED and returns 1 when a bound is exceeded.
exp_check_bounds() {
  local n l
  n="$(exp_count_requests "$1")"
  l="$(exp_count_llm "$1")"
  if (( n > EXP_MAX_REQUESTS )); then
    EXP_BOUND_EXCEEDED="max_requests ($n > $EXP_MAX_REQUESTS)"
    return 1
  fi
  if (( l > EXP_MAX_LLM )); then
    EXP_BOUND_EXCEEDED="max_llm_calls ($l > $EXP_MAX_LLM)"
    return 1
  fi
}

# exp_action_log <action json> <event> [detail]: one line in actions.jsonl.
exp_action_log() {
  jq -cn --arg ts "$(sc_utc)" --argjson a "$1" --arg ev "$2" --arg d "${3:-}" \
    '{ts: $ts, action: $a.name, event: $ev, service: $a.service, offset_seconds: $a.offset_seconds, detail: (if $d == "" then null else $d end)}' \
    >>"$EXP_RAW/actions.jsonl"
}

# exp_action_print <action json>: print the exact stop-task command for the human. Read-only: the
# only AWS call is list-tasks (to name a running task).
exp_action_print() {
  local a="$1" svc name o e rc=0 task="" cmd
  svc="$(jq -r '.service' <<<"$a")"
  name="${EXP_PREFIXED_SERVICES[$(exp_service_index "$svc")]}"
  o="$(sc_tmpfile tasks-out)"
  e="$(sc_tmpfile tasks-err)"
  sc_timeout "$EXP_POLL_TIMEOUT" aws ecs list-tasks --region "$SC_REGION" --cluster "$EXP_CLUSTER" --service-name "$name" \
    --desired-status RUNNING --cli-connect-timeout 4 --cli-read-timeout 8 --output json >"$o" 2>"$e" || rc=$?
  if [[ "$rc" -eq 0 ]]; then
    task="$(trap - ERR; jq -r '.taskArns[0] // empty' "$o" 2>/dev/null || true)"
  fi
  if [[ -z "$task" ]]; then
    sc_warn "action: no running task of $name could be listed (rc $rc); replace <task-arn> yourself: aws ecs list-tasks --region $SC_REGION --cluster $EXP_CLUSTER --service-name $name"
    task="<task-arn>"
  fi
  rm -f -- "$o" "$e"
  cmd="aws ecs stop-task --region $SC_REGION --cluster $EXP_CLUSTER --task $task --reason experiment-$(jq -r '.name' <<<"$a")"
  printf 'ACTION %s: run this in ANOTHER terminal, then press Enter HERE (timeout %s s; this script does not run it):\n%s\n' \
    "$(jq -r '.name' <<<"$a")" "$(jq -r '.confirm_timeout_seconds' <<<"$a")" "$cmd"
  exp_action_log "$a" printed "$cmd"
}

# exp_service_index <query|graph|evidence>: its index in EXP_PREFIXED_SERVICES.
exp_service_index() {
  case "$1" in
    query) printf '0' ;;
    graph) printf '1' ;;
    evidence) printf '2' ;;
  esac
}

# exp_http_run: run the load generator, the poller, and the actions until the load ends, the
# deadline passes, or a bound is exceeded. Inputs (globals): EXP_RAW, EXP_MANIFEST_COPY,
# EXP_BASE_URL, EXP_LOADGEN, EXP_MAX_SECONDS, EXP_DEADLINE (epoch), EXP_CLUSTER,
# EXP_PREFIXED_SERVICES (query, graph, evidence), EXP_MAX_REQUESTS, EXP_MAX_LLM, EXP_ACTIONS,
# EXP_EVERY (poll interval). Results: EXP_LOADGEN_RC and the other EXP_* state above.
# The API key reaches the load generator only through the environment variable EXP_KEY_ENV; the AWS
# credentials are removed from its environment.
exp_http_run() {
  local t0 now ticks=0 n_actions ai=0 waiting=false wait_until=0 a="" at r0
  sc_dry_run_guard "the load generator"
  EXP_STOP_FILE="$SC_TMP/poller.stop"
  rm -f -- "$EXP_STOP_FILE"
  n_actions="$(jq 'length' <<<"$EXP_ACTIONS")"
  EXP_LOADGEN_RC=""
  sc_cmd_line python3 "$EXP_LOADGEN" --manifest "$EXP_MANIFEST_COPY" --base-url "$EXP_BASE_URL" \
    --out-dir "$EXP_RAW" --api-key-env "$EXP_KEY_ENV" --max-seconds "$EXP_MAX_SECONDS"
  exp_poller "$EXP_RAW/ecs-services.jsonl" "$EXP_STOP_FILE" "$EXP_EVERY" "$((EXP_MAX_SECONDS + 300))" \
    "$EXP_CLUSTER" "${EXP_PREFIXED_SERVICES[@]}" </dev/null &
  EXP_POLLER_PID=$!
  (
    trap - ERR
    unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_CREDENTIAL_EXPIRATION AWS_PROFILE SC_AWS_PROFILE
    export "${EXP_KEY_ENV?}"
    exec python3 "$EXP_LOADGEN" --manifest "$EXP_MANIFEST_COPY" --base-url "$EXP_BASE_URL" \
      --out-dir "$EXP_RAW" --api-key-env "$EXP_KEY_ENV" --max-seconds "$EXP_MAX_SECONDS"
  ) </dev/null >"$EXP_RAW/loadgen.log" 2>&1 &
  EXP_LOADGEN_PID=$!
  t0="$(date +%s)"
  while kill -0 "$EXP_LOADGEN_PID" 2>/dev/null; do
    now="$(date +%s)"
    if (( now >= EXP_DEADLINE )); then
      sc_warn "max_duration_minutes reached: stopping the load generator"
      EXP_STOPPED_AT_DEADLINE=true
      exp_stop_child "$EXP_LOADGEN_PID" "$EXP_STOP_GRACE"
      break
    fi
    ticks=$((ticks + 1))
    if (( ticks % EXP_BOUNDS_EVERY == 0 )) && ! exp_check_bounds "$EXP_RAW/requests.jsonl"; then
      sc_warn "bound exceeded: $EXP_BOUND_EXCEEDED; stopping the load generator"
      exp_stop_child "$EXP_LOADGEN_PID" "$EXP_STOP_GRACE"
      break
    fi
    if [[ "$waiting" == true ]]; then
      r0="$SECONDS"
      if IFS= read -r -t 1 _; then
        exp_action_log "$a" confirmed "human pressed Enter"
        sc_result "action $(jq -r '.name' <<<"$a") confirmed by the human at $(sc_utc)"
        waiting=false
        ai=$((ai + 1))
      elif (( now >= wait_until )); then
        exp_action_log "$a" confirm-timeout "no confirmation within the timeout"
        sc_warn "action $(jq -r '.name' <<<"$a"): no confirmation within its timeout"
        EXP_ACTIONS_UNCONFIRMED=$((EXP_ACTIONS_UNCONFIRMED + 1))
        waiting=false
        ai=$((ai + 1))
      elif [[ "$r0" == "$SECONDS" ]]; then
        sleep 1
      fi
      continue
    fi
    if (( ai < n_actions )); then
      a="$(jq -c --argjson i "$ai" '.[$i]' <<<"$EXP_ACTIONS")"
      at="$(jq -r '.offset_seconds' <<<"$a")"
      if (( now - t0 >= at )); then
        # Discard anything typed before the prompt, so an earlier Enter is not a confirmation.
        if [[ -t 0 ]]; then while IFS= read -r -t 1 _; do :; done; fi
        exp_action_print "$a"
        wait_until=$(( $(date +%s) + $(jq -r '.confirm_timeout_seconds' <<<"$a") ))
        waiting=true
        continue
      fi
    fi
    sleep 1
  done
  EXP_LOADGEN_RC=0
  wait "$EXP_LOADGEN_PID" || EXP_LOADGEN_RC=$?
  EXP_LOADGEN_PID=""
  while (( ai < n_actions )); do
    a="$(jq -c --argjson i "$ai" '.[$i]' <<<"$EXP_ACTIONS")"
    exp_action_log "$a" not-confirmed "the load ended first"
    EXP_ACTIONS_UNCONFIRMED=$((EXP_ACTIONS_UNCONFIRMED + 1))
    ai=$((ai + 1))
  done
  if [[ -z "$EXP_BOUND_EXCEEDED" ]]; then exp_check_bounds "$EXP_RAW/requests.jsonl" || true; fi
  exp_http_stop_children
  if [[ -f "$EXP_RAW/ecs-services.jsonl" ]]; then
    EXP_POLLS="$(exp_count_requests "$EXP_RAW/ecs-services.jsonl")"
    EXP_POLL_ERRORS="$(awk '/"ok":false/ { n++ } END { print n + 0 }' "$EXP_RAW/ecs-services.jsonl")"
  fi
}

# exp_http_summary <raw dir> <planned phases>: {sent, ok, malformed, llm, by_status, phases_done,
# phases_planned} from the raw files (missing files count as zero).
exp_http_summary() {
  local f="$1/requests.jsonl" p="$1/phases.json" done_n=0
  if [[ -f "$p" ]]; then
    done_n="$(trap - ERR; jq -r '[(if type == "array" then . else (.phases // []) end)[] | select(.aborted != true)] | length' "$p" 2>/dev/null || printf '0')"
  fi
  if [[ ! "$done_n" =~ ^[0-9]+$ ]]; then done_n=0; fi
  if [[ ! -f "$f" ]]; then f=/dev/null; fi
  jq -Rnc --argjson ran "$done_n" --argjson planned "$2" '
    reduce (inputs | (try fromjson catch null)) as $l ({sent: 0, ok: 0, malformed: 0, llm: 0, by_status: {}};
      if ($l | type) != "object" then .malformed += 1
      else
        .sent += 1
        | (if $l.status == 200 then .ok += 1 else . end)
        | (if ($l.route | IN("query", "query-replay")) then .llm += 1 else . end)
        | .by_status[($l.status // "none" | tostring)] += 1
      end)
    | . + {phases_done: $ran, phases_planned: $planned}' "$f"
}

# exp_http_status <summary json>: completed | partial | failed.
#   failed     no request answered 200, or a runner bound was exceeded
#   completed  the load generator exited 0, every planned phase ran (not aborted), every request answered 200, no
#              malformed line, no failed poll or collection read, every action confirmed, no deadline
#   partial    anything else
exp_http_status() {
  local s="$1"
  if [[ -n "$EXP_BOUND_EXCEEDED" || "$(jq -r '.ok' <<<"$s")" == 0 ]]; then
    printf 'failed'
  elif [[ "$EXP_LOADGEN_RC" == 0 && "$EXP_STOPPED_AT_DEADLINE" != true ]] \
    && (( EXP_POLLS > 0 && EXP_POLL_ERRORS == 0 && EXP_COLLECT_ERRORS == 0 && EXP_ACTIONS_UNCONFIRMED == 0 )) \
    && jq -e '.ok == .sent and .malformed == 0 and .phases_done == .phases_planned' <<<"$s" >/dev/null; then
    printf 'completed'
  else
    printf 'partial'
  fi
}

# exp_read <dest file> <extra json> <aws args...>: one collection read, written to a new <dest file>
# as <extra> + {ok, error, collected_utc, response}. A failed read is recorded, not fatal.
exp_read() {
  local dest="$1" extra="$2" exp_o="" exp_e="" exp_rc=0
  shift 2
  sc_try exp_o exp_e aws "$@" || exp_rc=$?
  if [[ "$exp_rc" -eq 0 ]] && ! jq -e 'type == "object"' <<<"$exp_o" >/dev/null 2>&1; then
    exp_rc=1
    exp_e="the response is not a JSON object"
  fi
  if [[ "$exp_rc" -ne 0 ]]; then
    EXP_COLLECT_ERRORS=$((EXP_COLLECT_ERRORS + 1))
    sc_warn "collection read failed (exit $exp_rc): aws $1 $2; recorded in ${dest##*/}"
    exp_o=null
  fi
  (set -o noclobber; jq -S --argjson x "$extra" --argjson rc "$exp_rc" --arg err "${exp_e:0:300}" --arg at "$(sc_utc)" \
    '$x + {ok: ($rc == 0), error: (if $rc == 0 then null else "exit \($rc): \($err)" end), collected_utc: $at, response: .}' \
    <<<"$exp_o" >"$dest")
}

# exp_collect <raw dir> <resolved metrics json> <start epoch> <end epoch> <cluster> <service...>:
# scaling activities, service events, and the metric data (60 s periods, window = the run plus
# EXP_TAIL_SECONDS, aligned outwards to whole minutes). Write-once files.
exp_collect() {
  local raw="$1" metrics="$2" w0 w1 cluster="$5" d s i n q name m
  w0="$(jq -nr --argjson t "$3" '($t - $t % 60) | todate')"
  w1="$(jq -nr --argjson t "$(( $4 + EXP_TAIL_SECONDS + 59 ))" '($t - $t % 60) | todate')"
  shift 5
  d="$(mktemp -d "$SC_TMP/collect.XXXXXX")"
  mkdir "$d/activities" "$d/events"
  i=0
  for s in "$@"; do
    i=$((i + 1))
    exp_read "$d/activities/$i.json" "$(jq -cn --arg s "$s" --arg r "service/$cluster/$s" '{service: $s, resource_id: $r}')" \
      application-autoscaling describe-scaling-activities --region "$SC_REGION" --service-namespace ecs \
      --resource-id "service/$cluster/$s" --scalable-dimension ecs:service:DesiredCount \
      --include-not-scaled-activities --max-items 500 --output json
    exp_read "$d/events/$i.json" "$(jq -cn --arg s "$s" '{service: $s}')" \
      ecs describe-services --region "$SC_REGION" --cluster "$cluster" --services "$s" --output json
  done
  (set -o noclobber
    jq -s --arg at "$(sc_utc)" '{collected_utc: $at, services: .}' "$d"/activities/*.json >"$raw/scaling-activities.json"
    jq -s --arg at "$(sc_utc)" '{collected_utc: $at, services: .}' "$d"/events/*.json >"$raw/ecs-service-events.json")
  mkdir "$raw/metrics"
  n="$(jq 'length' <<<"$metrics")"
  for (( i = 0; i < n; i++ )); do
    m="$(jq -c --argjson i "$i" '.[$i]' <<<"$metrics")"
    q="$(jq -c '[{Id: "m1", ReturnData: true, MetricStat: {Metric: {Namespace: .namespace, MetricName: .metric_name, Dimensions: [.dimensions | to_entries[] | {Name: .key, Value: .value}]}, Period: .period_seconds, Stat: .stat}}]' <<<"$m")"
    name="$(jq -r --argjson i "$i" '(if $i + 1 < 10 then "0" else "" end) + "\($i + 1)-\(.metric_name)-\(.stat)" | gsub("[^A-Za-z0-9._-]"; "_")' <<<"$m")"
    exp_read "$raw/metrics/$name.json" "$(jq -cn --argjson m "$m" --arg a "$w0" --arg b "$w1" '{metric: $m, window: {start_utc: $a, end_utc: $b}}')" \
      cloudwatch get-metric-data --region "$SC_REGION" --metric-data-queries "$q" --start-time "$w0" --end-time "$w1" \
      --scan-by TimestampAscending --output json
    if jq -e '.ok and ([.response.MetricDataResults[]?.Values[]?] | length) == 0' "$raw/metrics/$name.json" >/dev/null; then
      EXP_METRICS_EMPTY=$((EXP_METRICS_EMPTY + 1))
      sc_warn "metric $name returned no data points (recorded as is)"
    fi
  done
}

# exp_wait_tail <epoch>: wait until <epoch> (at most EXP_TAIL_SECONDS + 60 s) for the metric tail.
exp_wait_tail() {
  local cap
  cap=$(( $(date +%s) + EXP_TAIL_SECONDS + 60 ))
  while (( $(date +%s) < $1 && $(date +%s) < cap )); do sleep 2; done
}

# exp_raw_files <raw dir>: [{path, bytes, sha256}] of every raw file, sorted by path.
exp_raw_files() {
  local raw="$1" f list
  list="$(sc_tmpfile raw-files)"
  while IFS= read -r f; do
    jq -cn --arg p "${f#"$raw"/}" --arg s "$(sc_sha256 "$f")" --argjson b "$(wc -c <"$f" | tr -d ' ')" '{path: $p, bytes: $b, sha256: $s}' >>"$list"
  done < <(find "$raw" -type f | LC_ALL=C sort)
  jq -sc . "$list"
}

# exp_http_record <summary json> <raw files json>: the http_load object of run-record.json.
exp_http_record() {
  jq -cn --argjson s "$1" --argjson files "$2" --arg rc "$EXP_LOADGEN_RC" --arg bound "$EXP_BOUND_EXCEEDED" \
    --argjson unconf "$EXP_ACTIONS_UNCONFIRMED" --argjson polls "$EXP_POLLS" --argjson perr "$EXP_POLL_ERRORS" \
    --argjson cerr "$EXP_COLLECT_ERRORS" --argjson empty "$EXP_METRICS_EMPTY" --arg lg "${EXP_LOADGEN:-}" \
    --arg lgs "${EXP_LOADGEN_SHA256:-}" --argjson interval "$EXP_POLL_INTERVAL" --argjson tail "$EXP_TAIL_SECONDS" \
    '{requests: $s, loadgen: {path: $lg, sha256: $lgs, exit_code: (if $rc == "" then null else ($rc | tonumber) end)},
      bound_exceeded: (if $bound == "" then null else $bound end), actions_unconfirmed: $unconf,
      poller: {interval_seconds: $interval, polls: $polls, failed_polls: $perr},
      collection: {failed_reads: $cerr, metrics_without_data: $empty, window_tail_seconds: $tail},
      raw_files: $files}'
}

# exp_http_dry_run: print what the real run would do (no AWS, network, or python3 call).
exp_http_dry_run() {
  local i n
  n="$(jq '.parameters.phases | length' "$EXP_MANIFEST")"
  for (( i = 0; i < n; i++ )); do
    sc_dry_note "phase $(jq -r --argjson i "$i" '.parameters.phases[$i] | "\(.name): concurrency=\(.concurrency) duration=\(.duration_seconds)s mix=\([.mix[]? | "\(.route):\(.weight)(\(.ids | length) ids)"] | join(","))"' "$EXP_MANIFEST")"
  done
  sc_dry_note "environment: $EXP_KEY_ENV=<redacted>"
  sc_dry_cmd python3 "$EXP_LOADGEN" --manifest "$EXP_MANIFEST_COPY" --base-url "$EXP_BASE_URL" --out-dir "$EXP_RAW" \
    --api-key-env "$EXP_KEY_ENV" --max-seconds "$EXP_MAX_SECONDS"
  sc_dry_note "every ${EXP_POLL_INTERVAL}s: aws ecs describe-services --region $SC_REGION --cluster $EXP_CLUSTER --services $(IFS=' '; printf '%s' "${EXP_PREFIXED_SERVICES[*]}") -> ecs-services.jsonl (a failed poll is a line)"
  n="$(jq 'length' <<<"$EXP_ACTIONS")"
  for (( i = 0; i < n; i++ )); do
    sc_dry_note "action $(jq -r --argjson i "$i" '.[$i] | "\(.name): at \(.offset_seconds)s PRINT the stop-task command for one \(.service) task and wait up to \(.confirm_timeout_seconds)s for Enter; the human runs it"' <<<"$EXP_ACTIONS")"
  done
  sc_dry_note "bounds: max_requests=$EXP_MAX_REQUESTS max_llm_calls=$EXP_MAX_LLM checked about every ${EXP_BOUNDS_EVERY}s; load stopped at max_duration_minutes"
  sc_dry_note "after the load: wait ${EXP_TAIL_SECONDS}s, then read-only: describe-scaling-activities and describe-services per service, get-metric-data for $(jq '.metrics | length' "$EXP_MANIFEST") metric(s)"
}
