# shellcheck shell=bash
# scripts/lib/test-load-stores.sh: tests of the local parts of scripts/load-stores.sh (P0-c): the
# input staging, the S3 listing comparison, the run-task overrides, and the log parsers in
# common.sh, plus a static check of the script's CLAUDECODE guard (no agent may execute the script).
#
# Owner: infra-engineer. Sourced (never executed) by "scripts/check.sh --load-selftest". Fixtures
# under $SC_TMP only; no AWS or network call, no repository write.

_SC_L_PASS=0
_SC_L_FAIL=0

# _sc_l_check <name> <expected> <actual>
_sc_l_check() {
  if [[ "$3" == "$2" ]]; then
    _SC_L_PASS=$((_SC_L_PASS + 1))
    sc_log "PASS $1"
  else
    _SC_L_FAIL=$((_SC_L_FAIL + 1))
    printf 'EVIDENCE FAIL %s\n  expected: %s\n  actual:   %s\n' "$1" "$2" "$3" >&2
  fi
}

# _sc_l_index <run root> <dest>: a data index of the fixture's export files.
_sc_l_index() {
  local root="$1" dest="$2" f tsv lms
  tsv="$(sc_tmpfile l-index)"
  while IFS= read -r f; do
    printf 'run/%s\t%s\t%s\n' "$f" "$(wc -c <"$root/$f" | tr -d ' ')" "$(sc_sha256 "$root/$f")"
  done < <(cd "$root" && find export -type f | LC_ALL=C sort) >"$tsv"
  lms="$(awk -F'\t' '$1 ~ /^run\/export\/manifests\/[^\/.][^\/]*\.json$/ { printf "%s  %s\n", $3, $1 }' "$tsv" | sc_sha256_text)"
  jq -R -s -c --arg run "$_SC_L_RUN" --arg lms "$lms" \
    '{schemaVersion: "scholarchain-data-index-v1", runId: $run, loadManifestSha256: $lms,
      files: [split("\n")[] | select(length > 0) | split("\t") | {path: .[0], size: (.[1] | tonumber), sha256: .[2]}]}' \
    "$tsv" >"$dest"
}

# _sc_l_stage <name> <expected rc>: stage the fixture into a fresh directory (_SC_L_OUT).
_SC_L_OUT=""
_sc_l_stage() {
  local rc=0
  _SC_L_OUT="$(mktemp -d "$SC_TMP/l-out.XXXXXX")"
  sc_stage_load_inputs "$_SC_L_DIR/index.json" "$_SC_L_RUN" "$_SC_L_ROOT" "$_SC_L_STORE" semantic-context/ "$_SC_L_OUT" 2>"$_SC_L_DIR/err" || rc=$?
  _sc_l_check "$1 (rc; stderr: $(head -c 200 "$_SC_L_DIR/err"))" "$2" "$rc"
}

_SC_L_RUN=run-0123456789abcdef0123456789abcdef
_SC_L_DIR=""
_SC_L_ROOT=""
_SC_L_STORE=""

sc_selftest_load_stores() {
  local hex body cache out ok md5 i rc
  _SC_L_DIR="$(cd "$(mktemp -d "$SC_TMP/load-selftest.XXXXXX")" && pwd -P)"
  _SC_L_ROOT="$_SC_L_DIR/run_id=$_SC_L_RUN"
  _SC_L_STORE="$_SC_L_DIR/store"
  hex=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
  cache="$_SC_L_STORE/objects/local-rag/semantic-context/embedding-cache/v1"
  mkdir -p "$_SC_L_ROOT/export/manifests" "$_SC_L_ROOT/export/neptune/nodes" "$_SC_L_ROOT/export/load/dynamodb/w=all" "$cache"
  jq -cn --arg r "$_SC_L_RUN" '{target: "NEPTUNE", expectedCounts: {neptune: 3, dynamoDb: 2, s3Vectors: 1}, provenance: {runId: $r}}' >"$_SC_L_ROOT/export/manifests/neptune.json"
  jq -cn --arg r "$_SC_L_RUN" '{target: "DYNAMODB", expectedCounts: {neptune: 3, dynamoDb: 2, s3Vectors: 1}, provenance: {runId: $r}}' >"$_SC_L_ROOT/export/manifests/dynamodb.json"
  jq -cn --arg r "$_SC_L_RUN" '{target: "S3_VECTORS", expectedCounts: {neptune: 3, dynamoDb: 2, s3Vectors: 1}, provenance: {runId: $r}}' >"$_SC_L_ROOT/export/manifests/s3-vectors.json"
  printf 'id\n1\n' >"$_SC_L_ROOT/export/neptune/nodes/part-0.csv"
  printf 'crc\n' >"$_SC_L_ROOT/export/neptune/nodes/.part-0.csv.crc"
  printf '{}\n' >"$_SC_L_ROOT/export/load/dynamodb/w=all/part-0.json"
  body="$(printf '{"cacheKey":"sha256:%s"}' "$hex" | base64 | tr -d '\n')"
  printf '{"format":"local-object-v1","metadata":{"sc-format":"embedding-cache-entry-v1"},"body":"%s"}' "$body" >"$cache/$hex.json.obj"
  _sc_l_index "$_SC_L_ROOT" "$_SC_L_DIR/index.json"

  # Staging.
  _sc_l_stage "stage: matching inputs" 0
  _sc_l_check "stage: planned keys (hidden files are not staged)" \
    "cache embedding-cache/v1/$hex.json;export load/dynamodb/w=all/part-0.json;export manifests/dynamodb.json;export manifests/neptune.json;export manifests/s3-vectors.json;export neptune/nodes/part-0.csv;" \
    "$(awk -F'\t' '{ printf "%s %s;", $1, $2 }' "$_SC_L_OUT/plan.tsv")"
  _sc_l_check "stage: cache entry decoded" "{\"cacheKey\":\"sha256:$hex\"}" "$(cat -- "$_SC_L_OUT/cache/embedding-cache/v1/$hex.json")"
  _sc_l_check "stage: expected counts" '{"dynamodb": 2, "neptune": 3, "s3-vectors": 1}' "$(cat -- "$_SC_L_OUT/counts.json")"
  cp -- "$_SC_L_OUT/plan.tsv" "$_SC_L_DIR/plan.tsv"
  cp -- "$_SC_L_OUT/counts.json" "$_SC_L_DIR/counts.json"
  printf 'id\n2\n' >"$_SC_L_ROOT/export/neptune/nodes/part-0.csv"
  _sc_l_stage "stage: changed file refused" 4
  printf 'id\n1\n' >"$_SC_L_ROOT/export/neptune/nodes/part-0.csv"
  printf 'x\n' >"$_SC_L_ROOT/export/neptune/nodes/extra.csv"
  _sc_l_stage "stage: file outside the index refused" 4
  rm -f -- "$_SC_L_ROOT/export/neptune/nodes/extra.csv"
  ln -s part-0.csv "$_SC_L_ROOT/export/neptune/nodes/link.csv"
  _sc_l_stage "stage: symbolic link refused" 4
  rm -f -- "$_SC_L_ROOT/export/neptune/nodes/link.csv"
  printf '{"format":"local-object-v1","metadata":{"sc-format":"embedding-cache-entry-v1"},"body":"e30="}' >"$cache/${hex/a/b}.json.obj"
  _sc_l_stage "stage: cache entry of another key refused" 4
  rm -f -- "$cache/${hex/a/b}.json.obj"
  _sc_l_stage "stage: restored inputs" 0

  # Listing comparison.
  md5="$(awk -F'\t' '$2 == "manifests/neptune.json" { print $5 }' "$_SC_L_DIR/plan.tsv")"
  jq -cn --arg m "\"$md5\"" '[["graph/load/r/export/manifests/neptune.json", $m], ["graph/load/r/export/neptune/nodes/part-0.csv", "\"00\""], ["graph/load/r/export/other", "\"11\""]]' >"$_SC_L_DIR/listing.json"
  sc_compare_listing "$_SC_L_DIR/plan.tsv" export graph/load/r/export/ "$_SC_L_DIR/listing.json" "$_SC_L_DIR/missing" "$_SC_L_DIR/conflict"
  _sc_l_check "listing: missing" "load/dynamodb/w=all/part-0.json,manifests/dynamodb.json,manifests/s3-vectors.json," "$(tr '\n' ',' <"$_SC_L_DIR/missing")"
  _sc_l_check "listing: other bytes" "graph/load/r/export/neptune/nodes/part-0.csv," "$(tr '\n' ',' <"$_SC_L_DIR/conflict")"
  printf 'null\n' >"$_SC_L_DIR/listing.json"
  sc_compare_listing "$_SC_L_DIR/plan.tsv" cache semantic-context/ "$_SC_L_DIR/listing.json" "$_SC_L_DIR/missing" "$_SC_L_DIR/conflict"
  _sc_l_check "listing: empty bucket (null)" "embedding-cache/v1/$hex.json|" "$(cat -- "$_SC_L_DIR/missing")|$(cat -- "$_SC_L_DIR/conflict")"

  # Conditional puts against a stub aws function (no real aws): an existing key answers 412, and
  # every call must carry the condition. More files than one batch.
  mkdir -p "$_SC_L_DIR/puts" "$_SC_L_DIR/bucket" "$_SC_L_DIR/running"
  : >"$_SC_L_DIR/keys"
  for ((i = 1; i <= 20; i++)); do
    printf 'f%s' "$i" >"$_SC_L_DIR/puts/f$i"
    printf 'f%s\n' "$i" >>"$_SC_L_DIR/keys"
  done
  # shellcheck disable=SC2329 # invoked by _sc_put_one (scripts/lib/common.sh)
  aws() {
    local key="" body="" cond="" owner="" meta="none" slot
    slot="$(mktemp "$_SC_L_DIR/running/x.XXXXXX")"
    find "$_SC_L_DIR/running" -type f | awk 'END { print NR }' >>"$_SC_L_DIR/parallel"
    shift 2
    while [[ $# -gt 0 ]]; do
      case "$1" in
        --key) key="$2" ;;
        --body) body="$2" ;;
        --if-none-match) cond="$2" ;;
        --expected-bucket-owner) owner="$2" ;;
        --metadata) meta="$2" ;;
      esac
      shift 2
    done
    sleep 0.2
    rm -f -- "$slot"
    if [[ "$cond" != '*' || -e "$_SC_L_DIR/bucket/${key##*/}" ]]; then
      printf '\nAn error occurred (PreconditionFailed) when calling the PutObject operation\n' >&2
      return 254
    fi
    cp -- "$body" "$_SC_L_DIR/bucket/${key##*/}"
    printf '%s %s %s\n' "$key" "$owner" "$meta" >>"$_SC_L_DIR/calls"
  }
  rc=0
  sc_put_missing "$_SC_L_DIR/puts" b p/ "$_SC_L_DIR/keys" 123456789012 sc-format=x >/dev/null 2>"$_SC_L_DIR/err" || rc=$?
  _sc_l_check "puts: all uploaded (rc, objects)" "0 20" "$rc $(awk 'END { print NR }' "$_SC_L_DIR/calls")"
  _sc_l_check "puts: key, owner, and metadata" "p/f7 123456789012 sc-format=x" "$(grep -F 'p/f7 ' "$_SC_L_DIR/calls")"
  _sc_l_check "puts: at most 8 at a time" true "$(awk '$1 > m { m = $1 } END { print (m > 1 && m <= 8) ? "true" : "max=" m }' "$_SC_L_DIR/parallel")"
  _sc_l_check "puts: bodies" "f20" "$(cat -- "$_SC_L_DIR/bucket/f20")"
  # One existing key with other bytes in the first batch: refused, kept, and no later batch starts.
  rm -rf -- "$_SC_L_DIR/bucket"
  mkdir -p "$_SC_L_DIR/bucket"
  printf 'other' >"$_SC_L_DIR/bucket/f3"
  : >"$_SC_L_DIR/calls"
  rc=0
  sc_put_missing "$_SC_L_DIR/puts" b p/ "$_SC_L_DIR/keys" 123456789012 >/dev/null 2>"$_SC_L_DIR/err" || rc=$?
  _sc_l_check "puts: existing key refused, later batches not started" "1 7 other" "$rc $(awk 'END { print NR }' "$_SC_L_DIR/calls") $(cat -- "$_SC_L_DIR/bucket/f3")"
  _sc_l_check "puts: evidence names the key" 1 "$(grep -c 's3://b/p/f3 failed: .*PreconditionFailed' "$_SC_L_DIR/err")"
  _sc_l_check "puts: no false STEP FAIL line" 0 "$(grep -c '^STEP' "$_SC_L_DIR/err" || true)"
  _sc_l_check "puts: no metadata option when empty" "p/f1 123456789012 none" "$(grep -F 'p/f1 ' "$_SC_L_DIR/calls")"
  # A dry run never reaches the stub.
  : >"$_SC_L_DIR/calls"
  rc=0
  # shellcheck disable=SC2034 # read by sc_dry_run_guard (scripts/lib/common.sh)
  (SC_DRY_RUN=true; sc_put_missing "$_SC_L_DIR/puts" b q/ "$_SC_L_DIR/keys" 123456789012) >/dev/null 2>&1 || rc=$?
  _sc_l_check "puts: dry run refused" "1 0" "$rc $(awk 'END { print NR }' "$_SC_L_DIR/calls")"
  unset -f aws

  # Overrides.
  _sc_l_check "overrides" \
    '{"taskRoleArn":"R","containerOverrides":[{"name":"query","command":["verify-stores","--run-id","x"],"environment":[{"name":"SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN","value":"B"},{"name":"SCHOLARCHAIN_NEPTUNE_LOADER_POLL_INTERVAL_MS","value":"5000"},{"name":"SCHOLARCHAIN_NEPTUNE_LOADER_MAX_STATUS_POLLS","value":"360"}]}]}' \
    "$(sc_loader_overrides query R B 5000 360 verify-stores --run-id x)"

  # Load log.
  {
    printf 'startup noise\n'
    printf 'LOAD store=neptune run=%s expected=3 loaded=3 rejected=0 status=COMPLETE durationMs=10\n' "$_SC_L_RUN"
    printf '2026 INFO LOAD store=dynamodb run=%s expected=2 loaded=2 rejected=0 status=COMPLETE durationMs=11\n' "$_SC_L_RUN"
    printf 'LOAD store=s3-vectors run=%s expected=1 loaded=1 rejected=0 status=COMPLETE durationMs=12\n' "$_SC_L_RUN"
    printf 'LOAD_RESULT status=COMPLETE\n'
  } >"$_SC_L_DIR/ok.log"
  out="$(sc_parse_load_log "$_SC_L_DIR/ok.log" "$_SC_L_DIR/counts.json" "$_SC_L_RUN")"
  _sc_l_check "load log: complete" "true 3 COMPLETE 3" "$(jq -r '"\(.complete) \(.stores | length) \(.result_status) \(.stores[0].manifest_expected)"' <<<"$out")"
  _sc_l_bad() {
    sed "$2" "$_SC_L_DIR/ok.log" >"$_SC_L_DIR/bad.log"
    out="$(sc_parse_load_log "$_SC_L_DIR/bad.log" "$_SC_L_DIR/counts.json" "$_SC_L_RUN")"
    _sc_l_check "load log: $1" "$3" "$(jq -r '"\(.complete) \(.problems | join("; "))"' <<<"$out")"
  }
  _sc_l_bad "short load" 's/expected=2 loaded=2/expected=2 loaded=1/' "false store dynamodb: loaded 1 of 2"
  _sc_l_bad "rejected record" 's/loaded=3 rejected=0/loaded=3 rejected=1/' "false store neptune: 1 rejected"
  _sc_l_bad "failed store" '/s3-vectors/s/COMPLETE/FAILED/' "false store s3-vectors: status FAILED"
  _sc_l_bad "missing store" '/s3-vectors/d' "false store s3-vectors: 0 LOAD lines, expected 1"
  _sc_l_bad "missing result" '/LOAD_RESULT/d' "false 0 LOAD_RESULT lines, expected 1"
  _sc_l_bad "failed result" '/LOAD_RESULT/s/COMPLETE/FAILED/' "false LOAD_RESULT status FAILED"
  _sc_l_bad "another run" '/store=neptune/s/run=run-0/run=run-1/' "false store neptune: the LOAD line names run ${_SC_L_RUN/run-0/run-1}"
  : >"$_SC_L_DIR/empty.log"
  _sc_l_check "load log: empty" false "$(sc_parse_load_log "$_SC_L_DIR/empty.log" "$_SC_L_DIR/counts.json" "$_SC_L_RUN" | jq -r .complete)"

  # Verify log.
  {
    printf 'VERIFY store=neptune check=vertices expected=3 actual=3 ok=true\n'
    printf 'VERIFY store=dynamodb check=load-state expected=COMPLETE run actual=COMPLETE run ok=true\n'
    printf 'VERIFY store=s3-vectors check=query expected=5 actual=5 ok=true\n'
    printf 'VERIFY_RESULT status=OK run=%s exit=0\n' "$_SC_L_RUN"
  } >"$_SC_L_DIR/verify.log"
  _sc_l_check "verify log: passed" "true 3 OK" "$(sc_parse_verify_log "$_SC_L_DIR/verify.log" "$_SC_L_RUN" | jq -r '"\(.passed) \(.checks | length) \(.result_status)"')"
  _sc_l_vbad() {
    sed "$2" "$_SC_L_DIR/verify.log" >"$_SC_L_DIR/bad.log"
    _sc_l_check "verify log: $1" "$3" "$(sc_parse_verify_log "$_SC_L_DIR/bad.log" "$_SC_L_RUN" | jq -r '"\(.passed) \(.problems | join("; "))"')"
  }
  _sc_l_vbad "failed check" '/s3-vectors/s/ok=true/ok=false/' "false failed: VERIFY store=s3-vectors check=query expected=5 actual=5 ok=false"
  _sc_l_vbad "missing store" '/neptune/d' "false store neptune: no VERIFY line"
  _sc_l_vbad "missing result (partial list)" '/VERIFY_RESULT/d' "false 0 VERIFY_RESULT lines, expected 1"
  _sc_l_vbad "failed result" '/VERIFY_RESULT/s/status=OK/status=FAILED/' "false not OK for this run: VERIFY_RESULT status=FAILED run=$_SC_L_RUN exit=0"
  _sc_l_vbad "result exit" '/VERIFY_RESULT/s/exit=0/exit=1/' "false not OK for this run: VERIFY_RESULT status=OK run=$_SC_L_RUN exit=1"
  _sc_l_vbad "result of another run" '/VERIFY_RESULT/s/run=run-0/run=run-1/' "false not OK for this run: VERIFY_RESULT status=OK run=${_SC_L_RUN/run-0/run-1} exit=0"
  _sc_l_vbad "two results" '/VERIFY_RESULT/p' "false 2 VERIFY_RESULT lines, expected 1"

  # A task after run-task (P15-1-5).
  _sc_l_check "task: run-task not sent" false "$(sc_task_may_be_running false "" "")"
  _sc_l_check "task: sent, no ARN (timeout)" '"unknown"' "$(sc_task_may_be_running true "" "")"
  _sc_l_check "task: started, not stopped" true "$(sc_task_may_be_running true arn "")"
  _sc_l_check "task: stopped" false "$(sc_task_may_be_running true arn 1)"
  ok="$(awk '/TASK_SENT=true/ { s = NR } /sc_capture out aws ecs run-task/ { r = NR } END { print (s > 0 && r == s + 1) ? "before" : "s=" s " r=" r }' "$SCRIPT_DIR/load-stores.sh")"
  _sc_l_check "load-stores.sh: TASK_SENT is set right before run-task" before "$ok"
  # The load wait covers the loader's own bounds (P15-1-6).
  ok="$(awk '$1 == "neptune-max-wait-ms" { n = $3 } $1 == "store-max-ms" { s = $3 } END { print (n + 2 * s) / 1000 }' modules/storage/src/main/resources/scholarchain-store-load.conf)"
  _sc_l_check "loader bounds (Neptune + 2 stores)" 10500 "$ok"
  ok="$(awk -F= -v b="$ok" '/^readonly LOAD_WAIT_SECONDS=/ { print ($2 + 0 >= b + 600) ? "covers" : $2 }' "$SCRIPT_DIR/load-stores.sh")"
  _sc_l_check "load-stores.sh: the load wait covers them" covers "$ok"

  # The guard is the first statement after the strict-mode lines, before any sourcing or parsing.
  ok="$(awk '/^#/ || /^$/ { next } { n++; if (n == 3) { print ($0 == "if [[ -n \"${CLAUDECODE+x}\" ]]; then") ? "guard" : $0; exit } }' "$SCRIPT_DIR/load-stores.sh")"
  _sc_l_check "load-stores.sh: CLAUDECODE guard comes first" guard "$ok"

  sc_result "load-stores cases passed=$_SC_L_PASS failed=$_SC_L_FAIL bash=$BASH_VERSION"
  [[ "$_SC_L_FAIL" -eq 0 ]]
}
