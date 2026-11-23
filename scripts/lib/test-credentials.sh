# shellcheck shell=bash
# shellcheck disable=SC2034 # SC_DRY_RUN and SC_CREDENTIAL_MODE are read by scripts/lib/common.sh
# scripts/lib/test-credentials.sh: self-test of the shared credential guard (human ruling C1,
# Phase 14 work order 20): sc_guard_credentials in profile mode (SC_AWS_PROFILE) and env mode,
# followed by sc_expect_account, exactly as the AWS scripts call them.
#
# Owner: infra-engineer. Sourced (never executed) by "scripts/check.sh --credentials-selftest",
# which step credential-modes of scripts/check.sh runs under /bin/bash explicitly (bash 3.2 on
# macOS). It needs scripts/lib/common.sh sourced and initialized (sc_init) first.
#
# No AWS call and no read of ~/.aws: every case runs in a subshell whose PATH is
# <stub dir>:/usr/bin:/bin, where <stub dir> is under $SC_TMP and holds a stub "aws" that answers
# only "sts get-caller-identity" (a fixed account) and "configure export-credentials" (fake
# values), and refuses anything else. AWS_CONFIG_FILE and AWS_SHARED_CREDENTIALS_FILE point to
# nonexistent files under $SC_TMP. Nothing in the repository is written; $SC_TMP is removed by
# check.sh's EXIT trap.
#
# The fake secret access key, session token, and access key IDs are long random-looking strings;
# the last check greps every captured output and the stub log for each of them and fails if one
# appears.
#
# Limits: each case runs in a subshell on the left of "||", so set -e is not in force inside it
# (sc_fail exits the subshell with its code, which is what the cases check). The CLAUDECODE case
# (profile mode refused under an agent) runs only when CLAUDECODE is already set; the test never
# sets, changes, or unsets CLAUDECODE.

_SC_C_PASS=0
_SC_C_FAIL=0
_SC_C_DIR=""
_SC_C_BIN=""
_SC_C_LOG=""
_SC_C_ALL=""
readonly _SC_C_ACCOUNT=123456789012
readonly _SC_C_OTHER_ACCOUNT=999999999999
readonly _SC_C_PROFILE=scholarchain-process
readonly _SC_C_SECRET=stubSecretAccessKeyValue0123456789abcdefXYZ
readonly _SC_C_TOKEN=stubSessionTokenValue0123456789abcdefghijklmnopQRS
readonly _SC_C_ASIA=ASIASTUBKEYIDVALUE01
readonly _SC_C_AKIA=AKIASTUBKEYIDVALUE02
readonly _SC_C_STALE_SECRET=staleExportedSecretValue9876543210zyxwvu
readonly _SC_C_STALE_TOKEN=staleExportedTokenValue9876543210zyxwvutsrq
readonly _SC_C_STALE_KEY=ASIASTALEKEYIDVALUE3

# _sc_c_check <name> <condition result: 0 pass | other fail> <evidence>
_sc_c_check() {
  if [[ "$2" == 0 ]]; then
    _SC_C_PASS=$((_SC_C_PASS + 1))
    sc_log "PASS $1"
  else
    _SC_C_FAIL=$((_SC_C_FAIL + 1))
    printf 'EVIDENCE FAIL %s\n%s\n' "$1" "$3" >&2
  fi
}

# _sc_c_write_stub: the stub aws (bash), mode 700. It logs its argv and which credential
# variables are set (never their values), and the permission bits of its standard output.
_sc_c_write_stub() {
  cat >"$_SC_C_BIN/aws" <<'STUB'
#!/bin/bash
# The permission bits of the guard's capture files (creds.* and creds-err.* in the guard's SC_TMP)
# while this stub writes to them.
mode=""
for f in "${SC_STUB_TMP:?}"/creds.* "$SC_STUB_TMP"/creds-err.*; do
  if [[ -f "$f" ]]; then
    mode="${mode}$(stat -f %Lp "$f" 2>/dev/null || stat -c %a "$f" 2>/dev/null || printf unknown),"
  fi
done
printf 'argv=%s|profile=%s|key_env=%s|secret_env=%s|token_env=%s|capture_modes=%s\n' "$*" \
  "${AWS_PROFILE:-<unset>}" "${AWS_ACCESS_KEY_ID:+set}" "${AWS_SECRET_ACCESS_KEY:+set}" \
  "${AWS_SESSION_TOKEN:+set}" "$mode" >>"${SC_STUB_LOG:?}"
case "${1:-} ${2:-}" in
  "sts get-caller-identity")
    printf '%s\n' "${SC_STUB_ACCOUNT:?}"
    exit 0 ;;
  "configure export-credentials")
    if [[ "${SC_STUB_EXPORT_FAIL:-}" == 1 ]]; then
      printf 'credential process failed near %s\n' "${SC_STUB_SECRET:?}" >&2
      exit 255
    fi
    printf 'export AWS_ACCESS_KEY_ID=%s\n' "${SC_STUB_KEY_ID:-}"
    printf 'export AWS_SECRET_ACCESS_KEY=%s\n' "${SC_STUB_SECRET:?}"
    if [[ -n "${SC_STUB_TOKEN:-}" ]]; then
      printf 'export AWS_SESSION_TOKEN=%s\n' "$SC_STUB_TOKEN"
    fi
    printf 'export AWS_CREDENTIAL_EXPIRATION=2026-11-23T03:00:00+00:00\n'
    exit 0 ;;
esac
printf 'stub aws: unexpected call\n' >&2
exit 64
STUB
  chmod 700 "$_SC_C_BIN/aws"
}

# _sc_c_reset_env: the clean environment of one case (inside its subshell).
_sc_c_reset_env() {
  unset SC_AWS_PROFILE AWS_PROFILE AWS_DEFAULT_PROFILE AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY \
    AWS_SESSION_TOKEN AWS_CREDENTIAL_EXPIRATION SC_STUB_KEY_ID SC_STUB_TOKEN SC_STUB_EXPORT_FAIL
  export PATH="$_SC_C_BIN:/usr/bin:/bin"
  export AWS_CONFIG_FILE="$_SC_C_DIR/no-such-config"
  export AWS_SHARED_CREDENTIALS_FILE="$_SC_C_DIR/no-such-credentials"
  export SC_STUB_LOG="$_SC_C_LOG" SC_STUB_SECRET="$_SC_C_SECRET" SC_STUB_ACCOUNT="$_SC_C_ACCOUNT"
  export SC_STUB_TMP="$SC_TMP"
  SC_DRY_RUN=false
  SC_CREDENTIAL_MODE=""
  _SC_C_GUARD_ARG=""
  _SC_C_SKIP_ACCOUNT=false
}

# Case set-ups (run inside the case subshell, after _sc_c_reset_env).
_sc_c_profile_ok()      { export SC_AWS_PROFILE="$_SC_C_PROFILE" SC_STUB_KEY_ID="$_SC_C_ASIA" SC_STUB_TOKEN="$_SC_C_TOKEN"; }
_sc_c_profile_akia()    { export SC_AWS_PROFILE="$_SC_C_PROFILE" SC_STUB_KEY_ID="$_SC_C_AKIA" SC_STUB_TOKEN="$_SC_C_TOKEN"; }
_sc_c_profile_notoken() { export SC_AWS_PROFILE="$_SC_C_PROFILE" SC_STUB_KEY_ID="$_SC_C_ASIA"; }
_sc_c_profile_nokey()   { export SC_AWS_PROFILE="$_SC_C_PROFILE" SC_STUB_TOKEN="$_SC_C_TOKEN"; }
_sc_c_profile_wrongacct() { _sc_c_profile_ok; export SC_STUB_ACCOUNT="$_SC_C_OTHER_ACCOUNT"; }
_sc_c_profile_exportfail() { _sc_c_profile_ok; export SC_STUB_EXPORT_FAIL=1; }
_sc_c_profile_badname() { export SC_AWS_PROFILE='bad name;x' SC_STUB_KEY_ID="$_SC_C_ASIA" SC_STUB_TOKEN="$_SC_C_TOKEN"; }
_sc_c_profile_longname() {
  SC_AWS_PROFILE="$(printf '%065d' 0 | tr 0 a)"
  export SC_AWS_PROFILE SC_STUB_KEY_ID="$_SC_C_ASIA" SC_STUB_TOKEN="$_SC_C_TOKEN"
}
_sc_c_profile_stale() {
  _sc_c_profile_ok
  export AWS_ACCESS_KEY_ID="$_SC_C_STALE_KEY" AWS_SECRET_ACCESS_KEY="$_SC_C_STALE_SECRET"
  export AWS_SESSION_TOKEN="$_SC_C_STALE_TOKEN" AWS_CREDENTIAL_EXPIRATION=2026-11-23T01:00:00Z
}
_sc_c_profile_dryrun()  { _sc_c_profile_ok; _SC_C_GUARD_ARG=dry-run; _SC_C_SKIP_ACCOUNT=true; }
_sc_c_profile_outside() {
  _sc_c_profile_ok
  export AWS_CONFIG_FILE=/nonexistent-scholarchain-selftest/config
  export AWS_SHARED_CREDENTIALS_FILE=/nonexistent-scholarchain-selftest/credentials
}
_sc_c_env_ok() {
  export AWS_ACCESS_KEY_ID="$_SC_C_ASIA" AWS_SECRET_ACCESS_KEY="$_SC_C_SECRET" AWS_SESSION_TOKEN="$_SC_C_TOKEN"
}
_sc_c_env_akia() {
  export AWS_ACCESS_KEY_ID="$_SC_C_AKIA" AWS_SECRET_ACCESS_KEY="$_SC_C_SECRET" AWS_SESSION_TOKEN="$_SC_C_TOKEN"
}
_sc_c_env_notoken() { export AWS_ACCESS_KEY_ID="$_SC_C_ASIA" AWS_SECRET_ACCESS_KEY="$_SC_C_SECRET"; }
_sc_c_env_wrongacct() { _sc_c_env_ok; export SC_STUB_ACCOUNT="$_SC_C_OTHER_ACCOUNT"; }
_sc_c_env_dryrun_none() { _SC_C_GUARD_ARG=dry-run; _SC_C_SKIP_ACCOUNT=true; }
_sc_c_env_profile_set() { _sc_c_env_ok; export AWS_PROFILE=some-other-profile; }

# _sc_c_run <name> <setup function>: run one case in a subshell; sets _SC_C_OUT, _SC_C_RC, and
# _SC_C_STUB (the stub log of this case). The output is also appended to _SC_C_ALL.
_SC_C_OUT=""
_SC_C_RC=0
_SC_C_STUB=""
_sc_c_run() {
  local name="$1" setup="$2"
  : >"$_SC_C_LOG"
  _SC_C_RC=0
  _SC_C_OUT="$( (
    _sc_c_reset_env
    "$setup"
    sc_step "selftest-$name"
    if [[ -n "$_SC_C_GUARD_ARG" ]]; then sc_guard_credentials "$_SC_C_GUARD_ARG"; else sc_guard_credentials; fi
    if [[ "$_SC_C_SKIP_ACCOUNT" != true ]]; then sc_expect_account "$_SC_C_ACCOUNT"; fi
    printf 'SELFTEST mode=%s aws_profile=%s key_env=%s.\n' "$SC_CREDENTIAL_MODE" "${AWS_PROFILE:-<unset>}" "${AWS_ACCESS_KEY_ID:+set}"
    exit 0
  ) 2>&1 )" || _SC_C_RC=$?
  _SC_C_STUB="$(cat -- "$_SC_C_LOG")"
  printf '=== %s (rc %s)\n%s\n--- stub log\n%s\n' "$name" "$_SC_C_RC" "$_SC_C_OUT" "$_SC_C_STUB" >>"$_SC_C_ALL"
}

# _sc_c_expect <name> <rc> <substring of the output> [substring of the stub log]
_sc_c_expect() {
  local name="$1" rc="$2" want="$3" stub="${4:-}" ok=0
  if [[ "$_SC_C_RC" != "$rc" || "$_SC_C_OUT" != *"$want"* ]]; then ok=1; fi
  if [[ -n "$stub" && "$_SC_C_STUB" != *"$stub"* ]]; then ok=1; fi
  _sc_c_check "$name" "$ok" "  expected rc $rc, output containing: $want${stub:+, stub log containing: $stub}
  actual rc $_SC_C_RC, output:
$_SC_C_OUT
  stub log:
$_SC_C_STUB"
}

# _sc_c_has <name> <text> <substring>: pass when <text> contains <substring>.
_sc_c_has() {
  if [[ "$2" == *"$3"* ]]; then _sc_c_check "$1" 0 ""; else _sc_c_check "$1" 1 "  expected to contain: $3
  actual:
$2"; fi
}

# _sc_c_lacks <name> <text> <substring>: pass when <text> does not contain <substring>.
_sc_c_lacks() {
  if [[ "$2" != *"$3"* ]]; then _sc_c_check "$1" 0 ""; else _sc_c_check "$1" 1 "  expected not to contain: $3
  actual:
$2"; fi
}

# _sc_c_empty <name> <text>: pass when <text> is empty.
_sc_c_empty() {
  if [[ -z "$2" ]]; then _sc_c_check "$1" 0 ""; else _sc_c_check "$1" 1 "  expected empty, actual:
$2"; fi
}

# _sc_c_case <name> <setup> <rc> <output substring> [stub log substring]
_sc_c_case() {
  _sc_c_run "$1" "$2"
  _sc_c_expect "$1" "$3" "$4" "${5:-}"
}

sc_selftest_credentials() {
  local s ok f
  sc_log "credential-mode self-test under bash $BASH_VERSION"
  _SC_C_DIR="$(mktemp -d "$SC_TMP/creds-selftest.XXXXXX")"
  _SC_C_BIN="$_SC_C_DIR/bin"
  mkdir -m 700 "$_SC_C_BIN"
  _SC_C_LOG="$_SC_C_DIR/stub.log"
  _SC_C_ALL="$_SC_C_DIR/all-output.txt"
  : >"$_SC_C_ALL"
  _sc_c_write_stub

  # Profile mode.
  _sc_c_case profile-asia-token-passes _sc_c_profile_ok 0 \
    "credential mode: profile ($_SC_C_PROFILE)" \
    "argv=configure export-credentials --profile $_SC_C_PROFILE --format env|profile=$_SC_C_PROFILE|key_env=|"
  _sc_c_has profile-sets-mode-and-aws-profile "$_SC_C_OUT" \
    "SELFTEST mode=profile:$_SC_C_PROFILE aws_profile=$_SC_C_PROFILE key_env=."
  _sc_c_has profile-sts-uses-aws-profile-without-env-keys "$_SC_C_STUB" \
    "argv=sts get-caller-identity --region $SC_REGION --query Account --output text|profile=$_SC_C_PROFILE|key_env=|secret_env=|token_env=|"
  _sc_c_has profile-export-capture-files-mode-600 "$_SC_C_STUB" \
    "--format env|profile=$_SC_C_PROFILE|key_env=|secret_env=|token_env=|capture_modes=600,600,"
  ok=0
  for f in "$SC_TMP"/creds.* "$SC_TMP"/creds-err.*; do
    if [[ -e "$f" ]]; then ok=1; fi
  done
  _sc_c_check profile-export-file-deleted "$ok" "  a creds.* or creds-err.* file is left under SC_TMP"

  _sc_c_case profile-akia-refused _sc_c_profile_akia 4 "static long-term access key (AKIA...)"
  _sc_c_case profile-no-session-token-refused _sc_c_profile_notoken 4 "gave no session token"
  _sc_c_case profile-no-access-key-refused _sc_c_profile_nokey 4 "gave no access key ID"
  _sc_c_case profile-wrong-account-refused _sc_c_profile_wrongacct 4 \
    "caller account $_SC_C_OTHER_ACCOUNT does not match the expected account $_SC_C_ACCOUNT"
  _sc_c_case profile-bad-name-refused _sc_c_profile_badname 2 "SC_AWS_PROFILE is not a valid profile name"
  _sc_c_empty profile-bad-name-no-aws-call "$_SC_C_STUB"
  _sc_c_lacks profile-bad-name-not-printed "$_SC_C_OUT" "bad name;x"
  _sc_c_case profile-65-char-name-refused _sc_c_profile_longname 2 "(65 characters;"
  _sc_c_case profile-export-failure-refused _sc_c_profile_exportfail 4 \
    "could not be read (aws configure export-credentials exited 255)" "export-credentials"
  _sc_c_has profile-export-failure-stderr-redacted "$_SC_C_OUT" "credential process failed near <redacted>"
  _sc_c_case profile-stale-env-cleared _sc_c_profile_stale 0 \
    "cleared from this run's environment (values not printed): AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_CREDENTIAL_EXPIRATION" \
    "argv=sts get-caller-identity --region $SC_REGION --query Account --output text|profile=$_SC_C_PROFILE|key_env=|secret_env=|token_env=|"
  _sc_c_has profile-stale-env-gone-after-guard "$_SC_C_OUT" \
    "SELFTEST mode=profile:$_SC_C_PROFILE aws_profile=$_SC_C_PROFILE key_env=."
  _sc_c_lacks profile-stale-env-no-key-on-export-call "$_SC_C_STUB" "--format env|profile=$_SC_C_PROFILE|key_env=set"
  _sc_c_case profile-dry-run-no-aws-call _sc_c_profile_dryrun 0 "dry run: the temporary-credential check"
  _sc_c_empty profile-dry-run-stub-not-called "$_SC_C_STUB"
  if [[ -n "${CLAUDECODE+x}" ]]; then
    _sc_c_case profile-refused-under-claudecode _sc_c_profile_outside 4 "profile mode) is human-only"
    _sc_c_empty profile-under-claudecode-no-aws-call "$_SC_C_STUB"
  else
    sc_log "SKIP profile-refused-under-claudecode (CLAUDECODE is not set; the test never sets it)"
  fi

  # Env mode (the behaviour before ruling C1).
  _sc_c_case env-mode-passes _sc_c_env_ok 0 "credential mode: env" \
    "argv=sts get-caller-identity --region $SC_REGION --query Account --output text|profile=<unset>|key_env=set|secret_env=set|token_env=set|"
  _sc_c_has env-mode-sets-mode "$_SC_C_OUT" "SELFTEST mode=env aws_profile=<unset> key_env=set."
  _sc_c_lacks env-mode-no-export-credentials "$_SC_C_STUB" "export-credentials"
  _sc_c_case env-mode-akia-refused _sc_c_env_akia 4 "a static long-term access key (AKIA...) is refused"
  _sc_c_case env-mode-no-session-token-refused _sc_c_env_notoken 4 "AWS_SESSION_TOKEN is not set"
  _sc_c_case env-mode-wrong-account-refused _sc_c_env_wrongacct 4 \
    "caller account $_SC_C_OTHER_ACCOUNT does not match the expected account $_SC_C_ACCOUNT"
  _sc_c_case env-mode-dry-run-missing-credentials-warns _sc_c_env_dryrun_none 0 \
    "AWS_ACCESS_KEY_ID is not set; the real run would refuse"
  _sc_c_case env-mode-aws-profile-unset _sc_c_env_profile_set 0 \
    "AWS_PROFILE or AWS_DEFAULT_PROFILE is set; it is unset for this run" "|profile=<unset>|key_env=set|"

  # No credential value anywhere: every captured output and the stub log of every case.
  for s in "$_SC_C_SECRET" "$_SC_C_TOKEN" "$_SC_C_ASIA" "$_SC_C_AKIA" "$_SC_C_STALE_SECRET" "$_SC_C_STALE_TOKEN" "$_SC_C_STALE_KEY"; do
    if grep -F -q -- "$s" "$_SC_C_ALL"; then
      _sc_c_check "no-credential-value-in-output (${s:0:4}..., ${#s} characters)" 1 \
        "  a fake credential value appears in the captured output (lines not shown, to keep the value out of this log too)"
    else
      _sc_c_check "no-credential-value-in-output (${s:0:4}..., ${#s} characters)" 0 ""
    fi
  done

  sc_result "credential-mode self-test: passed=$_SC_C_PASS failed=$_SC_C_FAIL (bash $BASH_VERSION)"
  [[ "$_SC_C_FAIL" -eq 0 ]]
}
