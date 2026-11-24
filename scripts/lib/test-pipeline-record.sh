# shellcheck shell=bash
# shellcheck disable=SC2034,SC2329 # the run globals are read by scripts/lib/pipeline-record.sh; the case bodies are invoked by name
# scripts/lib/test-pipeline-record.sh: tests of scripts/lib/pipeline-record.sh (P15-1-1): every exit of
# an execute run after create-cluster was sent leaves one record, never overwritten, plus static
# checks of the wiring in scripts/run-bounded-pipeline.sh (no agent may execute that script).
#
# Owner: infra-engineer. Sourced (never executed) by "scripts/check.sh --pipeline-selftest". Fixtures
# under $SC_TMP only; the stub aws is a shell function; no AWS or network call, no repository write.

_SC_P_PASS=0
_SC_P_FAIL=0
_SC_P_DIR=""

# _sc_p_check <name> <expected> <actual>
_sc_p_check() {
  if [[ "$3" == "$2" ]]; then
    _SC_P_PASS=$((_SC_P_PASS + 1))
    sc_log "PASS $1"
  else
    _SC_P_FAIL=$((_SC_P_FAIL + 1))
    printf 'EVIDENCE FAIL %s\n  expected: %s\n  actual:   %s\n' "$1" "$2" "$3" >&2
  fi
}

# _sc_p_globals: the state of an execute run right before create-cluster.
_sc_p_globals() {
  # shellcheck source-path=SCRIPTDIR source=pipeline-record.sh
  source "$SCRIPT_DIR/lib/pipeline-record.sh"
  EXECUTE=true
  STAGE=hadoop ENV_NAME=dev SC_AWS_REGION=us-east-2 SC_AWS_ACCOUNT_ID=123456789012
  GIT_SHA=0123456789abcdef0123456789abcdef01234567 RUN_LABEL=lab RUN_ID="<derived-after-step>" RUN_ID_SOURCE=derived
  CLUSTER_ID="" CLUSTER_NAME=scholarchain-dev-bounded-hadoop-lab CURRENT_STEP=10-create-cluster
  INPUTS_SHA256=aa SPEC_SHA256="" SNAPSHOT_TAG=crossref-2026-11-01_dblp-2026-11-01
  SC_EMR_RELEASE_LABEL=emr-spark-8.0.0 SC_EMR_APPLICATIONS=Spark SC_JOB_URI_SCHEME=s3a
  SC_EMR_PRIMARY_INSTANCE_TYPE=m7g.xlarge SC_EMR_CORE_INSTANCE_TYPE=m7g.xlarge SC_EMR_CORE_INSTANCE_COUNT=1
  SC_EMR_STEP_TIMEOUT_SECONDS=3600 SC_EMR_MAX_RUNTIME_SECONDS=5400 SC_EMR_IDLE_TIMEOUT_SECONDS=900
  SC_USER_CLASSPATH_FIRST=false APPROVAL_REF=releases/approvals/dev-pipeline-lab.md RUN_ESTIMATE=1.92 REMAINING_BUDGET=9.00
  JAR_PATH=x.jar JAR_SHA256=bb B=bucket S=s3a STAGING_KEY=p/_staging/label=lab INDEX_LABEL_KEY=p/_run-index/label=lab
  RUN_KEY=p/run_id=x SPARK_OUT_KEY=p/spark/label=lab LOG_URI=s3://logs/emr/ START_UTC=2026-11-24T00:00:00Z SC_CREDENTIAL_MODE=env
  INPUT_PATH=(a b) INPUT_SRC=(dblp spec-template) INPUT_SHA=(11 22) INPUT_STAGED=(input/dblp/a "")
  RUN_RECORD="$_SC_P_DIR/$1/dev-lab.json"
}

# The handlers of run-bounded-pipeline.sh, reduced to what they keep for the record.
_sc_p_die() { PR_FAIL_STEP="$CURRENT_STEP"; PR_FAIL_REASON="$*"; exit 1; }
# shellcheck disable=SC2329 # invoked by the traps of _sc_p_child
_sc_p_err() { PR_FAIL_STEP="$CURRENT_STEP"; PR_FAIL_REASON="command failed (exit $1)"; exit 1; }
# shellcheck disable=SC2329 # invoked by the traps of _sc_p_child
_sc_p_sig() { PR_FAIL_STEP="$CURRENT_STEP"; PR_FAIL_REASON="interrupted by SIG$1"; exit 1; }

# _sc_p_child <name> <body function> <dir>: in the child shell, traps wired as in the real script.
# shellcheck disable=SC2329 # invoked in the child shell of _sc_p_case
_sc_p_child() {
  _SC_P_DIR="$3"
  _sc_p_globals "$1"
  trap 'pr_exit_hook "$?"' EXIT
  trap '_sc_p_err "$?"' ERR
  trap '_sc_p_sig TERM' TERM
  "$2"
}

# _sc_p_case <name> <body function>: run the body in a fresh bash (the caller runs in a condition,
# where set -e and the ERR trap would not act). Sets _SC_P_RC; output in <dir>/<name>.out.
_SC_P_RC=0
_sc_p_case() {
  _SC_P_RC=0
  # shellcheck disable=SC2016 # expanded by the child shell
  SC_P_TMP="$SC_TMP" SC_P_SCRIPTS="$SCRIPT_DIR" "$BASH" -c '
    set -Eeuo pipefail
    SCRIPT_DIR="$SC_P_SCRIPTS"
    source "$SCRIPT_DIR/lib/common.sh"
    source "$SCRIPT_DIR/lib/test-pipeline-record.sh"
    SC_TMP="$SC_P_TMP"
    _sc_p_child "$@"' child "$1" "$2" "$_SC_P_DIR" >"$_SC_P_DIR/$1.out" 2>&1 || _SC_P_RC=$?
}
# _sc_p_json <name> <jq filter>
_sc_p_json() { jq -r "$2" "$_SC_P_DIR/$1/dev-lab.json" 2>/dev/null || printf 'no record'; }

_sc_p_created() { PR_CREATE_SENT=true; CLUSTER_ID=j-ABC123; CURRENT_STEP=11-wait; RUN_STEP_ID="s-1"; }

_sc_p_body_die() { _sc_p_created; STEP_STATE=RUNNING; CURRENT_STEP=12-evidence; _sc_p_die "label index holds 2 entries"; }
_sc_p_body_err() {
  _sc_p_created
  aws() { printf 'AccessDenied\n' >&2; return 254; }
  # shellcheck disable=SC2034
  STEP_STATE="$(aws emr describe-step)"
}
_sc_p_body_nostep() { PR_CREATE_SENT=true; CLUSTER_ID=j-ABC123; CURRENT_STEP=10-create-cluster; RUN_STEP_ID="<dry-run>"; _sc_p_die "step not found"; }
_sc_p_body_create_fails() {
  PR_CREATE_SENT=true
  aws() { return 124; }
  CLUSTER_ID="$(aws emr create-cluster)"
}
_sc_p_body_create_empty() { PR_CREATE_SENT=true; CLUSTER_ID=""; _sc_p_die "create-cluster was sent but returned no cluster ID (got 'None')"; }
_sc_p_body_signal() { _sc_p_created; sh -c 'kill -TERM "$PPID"'; sleep 5; }
_sc_p_body_exit0() { _sc_p_created; exit 0; }
_sc_p_body_bare() { _sc_p_created; exit 3; }
_sc_p_body_terminated() { _sc_p_created; CLUSTER_STATE=TERMINATED; STEP_STATE=FAILED; _sc_p_die "not proven"; }
_sc_p_body_before() { _sc_p_die "refused before create-cluster"; }
_sc_p_body_dry() { _sc_p_created; EXECUTE=false; CLUSTER_ID="<dry-run>"; _sc_p_die "dry"; }
_sc_p_body_minimal() { _sc_p_created; SC_EMR_CORE_INSTANCE_COUNT=notanumber; _sc_p_die "x"; }
_sc_p_body_unset() { _sc_p_created; unset INPUTS_SHA256; _sc_p_die "x"; }
_sc_p_body_exists() { mkdir -p "$(dirname "$RUN_RECORD")"; printf 'old\n' >"$RUN_RECORD"; _sc_p_created; _sc_p_die "late failure"; }
_sc_p_body_unwritable() { printf 'file\n' >"$(dirname "$RUN_RECORD")"; _sc_p_created; _sc_p_die "late failure"; }
_sc_p_body_proven() {
  _sc_p_created
  STEP_STATE=COMPLETED CLUSTER_STATE=TERMINATED RUN_ID=run-0 RUN_ID_FROM=index EXPORT_OK=true SUMMARY_OK=true MANIFEST_OK=true
  STAGE_EVIDENCE="$_SC_P_DIR/evidence.json"
  printf '{"jobs":[1]}\n' >"$STAGE_EVIDENCE"
  pr_write_record proven 0
  CURRENT_STEP=13-result
  exit 0
}
_sc_p_body_after_record() { _sc_p_created; PR_FAIL_STEP=13-result; PR_FAIL_REASON="the run is not proven"; pr_write_record failed 1; _sc_p_die "later"; }
_sc_p_body_spark() { _sc_p_created; STAGE=spark; printf '' >"$_SC_P_DIR/empty.json"; STAGE_EVIDENCE="$_SC_P_DIR/empty.json"; _sc_p_die "x"; }

sc_selftest_pipeline_record() {
  local s ok
  _SC_P_DIR="$(mktemp -d "$SC_TMP/pipeline-selftest.XXXXXX")"
  s="$SCRIPT_DIR/run-bounded-pipeline.sh"

  _sc_p_case die _sc_p_body_die
  _sc_p_check "die: exit code" 1 "$_SC_P_RC"
  _sc_p_check "die: record" "scholarchain.pipeline-run-record/3 failed 12-evidence|label index holds 2 entries|1 j-ABC123 s-1 RUNNING true" \
    "$(_sc_p_json die '"\(.schema_version) \(.status) \(.failure.step)|\(.failure.reason)|\(.failure.exit_code) \(.run.cluster_id) \(.run.step_id) \(.run.step_state) \(.run.cluster_may_be_running)"')"
  _sc_p_check "die: unknown values are null, not placeholders" "null null null s3://logs/emr/j-ABC123/steps/s-1/" \
    "$(_sc_p_json die '"\(.run.run_id) \(.outputs.run_prefix) \(.evidence) \(.outputs.step_log_uri)"')"
  _sc_p_check "die: inputs" '[{"path":"a","sha256":"11","source":"dblp","staged_uri":"s3a://bucket/p/_staging/label=lab/input/dblp/a"},{"path":"b","sha256":"22","source":"spec-template","staged_uri":null}]' \
    "$(_sc_p_json die '.inputs | tojson' | jq -cS .)"
  _sc_p_check "die: leftover cluster named" 1 "$(grep -c 'LEFTOVER emr-cluster j-ABC123' "$_SC_P_DIR/die.out")"
  # The ERR trap of the command substitution ends it with 1 (P13-3-2), so the caller sees exit 1; the
  # AWS error itself is in the run's output.
  _sc_p_case err _sc_p_body_err
  _sc_p_check "failed AWS call: record" "1 failed 11-wait command failed (exit 1) 1" "$_SC_P_RC $(_sc_p_json err '"\(.status) \(.failure.step) \(.failure.reason) \(.failure.exit_code)"')"
  _sc_p_case nostep _sc_p_body_nostep
  _sc_p_check "step ID unknown: null" "failed j-ABC123 null" "$(_sc_p_json nostep '"\(.status) \(.run.cluster_id) \(.run.step_id)"')"
  _sc_p_case createfails _sc_p_body_create_fails
  _sc_p_check "create-cluster timeout: record" "failed null unknown command failed (exit 1) scholarchain-dev-bounded-hadoop-lab" \
    "$(_sc_p_json createfails '"\(.status) \(.run.cluster_id) \(.run.cluster_may_be_running) \(.failure.reason) \(.run.cluster_name)"')"
  _sc_p_check "create-cluster timeout: how to look for it" 1 "$(grep -c 'LEFTOVER emr-cluster unknown: .*list-clusters' "$_SC_P_DIR/createfails.out")"
  _sc_p_case createempty _sc_p_body_create_empty
  _sc_p_check "create-cluster without ID: record" "failed null unknown" "$(_sc_p_json createempty '"\(.status) \(.run.cluster_id) \(.run.cluster_may_be_running)"')"
  _sc_p_case signal _sc_p_body_signal
  _sc_p_check "signal: record" "1 failed interrupted by SIGTERM" "$_SC_P_RC $(_sc_p_json signal '"\(.status) \(.failure.reason)"')"
  _sc_p_case exit0 _sc_p_body_exit0
  _sc_p_check "exit 0 without a record: recorded as failed" "0 failed 0" "$_SC_P_RC $(_sc_p_json exit0 '"\(.status) \(.failure.exit_code)"')"
  _sc_p_case bare _sc_p_body_bare
  _sc_p_check "bare exit: record" "3 failed 11-wait 3" "$_SC_P_RC $(_sc_p_json bare '"\(.status) \(.failure.step) \(.failure.exit_code)"')"
  _sc_p_case terminated _sc_p_body_terminated
  _sc_p_check "terminated cluster" "false TERMINATED FAILED" "$(_sc_p_json terminated '"\(.run.cluster_may_be_running) \(.run.cluster_state) \(.run.step_state)"')"
  _sc_p_check "terminated cluster: no leftover line" 0 "$(grep -c LEFTOVER "$_SC_P_DIR/terminated.out" || true)"
  _sc_p_case before _sc_p_body_before
  _sc_p_check "failure before create-cluster: no record" "no record" "$(_sc_p_json before .status)"
  _sc_p_case dry _sc_p_body_dry
  _sc_p_check "dry run: no record" "no record" "$(_sc_p_json dry .status)"
  _sc_p_case minimal _sc_p_body_minimal
  _sc_p_check "unbuildable record: minimal one" "true failed j-ABC123 s-1" "$(_sc_p_json minimal '"\(.record_incomplete) \(.status) \(.run.cluster_id) \(.run.step_id)"')"
  _sc_p_case unset _sc_p_body_unset
  _sc_p_check "unset variable: minimal record" "true failed" "$(_sc_p_json unset '"\(.record_incomplete) \(.status)"')"
  _sc_p_case exists _sc_p_body_exists
  _sc_p_check "existing record: never overwritten" old "$(cat -- "$_SC_P_DIR/exists/dev-lab.json")"
  _sc_p_check "existing record: loud, with the record" "1 1" "$(grep -c '^ERROR RUN RECORD NOT WRITTEN' "$_SC_P_DIR/exists.out") $(grep -c '"reason": "late failure"' "$_SC_P_DIR/exists.out")"
  _sc_p_case unwritable _sc_p_body_unwritable
  _sc_p_check "unwritable: loud, with the record, exit 1" "1 1 1" "$_SC_P_RC $(grep -c '^ERROR RUN RECORD NOT WRITTEN' "$_SC_P_DIR/unwritable.out") $(grep -c '"reason": "late failure"' "$_SC_P_DIR/unwritable.out")"
  _sc_p_case proven _sc_p_body_proven
  _sc_p_check "proven: record" "0 proven null run-0 1 true" "$_SC_P_RC $(_sc_p_json proven '"\(.status) \(.failure) \(.run.run_id) \(.evidence.jobs[0]) \(.outputs.j07_export_present)"')"
  _sc_p_check "proven: no leftover line" 0 "$(grep -c LEFTOVER "$_SC_P_DIR/proven.out" || true)"
  _sc_p_case after _sc_p_body_after_record
  _sc_p_check "not proven: the first record stays" "1 13-result the run is not proven" "$_SC_P_RC $(_sc_p_json after '"\(.failure.step) \(.failure.reason)"')"
  _sc_p_check "not proven: no second write" 0 "$(grep -c 'NOT WRITTEN' "$_SC_P_DIR/after.out" || true)"
  _sc_p_case spark _sc_p_body_spark
  _sc_p_check "spark: output root, empty evidence file is null" "s3://bucket/p/spark/label=lab/ null null null" \
    "$(_sc_p_json spark '"\(.outputs.run_prefix) \(.evidence) \(.outputs.label_index_prefix) \(.outputs.j07_export_present)"')"

  # The wiring in run-bounded-pipeline.sh.
  ok="$(awk '/^PR_CREATE_SENT=true$/ { p = NR } /^aws_capture CLUSTER_ID emr create-cluster/ { c = NR } END { print (p > 0 && c == p + 1) ? "before" : "p=" p " c=" c }' "$s")"
  _sc_p_check "wiring: PR_CREATE_SENT is set right before create-cluster" before "$ok"
  ok="$(awk '/^cleanup_tmp\(\)/ { f = 1 } f && /pr_exit_hook "\$1"/ { h = NR } f && /rm -rf/ { r = NR } f && /^}/ { print (h > 0 && r > h) ? "first" : "h=" h " r=" r; exit }' "$s")"
  _sc_p_check "wiring: the EXIT trap writes the record before it removes SC_TMP" first "$ok"
  _sc_p_check "wiring: EXIT and signal traps" 4 "$(grep -c -E "^trap '(cleanup_tmp \"\\\$\\?\"' EXIT|on_signal (INT' INT|TERM' TERM|HUP' HUP))\$" "$s")"
  ok="$(awk '/die 4 "run record \$RUN_RECORD already exists/ { e = NR } /^step "09 upload"/ { u = NR } END { print (e > 0 && u > e) ? "before" : "e=" e " u=" u }' "$s")"
  _sc_p_check "wiring: an existing record is refused before any upload" before "$ok"
  ok="$(awk '/^die\(\)|^on_err\(\)|^on_signal\(\)/ { f = 1; n = 0 } f && /PR_FAIL_(STEP|REASON)=/ { n++ } f && /^}/ { t += (n == 2); f = 0 } END { print t }' "$s")"
  _sc_p_check "wiring: die, on_err, and on_signal keep step and reason" 3 "$ok"

  sc_result "pipeline-record cases passed=$_SC_P_PASS failed=$_SC_P_FAIL bash=$BASH_VERSION"
  [[ "$_SC_P_FAIL" -eq 0 ]]
}
