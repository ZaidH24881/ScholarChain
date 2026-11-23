#!/usr/bin/env bash
# scripts/archive-evidence.sh: optionally export selected CloudWatch metrics, and upload a
# collected evidence directory to the approved reports prefix (P13-R8 (b)).
#
# Owner (author): infra-engineer. Executor: the human only, outside Claude Code (script-authority
# table: none; Phase 12 rulings-04 item 3): CloudWatch metric reads are paid and the upload writes
# to S3. It refuses to run when CLAUDECODE is set, in every mode including --dry-run and --help
# (exit 4). deploy-engineer prepares the exact command and verifies the archive.
#
# Input: a directory written by scripts/collect-evidence.sh, evidence/<utc>-<sha12>/, with its
# SHA256SUMS. Step verify-sums recomputes every listed sha256 and refuses (exit 4) a missing,
# changed, or unlisted file, before anything else. The collected directory is never modified.
# Layout: collect-evidence.sh maps every source path segment named target to _target in the
# destination (so .gitignore never hides evidence and a clean clone has every listed file;
# P13-1-B08-1); index.json lists source and destination per file. This script only walks the
# directory and SHA256SUMS, so it needs no knowledge of the mapping.
#
# Terraform outputs: --terraform-outputs target/deploy/<env>-terraform-outputs.json, the
# non-sensitive outputs written by deploy.sh and rollback.sh after every successful apply
# (P13-1-B08-4).
#
# Metric export (--export-metrics --from <utc> --to <utc>; window at most 14 days): the metrics of
# the alarms (Terraform output alarm_names: aws cloudwatch describe-alarms) and of the dashboard
# (output dashboard_name: aws cloudwatch get-dashboard; explicit metric rows only, rows that use
# the "." shorthand or expressions are skipped with a WARN), at most 100 metrics, period 300 s,
# through aws cloudwatch get-metric-data (at most 20 pages). All three calls are read-only, timed
# (120 s), and retried (at most 4 attempts). The export goes into the NEW sibling directory
# evidence/<name>-cloudwatch/ (an existing one is refused) with queries.json, source.json,
# metric-data-<n>.json, and its own SHA256SUMS.
#
# Upload target: s3://<reports bucket>/reports/evidence/<name>/ and, with an export,
# s3://<reports bucket>/reports/evidence/<name>-cloudwatch/. The bucket is the Terraform output
# bucket_names.reports (module data-lake, area "reports"); the prefix reports/ is local.prefixes
# .reports, the same prefix the query-task role writes (module identity: oversized_object_prefix =
# reports/, resource <reports bucket>/reports/*). Note: the dev reports bucket expires objects
# after report_object_expiry_days (30 in dev.tfvars); the committed evidence/ directory is the
# durable copy.
#
# Idempotent upload: for each file, head-object (read, retried). Same ETag as the local MD5 (a
# single-part put to an SSE-S3 bucket, P12-R4 a) = already uploaded, skipped. A different ETag =
# an overwrite with different bytes, refused (exit 4). Absent = put-object --if-none-match '*'
# (a conditional put: never overwrites), --expected-bucket-owner <account>. A failed put is
# retried at most 4 times with backoff; before each retry head-object is checked again (an object
# with the same ETag is success). Then list-objects-v2 of each prefix must show every file with
# its ETag.
#
# Steps (markers STEP <name> START | OK | FAIL <reason> | DRY-RUN <action>):
#   guard, args, tools, verify-sums, outputs, region, credentials, account, export-metrics,
#   upload, verify-upload.
# --dry-run: verify-sums and every local check run; every AWS call is printed as DRY-RUN; no
# directory is created. Exit 0, or 4 on a refusal.
#
# Exit codes: 0 OK; 1 failure; 2 usage; 3 missing prerequisite; 4 refused (CLAUDECODE, checksum
# mismatch, existing export directory, overwrite with different bytes, account or Region).
# Environment variables (names only): SC_AWS_PROFILE (profile mode, human ruling C1: a
# credential_process profile name, ^[A-Za-z0-9_.-]{1,64}$; AWS_PROFILE is exported and any
# exported AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN, and
# AWS_CREDENTIAL_EXPIRATION are cleared for the run), or, without it (env mode),
# AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN (--execute). Temporary credentials
# only in both modes (AKIA refused, exit 4; a missing session token in profile mode exits 4; a
# malformed SC_AWS_PROFILE exits 2); the log prints "[archive-evidence] credential mode: profile
# (<name>)" or "[archive-evidence] credential mode: env".

set -Eeuo pipefail
IFS=$'\n\t'

if [[ -n "${CLAUDECODE+x}" ]]; then
  printf 'STEP guard START\n'
  printf 'STEP guard FAIL CLAUDECODE is set: archive-evidence.sh is human-only and refuses agent-invoked runs in every mode, including --dry-run and --help; the human runs it outside Claude Code\n' >&2
  exit 4
fi

SC_SCRIPT=archive-evidence
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck source-path=SCRIPTDIR source=lib/common.sh
source "$SCRIPT_DIR/lib/common.sh"

readonly NAME_RE='^[0-9]{8}T[0-9]{6}Z-[0-9a-f]{12}$'
readonly UTC_RE='^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$'
readonly MAX_METRICS=100
readonly MAX_PAGES=20
readonly MAX_WINDOW_SECONDS=1209600
readonly METRIC_PERIOD=300
readonly REPORTS_PREFIX=reports/evidence

usage() {
  cat <<'EOF'
Usage: scripts/archive-evidence.sh --env <name> --evidence-dir evidence/<name>
                                   --terraform-outputs <file>
                                   [--export-metrics --from <utc> --to <utc>]
                                   (--dry-run | --execute)

Required:
  --env <name>                 approved environment (dev)
  --evidence-dir <dir>         evidence/<utc>-<sha12> from scripts/collect-evidence.sh
  --terraform-outputs <file>   target/deploy/<env>-terraform-outputs.json (non-sensitive outputs
                               written by deploy.sh and rollback.sh: reports bucket, account,
                               alarm and dashboard names)
  --dry-run | --execute        exactly one

Options:
  --export-metrics             also export the alarm and dashboard metrics (get-metric-data)
  --from <utc> --to <utc>      the export window, YYYY-MM-DDTHH:MM:SSZ, at most 14 days
  -h, --help                   this help

Human-run only: refuses to run when CLAUDECODE is set (every mode).
Credentials: SC_AWS_PROFILE=<profile> (profile mode: a credential_process profile; exported keys
are cleared for the run) or exported temporary credentials (env mode). Temporary credentials only,
AKIA refused. Log line: credential mode: profile (<name>) | env.
Exit codes: 0 OK, 1 failure, 2 usage, 3 missing prerequisite, 4 refused.
EOF
}

ENV_NAME=""
EVIDENCE_DIR=""
OUTPUTS_ARG=""
EXPORT=false
FROM=""
TO=""
MODE=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)               [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_NAME="$2"; shift 2 ;;
    --evidence-dir)      [[ $# -ge 2 ]] || { usage >&2; exit 2; }; EVIDENCE_DIR="$2"; shift 2 ;;
    --terraform-outputs) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; OUTPUTS_ARG="$2"; shift 2 ;;
    --export-metrics)    EXPORT=true; shift ;;
    --from)              [[ $# -ge 2 ]] || { usage >&2; exit 2; }; FROM="$2"; shift 2 ;;
    --to)                [[ $# -ge 2 ]] || { usage >&2; exit 2; }; TO="$2"; shift 2 ;;
    --dry-run)           if [[ -n "$MODE" ]]; then usage >&2; exit 2; fi; MODE=dry-run; shift ;;
    --execute)           if [[ -n "$MODE" ]]; then usage >&2; exit 2; fi; MODE=execute; shift ;;
    -h|--help)           usage; exit 0 ;;
    *)                   usage >&2; printf 'STEP args FAIL unknown argument: %s\n' "$1" >&2; exit 2 ;;
  esac
done

sc_init
if [[ "$MODE" == dry-run ]]; then SC_DRY_RUN=true; fi

# utc_epoch <YYYY-MM-DDTHH:MM:SSZ>: seconds (BSD date on macOS, GNU date elsewhere).
utc_epoch() {
  date -u -j -f '%Y-%m-%dT%H:%M:%SZ' "$1" +%s 2>/dev/null || date -u -d "$1" +%s
}

# md5_of <file>: the hex MD5 (the ETag of a single-part SSE-S3 object).
md5_of() {
  if command -v md5 >/dev/null 2>&1; then md5 -q -- "$1"; else md5sum -- "$1" | awk '{ print $1 }'; fi
}

sc_step args
sc_check_env "$ENV_NAME"
if [[ -z "$MODE" ]]; then usage >&2; sc_fail "exactly one of --dry-run and --execute is required" 2; fi
if [[ -z "$EVIDENCE_DIR" || -z "$OUTPUTS_ARG" ]]; then
  usage >&2
  sc_fail "--evidence-dir and --terraform-outputs are required" 2
fi
EVIDENCE_DIR="${EVIDENCE_DIR%/}"
NAME="${EVIDENCE_DIR##*/}"
if [[ "$EVIDENCE_DIR" != "evidence/$NAME" || ! "$NAME" =~ $NAME_RE ]]; then
  sc_fail "--evidence-dir must be evidence/<YYYYmmddTHHMMSSZ>-<sha12> (from scripts/collect-evidence.sh)" 2
fi
if [[ ! -d "$EVIDENCE_DIR" || -L "$EVIDENCE_DIR" ]]; then
  sc_fail "$EVIDENCE_DIR is not a directory" 2
fi
CW_DIR="evidence/${NAME}-cloudwatch"
if [[ "$EXPORT" == true ]]; then
  if [[ ! "$FROM" =~ $UTC_RE || ! "$TO" =~ $UTC_RE ]]; then
    sc_fail "--export-metrics needs --from and --to as YYYY-MM-DDTHH:MM:SSZ" 2
  fi
  FROM_S="$(utc_epoch "$FROM")"
  TO_S="$(utc_epoch "$TO")"
  if (( TO_S <= FROM_S || TO_S - FROM_S > MAX_WINDOW_SECONDS )); then
    sc_fail "the export window must be positive and at most 14 days" 2
  fi
  if [[ -e "$CW_DIR" ]]; then
    sc_fail "$CW_DIR already exists; an export directory is never overwritten" 4
  fi
elif [[ -n "$FROM$TO" ]]; then
  sc_fail "--from and --to need --export-metrics" 2
fi
sc_log "mode=$MODE evidence=$EVIDENCE_DIR export=$EXPORT${FROM:+ from=$FROM to=$TO}"

sc_step tools
sc_require_tools jq awk find
if [[ "$MODE" == execute ]]; then sc_require_tools aws; fi

# verify_sums <dir>: every SHA256SUMS line matches, and every file is listed.
verify_sums() {
  local dir="$1" line h p n=0 listed actual
  if [[ ! -f "$dir/SHA256SUMS" ]]; then sc_fail "$dir/SHA256SUMS is missing" 4; fi
  listed="$(sc_tmpfile listed)"
  : >"$listed"
  while IFS= read -r line || [[ -n "$line" ]]; do
    if [[ -z "$line" ]]; then continue; fi
    if [[ ! "$line" =~ ^([0-9a-f]{64})\ \ (.+)$ ]]; then sc_fail "malformed SHA256SUMS line in $dir: $line" 4; fi
    h="${BASH_REMATCH[1]}"
    p="${BASH_REMATCH[2]}"
    if [[ "$p" == /* || "$p" == *..* || "$p" == SHA256SUMS ]]; then sc_fail "unsafe path in $dir/SHA256SUMS: $p" 4; fi
    if [[ ! -f "$dir/$p" || -L "$dir/$p" ]]; then sc_fail "$dir/$p is listed in SHA256SUMS but missing" 4; fi
    if [[ "$(sc_sha256 "$dir/$p")" != "$h" ]]; then sc_fail "$dir/$p does not match its SHA256SUMS entry" 4; fi
    printf '%s\n' "$p" >>"$listed"
    n=$((n + 1))
  done <"$dir/SHA256SUMS"
  actual="$(cd "$dir" && find . -type f ! -name SHA256SUMS | sed 's#^\./##' | LC_ALL=C sort)"
  if [[ "$actual" != "$(LC_ALL=C sort "$listed")" ]]; then
    sc_fail "$dir holds files that SHA256SUMS does not list (or the reverse)" 4
  fi
  sc_log "$dir: $n file(s) match SHA256SUMS"
}

sc_step verify-sums
verify_sums "$EVIDENCE_DIR"

sc_step outputs
OUTPUTS="$(sc_tmpfile outputs)"
sc_outputs_file "$OUTPUTS_ARG" "$OUTPUTS"
if [[ "$(sc_out "$OUTPUTS" environment)" != "$ENV_NAME" ]]; then sc_fail "the Terraform outputs are for another environment" 4; fi
if [[ "$(sc_out "$OUTPUTS" region)" != "$SC_REGION" ]]; then sc_fail "the Terraform outputs are for another Region" 4; fi
ACCOUNT="$(sc_out "$OUTPUTS" account_id)"
BUCKET="$(sc_out "$OUTPUTS" bucket_names '.reports')"
DASHBOARD="$(jq -r '.dashboard_name.value // empty' "$OUTPUTS")"
ALARMS=()
while IFS= read -r a; do
  if [[ -n "$a" ]]; then ALARMS+=("$a"); fi
done < <(jq -r '(.alarm_names.value // []) | if type == "object" then [.[]] else . end | .[]' "$OUTPUTS")
sc_log "reports bucket=$BUCKET account=$ACCOUNT dashboard=${DASHBOARD:-none} alarms=${#ALARMS[@]}"

sc_step region
sc_guard_region

sc_step credentials
if [[ "$MODE" == dry-run ]]; then sc_guard_credentials dry-run; else sc_guard_credentials; fi

sc_step account
if [[ "$MODE" == dry-run ]]; then
  sc_dry_cmd aws sts get-caller-identity --region "$SC_REGION" --query Account --output text
else
  sc_expect_account "$ACCOUNT"
fi

sc_step export-metrics
if [[ "$EXPORT" != true ]]; then
  sc_log "no metric export (--export-metrics not given)"
elif [[ "$MODE" == dry-run ]]; then
  if [[ "${#ALARMS[@]}" -gt 0 ]]; then
    sc_dry_cmd aws cloudwatch describe-alarms --region "$SC_REGION" --alarm-names "${ALARMS[@]}" --output json
  fi
  if [[ -n "$DASHBOARD" ]]; then
    sc_dry_cmd aws cloudwatch get-dashboard --region "$SC_REGION" --dashboard-name "$DASHBOARD" --output json
  fi
  sc_dry_cmd aws cloudwatch get-metric-data --region "$SC_REGION" --start-time "$FROM" --end-time "$TO" --metric-data-queries "file://<queries.json: at most $MAX_METRICS metrics, period $METRIC_PERIOD>" --output json
  sc_dry_note "write $CW_DIR/ (queries.json, source.json, metric-data-<n>.json, SHA256SUMS); at most $MAX_PAGES pages"
else
  METRIC_ROWS="$(sc_tmpfile metric-rows)"
  : >"$METRIC_ROWS"
  if [[ "${#ALARMS[@]}" -gt 0 ]]; then
    ALARM_JSON=""
    sc_capture ALARM_JSON aws cloudwatch describe-alarms --region "$SC_REGION" --alarm-names "${ALARMS[@]}" --output json
    jq -c '.MetricAlarms[]? | select(.MetricName != null)
      | {namespace: .Namespace, metric: .MetricName, dimensions: (.Dimensions // []),
         stat: (.ExtendedStatistic // .Statistic // "Average"), source: ("alarm " + .AlarmName)}' <<<"$ALARM_JSON" >>"$METRIC_ROWS"
  fi
  if [[ -n "$DASHBOARD" ]]; then
    DASH_JSON=""
    sc_capture DASH_JSON aws cloudwatch get-dashboard --region "$SC_REGION" --dashboard-name "$DASHBOARD" --output json
    BODY="$(jq -r '.DashboardBody' <<<"$DASH_JSON")"
    SKIPPED="$(jq -r '[.widgets[]?.properties.metrics[]? | select((type != "array") or any(.[]; . == "." or . == "..") or ((.[0] | type) != "string"))] | length' <<<"$BODY")"
    if [[ "$SKIPPED" != 0 ]]; then sc_warn "$SKIPPED dashboard metric row(s) use shorthand or expressions and are skipped"; fi
    jq -c --arg d "$DASHBOARD" '.widgets[]?.properties as $p | $p.metrics[]?
      | select(type == "array" and ((.[0] | type) == "string") and (any(.[]; . == "." or . == "..") | not))
      | (map(select(type == "string"))) as $s
      | (map(select(type == "object")) | .[0] // {}) as $o
      | {namespace: $s[0], metric: $s[1],
         dimensions: [range(2; ($s | length) - 1; 2) as $i | {Name: $s[$i], Value: $s[$i + 1]}],
         stat: ($o.stat // $p.stat // "Average"), source: ("dashboard " + $d)}' <<<"$BODY" >>"$METRIC_ROWS"
  fi
  QUERIES="$(jq -s -c --argjson max "$MAX_METRICS" --argjson period "$METRIC_PERIOD" '
    unique_by([.namespace, .metric, .dimensions, .stat]) | .[:$max] | to_entries
    | map({Id: ("m" + (.key | tostring)), Label: (.value.source + " " + .value.namespace + "/" + .value.metric),
           MetricStat: {Metric: {Namespace: .value.namespace, MetricName: .value.metric, Dimensions: .value.dimensions},
                        Period: $period, Stat: .value.stat}, ReturnData: true})' "$METRIC_ROWS")"
  NQ="$(jq 'length' <<<"$QUERIES")"
  if [[ "$NQ" == 0 ]]; then sc_fail "no metric found in the alarms and the dashboard"; fi
  mkdir "$CW_DIR"
  printf '%s\n' "$QUERIES" | jq -S . >"$CW_DIR/queries.json"
  jq -n --arg from "$FROM" --arg to "$TO" --arg d "$DASHBOARD" --argjson n "$NQ" --arg evidence "$EVIDENCE_DIR" \
    '{source_evidence: $evidence, window: {from_utc: $from, to_utc: $to}, period_seconds: 300, dashboard: $d, metrics: $n}' \
    | jq --argjson alarms "$(jq -cn '$ARGS.positional' --args ${ALARMS[@]+"${ALARMS[@]}"})" '. + {alarms: $alarms}' >"$CW_DIR/source.json"
  TOKEN=""
  for ((page = 1; page <= MAX_PAGES; page++)); do
    PAGE_JSON=""
    if [[ -n "$TOKEN" ]]; then
      sc_capture PAGE_JSON aws cloudwatch get-metric-data --region "$SC_REGION" --start-time "$FROM" --end-time "$TO" \
        --metric-data-queries "file://$CW_DIR/queries.json" --next-token "$TOKEN" --output json
    else
      sc_capture PAGE_JSON aws cloudwatch get-metric-data --region "$SC_REGION" --start-time "$FROM" --end-time "$TO" \
        --metric-data-queries "file://$CW_DIR/queries.json" --output json
    fi
    printf '%s\n' "$PAGE_JSON" | jq -S . >"$CW_DIR/metric-data-$page.json"
    TOKEN="$(jq -r '.NextToken // empty' <<<"$PAGE_JSON")"
    if [[ -z "$TOKEN" ]]; then break; fi
    if (( page == MAX_PAGES )); then sc_warn "more than $MAX_PAGES pages of metric data; the rest is not exported"; fi
  done
  : >"$CW_DIR/SHA256SUMS.tmp"
  while IFS= read -r rel; do
    printf '%s  %s\n' "$(sc_sha256 "$CW_DIR/$rel")" "$rel" >>"$CW_DIR/SHA256SUMS.tmp"
  done < <(cd "$CW_DIR" && find . -type f ! -name 'SHA256SUMS*' | sed 's#^\./##' | LC_ALL=C sort)
  mv -- "$CW_DIR/SHA256SUMS.tmp" "$CW_DIR/SHA256SUMS"
  verify_sums "$CW_DIR"
  sc_result "metric export $CW_DIR: $NQ metric(s), window $FROM .. $TO"
fi

# upload_dir <local dir> <key prefix>: idempotent, conditional puts.
upload_dir() {
  local dir="$1" prefix="$2" rel key md5 out err etag rc n attempt delay uploaded=0 skipped=0
  while IFS= read -r rel; do
    key="$prefix/$rel"
    md5="$(md5_of "$dir/$rel")"
    if [[ "$MODE" == dry-run ]]; then
      sc_dry_cmd aws s3api head-object --region "$SC_REGION" --bucket "$BUCKET" --key "$key" --expected-bucket-owner "$ACCOUNT" --query ETag --output text
      sc_dry_cmd aws s3api put-object --region "$SC_REGION" --bucket "$BUCKET" --key "$key" --body "$dir/$rel" --if-none-match '*' --expected-bucket-owner "$ACCOUNT" --query ETag --output text
      continue
    fi
    attempt=1
    delay=2
    while :; do
      out=""
      err=""
      if sc_try out err aws s3api head-object --region "$SC_REGION" --bucket "$BUCKET" --key "$key" \
        --expected-bucket-owner "$ACCOUNT" --query ETag --output text; then
        etag="${out//\"/}"
        if [[ "$etag" == "$md5" ]]; then
          if (( attempt == 1 )); then skipped=$((skipped + 1)); sc_log "s3://$BUCKET/$key exists with the same bytes; skipped"; else uploaded=$((uploaded + 1)); fi
          break
        fi
        sc_fail "s3://$BUCKET/$key exists with different bytes (ETag $etag, local MD5 $md5); an overwrite is refused" 4
      elif [[ "$err" != *"Not Found"* && "$err" != *NoSuchKey* && "$err" != *"(404)"* ]]; then
        printf 'EVIDENCE %s\n' "$err" >&2
        sc_fail "head-object failed for s3://$BUCKET/$key"
      fi
      sc_cmd_line aws s3api put-object --region "$SC_REGION" --bucket "$BUCKET" --key "$key" --body "$dir/$rel" --if-none-match '*' --expected-bucket-owner "$ACCOUNT"
      n="$(sc_tmpfile put-out)"
      if sc_timed aws s3api put-object --region "$SC_REGION" --bucket "$BUCKET" --key "$key" --body "$dir/$rel" \
        --if-none-match '*' --expected-bucket-owner "$ACCOUNT" --query ETag --output text >"$n" 2>&1; then rc=0; else rc=$?; fi
      if [[ "$rc" -eq 0 ]]; then
        uploaded=$((uploaded + 1))
        sc_log "uploaded s3://$BUCKET/$key ETag $(tr -d '"' <"$n")"
        break
      fi
      if (( attempt >= SC_RETRY_MAX )); then
        cat -- "$n" >&2
        sc_fail "put-object failed $attempt time(s) for s3://$BUCKET/$key (exit $rc)"
      fi
      attempt=$((attempt + 1))
      # stderr, like every RETRY line (common.sh header; P13-2-8).
      printf 'RETRY %s/%s %s put-object %s exit %s\n' "$attempt" "$SC_RETRY_MAX" "$(sc_current_step)" "$key" "$rc" >&2
      sleep "$delay"
      delay=$((delay * 2))
    done
  done < <(cd "$dir" && find . -type f | sed 's#^\./##' | LC_ALL=C sort)
  if [[ "$MODE" != dry-run ]]; then
    sc_result "s3://$BUCKET/$prefix/: uploaded=$uploaded skipped=$skipped"
  fi
}

# verify_dir <local dir> <key prefix>: the listing shows every local file with its MD5 ETag.
verify_dir() {
  local dir="$1" prefix="$2" listing rel md5 etag bad=0 n=0
  if [[ "$MODE" == dry-run ]]; then
    sc_dry_cmd aws s3api list-objects-v2 --region "$SC_REGION" --bucket "$BUCKET" --prefix "$prefix/" --expected-bucket-owner "$ACCOUNT" --query 'Contents[].[Key,ETag]' --output json
    return 0
  fi
  sc_capture listing aws s3api list-objects-v2 --region "$SC_REGION" --bucket "$BUCKET" --prefix "$prefix/" \
    --expected-bucket-owner "$ACCOUNT" --query 'Contents[].[Key,ETag]' --output json
  while IFS= read -r rel; do
    n=$((n + 1))
    md5="$(md5_of "$dir/$rel")"
    etag="$(jq -r --arg k "$prefix/$rel" '(. // [])[] | select(.[0] == $k) | .[1] | gsub("\""; "")' <<<"$listing")"
    if [[ "$etag" != "$md5" ]]; then
      printf 'EVIDENCE missing or different: s3://%s/%s/%s\n' "$BUCKET" "$prefix" "$rel" >&2
      bad=$((bad + 1))
    fi
  done < <(cd "$dir" && find . -type f | sed 's#^\./##' | LC_ALL=C sort)
  if (( bad > 0 )); then sc_fail "$bad object(s) under s3://$BUCKET/$prefix/ are missing or differ"; fi
  sc_result "verified s3://$BUCKET/$prefix/: $n object(s) match"
}

sc_step upload
upload_dir "$EVIDENCE_DIR" "$REPORTS_PREFIX/$NAME"
if [[ "$EXPORT" == true ]]; then
  if [[ "$MODE" == dry-run ]]; then
    sc_dry_note "upload every file of $CW_DIR to s3://$BUCKET/$REPORTS_PREFIX/${NAME}-cloudwatch/ (head-object, then conditional put-object)"
  else
    upload_dir "$CW_DIR" "$REPORTS_PREFIX/${NAME}-cloudwatch"
  fi
fi

sc_step verify-upload
verify_dir "$EVIDENCE_DIR" "$REPORTS_PREFIX/$NAME"
if [[ "$EXPORT" == true ]]; then
  if [[ "$MODE" == dry-run ]]; then
    sc_dry_note "list and compare s3://$BUCKET/$REPORTS_PREFIX/${NAME}-cloudwatch/"
  else
    verify_dir "$CW_DIR" "$REPORTS_PREFIX/${NAME}-cloudwatch"
  fi
fi
sc_step_done
if [[ "$MODE" == dry-run ]]; then
  sc_result "dry run complete: $EVIDENCE_DIR matches SHA256SUMS; nothing was exported or uploaded"
else
  sc_result "archived $EVIDENCE_DIR to s3://$BUCKET/$REPORTS_PREFIX/$NAME/$(if [[ "$EXPORT" == true ]]; then printf ' and %s' "$CW_DIR"; fi)"
fi
