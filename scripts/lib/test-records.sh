# shellcheck shell=bash
# scripts/lib/test-records.sh: regression test of the approval-record parsing (Phase 14 work
# order 16, the Stage B blocker "common.sh: line 1025: v: unbound variable").
#
# Owner: infra-engineer. Sourced (never executed) by "scripts/check.sh --records-selftest", which
# step record-parsing of scripts/check.sh runs under /bin/bash explicitly. It needs the functions
# of scripts/lib/common.sh (sourced and initialized by check.sh first) and runs the real parsing
# path, not a copy: _sc_record_value, sc_check_load_approval, sc_verify_release_tree, and
# sc_record_source_sha, against records committed in a throwaway Git repository under $SC_TMP
# (the system temporary directory, removed by the EXIT trap). No AWS or network call; nothing in
# the repository is written.
#
# Defect covered: _sc_record_value declared its own "local ... v" and every caller passes the
# name v, so "printf -v v" (bash dynamic scoping) assigned the callee's local, never the caller's.
# A caller with "local v" and no value then failed under set -u (load, plan, pipeline readers),
# and sc_record_source_sha (v="") silently returned an empty SHA. Not specific to bash 3.2.
#
# Limits: each case runs in a subshell on the right of "||" so a crash (exit of the subshell) is
# reported instead of ending check.sh; set -e is therefore not in force inside a case, but set -u
# is (the defect). package.sh, deploy.sh, and run-bounded-pipeline.sh call their readers in an if
# or || context too. The pipeline reader check_pipeline_approval lives in the human-only
# run-bounded-pipeline.sh, which no agent may source or run, so the pipeline case runs the shared
# parser _sc_record_value over a committed pipeline record from a caller shaped like it
# (local content f v, no value, the same keys in the same order).

_SC_T_PASS=0
_SC_T_FAIL=0
_SC_T_REPO=""
# A global v, as package.sh has one (its data-select loop "for v in ..." and the manifest checks).
# Under bash 3.2 a "local v" without a value that shadows an existing v is unset, which is how the
# Stage B run failed with "v: unbound variable"; without an outer v the same local is empty and the
# defect shows as an empty value instead. Both shapes are exercised: this global makes the cases
# below match the package.sh call, and the pipeline reader runs once with it unset.
v=global-v-as-in-package-sh

# _sc_t_check <name> <expected> <actual>
_sc_t_check() {
  if [[ "$3" == "$2" ]]; then
    _SC_T_PASS=$((_SC_T_PASS + 1))
    sc_log "PASS $1"
  else
    _SC_T_FAIL=$((_SC_T_FAIL + 1))
    printf 'EVIDENCE FAIL %s\n  expected: %s\n  actual:   %s\n' "$1" "$2" "$3" >&2
  fi
}

# _sc_t_git <git args...>: git in the fixture repository with a fixed identity and no hooks,
# signing, or system configuration.
_sc_t_git() {
  GIT_CONFIG_NOSYSTEM=1 git -C "$_SC_T_REPO" -c user.name=selftest -c user.email=selftest@example.invalid \
    -c commit.gpgsign=false -c core.hooksPath=/dev/null -c init.defaultBranch=main "$@"
}

# _sc_t_load <name> <expected line> <env> <run> <lms> <dis>: sc_check_load_approval in a subshell.
_sc_t_load() {
  local name="$1" want="$2" out
  shift 2
  out="$(
    if sc_check_load_approval "$@"; then r=0; else r=1; fi
    printf 'rc=%s by=%s utc=%s err=%s' "$r" "$SC_LOAD_APPROVAL_BY" "$SC_LOAD_APPROVAL_UTC" "$SC_LOAD_APPROVAL_ERR"
  )" || out="crash: the subshell exited $? (output: ${out:-none})"
  _sc_t_check "$name" "$want" "$out"
}

# _sc_t_pipeline_reader <content>: the keys of check_pipeline_approval, in its order, read by
# _sc_record_value from a caller whose local v has no value (as in run-bounded-pipeline.sh).
_sc_t_pipeline_reader() {
  local content="$1" f v out=""
  for f in label inputs_sha256 env account max_cost_usd approved_by approved_utc; do
    if ! _sc_record_value v "$content" "$f"; then
      printf 'missing=%s' "$f"
      return 0
    fi
    out+="$f=$v;"
  done
  printf '%s' "$out"
}

sc_selftest_approval_records() {
  local run_a=run-038f46c4fec96549c8eff2ff2e90d2d7
  local lms_a=c27777841380ee05c58322c636b067430e5bc8011c8eb9249bc8696132ae35ae
  local dis_a=6af8c59dcb2e0537f9724b2093d01fe0fc166a8e23c91b3bfdb80e30196bcec0
  local run_b=run-0000000000000000000000000000000b
  local run_c=run-0000000000000000000000000000000c
  local run_d=run-0000000000000000000000000000000d
  local psha=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
  local isha=fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210
  local ff=ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff
  local dir rec_a c1 c2 out content saved_root
  dir=releases/approvals
  rec_a="$dir/dev-load-$run_a.md"

  sc_log "bash: $BASH_VERSION ($BASH)"
  _SC_T_REPO="$(mktemp -d "$SC_TMP/records-fixture.XXXXXX")"
  _sc_t_git init -q
  mkdir -p "$_SC_T_REPO/$dir"
  printf 'fixture\n' >"$_SC_T_REPO/README.txt"
  # The committed Stage B record, byte for byte (work order 16; 6 lines, LF, final newline).
  printf '%s\n' \
    "run_id: $run_a" \
    "load_manifest_sha256: $lms_a" \
    "data_index_sha256: $dis_a" \
    'env: dev' \
    'approved_by: Zaid Haidry' \
    'approved_utc: 2026-11-23T00:25:11Z' >"$_SC_T_REPO/$rec_a"
  # Missing key: no load_manifest_sha256 line.
  printf '%s\n' "run_id: $run_b" "data_index_sha256: $dis_a" 'env: dev' 'approved_by: Selftest' \
    'approved_utc: 2026-11-23T00:25:11Z' >"$_SC_T_REPO/$dir/dev-load-$run_b.md"
  # Duplicate key: two env lines.
  printf '%s\n' "run_id: $run_c" "load_manifest_sha256: $lms_a" "data_index_sha256: $dis_a" 'env: dev' \
    'env: dev' 'approved_by: Selftest' 'approved_utc: 2026-11-23T00:25:11Z' >"$_SC_T_REPO/$dir/dev-load-$run_c.md"
  # Pipeline approval record (releases/approvals/<env>-pipeline-<label>.md).
  printf '%s\n' 'label: selftest' "inputs_sha256: $isha" 'env: dev' 'account: 000000000000' \
    'max_cost_usd: 2.50' 'approved_by: Selftest' 'approved_utc: 2026-11-23T00:25:11Z' \
    >"$_SC_T_REPO/$dir/dev-pipeline-selftest.md"
  _sc_t_git add -A
  _sc_t_git commit -q -m 'fixture: source commit'
  c1="$(_sc_t_git rev-parse HEAD)"
  # Plan approval record, committed after the planned commit c1 (the release tree rule's
  # descendant case: the later commit touches exactly this record).
  printf '%s\n' "plan_sha256: $psha" 'env: dev' 'account: 000000000000' "region: $SC_REGION" \
    "source_git_sha: $c1" 'approved_by: Selftest' 'approved_utc: 2026-11-23T00:25:11Z' \
    >"$_SC_T_REPO/$dir/dev-${psha:0:12}.md"
  _sc_t_git add -A
  _sc_t_git commit -q -m 'fixture: plan approval record'
  c2="$(_sc_t_git rev-parse HEAD)"
  sc_log "fixture $_SC_T_REPO: source commit $c1, HEAD $c2"
  # The functions under test read SC_ROOT; point it at the fixture for the cases (as
  # run-bounded-pipeline.sh points it at its repository root) and restore it at the end.
  saved_root="$SC_ROOT"
  SC_ROOT="$_SC_T_REPO"
  _sc_t_check "load record is byte-identical to the Stage B record (sha256)" \
    a9deac9929459ce417a0ca911a2c9f00764e82618b3bb5d78ff283fe4d2ec2ee \
    "$(_sc_t_git show "HEAD:$rec_a" | sc_sha256_text)"

  # Load record.
  _sc_t_load "load: match" \
    "rc=0 by=Zaid Haidry utc=2026-11-23T00:25:11Z err=" dev "$run_a" "$lms_a" "$dis_a"
  _sc_t_load "load: mismatch (data_index_sha256)" \
    "rc=1 by= utc= err=load approval record $rec_a needs exactly one line 'data_index_sha256: $ff' (found '$dis_a')" \
    dev "$run_a" "$lms_a" "$ff"
  _sc_t_load "load: missing key (load_manifest_sha256)" \
    "rc=1 by= utc= err=load approval record $dir/dev-load-$run_b.md needs exactly one line 'load_manifest_sha256: $lms_a' (found 'none')" \
    dev "$run_b" "$lms_a" "$dis_a"
  _sc_t_load "load: duplicate key (env)" \
    "rc=1 by= utc= err=load approval record $dir/dev-load-$run_c.md needs exactly one line 'env: dev' (found 'none')" \
    dev "$run_c" "$lms_a" "$dis_a"

  # Plan record (before any untracked or modified fixture file: the tree must be clean).
  out="$(
    sc_verify_release_tree dev "$c1" "$psha" >/dev/null
    printf 'record=%s account=%s by=%s utc=%s' "$SC_APPROVAL_RECORD" "$SC_APPROVAL_ACCOUNT" "$SC_APPROVAL_BY" "$SC_APPROVAL_UTC"
  )" || out="crash or refusal: the subshell exited $? (output: ${out:-none})"
  _sc_t_check "plan: match (sc_verify_release_tree)" \
    "record=$dir/dev-${psha:0:12}.md account=000000000000 by=Selftest utc=2026-11-23T00:25:11Z" "$out"
  out="$(
    sha=""
    sc_record_source_sha sha dev "$psha"
    printf '%s' "$sha"
  )" || out="crash: the subshell exited $? (output: ${out:-none})"
  _sc_t_check "plan: source_git_sha (sc_record_source_sha)" "$c1" "$out"

  # Pipeline record.
  content="$(_sc_t_git show "HEAD:$dir/dev-pipeline-selftest.md")"
  local want_p="label=selftest;inputs_sha256=$isha;env=dev;account=000000000000;max_cost_usd=2.50;approved_by=Selftest;approved_utc=2026-11-23T00:25:11Z;"
  out="$( _sc_t_pipeline_reader "$content" )" || out="crash: the subshell exited $? (output: ${out:-none})"
  _sc_t_check "pipeline: match (_sc_record_value, outer v set)" "$want_p" "$out"
  out="$( unset v; _sc_t_pipeline_reader "$content" )" || out="crash: the subshell exited $? (output: ${out:-none})"
  _sc_t_check "pipeline: match (_sc_record_value, no outer v)" "$want_p" "$out"

  # Uncommitted (untracked) record, and a committed record modified in the working tree.
  printf '%s\n' "run_id: $run_d" "load_manifest_sha256: $lms_a" "data_index_sha256: $dis_a" 'env: dev' \
    'approved_by: Selftest' 'approved_utc: 2026-11-23T00:25:11Z' >"$_SC_T_REPO/$dir/dev-load-$run_d.md"
  _sc_t_load "load: uncommitted record" \
    "rc=1 by= utc= err=load approval record $dir/dev-load-$run_d.md is missing, untracked, not committed at HEAD, or modified (the human writes and commits it before scripts/package.sh and scripts/plan.sh; agents never write it)" \
    dev "$run_d" "$lms_a" "$dis_a"
  printf 'approved_by: someone else\n' >>"$_SC_T_REPO/$rec_a"
  _sc_t_load "load: committed record modified in the working tree" \
    "rc=1 by= utc= err=load approval record $rec_a is missing, untracked, not committed at HEAD, or modified (the human writes and commits it before scripts/package.sh and scripts/plan.sh; agents never write it)" \
    dev "$run_a" "$lms_a" "$dis_a"

  SC_ROOT="$saved_root"
  sc_result "record-parsing cases passed=$_SC_T_PASS failed=$_SC_T_FAIL bash=$BASH_VERSION"
  [[ "$_SC_T_FAIL" -eq 0 ]]
}
