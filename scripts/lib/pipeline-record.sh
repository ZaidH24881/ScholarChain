# shellcheck shell=bash
# scripts/lib/pipeline-record.sh: the run record of scripts/run-bounded-pipeline.sh
# (scholarchain.pipeline-run-record/3; review finding P15-1-1).
#
# Owner: infra-engineer. Sourced (never executed) by scripts/run-bounded-pipeline.sh and by the
# self-test scripts/lib/test-pipeline-record.sh. It needs scripts/lib/common.sh. No AWS call.
#
# Every exit of an execute run after create-cluster was sent leaves exactly one record, written once
# (never overwritten): status "proven", or status "failed" with failure {step, reason, exit_code}.
# When create-cluster returned no ID, run.cluster_id is null and cluster_may_be_running is "unknown".
# cluster_may_be_running is false only when a describe-cluster call reported a terminated state.
# When the full record cannot be built, a minimal one ("record_incomplete": true) is written. A
# record that cannot be written is printed in full on stderr.

# State of the run that does not exist before its step; set here so that an early exit has values.
PR_CREATE_SENT=false
PR_RECORD_DONE=false
PR_FAIL_STEP=""
PR_FAIL_REASON=""
RUN_RECORD=""
RUN_STEP_ID=""
STEP_STATE=""
STEP_LOG_URI=""
CLUSTER_STATE=""
STAGE_EVIDENCE=""
TIMED_OUT=false
RUN_ID_FROM=none
EXPORT_OK=false
MANIFEST_OK=false
SUMMARY_OK=false

# pr_cluster_may_be_running: "false", "true", or "unknown".
pr_cluster_may_be_running() {
  if [[ "$PR_CREATE_SENT" != true ]]; then printf 'false'
  elif [[ -z "${CLUSTER_ID:-}" ]]; then printf 'unknown'
  else
    case "$CLUSTER_STATE" in
      TERMINATED|TERMINATED_WITH_ERRORS) printf 'false' ;;
      *) printf 'true' ;;
    esac
  fi
}

# pr_failure_json <status> <exit code>: null, or {step, reason, exit_code}.
pr_failure_json() {
  if [[ "$1" == proven ]]; then
    printf 'null\n'
    return 0
  fi
  jq -cn --arg step "${PR_FAIL_STEP:-${SC_FAIL_STEP:-${CURRENT_STEP:-unknown}}}" \
    --arg reason "${PR_FAIL_REASON:-${SC_FAIL_REASON:-interrupted or unknown (see the output)}}" --arg code "$2" \
    '{step: $step, reason: $reason, exit_code: ($code | tonumber)}'
}

# pr_inputs_json: the bounded inputs of the run.
pr_inputs_json() {
  local i uri doc="[]"
  for i in "${!INPUT_PATH[@]}"; do
    uri=""
    if [[ -n "${INPUT_STAGED[$i]}" ]]; then uri="${S}://${B}/${STAGING_KEY}/${INPUT_STAGED[$i]}"; fi
    doc="$(jq -c --arg s "${INPUT_SRC[$i]}" --arg p "${INPUT_PATH[$i]}" --arg h "${INPUT_SHA[$i]}" --arg u "$uri" \
      '. + [{source: $s, path: $p, sha256: $h, staged_uri: (if $u == "" then null else $u end)}]' <<<"$doc")" || return 1
  done
  printf '%s\n' "$doc"
}

# pr_build <status> <exit code>: the record on stdout. No secret is in it: names, IDs, sizes, hashes.
pr_build() {
  # shellcheck disable=SC2153 # RUN_ID is set by run-bounded-pipeline.sh
  local failure inputs evidence run_id="$RUN_ID" run_prefix="s3://${B}/${RUN_KEY}/" step_log="$STEP_LOG_URI"
  failure="$(pr_failure_json "$1" "$2")" || return 1
  inputs="$(pr_inputs_json)" || return 1
  # A part that is not available is null, never estimated.
  evidence="$(mktemp "$SC_TMP/record-evidence.XXXXXX")" || return 1
  if [[ -n "$STAGE_EVIDENCE" && -f "$STAGE_EVIDENCE" ]] && jq -se 'length == 1' "$STAGE_EVIDENCE" >/dev/null 2>&1; then
    cat -- "$STAGE_EVIDENCE" >"$evidence" || return 1
  else
    printf 'null\n' >"$evidence" || return 1
  fi
  # Run ID not found: stage spark records its output root, stage hadoop no run prefix. A given run ID
  # (--run-id) stays, with run_id_from "none".
  if [[ "$RUN_ID_FROM" == none && "$RUN_ID_SOURCE" != given ]]; then
    run_id=""
    if [[ "$STAGE" == spark ]]; then run_prefix="s3://${B}/${SPARK_OUT_KEY}/"; else run_prefix=""; fi
  fi
  if [[ -z "$step_log" && -n "${CLUSTER_ID:-}" && -n "$RUN_STEP_ID" ]]; then
    step_log="${LOG_URI}${CLUSTER_ID}/steps/${RUN_STEP_ID}/"
  fi
  jq -nS \
    --arg status "$1" --argjson failure "$failure" --arg running "$(pr_cluster_may_be_running)" --arg cstate "$CLUSTER_STATE" \
    --arg cname "$CLUSTER_NAME" \
    --arg env "$ENV_NAME" --arg region "$SC_AWS_REGION" --arg account "$SC_AWS_ACCOUNT_ID" --arg sha "$GIT_SHA" \
    --arg label "$RUN_LABEL" --arg run_id "$run_id" --arg src "$RUN_ID_SOURCE" --arg from "$RUN_ID_FROM" \
    --arg cluster "${CLUSTER_ID:-}" --arg stepid "$RUN_STEP_ID" --arg state "$STEP_STATE" --arg timed_out "$TIMED_OUT" \
    --arg stage "$STAGE" --arg inputs_sha "$INPUTS_SHA256" --arg spec_sha "$SPEC_SHA256" --slurpfile evidence "$evidence" \
    --arg snapshot "$SNAPSHOT_TAG" \
    --arg release "$SC_EMR_RELEASE_LABEL" --arg apps "$SC_EMR_APPLICATIONS" --arg scheme "$SC_JOB_URI_SCHEME" \
    --arg ptype "$SC_EMR_PRIMARY_INSTANCE_TYPE" --arg ctype "$SC_EMR_CORE_INSTANCE_TYPE" --arg ccount "$SC_EMR_CORE_INSTANCE_COUNT" \
    --arg steptimeout "$SC_EMR_STEP_TIMEOUT_SECONDS" --arg maxrt "$SC_EMR_MAX_RUNTIME_SECONDS" --arg idle "$SC_EMR_IDLE_TIMEOUT_SECONDS" \
    --arg ucf "$SC_USER_CLASSPATH_FIRST" --arg approval "$APPROVAL_REF" --arg cost "$RUN_ESTIMATE" --arg remaining "$REMAINING_BUDGET" \
    --arg jar "${JAR_PATH:-}" --arg jarsha "$JAR_SHA256" --argjson inputs "$inputs" \
    --arg staging "s3://${B}/${STAGING_KEY}/" --arg index "s3://${B}/${INDEX_LABEL_KEY}/" --arg runprefix "$run_prefix" \
    --arg loguri "$LOG_URI" --arg steplog "$step_log" --arg start "$START_UTC" --arg finish "$(sc_utc)" \
    --arg export_ok "$EXPORT_OK" --arg manifest_ok "$MANIFEST_OK" --arg summary_ok "$SUMMARY_OK" \
    --arg credential_mode "$SC_CREDENTIAL_MODE" \
    'def nz: if . == "" or . == "<dry-run>" then null else . end;
    ($snapshot | split("_") | map(capture("^(?<k>[a-z]+)-(?<v>.+)$") | {key: .k, value: .v}) | from_entries) as $dates
    | (if $stage == "spark" then null else $index end) as $index_uri
    | {schema_version: "scholarchain.pipeline-run-record/3", script: "scripts/run-bounded-pipeline.sh", stage: $stage,
      status: $status, failure: $failure,
      env: $env, region: $region, account: $account, git_sha: $sha, credential_mode: $credential_mode,
      run: {label: $label, run_id: ($run_id | nz), run_id_source: $src, run_id_from: $from, cluster_id: ($cluster | nz),
            cluster_name: $cname, cluster_state: ($cstate | nz),
            cluster_may_be_running: (if $running == "unknown" then $running else $running == "true" end),
            step_id: ($stepid | nz), step_state: ($state | nz), timed_out: ($timed_out == "true")},
      dataset_snapshot: ({tag: $snapshot} + $dates),
      configuration: {release_label: $release, applications: $apps, job_uri_scheme: $scheme,
                      primary_instance_type: $ptype, core_instance_type: $ctype, core_instance_count: ($ccount | tonumber),
                      step_timeout_seconds: ($steptimeout | tonumber), max_runtime_seconds: ($maxrt | tonumber),
                      idle_timeout_seconds: ($idle | tonumber), user_classpath_first: ($ucf == "true"),
                      approval_ref: $approval, cost_bound_usd: $cost, remaining_budget_usd: $remaining},
      job_jar: {path: $jar, sha256: $jarsha}, inputs: $inputs, inputs_sha256: $inputs_sha,
      spark_run_spec_sha256: ($spec_sha | nz),
      evidence: $evidence[0],
      outputs: {staging_prefix: $staging, label_index_prefix: $index_uri, run_prefix: ($runprefix | nz),
                emr_log_uri: $loguri, step_log_uri: ($steplog | nz),
                j07_export_present: (if $stage == "hadoop" then $export_ok == "true" else null end),
                export_manifests_present: (if $stage == "spark" then $export_ok == "true" else null end),
                run_manifest_present: ($manifest_ok == "true"),
                run_summary_present: ($summary_ok == "true")},
      start_utc: $start, end_utc: $finish}'
}

# pr_build_minimal <status> <exit code>: the identity of the run only, when pr_build fails.
pr_build_minimal() {
  local failure
  failure="$(pr_failure_json "$1" "$2")" || return 1
  jq -nS --arg status "$1" --argjson failure "$failure" --arg running "$(pr_cluster_may_be_running)" \
    --arg stage "${STAGE:-}" --arg env "${ENV_NAME:-}" --arg account "${SC_AWS_ACCOUNT_ID:-}" --arg sha "${GIT_SHA:-}" \
    --arg label "${RUN_LABEL:-}" --arg cluster "${CLUSTER_ID:-}" --arg cname "${CLUSTER_NAME:-}" --arg cstate "$CLUSTER_STATE" \
    --arg stepid "$RUN_STEP_ID" --arg state "$STEP_STATE" --arg cred "${SC_CREDENTIAL_MODE:-}" \
    --arg start "${START_UTC:-}" --arg finish "$(sc_utc)" \
    'def nz: if . == "" or . == "<dry-run>" then null else . end;
    {schema_version: "scholarchain.pipeline-run-record/3", script: "scripts/run-bounded-pipeline.sh", record_incomplete: true,
     stage: $stage, status: $status, failure: $failure, env: $env, account: $account, git_sha: $sha, credential_mode: ($cred | nz),
     run: {label: $label, cluster_id: ($cluster | nz), cluster_name: $cname, cluster_state: ($cstate | nz),
           cluster_may_be_running: (if $running == "unknown" then $running else $running == "true" end),
           step_id: ($stepid | nz), step_state: ($state | nz)},
     evidence: null, start_utc: $start, end_utc: $finish}'
}

# pr_write_record <proven|failed> <exit code>: write RUN_RECORD once. Returns 1 (loudly, with the
# record on stderr) when it was not written; an existing file is never touched.
pr_write_record() {
  local doc=""
  if ! doc="$(trap - ERR; pr_build "$1" "$2")" || [[ -z "$doc" ]]; then
    printf 'WARN the full run record could not be built; a minimal record is written\n' >&2
    if ! doc="$(trap - ERR; pr_build_minimal "$1" "$2")" || [[ -z "$doc" ]]; then
      printf 'ERROR RUN RECORD NOT WRITTEN %s: the record could not be built (cluster %s, step %s)\n' \
        "$RUN_RECORD" "${CLUSTER_ID:-none}" "${RUN_STEP_ID:-none}" >&2
      return 1
    fi
  fi
  # The write itself is not interrupted half-way; the script is at its end here.
  trap '' INT TERM HUP
  if mkdir -p -- "$(dirname -- "$RUN_RECORD")" \
    && (set -o noclobber; printf '%s\n' "$doc" >"$RUN_RECORD") \
    && [[ "$(cat -- "$RUN_RECORD")" == "$doc" ]]; then
    PR_RECORD_DONE=true
    printf 'RESULT run record %s status=%s sha256=%s (commit it before the next run)\n' "$RUN_RECORD" "$1" "$(sc_sha256 "$RUN_RECORD")"
    return 0
  fi
  printf 'ERROR RUN RECORD NOT WRITTEN %s: it exists already (never overwritten) or the write failed; keep the record below\n%s\n' \
    "$RUN_RECORD" "$doc" >&2
  return 1
}

# pr_exit_hook <exit code>: called by the EXIT trap, before SC_TMP is removed. Never fails.
pr_exit_hook() {
  local running
  trap - ERR
  # A second Ctrl-C must not stop the record.
  trap '' INT TERM HUP
  if [[ "${EXECUTE:-false}" != true || "$PR_CREATE_SENT" != true ]]; then return 0; fi
  if [[ "$PR_RECORD_DONE" != true ]]; then pr_write_record failed "$1" || true; fi
  running="$(pr_cluster_may_be_running)"
  if [[ "$1" != 0 && "$running" == true ]]; then
    printf 'LEFTOVER emr-cluster %s may still be running (idle auto-termination and its step timeouts end it); check: aws emr describe-cluster --region %s --cluster-id %s\n' \
      "$CLUSTER_ID" "$SC_AWS_REGION" "$CLUSTER_ID" >&2
  elif [[ "$1" != 0 && "$running" == unknown ]]; then
    printf 'LEFTOVER emr-cluster unknown: create-cluster was sent but returned no cluster ID; look for the name %s: aws emr list-clusters --region %s --active\n' \
      "$CLUSTER_NAME" "$SC_AWS_REGION" >&2
  fi
  return 0
}
