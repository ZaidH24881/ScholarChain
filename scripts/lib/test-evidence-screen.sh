# shellcheck shell=bash
# shellcheck disable=SC2034 # SC_EVIDENCE_NAME_ALLOWLIST is read by scripts/lib/common.sh
# scripts/lib/test-evidence-screen.sh: tests of the token screen of scripts/collect-evidence.sh
# (Phase 14 carry-forward 34; P15-R1 P0-a): sc_evidence_secret_reason and its parts in common.sh,
# and that collect-evidence.sh calls it before it reads a candidate.
#
# Owner: infra-engineer. Sourced (never executed) by "scripts/check.sh --evidence-selftest". Every
# fixture is fake and lives under $SC_TMP; HOME points there inside each case, so the real
# ~/scholarchain-secrets is neither read nor named. No AWS or network call, no repository write.

_SC_E_PASS=0
_SC_E_FAIL=0
_SC_E_HOME=""

# _sc_e_case <name> <expected reason, empty = included> <path> <name path>
_sc_e_case() {
  local out
  out="$(HOME="$_SC_E_HOME" && sc_evidence_secret_reason "$3" "$4")" || out="crash ($?)"
  if [[ "$out" == "$2" ]]; then
    _SC_E_PASS=$((_SC_E_PASS + 1))
    sc_log "PASS $1"
  else
    _SC_E_FAIL=$((_SC_E_FAIL + 1))
    printf 'EVIDENCE FAIL %s\n  expected: %s\n  actual:   %s\n' "$1" "$2" "$out" >&2
  fi
}

# _sc_e_eq <name> <expected> <actual>
_sc_e_eq() {
  if [[ "$3" == "$2" ]]; then
    _SC_E_PASS=$((_SC_E_PASS + 1))
    sc_log "PASS $1"
  else
    _SC_E_FAIL=$((_SC_E_FAIL + 1))
    printf 'EVIDENCE FAIL %s\n  expected: %s\n  actual:   %s\n' "$1" "$2" "$3" >&2
  fi
}

# Raw experiment files (P15-1-3): a fixture tree in a temporary directory.
_sc_e_raw() {
  local d r f gz sha out n
  # shellcheck source-path=SCRIPTDIR source=evidence-files.sh
  source "$SCRIPT_DIR/lib/evidence-files.sh"
  d="$(cd "$(mktemp -d "$SC_TMP/evidence-raw.XXXXXX")" && pwd -P)"
  r=experiments/d-load/raw/run-1
  gz="$d/out.gz"
  mkdir -p "$d/$r/metrics" "$d/experiments/manifests" "$d/experiments/scripts"
  printf '{}\n' >"$d/$r/run-record.json"
  printf '{"a":1}\n{"a":2}\n' >"$d/$r/requests.jsonl"
  printf 'log\n' >"$d/$r/loadgen.log"
  printf 'a\tb\n' >"$d/$r/requests.tsv"
  printf '{}\n' >"$d/$r/metrics/01-CPU-p95.json"
  printf 'x\n' >"$d/$r/api-key.txt"
  printf 'x' >"$d/$r/plot.png"
  printf 'a\000b' >"$d/$r/nul.txt"
  ln -s run-record.json "$d/$r/link.json"
  printf 'x\n' >"$d/experiments/scripts/derive.txt"
  # Over the file bound: compressible (gzipped) and incompressible (excluded, with its hash).
  awk 'BEGIN { for (i = 0; i < 600000; i++) printf "{\"seq\":%d}\n", i % 10 }' >"$d/$r/big.jsonl"
  awk 'BEGIN { srand(7); while (n < 10000000) { l = ""; for (i = 0; i < 100; i++) l = l sprintf("%c", 33 + int(rand() * 90)); print l; n += 101 } }' >"$d/$r/noise.jsonl"
  out="$(cd "$d" && ev_list_raw | LC_ALL=C sort | tr '\n' ' ')"
  _sc_e_eq "raw: every file is a candidate" \
    "$r/api-key.txt $r/big.jsonl $r/link.json $r/loadgen.log $r/metrics/01-CPU-p95.json $r/noise.jsonl $r/nul.txt $r/plot.png $r/requests.jsonl $r/requests.tsv $r/run-record.json " "$out"
  cd "$d" || return 1
  for f in run-record.json requests.jsonl loadgen.log requests.tsv metrics/01-CPU-p95.json; do
    ev_screen "$r/$f" "$r/$f" "$gz"
    _sc_e_eq "raw: $f is collected" "copy|" "$EV_MODE|$EV_REASON"
  done
  ev_screen "$r/big.jsonl" "$r/big.jsonl" "$gz"
  sha="$(sc_sha256 "$r/big.jsonl")"
  _sc_e_eq "raw: big file is gzipped" "gzip $sha $(wc -c <"$r/big.jsonl" | tr -d ' ') $(wc -c <"$gz" | tr -d ' ')" "$EV_MODE $EV_ORIG_SHA $EV_ORIG_BYTES $EV_BYTES"
  ev_store "$r/big.jsonl" "$gz" "$d/stored.gz"
  _sc_e_eq "raw: the gzip holds the original" "$sha" "$(gzip -dc <"$d/stored.gz" | sc_sha256_text)"
  out="$(ev_file_json "$r/big.jsonl" "$d/stored.gz" false "$r/big.jsonl" "$gz")"
  _sc_e_eq "raw: index entry has both hashes" "$(sc_sha256 "$d/stored.gz") $sha" "$(jq -r '"\(.sha256) \(.gzip.original_sha256)"' <<<"$out")"
  ev_store "$r/requests.jsonl" "" "$d/stored.jsonl"
  _sc_e_eq "raw: index entry of a plain file" "$(sc_sha256 "$r/requests.jsonl") null" "$(ev_file_json s "$d/stored.jsonl" false "$r/requests.jsonl" "" | jq -r '"\(.sha256) \(.gzip)"')"
  n="$(wc -c <"$r/noise.jsonl" | tr -d ' ')"
  ev_screen "$r/noise.jsonl" "$r/noise.jsonl" "$gz"
  _sc_e_eq "raw: too big even gzipped is excluded with bytes and sha256" "exclude $n $(sc_sha256 "$r/noise.jsonl") true" \
    "$EV_MODE $EV_ORIG_BYTES $EV_ORIG_SHA $([[ "$EV_REASON" == 'over 5 MB even gzipped'* ]] && printf true)"
  _sc_e_eq "raw: excluded index entry" "$r/noise.jsonl $n $EV_ORIG_SHA" "$(ev_excluded_json "$r/noise.jsonl" "$EV_REASON" "$EV_ORIG_BYTES" "$EV_ORIG_SHA" | jq -r '"\(.source) \(.bytes) \(.sha256)"')"
  ev_screen "$r/plot.png" "$r/plot.png" "$gz"
  _sc_e_eq "raw: other extension excluded with its hash" "exclude extension not in the allowlist $(sc_sha256 "$r/plot.png")" "$EV_MODE $EV_REASON $EV_ORIG_SHA"
  ev_screen "$r/nul.txt" "$r/nul.txt" "$gz"
  _sc_e_eq "raw: non-text excluded with its hash" "exclude non-text (NUL byte) $(sc_sha256 "$r/nul.txt")" "$EV_MODE $EV_REASON $EV_ORIG_SHA"
  ev_screen "$r/api-key.txt" "$r/api-key.txt" "$gz"
  _sc_e_eq "raw: token-like name excluded, not read, no hash" "exclude|name contains key, token, secret, or credential||" "$EV_MODE|$EV_REASON|$EV_ORIG_BYTES|$EV_ORIG_SHA"
  _sc_e_eq "raw: excluded entry without hash" "null null" "$(ev_excluded_json x "$EV_REASON" "" "" | jq -r '"\(.bytes) \(.sha256)"')"
  ev_screen "$r/link.json" "$r/link.json" "$gz"
  _sc_e_eq "raw: symbolic link excluded, listed" "exclude|not a regular file|" "$EV_MODE|$EV_REASON|$EV_ORIG_SHA"
  # Outside raw directories nothing changes.
  cp -- "$r/big.jsonl" "$d/big.txt"
  ev_screen big.txt big.txt "$gz"
  _sc_e_eq "not raw: over 5 MB stays excluded" "exclude over 5 MB" "$EV_MODE ${EV_REASON%% (*}"
  cp -- "$r/loadgen.log" "$d/a.log"
  ev_screen a.log a.log "$gz"
  _sc_e_eq "not raw: .log stays excluded" "exclude extension not in the allowlist" "$EV_MODE $EV_REASON"
  cd "$SC_ROOT" || return 1
}

sc_selftest_evidence_screen() {
  local d n h runs screen_line read_line
  local R_NAME='name contains key, token, secret, or credential'
  local R_DIR='in the secrets directory'
  local R_HEX='a single line of 64 hex characters (token-like)'
  _SC_E_HOME="$(cd "$(mktemp -d "$SC_TMP/evidence-home.XXXXXX")" && pwd -P)"
  d="$_SC_E_HOME"
  runs="$d/scholarchain-runs/phase-15"
  mkdir -p "$runs/sub" "$d/scholarchain-secrets/inner"
  h=0123456789abcdef0123456789ABCDEF0123456789abcdef0123456789abcdef

  # Names, any case, any segment.
  for n in smoke-api-key smoke-api-key.txt API_TOKEN.txt my-Secret.json credentials.csv sub/x-key.md; do
    printf 'plain text\n' >"$runs/$n"
    _sc_e_case "name excluded: $n" "$R_NAME" "$runs/$n" "phase-15/$n"
  done
  mkdir -p "$runs/tokens"
  printf 'plain\n' >"$runs/tokens/a.txt"
  _sc_e_case "directory name excluded" "$R_NAME" "$runs/tokens/a.txt" phase-15/tokens/a.txt
  printf 'deploy ok\n' >"$runs/deploy-10.txt"
  _sc_e_case "ordinary name included" "" "$runs/deploy-10.txt" phase-15/deploy-10.txt
  _sc_e_case "allowlist is exact" "$R_NAME" "$runs/smoke-api-key.txt" reports/allowed-token.xml
  SC_EVIDENCE_NAME_ALLOWLIST=(reports/allowed-token.xml)
  _sc_e_case "allowlisted repository path included" "" "$runs/deploy-10.txt" reports/allowed-token.xml
  _sc_e_case "allowlist does not cover another directory" "$R_NAME" "$runs/deploy-10.txt" other/allowed-token.xml
  SC_EVIDENCE_NAME_ALLOWLIST=()

  # One line of 64 hex characters.
  printf '%s\n' "$h" >"$runs/h1.txt"
  _sc_e_case "64 hex with newline" "$R_HEX" "$runs/h1.txt" phase-15/h1.txt
  printf '%s' "$h" >"$runs/h2.txt"
  _sc_e_case "64 hex without newline" "$R_HEX" "$runs/h2.txt" phase-15/h2.txt
  printf '  %s \r\n\n' "$h" >"$runs/h3.txt"
  _sc_e_case "64 hex with spaces, CR, blank line" "$R_HEX" "$runs/h3.txt" phase-15/h3.txt
  printf '\357\273\277%s\n' "$h" >"$runs/h4.txt"
  _sc_e_case "64 hex with byte-order mark" "$R_HEX" "$runs/h4.txt" phase-15/h4.txt
  printf '%s  deploy-10.txt\n' "$h" >"$runs/sums.txt"
  _sc_e_case "one-line checksum listing included" "" "$runs/sums.txt" phase-15/sums.txt
  printf '%s  a\n%s  b\n' "$h" "$h" >"$runs/sums2.txt"
  _sc_e_case "checksum listing included" "" "$runs/sums2.txt" phase-15/sums2.txt
  printf '%sa\n' "$h" >"$runs/h65.txt"
  _sc_e_case "65 hex included" "" "$runs/h65.txt" phase-15/h65.txt
  printf '%s\n' "${h/0/g}" >"$runs/nonhex.txt"
  _sc_e_case "64 characters, not hex, included" "" "$runs/nonhex.txt" phase-15/nonhex.txt
  : >"$runs/empty.txt"
  _sc_e_case "empty file included" "" "$runs/empty.txt" phase-15/empty.txt

  # The secrets directory: direct, through symbolic links, and by another path.
  printf 'x\n' >"$d/scholarchain-secrets/a.txt"
  printf 'x\n' >"$d/scholarchain-secrets/inner/b.txt"
  _sc_e_case "file in the secrets directory" "$R_DIR" "$d/scholarchain-secrets/a.txt" a.txt
  _sc_e_case "nested file in the secrets directory" "$R_DIR" "$d/scholarchain-secrets/inner/b.txt" b.txt
  _sc_e_case "the secrets directory itself" "$R_DIR" "$d/scholarchain-secrets" x
  _sc_e_case "another case of the name" "$R_DIR" "$d/ScholarChain-Secrets/a.txt" a.txt
  _sc_e_case "through .." "$R_DIR" "$runs/../../scholarchain-secrets/a.txt" a.txt
  ln -s "$d/scholarchain-secrets/a.txt" "$runs/link.txt"
  _sc_e_case "symbolic link to a file" "$R_DIR" "$runs/link.txt" phase-15/link.txt
  ln -s ../../scholarchain-secrets/a.txt "$runs/rel-link.txt"
  _sc_e_case "relative symbolic link to a file" "$R_DIR" "$runs/rel-link.txt" phase-15/rel-link.txt
  ln -s "$d/scholarchain-secrets" "$runs/linkdir"
  _sc_e_case "through a symbolic link to the directory" "$R_DIR" "$runs/linkdir/a.txt" phase-15/linkdir/a.txt
  mkdir -p "$d/scholarchain-secrets-notes"
  printf 'x\n' >"$d/scholarchain-secrets-notes/a.txt"
  _sc_e_case "a sibling directory is not the secrets directory" "" "$d/scholarchain-secrets-notes/a.txt" a.txt
  # The secrets directory is itself a symbolic link.
  mkdir -p "$d/second/vault"
  printf 'x\n' >"$d/second/vault/a.txt"
  ln -s "$d/second/vault" "$d/second/scholarchain-secrets"
  _SC_E_HOME="$d/second"
  _sc_e_case "the target of a linked secrets directory" "$R_DIR" "$d/second/vault/a.txt" a.txt
  _SC_E_HOME="$d"

  # The wiring: ev_screen (evidence-files.sh) screens a candidate before it counts or searches its
  # bytes, and collect-evidence.sh calls it before the secret patterns.
  screen_line="$(awk '/sc_evidence_secret_reason "\$f" "\$name_path"/ { print NR; exit }' "$SCRIPT_DIR/lib/evidence-files.sh")"
  read_line="$(awk '/<"\$f"/ { print NR; exit }' "$SCRIPT_DIR/lib/evidence-files.sh")"
  _sc_e_eq "ev_screen screens before it reads" true "$( [[ -n "$screen_line" && -n "$read_line" ]] && (( screen_line < read_line )) && printf true )"
  screen_line="$(awk '/ev_screen "\$f" "\$name_path" "\$gz"/ { print NR; exit }' "$SCRIPT_DIR/collect-evidence.sh")"
  read_line="$(awk '/grep -E -q -e "\$pre"/ { print NR; exit }' "$SCRIPT_DIR/collect-evidence.sh")"
  _sc_e_eq "collect-evidence.sh calls ev_screen before the patterns" true "$( [[ -n "$screen_line" && -n "$read_line" ]] && (( screen_line < read_line )) && printf true )"
  _sc_e_eq "collect-evidence.sh lists the raw files" 1 "$(grep -c '^  ev_list_raw$' "$SCRIPT_DIR/collect-evidence.sh")"
  _sc_e_raw

  sc_result "evidence-screen cases passed=$_SC_E_PASS failed=$_SC_E_FAIL bash=$BASH_VERSION"
  [[ "$_SC_E_FAIL" -eq 0 ]]
}
