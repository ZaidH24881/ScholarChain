#!/usr/bin/env bash
# Validation test for datasets/dataset-manifest.yaml and validate-manifest.sh.
# Owner: dataset-engineer. No network access. Writes only to a fresh mktemp directory
# under the system temporary directory, which it removes on exit.
#
# 1. The committed manifest and samples must validate.
# 2. Each mutation below, applied to a temporary copy, must make validation fail:
#      - one byte of a sample changed (SHA-256 mismatch)
#      - a required field removed from a dataset entry
#      - a literal bucket name in a raw prefix
#      - an unrecorded file added under datasets/samples
#      - a required dataset with no samples
#      - an "unknown" value without a reason
#      - a sample link whose value is absent from the listed file
#      - a deliberately invalid ORCID marked as valid
#      - an email address in a sample (ruling 8)
#      - an abstract in a Crossref sample, and a non-null OpenAlex
#        abstract_inverted_index in a sample (ruling 6)
#      - an excluded dataset with a manifest entry, or with a fetch script (ruling 7)
#      - Crossref downgraded to optional (rulings 3 to 5)
#      - an OpenAlex full download command or snapshot bucket URL (ruling 3)
#      - a Crossref bulk download command (ruling 4)
#      - a real-looking secret ARN, or an API key value field (ruling 3)
#      - a wrong abstract policy record (ruling 6)
#      - an ORCID email-verified flag missing from ingestion_drops (rulings-04, 3)
#      - ORCID institution location (common:address) added to ingestion_drops
#        (rulings-04, 2)
#      - a deferred item without its ruling reference (rulings-04, 4 and 5)
#      - a non-HTTPS licence additional_terms_urls entry (rulings-07, 1)
# 2b. Fetch-script safety (rulings-07, 1: minors 7 and 8), offline, with a stub curl
#     first on PATH that records every call and fails:
#      - control: the stub intercepts a bounded fetch-dblp.sh run, at --max-time 60
#      - each of fetch-dblp, fetch-orcid, fetch-openalex, fetch-crossref with --full
#        and no --i-have-human-approval exits 3, calls curl zero times, and creates
#        no output directory
#      - SC_CURL_MAX_TIME of 61, 7200, abc, or 0 is refused (exit 2) with no curl call
#      - SC_CURL_MAX_TIME of 30 is accepted and passed to curl as --max-time 30
#      - no script sets SC_CURL_MAX_TIME to an inline number
#      - fetch-openalex refuses every author ID that is not "A" followed by ASCII
#        digits (exit 2, no curl call), and accepts a well-formed one (B02-6)
#      - fetch-crossref gives distinct file names to DOIs that collided before
#        ("/", ":", "_", case, "%2F" versus "%2f"), keeps glob characters literal,
#        sends each DOI as one percent-encoded URL path segment with --globoff, and
#        refuses an over-long DOI before any network call (B02b-3)
# 3. Every script under datasets/scripts passes bash -n.
# 4. No script under datasets/scripts invokes the AWS CLI or uploads to S3.
#
# Usage:
#   test-validate-manifest.sh
# Exit status: 0 when every case behaves as expected, 1 otherwise.

set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
ROOT="$(cd "$HERE/../.." && pwd -P)"
VALIDATOR="$HERE/validate-manifest.sh"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/scholarchain-manifest-test.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT

pass=0
fail=0
ok() { pass=$((pass + 1)); printf 'PASS %s\n' "$1"; }
ko() { fail=$((fail + 1)); printf 'FAIL %s\n' "$1"; }

fresh_copy() {
  rm -rf "$WORK/repo"
  mkdir -p "$WORK/repo"
  cp -R "$ROOT/datasets" "$WORK/repo/datasets"
}

expect_valid() {
  local name="$1"
  if out="$(bash "$VALIDATOR" --root "$WORK/repo" 2>&1)"; then
    ok "$name"
  else
    ko "$name"
    printf '%s\n' "$out"
  fi
}

expect_invalid() {
  local name="$1" pattern="$2"
  if out="$(bash "$VALIDATOR" --root "$WORK/repo" 2>&1)"; then
    ko "$name (validator accepted a broken manifest)"
  elif printf '%s\n' "$out" | grep -q -- "$pattern"; then
    ok "$name"
  else
    ko "$name (failed for an unexpected reason)"
    printf '%s\n' "$out"
  fi
}

# Edit the copied manifest with an inline Python transformation of its text.
mutate_manifest() {
  python3 -I -c "$1" "$WORK/repo/datasets/dataset-manifest.yaml"
}

# 1. Baseline.
fresh_copy
expect_valid "committed manifest and samples validate"

# 2. Mutations.
fresh_copy
printf 'x' >> "$WORK/repo/datasets/samples/crossref/works.jsonl"
expect_invalid "changed sample byte is detected" "sha256 mismatch"

fresh_copy
mutate_manifest '
import re, sys
p = sys.argv[1]; t = open(p).read()
t2 = re.sub(r"(?m)^    incremental_update_strategy:.*\n(?:      .*\n)*", "", t, count=1)
assert t2 != t; open(p, "w").write(t2)'
expect_invalid "missing required field is detected" "incremental_update_strategy is missing"

fresh_copy
mutate_manifest '
import sys
p = sys.argv[1]; t = open(p).read()
t2 = t.replace("s3://${SCHOLARCHAIN_RAW_BUCKET}/dblp/", "s3://scholarchain-raw/dblp/", 1)
assert t2 != t; open(p, "w").write(t2)'
expect_invalid "literal bucket in raw prefix is detected" "raw_prefix must start with"

fresh_copy
printf 'stray\n' > "$WORK/repo/datasets/samples/orcid/stray.txt"
expect_invalid "unrecorded sample file is detected" "unrecorded file under datasets/samples"

fresh_copy
mutate_manifest '
import re, sys
p = sys.argv[1]; t = open(p).read()
start = t.index("  orcid:\n"); s = t.index("    samples:\n", start); e = t.index("    owner:", s)
open(p, "w").write(t[:s] + "    samples: []\n" + t[e:])'
expect_invalid "required dataset without samples is detected" "is required but has no samples"

fresh_copy
mutate_manifest '
import re, sys
p = sys.argv[1]; t = open(p).read()
t2, n = re.subn(r"(?m)^(      observed_reason:).*\n(?:        .*\n)*", "\\1 \"\"\n", t, count=1)
assert n == 1; open(p, "w").write(t2)'
expect_invalid "unknown value without reason is detected" "without observed_reason"

fresh_copy
mutate_manifest '
import sys
p = sys.argv[1]; t = open(p).read()
t2 = t.replace("value: \"10.1387/ausart.24927\"", "value: \"10.1387/ausart.99999\"", 1)
assert t2 != t; open(p, "w").write(t2)'
expect_invalid "broken sample link is detected" "not found in"

fresh_copy
mutate_manifest '
import sys
p = sys.argv[1]; t = open(p).read()
t2 = t.replace("expect_valid_checksum: false", "expect_valid_checksum: true", 1)
assert t2 != t; open(p, "w").write(t2)'
expect_invalid "invalid ORCID checksum is detected" "checksum validity is False"

# Ruling 8: an email address in a sample.
fresh_copy
printf '<!-- contact: someone@example.org -->\n' >> "$WORK/repo/datasets/samples/dblp/dblp-synthetic-types.xml"
expect_invalid "email address in a sample is detected" "email address in sample"

# Ruling 6: an abstract in a sample (top level, Crossref style).
fresh_copy
mutate_manifest '
import json, sys, os
p = os.path.join(os.path.dirname(sys.argv[1]), "samples", "crossref", "works.jsonl")
rows = [json.loads(l) for l in open(p, encoding="utf-8")]
rows[0]["abstract"] = "<jats:p>Injected abstract.</jats:p>"
open(p, "w", encoding="utf-8").write("".join(json.dumps(r, ensure_ascii=False) + "\n" for r in rows))'
expect_invalid "abstract in a Crossref sample is detected" "abstract in sample datasets/samples/crossref/works.jsonl line 1 at /abstract"

# Ruling 6: a non-null OpenAlex abstract_inverted_index in a sample.
fresh_copy
mutate_manifest '
import json, sys, os
p = os.path.join(os.path.dirname(sys.argv[1]), "samples", "openalex", "works.jsonl")
rows = [json.loads(l) for l in open(p, encoding="utf-8")]
rows[1]["abstract_inverted_index"] = {"Injected": [0]}
open(p, "w", encoding="utf-8").write("".join(json.dumps(r, ensure_ascii=False) + "\n" for r in rows))'
expect_invalid "abstract in an OpenAlex sample is detected" "line 2 at /abstract_inverted_index"

# Ruling 7: an excluded dataset reappears as an entry.
fresh_copy
mutate_manifest '
import re, sys
p = sys.argv[1]; t = open(p).read()
t2, n = re.subn(r"(?m)^(excluded_datasets:\n  - key: )\"[^\"]+\"", "\\1\"crossref\"", t, count=1)
assert n == 1; open(p, "w").write(t2)'
expect_invalid "excluded dataset with a manifest entry is detected" "datasets.crossref is excluded"

# Ruling 7: an excluded dataset's fetch script reappears (key read from the manifest).
fresh_copy
excluded_key="$(python3 -I -c '
import re, sys
m = re.search(r"(?m)^excluded_datasets:\n  - key: \"([^\"]+)\"", open(sys.argv[1]).read())
print(m.group(1))' "$WORK/repo/datasets/dataset-manifest.yaml")"
printf '#!/usr/bin/env bash\nset -euo pipefail\n' > "$WORK/repo/datasets/scripts/fetch-$(printf '%s' "$excluded_key" | tr '_' '-').sh"
expect_invalid "excluded dataset with a fetch script is detected" "excluded dataset $excluded_key still has a fetch script"

# Rulings 3 to 5: a required enrichment dataset downgraded to optional.
fresh_copy
mutate_manifest '
import sys
p = sys.argv[1]; t = open(p).read()
s = t.index("  crossref:\n")
t2 = t[:s] + t[s:].replace("    required: true", "    required: false", 1)
assert t2 != t; open(p, "w").write(t2)'
expect_invalid "optional Crossref is detected" "datasets.crossref must exist with required: true"

# Ruling 3: a full snapshot download command for OpenAlex.
fresh_copy
mutate_manifest '
import sys
p = sys.argv[1]; t = open(p).read()
s = t.index("  openalex:\n"); i = t.index("      full_command:", s); e = t.index("\n", i)
t2 = t[:i] + "      full_command: \"bash datasets/scripts/fetch-openalex.sh --full --i-have-human-approval --out DIR\"" + t[e:]
open(p, "w").write(t2)'
expect_invalid "OpenAlex full download command is detected" "datasets.openalex.retrieval.full_command must start with"

# Ruling 3: a snapshot bucket URL for OpenAlex.
fresh_copy
mutate_manifest '
import sys
p = sys.argv[1]; t = open(p).read()
t2 = t.replace("        - \"https://api.openalex.org/authors/{id}\"\n", "        - \"https://openalex.s3.amazonaws.com/data/jsonl/manifest.json\"\n", 1)
assert t2 != t; open(p, "w").write(t2)'
expect_invalid "OpenAlex snapshot download URL is detected" "non-API download URL"

# Ruling 4: a bulk download command for Crossref.
fresh_copy
mutate_manifest '
import sys
p = sys.argv[1]; t = open(p).read()
s = t.index("  crossref:\n"); i = t.index("      full_command:", s); e = t.index("\n", i)
t2 = t[:i] + "      full_command: \"Manual human procedure (BitTorrent or Requester Pays S3)\"" + t[e:]
open(p, "w").write(t2)'
expect_invalid "Crossref bulk download command is detected" "datasets.crossref.retrieval.full_command must start with"

# Ruling 3: a real-looking secret ARN or a key value in the manifest.
fresh_copy
mutate_manifest '
import sys
p = sys.argv[1]; t = open(p).read()
t2 = t.replace("arn:aws:secretsmanager:<region>:<account>:secret:<name>", "arn:aws:secretsmanager:us-east-2:123456789012:secret:openalex", 1)
assert t2 != t; open(p, "w").write(t2)'
expect_invalid "real secret ARN is detected" "secret_ref must be a documented placeholder"

fresh_copy
mutate_manifest '
import sys
p = sys.argv[1]; t = open(p).read()
t2 = t.replace("        local_env_var: \"OPENALEX_API_KEY\"\n", "        local_env_var: \"OPENALEX_API_KEY\"\n        value: \"CHANGE_ME\"\n", 1)
assert t2 != t; open(p, "w").write(t2)'
expect_invalid "API key value field is detected" "api_key.value must not exist"

# Ruling 6: the abstract policy record is missing.
fresh_copy
mutate_manifest '
import sys
p = sys.argv[1]; t = open(p).read()
t2 = t.replace("      policy: \"excluded at ingestion\"", "      policy: \"retained in the raw zone\"", 1)
assert t2 != t; open(p, "w").write(t2)'
expect_invalid "wrong Crossref abstract policy is detected" "datasets.crossref.abstracts.policy must be"

# rulings-04 ruling 3: an email-verified flag missing from the ORCID drop list.
fresh_copy
mutate_manifest '
import re, sys
p = sys.argv[1]; t = open(p).read()
t2, n = re.subn(r"(?m)^        - element: \"history:verified-primary-email\"\n(?:          .*\n)+", "", t, count=1)
assert n == 1; open(p, "w").write(t2)'
expect_invalid "missing ORCID verified-primary-email drop is detected" "ingestion_drops is missing history:verified-primary-email"

# rulings-04 ruling 2: institution location added to the ORCID drop list.
fresh_copy
mutate_manifest '
import sys
p = sys.argv[1]; t = open(p).read()
anchor = "      kept:\n"
add = ("        - element: \"common:address\"\n"
       "          namespace: \"http://www.orcid.org/ns/common\"\n"
       "          location: \"child of common:organization\"\n"
       "          reference: \"injected\"\n")
assert t.count(anchor) == 1; open(p, "w").write(t.replace(anchor, add + anchor))'
expect_invalid "dropping ORCID institution location is detected" "must not drop common:address"

# rulings-04 rulings 4 and 5: a deferred item without its ruling reference.
fresh_copy
mutate_manifest '
import re, sys
p = sys.argv[1]; t = open(p).read()
s = t.index("\ndeferred:\n")
t2, n = re.subn(r"(?m)^    reference: .*\n", "", t[s:], count=1)
assert n == 1; open(p, "w").write(t[:s] + t2)'
expect_invalid "deferred item without a reference is detected" "deferred\[0\].reference is missing"

# rulings-07 item 1: every licence citation URL, including additional_terms_urls, is HTTPS.
fresh_copy
mutate_manifest '
import sys
p = sys.argv[1]; t = open(p).read()
old = "      additional_terms_urls:\n        - \"https://help.openalex.org/access/pricing/\"\n"
new = "      additional_terms_urls:\n        - \"http://help.openalex.org/access/pricing/\"\n"
assert t.count(old) == 1; open(p, "w").write(t.replace(old, new))'
expect_invalid "non-HTTPS additional licence terms URL is detected" "datasets.openalex.license.additional_terms_urls must be an https:// URL"

# 2b. Fetch-script safety (rulings-07 item 1, minors 7 and 8). Offline: a stub curl
# placed first on PATH records every call and fails, so no request leaves the machine.
# TMPDIR and --out point into $WORK, so nothing is written into the repository.
STUB="$WORK/stub-bin"
CURL_LOG="$WORK/curl-calls.log"
mkdir -p "$STUB" "$WORK/tmp"
cat > "$STUB/curl" <<'STUBEOF'
#!/bin/sh
printf 'curl %s\n' "$*" >> "${SC_TEST_CURL_LOG:?}"
exit 97
STUBEOF
chmod +x "$STUB/curl"

# Usage: run_fetch SCRIPT [args...]. Sets rc and out. SC_TEST_MAX_TIME, when non-empty,
# is passed as SC_CURL_MAX_TIME; otherwise SC_CURL_MAX_TIME is unset.
SC_TEST_MAX_TIME=""
run_fetch() {
  local script="$1"
  shift
  : > "$CURL_LOG"
  local envset="-u SC_CURL_MAX_TIME"
  if [ -n "$SC_TEST_MAX_TIME" ]; then envset="SC_CURL_MAX_TIME=$SC_TEST_MAX_TIME"; fi
  # shellcheck disable=SC2086
  if out="$(env -u OPENALEX_API_KEY $envset PATH="$STUB:$PATH" TMPDIR="$WORK/tmp" \
      SC_TEST_CURL_LOG="$CURL_LOG" bash "$HERE/$script" "$@" 2>&1)"; then
    rc=0
  else
    rc=$?
  fi
}

# Usage: expect_full_refused SCRIPT. --full without --i-have-human-approval must exit 3,
# make no curl call, and create no output directory.
expect_full_refused() {
  local script="$1" outdir="$WORK/out-full-$1"
  run_fetch "$script" --full --out "$outdir"
  if [ "$rc" -ne 3 ]; then
    ko "$script --full without approval exits 3 (got $rc)"; printf '%s\n' "$out"
  elif [ -s "$CURL_LOG" ]; then
    ko "$script --full without approval makes no network call"; cat "$CURL_LOG"
  elif [ -e "$outdir" ]; then
    ko "$script --full without approval creates no output directory"
  else
    ok "$script --full without approval exits 3 before any network call"
  fi
}

# Control: the stub really intercepts curl (otherwise the cases below prove nothing),
# and the default bounded time limit is the 60 s ceiling.
run_fetch fetch-dblp.sh --out "$WORK/out-control"
if [ "$rc" -ne 0 ] && grep -q -F -- "--max-time 60 " "$CURL_LOG"; then
  ok "stub curl intercepts bounded fetch-dblp.sh with --max-time 60"
else
  ko "stub curl intercepts bounded fetch-dblp.sh with --max-time 60 (rc $rc)"
  printf '%s\n' "$out"; cat "$CURL_LOG" 2>/dev/null || true
fi

for s in fetch-dblp.sh fetch-orcid.sh fetch-openalex.sh fetch-crossref.sh; do
  expect_full_refused "$s"
done

# Minor 8: SC_CURL_MAX_TIME may only lower the 60 s ceiling.
# Usage: expect_max_time_refused VALUE LABEL
expect_max_time_refused() {
  SC_TEST_MAX_TIME="$1"
  run_fetch fetch-dblp.sh --out "$WORK/out-maxtime"
  SC_TEST_MAX_TIME=""
  if [ "$rc" -eq 2 ] && [ ! -s "$CURL_LOG" ] && printf '%s\n' "$out" | grep -q "SC_CURL_MAX_TIME"; then
    ok "SC_CURL_MAX_TIME $2 is refused before any network call"
  else
    ko "SC_CURL_MAX_TIME $2 is refused before any network call (rc $rc)"
    printf '%s\n' "$out"; cat "$CURL_LOG" 2>/dev/null || true
  fi
}
expect_max_time_refused 61 "above the ceiling (61)"
expect_max_time_refused 7200 "at the old full-mode value (7200)"
expect_max_time_refused abc "non-integer (abc)"
expect_max_time_refused 0 "zero (no limit in curl)"

SC_TEST_MAX_TIME=30
run_fetch fetch-dblp.sh --out "$WORK/out-lower"
SC_TEST_MAX_TIME=""
if grep -q -F -- "--max-time 30 " "$CURL_LOG"; then
  ok "SC_CURL_MAX_TIME 30 (lower than the ceiling) is accepted and used"
else
  ko "SC_CURL_MAX_TIME 30 (lower than the ceiling) is accepted and used (rc $rc)"
  printf '%s\n' "$out"; cat "$CURL_LOG" 2>/dev/null || true
fi

# B02-6: fetch-openalex.sh accepts only "A" followed by digits as an author ID, and
# refuses anything else (exit 2) before any network call. The check runs before the
# API-key check, so OPENALEX_API_KEY stays unset here.
for bad in "A" "A12x" "A1/2" "A1/../x" "A.." "../A1" "a123" "A1%2F" "A١٢" "A1*"; do
  run_fetch fetch-openalex.sh --out "$WORK/out-oa" --author "$bad"
  if [ "$rc" -eq 2 ] && [ ! -s "$CURL_LOG" ] \
      && printf '%s\n' "$out" | grep -q "author ID must be A followed by digits only"; then
    ok "fetch-openalex refuses author ID '$bad' before any network call"
  else
    ko "fetch-openalex refuses author ID '$bad' before any network call (rc $rc)"
    printf '%s\n' "$out"; cat "$CURL_LOG" 2>/dev/null || true
  fi
done
run_fetch fetch-openalex.sh --out "$WORK/out-oa" --author "A5023888391"
if printf '%s\n' "$out" | grep -q "author ID must be"; then
  ko "fetch-openalex accepts a well-formed author ID A5023888391"; printf '%s\n' "$out"
else
  ok "fetch-openalex accepts a well-formed author ID A5023888391"
fi

# B02b-3: fetch-crossref.sh maps DOIs to file names injectively (also under case
# folding), never globs a DOI, percent-encodes it as one URL path segment, and passes
# --globoff. Each DOI runs alone (the stub curl fails, which stops the script after its
# first request); the curl log gives the -o target and the URL.
CR_OUT="$WORK/out-cr"
CR_CALLS="$WORK/crossref-calls.txt"
: > "$CR_CALLS"
# A file that an unquoted "10.1000/a*b" would glob to; the DOI must stay literal.
mkdir -p "$WORK/globcwd/10.1000"
: > "$WORK/globcwd/10.1000/axb"
for d in "10.1000/a_b" "10.1000/a/b" "10.1000/a:b" "10.1000/a_b_" "10.1000/A" "10.1000/a" \
    "10.1000/a*b" "10.1000/[1-2]" "10.1000/{x,y}" "10.1000/../../members" "10.1000/a%2Fb" \
    "10.1000/a%2fb" "10.1000/a b" "10.1000/é"; do
  if out="$(cd "$WORK/globcwd" && env -u OPENALEX_API_KEY -u SC_CURL_MAX_TIME PATH="$STUB:$PATH" \
      TMPDIR="$WORK/tmp" SC_TEST_CURL_LOG="$WORK/cr-one.log" \
      bash "$HERE/fetch-crossref.sh" --out "$CR_OUT" --doi "$d" 2>&1)"; then rc=0; else rc=$?; fi
  if [ -s "$WORK/cr-one.log" ]; then
    cat "$WORK/cr-one.log" >> "$CR_CALLS"
  else
    ko "fetch-crossref issues one request for DOI '$d' (rc $rc)"; printf '%s\n' "$out"
  fi
  rm -f "$WORK/cr-one.log"
done
if python3 -I -c '
import os, sys
out_dir, path = sys.argv[1], sys.argv[2]
works = os.path.join(out_dir, "works")
names, problems = [], []
lines = [l.rstrip("\n") for l in open(path, encoding="utf-8", errors="surrogateescape") if l.strip()]
if len(lines) != 14:
    problems.append("expected 14 curl calls, got %d" % len(lines))
for l in lines:
    t = l.split(" ")
    if "--globoff" not in t:
        problems.append("no --globoff: " + l)
    o, url = t[t.index("-o") + 1], t[-1]
    if os.path.dirname(os.path.realpath(o)) != os.path.realpath(works):
        problems.append("output outside works/: " + o)
    base = os.path.basename(o)
    if not base.startswith("doi-") or not base.endswith(".json.download.partial"):
        problems.append("unexpected file name: " + base)
    names.append(base.lower())
    prefix = "https://api.crossref.org/works/"
    seg = url[len(prefix):] if url.startswith(prefix) else None
    if seg is None or not seg.startswith("10.1000%2F"):
        problems.append("URL not one encoded segment: " + url)
    elif any(c in seg for c in "/*[]{} :"):
        problems.append("unencoded character in URL segment: " + url)
if len(set(names)) != len(names):
    problems.append("file name collision (case-folded): %s" % sorted(names))
for p in problems:
    print(p)
sys.exit(1 if problems else 0)
' "$CR_OUT" "$CR_CALLS"; then
  ok "fetch-crossref file names are distinct, URLs are encoded single segments, --globoff is set"
else
  ko "fetch-crossref file names are distinct, URLs are encoded single segments, --globoff is set"
fi

long_doi="10.1000/$(printf 'x%.0s' $(seq 1 300))"
run_fetch fetch-crossref.sh --out "$WORK/out-cr-long" --doi "$long_doi"
if [ "$rc" -eq 2 ] && [ ! -s "$CURL_LOG" ]; then
  ok "fetch-crossref refuses an over-long DOI before any network call"
else
  ko "fetch-crossref refuses an over-long DOI before any network call (rc $rc)"
  printf '%s\n' "$out"; cat "$CURL_LOG" 2>/dev/null || true
fi

# Minor 8: full-mode time limits are named constants, never inline overrides.
if grep -n -E '^[^#]*SC_CURL_MAX_TIME=[0-9]' "$HERE"/*.sh "$HERE"/lib/*.sh; then
  ko "no inline numeric SC_CURL_MAX_TIME override in dataset scripts"
else
  ok "no inline numeric SC_CURL_MAX_TIME override in dataset scripts"
fi

# 3. Script syntax.
for s in "$HERE"/*.sh "$HERE"/lib/*.sh; do
  if bash -n "$s"; then ok "bash -n $(basename "$s")"; else ko "bash -n $(basename "$s")"; fi
done

# 4. No AWS CLI calls or S3 uploads in dataset scripts (comments excluded).
if grep -n -E '^[^#]*\baws[[:space:]]+(s3|s3api)\b' "$HERE"/*.sh "$HERE"/lib/*.sh; then
  ko "dataset scripts contain AWS CLI calls"
else
  ok "dataset scripts contain no AWS CLI calls"
fi

printf '\n%d passed, %d failed\n' "$pass" "$fail"
[ "$fail" -eq 0 ]
