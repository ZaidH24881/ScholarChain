#!/usr/bin/env bash
# Turn a bounded dblp head range (.part file) into one well-formed XML document.
# Owner: dataset-engineer. Human-run only (dataset scripts are a human-run gate).
# Format and procedure: datasets/schemas/dblp-slice.md. Ruling: phase-05 rulings-05 item 3.
#
# Input is the first N bytes of the compressed dblp snapshot, as written by
# fetch-dblp.sh (dblp-YYYY-MM-DD.xml.gz.head-N.part), plus the dblp DTD. Each input
# must have a sibling <file>.sha256 whose first field is its SHA-256; a mismatch stops
# the script before any processing. The script makes no network call, never writes
# inside the repository, and never touches cloud state.
#
# Steps: verify checksums; decompress with gzip (the truncated end of the stream is
# expected and tolerated, every other gzip error fails); cut after the last complete
# top-level record; append a newline, </dblp>, and a newline; keep the XML declaration
# and the DOCTYPE, whose system identifier is set to the DTD file name; write the output
# and <output>.provenance; print record counts by type.
#
# Usage:
#   prepare-dblp-slice.sh --part FILE --dtd FILE --out FILE
#                         [--force] [--max-decompressed-bytes N]
#   --out must be outside the repository; an existing output or provenance file is
#   refused unless --force is given. N defaults to 268435456 (256 MiB), max 1 GiB.

set -euo pipefail
SC_SCRIPT_NAME="prepare-dblp-slice"
SC_SCRIPT_VERSION="1.0.0"
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

# Byte semantics for awk, head, and tail; the dump is ISO-8859-1.
export LC_ALL=C

# Top-level record elements, children of <dblp>, from the dblp DTD 2023-06-28
# (<!ELEMENT dblp (article|inproceedings|proceedings|book|incollection|
#  phdthesis|mastersthesis|www|person|data)*>). Sorted for deterministic output.
RECORD_TYPES="article book data incollection inproceedings mastersthesis person phdthesis proceedings www"
# Manifest-recorded SHA-256 of dblp-2023-06-28.dtd (datasets.dblp.integrity.dtd_checksums).
MANIFEST_DTD_SHA256="03ec35cb34a4227572a0e89da407b06b6e44a6cc23e19cabc3b49b702a5f897d"
# Bytes appended after the cut. Fixed, so the output is deterministic.
CLOSING_TEXT='\n</dblp>\n'
DEFAULT_MAX_DECOMPRESSED=268435456
CEILING_MAX_DECOMPRESSED=1073741824
MAX_DTD_BYTES=1048576

PART=""
DTD=""
OUT=""
FORCE="no"
MAX_DECOMPRESSED="$DEFAULT_MAX_DECOMPRESSED"

usage() { sed -n '2,22p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; }

while [ "$#" -gt 0 ]; do
  case "$1" in
    --part) PART="${2:?--part needs a file}"; shift 2 ;;
    --dtd) DTD="${2:?--dtd needs a file}"; shift 2 ;;
    --out) OUT="${2:?--out needs a file}"; shift 2 ;;
    --force) FORCE="yes"; shift ;;
    --max-decompressed-bytes) MAX_DECOMPRESSED="${2:?--max-decompressed-bytes needs a number}"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) sc_die "unknown argument: $1" 2 ;;
  esac
done

[ -n "$PART" ] || sc_die "--part is required" 2
[ -n "$DTD" ] || sc_die "--dtd is required" 2
[ -n "$OUT" ] || sc_die "--out is required" 2
sc_require_int_range "--max-decompressed-bytes" "$MAX_DECOMPRESSED" 1 "$CEILING_MAX_DECOMPRESSED"
sc_require_cmd gzip awk head tail mktemp date cp mv

# Physical path of an existing file.
phys_file() { printf '%s/%s\n' "$(cd "$(dirname "$1")" && pwd -P)" "$(basename "$1")"; }

# A safe file name: letters, digits, dot, underscore, hyphen.
check_name() {
  case "$2" in
    ''|*[!A-Za-z0-9._-]*) sc_die "$1 '$2' must contain only letters, digits, '.', '_', and '-'" 2 ;;
  esac
}

# Read the first field of FILE.sha256, lowercased, and require 64 hex digits.
recorded_sha256() {
  local side="$1.sha256" v
  [ -f "$side" ] || sc_die "checksum file not found: $side"
  v="$(awk '{ print tolower($1); exit }' "$side")"
  case "$v" in
    *[!0-9a-f]*|'') sc_die "checksum file $side does not start with a SHA-256 value" ;;
  esac
  [ "${#v}" -eq 64 ] || sc_die "checksum file $side does not start with a 64-digit SHA-256 value"
  printf '%s\n' "$v"
}

# --- Inputs -------------------------------------------------------------------------
[ -f "$PART" ] || sc_die "--part file not found: $PART" 2
[ -f "$DTD" ] || sc_die "--dtd file not found: $DTD" 2
PART_PHYS="$(phys_file "$PART")"
DTD_PHYS="$(phys_file "$DTD")"
PART_NAME="$(basename "$PART_PHYS")"
DTD_NAME="$(basename "$DTD_PHYS")"
check_name "DTD file name" "$DTD_NAME"

PART_BYTES="$(sc_file_size "$PART_PHYS")"
DTD_BYTES="$(sc_file_size "$DTD_PHYS")"
[ "$PART_BYTES" -le "$SC_BOUNDED_MAX_BYTES" ] \
  || sc_die "--part is $PART_BYTES bytes; this script handles bounded slices of at most $SC_BOUNDED_MAX_BYTES bytes"
[ "$PART_BYTES" -gt 0 ] || sc_die "--part is empty"
[ "$DTD_BYTES" -le "$MAX_DTD_BYTES" ] || sc_die "--dtd is $DTD_BYTES bytes; expected a DTD of at most $MAX_DTD_BYTES bytes"

# --- Output path checks (before any processing) -------------------------------------
OUT_PARENT="$(dirname "$OUT")"
[ -d "$OUT_PARENT" ] || sc_die "output directory does not exist: $OUT_PARENT (create it first)" 2
OUT_DIR="$(cd "$OUT_PARENT" && pwd -P)"
OUT_NAME="$(basename "$OUT")"
check_name "output file name" "$OUT_NAME"
OUT_PHYS="$OUT_DIR/$OUT_NAME"
PROV_PHYS="$OUT_PHYS.provenance"
ROOT="$(sc_repo_root)"
case "$OUT_DIR/" in
  "$ROOT"/*) sc_die "output $OUT_PHYS is inside the repository $ROOT; write it outside (for example next to the .part file)" 2 ;;
esac
for f in "$OUT_PHYS" "$PROV_PHYS"; do
  [ -L "$f" ] && sc_die "refusing to write through a symbolic link: $f" 2
  [ -d "$f" ] && sc_die "output path is a directory: $f" 2
  case "$f" in
    "$PART_PHYS"|"$PART_PHYS.sha256"|"$DTD_PHYS"|"$DTD_PHYS.sha256")
      sc_die "output path would overwrite an input: $f" 2 ;;
  esac
  if [ -e "$f" ] && [ "$FORCE" != "yes" ]; then
    sc_die "output exists: $f (pass --force to replace it; the result is byte-identical for the same inputs)" 4
  fi
done

# --- Checksum verification ----------------------------------------------------------
PART_SHA256="$(sc_sha256 "$PART_PHYS")"
PART_WANT="$(recorded_sha256 "$PART_PHYS")"
[ "$PART_SHA256" = "$PART_WANT" ] \
  || sc_die "sha256 mismatch for $PART_PHYS: recorded $PART_WANT, computed $PART_SHA256"
DTD_SHA256="$(sc_sha256 "$DTD_PHYS")"
DTD_WANT="$(recorded_sha256 "$DTD_PHYS")"
[ "$DTD_SHA256" = "$DTD_WANT" ] \
  || sc_die "sha256 mismatch for $DTD_PHYS: recorded $DTD_WANT, computed $DTD_SHA256"
if [ "$DTD_SHA256" != "$MANIFEST_DTD_SHA256" ]; then
  sc_log "WARNING: DTD sha256 $DTD_SHA256 is not the manifest-recorded $MANIFEST_DTD_SHA256 (dblp-2023-06-28.dtd)"
fi
sc_log "verified part $PART_NAME sha256=$PART_SHA256 bytes=$PART_BYTES"
sc_log "verified dtd  $DTD_NAME sha256=$DTD_SHA256 bytes=$DTD_BYTES"

# --- Work area (system temporary directory, removed on exit) ------------------------
WORK="$(mktemp -d "${TMPDIR:-/tmp}/scholarchain-dblp-slice.XXXXXX")"
OUT_TMP=""
PROV_TMP=""
cleanup() {
  rm -rf "$WORK"
  if [ -n "$OUT_TMP" ]; then rm -f "$OUT_TMP"; fi
  if [ -n "$PROV_TMP" ]; then rm -f "$PROV_TMP"; fi
}
trap cleanup EXIT
case "$(cd "$WORK" && pwd -P)/" in
  "$ROOT"/*) sc_die "temporary directory $WORK is inside the repository; set TMPDIR outside it" ;;
esac
RAW="$WORK/decompressed.xml"
GZ_ERR="$WORK/gzip.stderr"

# --- Decompression ------------------------------------------------------------------
# gzip reads the .part on standard input (no suffix rules apply). The output is capped
# at MAX_DECOMPRESSED bytes: head keeps one byte more, so a larger stream is detected and
# refused. Classification of the gzip result:
#   exit 0                                   -> complete stream (not truncated)
#   exit 1 and every stderr line contains
#   "unexpected end of file" or "truncated"  -> the expected truncated end; tolerated
#   anything else (other exit status, any
#   other message, e.g. "invalid compressed
#   data--format violated", "crc error")     -> failure, printed and not masked
set +e
gzip -dc < "$PART_PHYS" 2> "$GZ_ERR" | head -c "$((MAX_DECOMPRESSED + 1))" > "$RAW"
PIPE_STATUS=("${PIPESTATUS[@]}")
set -e
GZ_STATUS="${PIPE_STATUS[0]}"
HEAD_STATUS="${PIPE_STATUS[1]}"
[ "$HEAD_STATUS" -eq 0 ] || sc_die "head failed with status $HEAD_STATUS while capping the decompressed stream"
DECOMPRESSED_BYTES="$(sc_file_size "$RAW")"
if [ "$DECOMPRESSED_BYTES" -gt "$MAX_DECOMPRESSED" ]; then
  sc_die "decompressed stream exceeds --max-decompressed-bytes $MAX_DECOMPRESSED; refusing (raise the cap only for a bounded input you have checked)"
fi
if [ "$GZ_STATUS" -eq 0 ]; then
  GZIP_END="complete"
  sc_log "gzip stream is complete (not truncated)"
else
  unexpected="$(awk 'NF > 0 && tolower($0) !~ /unexpected end of file|truncated/ { n++ } END { print n + 0 }' "$GZ_ERR")"
  expected="$(awk 'tolower($0) ~ /unexpected end of file|truncated/ { n++ } END { print n + 0 }' "$GZ_ERR")"
  if [ "$GZ_STATUS" -eq 1 ] && [ "$unexpected" -eq 0 ] && [ "$expected" -ge 1 ]; then
    GZIP_END="truncated"
    sc_log "gzip reported the expected truncated end of the bounded stream"
  else
    sc_log "gzip exit status $GZ_STATUS; stderr follows:"
    cat "$GZ_ERR" >&2
    sc_die "gzip failed with an error other than the expected truncated end"
  fi
fi
[ "$DECOMPRESSED_BYTES" -gt 0 ] || sc_die "decompression produced no data"
sc_log "decompressed $DECOMPRESSED_BYTES bytes (cap $MAX_DECOMPRESSED)"

# --- Scan ---------------------------------------------------------------------------
# One streaming awk pass, one line in memory at a time. It checks the XML declaration,
# finds the DOCTYPE and the <dblp> start tag, and tracks top-level record start and end
# tags. Records must not nest, and every end tag must close the open record. The cut is
# the byte offset just after the last complete record end tag. Offsets count each line
# plus its newline; the cut is cross-checked below against the bytes themselves.
SCAN="$WORK/scan.txt"
awk -v types="$RECORD_TYPES" '
function fail(msg) { printf "scan error at line %d: %s\n", NR, msg > "/dev/stderr"; failed = 1; exit 5 }
BEGIN {
  nt = split(types, T, " ")
  alt = T[1]
  for (i = 2; i <= nt; i++) alt = alt "|" T[i]
  re = "</?(" alt ")"
  off = 0; cut = -1; depth = 0; cur = ""; closes = 0; lastname = ""
  root_end = -1; dt_start = -1; dt_len = 0; dt_sysid = ""; xmldecl = 0
  ptype = ""; pkey = ""; dt_marker = "<!DOCTYPE dblp SYSTEM \""
}
{
  if (NR == 1 && substr($0, 1, 5) == "<?xml") xmldecl = 1
  d = index($0, dt_marker)
  if (dt_start < 0 && d > 0) {
    if (root_end >= 0) fail("DOCTYPE after the dblp start tag")
    dt_start = off; dt_len = length($0)
    rest = substr($0, d + length(dt_marker))
    q = index(rest, "\"")
    if (q == 0) fail("DOCTYPE system identifier is not closed on its line")
    dt_sysid = substr(rest, 1, q - 1)
  }
  if (root_end < 0) {
    p = index($0, "<dblp")
    if (p > 0) {
      c = substr($0, p + 5, 1)
      if (c == ">" || c == " " || c == "\t") {
        if (dt_start < 0) fail("dblp start tag before any DOCTYPE")
        r = index(substr($0, p), ">")
        if (r == 0) fail("dblp start tag spans lines")
        root_end = off + p - 1 + r
      }
    }
  }
  line = $0; base = off
  while (match(line, re)) {
    s = RSTART; l = RLENGTH
    tag = substr(line, s, l); nx = substr(line, s + l, 1)
    abs_start = base + s - 1
    if (substr(tag, 2, 1) == "/") {
      if (nx == ">") {
        name = substr(tag, 3)
        if (root_end < 0 || abs_start < root_end) fail("record end tag before the dblp start tag")
        if (depth != 1 || name != cur) fail("end tag </" name "> does not close the open record")
        depth = 0; cur = ""; kept[name]++; closes++
        l = l + 1
        cut = abs_start + l; lastname = name
        ptype = ""; pkey = ""
      }
    } else if (nx == "" || nx == " " || nx == "\t" || nx == ">") {
      name = substr(tag, 2)
      if (root_end < 0 || abs_start < root_end) fail("record start tag before the dblp start tag")
      if (depth != 0) fail("record <" name "> starts inside record <" cur ">")
      depth = 1; cur = name; opened[name]++
      if (ptype == "") {
        ptype = name
        rest = substr(line, s)
        if (match(rest, /key="[^"]*"/)) pkey = substr(rest, RSTART + 5, RLENGTH - 6)
      }
    }
    base = base + s - 1 + l
    line = substr(line, s + l)
  }
  off = off + length($0) + 1
}
END {
  if (failed) exit 5
  if (!xmldecl) fail("the first line is not an XML declaration")
  if (dt_start < 0) fail("no <!DOCTYPE dblp SYSTEM \"...\"> found")
  if (root_end < 0) fail("no dblp start tag found")
  if (cut < 0) fail("no complete top-level record found")
  if (dt_start + dt_len >= cut) fail("DOCTYPE line is not before the cut")
  for (i = 1; i <= nt; i++) {
    t = T[i]
    o = opened[t] - (ptype == t ? 1 : 0)
    if (o != kept[t] + 0) fail("start and end tag counts differ for " t)
  }
  print "S cut " cut
  print "S last_record_type " lastname
  print "S records_kept_total " closes
  print "S doctype_offset " dt_start
  print "S doctype_line_bytes " dt_len
  print "S doctype_system_id " dt_sysid
  print "S partial_record_type " (ptype == "" ? "none" : ptype)
  print "S partial_record_key " (pkey == "" ? "none" : pkey)
  for (i = 1; i <= nt; i++) print "C " T[i] " " (kept[T[i]] + 0)
}' "$RAW" > "$SCAN"

CUT=""; LAST_TYPE=""; KEPT_TOTAL=""; DT_OFFSET=""; DT_LEN=""; DT_SYSID=""
PARTIAL_TYPE=""; PARTIAL_KEY=""
COUNTS=""
while read -r kind k v; do
  case "$kind" in
    S)
      case "$k" in
        cut) CUT="$v" ;;
        last_record_type) LAST_TYPE="$v" ;;
        records_kept_total) KEPT_TOTAL="$v" ;;
        doctype_offset) DT_OFFSET="$v" ;;
        doctype_line_bytes) DT_LEN="$v" ;;
        doctype_system_id) DT_SYSID="$v" ;;
        partial_record_type) PARTIAL_TYPE="$v" ;;
        partial_record_key) PARTIAL_KEY="$v" ;;
      esac ;;
    C) COUNTS="$COUNTS$k $v
" ;;
  esac
done < "$SCAN"
for v in "$CUT" "$KEPT_TOTAL" "$DT_OFFSET" "$DT_LEN"; do
  case "$v" in ''|*[!0-9]*) sc_die "internal error: scan produced a non-numeric value '$v'" ;; esac
done
[ "$CUT" -le "$DECOMPRESSED_BYTES" ] || sc_die "internal error: cut $CUT is past the end of the stream"
check_name "original DOCTYPE system identifier" "$DT_SYSID"

# Cross-check the cut against the bytes: the kept prefix must end with the end tag of
# the last record.
want_tail="</$LAST_TYPE>"
have_tail="$(head -c "$CUT" "$RAW" | tail -c "${#want_tail}")"
[ "$have_tail" = "$want_tail" ] \
  || sc_die "internal error: bytes before the cut are '$have_tail', expected '$want_tail'"
DROPPED_BYTES=$((DECOMPRESSED_BYTES - CUT))

# --- Assemble the output ------------------------------------------------------------
# Bytes [0, CUT) of the decompressed stream, unchanged except the DOCTYPE system
# identifier when it differs from the DTD file name. Entities are not expanded or
# rewritten.
BUILT="$WORK/out.xml"
if [ "$DT_SYSID" = "$DTD_NAME" ]; then
  DOCTYPE_REWRITTEN="no"
  head -c "$CUT" "$RAW" > "$BUILT"
else
  DOCTYPE_REWRITTEN="yes"
  dt_line="$(head -c "$((DT_OFFSET + DT_LEN))" "$RAW" | tail -c "$DT_LEN")"
  new_line="$(printf '%s\n' "$dt_line" | awk -v old="SYSTEM \"$DT_SYSID\"" -v new="SYSTEM \"$DTD_NAME\"" \
    '{ p = index($0, old); if (p == 0) exit 7; print substr($0, 1, p - 1) new substr($0, p + length(old)) }')" \
    || sc_die "could not rewrite the DOCTYPE system identifier"
  {
    head -c "$DT_OFFSET" "$RAW"
    printf '%s' "$new_line"
    head -c "$CUT" "$RAW" | tail -c "+$((DT_OFFSET + DT_LEN + 1))"
  } > "$BUILT"
  sc_log "DOCTYPE system identifier rewritten: \"$DT_SYSID\" -> \"$DTD_NAME\""
fi
printf "$CLOSING_TEXT" >> "$BUILT"
OUT_SHA256="$(sc_sha256 "$BUILT")"
OUT_BYTES="$(sc_file_size "$BUILT")"

# --- Install output and provenance --------------------------------------------------
OUT_TMP="$(mktemp "$OUT_DIR/.$OUT_NAME.XXXXXX")"
cp "$BUILT" "$OUT_TMP"
mv -f "$OUT_TMP" "$OUT_PHYS"
OUT_TMP=""

GENERATED_UTC="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
PROV_TMP="$(mktemp "$OUT_DIR/.$OUT_NAME.provenance.XXXXXX")"
{
  printf 'provenance_format: scholarchain-dblp-slice/1\n'
  printf 'script: datasets/scripts/prepare-dblp-slice.sh\n'
  printf 'script_version: %s\n' "$SC_SCRIPT_VERSION"
  printf 'source_part_file: %s\n' "$PART_NAME"
  printf 'source_part_bytes: %s\n' "$PART_BYTES"
  printf 'source_part_sha256: %s\n' "$PART_SHA256"
  printf 'dtd_file: %s\n' "$DTD_NAME"
  printf 'dtd_bytes: %s\n' "$DTD_BYTES"
  printf 'dtd_sha256: %s\n' "$DTD_SHA256"
  printf 'gzip_end: %s\n' "$GZIP_END"
  printf 'max_decompressed_bytes: %s\n' "$MAX_DECOMPRESSED"
  printf 'decompressed_bytes: %s\n' "$DECOMPRESSED_BYTES"
  printf 'cut_offset: %s\n' "$CUT"
  printf 'trailing_bytes_dropped: %s\n' "$DROPPED_BYTES"
  printf 'doctype_system_id_original: %s\n' "$DT_SYSID"
  printf 'doctype_system_id_output: %s\n' "$DTD_NAME"
  printf 'doctype_rewritten: %s\n' "$DOCTYPE_REWRITTEN"
  printf 'appended_after_cut: "\\n</dblp>\\n"\n'
  printf 'records_kept_total: %s\n' "$KEPT_TOTAL"
  printf '%s' "$COUNTS" | awk 'NF == 2 { printf "records_kept.%s: %s\n", $1, $2 }'
  printf 'partial_record_dropped_type: %s\n' "$PARTIAL_TYPE"
  printf 'partial_record_dropped_key: %s\n' "$PARTIAL_KEY"
  printf 'output_file: %s\n' "$OUT_NAME"
  printf 'output_bytes: %s\n' "$OUT_BYTES"
  printf 'output_sha256: %s\n' "$OUT_SHA256"
  printf 'generated_utc: %s\n' "$GENERATED_UTC"
} > "$PROV_TMP"
mv -f "$PROV_TMP" "$PROV_PHYS"
PROV_TMP=""

# --- DTD resolution check -----------------------------------------------------------
# The system identifier is relative, so a validating parser resolves it against the
# output file's directory. The DTD must sit next to the output under the same name.
if [ -f "$OUT_DIR/$DTD_NAME" ] && [ "$(sc_sha256 "$OUT_DIR/$DTD_NAME")" = "$DTD_SHA256" ]; then
  sc_log "DTD present next to the output: $OUT_DIR/$DTD_NAME"
else
  sc_log "WARNING: $OUT_DIR/$DTD_NAME is missing or differs from the verified DTD."
  sc_log "WARNING: entities resolve only after: cp \"$DTD_PHYS\" \"$OUT_DIR/$DTD_NAME\""
fi

# --- Report -------------------------------------------------------------------------
sc_log "wrote $OUT_PHYS bytes=$OUT_BYTES sha256=$OUT_SHA256"
sc_log "wrote $PROV_PHYS"
printf 'records kept by type (output file %s):\n' "$OUT_NAME"
printf '%s' "$COUNTS" | awk 'NF == 2 { printf "  %-14s %s\n", $1, $2 }'
printf '  %-14s %s\n' "total" "$KEPT_TOTAL"
printf 'partial record dropped: type=%s key=%s (%s trailing bytes dropped after offset %s)\n' \
  "$PARTIAL_TYPE" "$PARTIAL_KEY" "$DROPPED_BYTES" "$CUT"
printf 'output sha256: %s\n' "$OUT_SHA256"
