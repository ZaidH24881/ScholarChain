#!/usr/bin/env bash
# verify-tests-ran.sh - test-currency gate.
# Owner: factory-engineer. Constitutional floor: an agent that changed source may not
# stop until the repository test marker (.claude/.last-test-run, written by sbt
# markTestRun only after tests pass) is newer than every source file it changed.
#
# Modes:
#   record  PostToolUse on Write, Edit, MultiEdit: remember the source paths this agent edited.
#   check   Stop and SubagentStop: when any remembered source is newer than the marker, run
#           'sbt check' (when sbt is on PATH) and block completion if it fails. Without
#           sbt on PATH, block until the agent has run the tests itself. Never start sbt
#           while another sbt is running: refuse the stop instead (see "One sbt at a time").
#
# The check allows stopping without fresh tests only when the agent's final message
# reports STATUS: BLOCKED-ON or STATUS: FAILED, never COMPLETE. When no build.sbt exists
# yet, tests cannot run; the hook warns and allows the stop. Edits made only through
# shell commands are not recorded (documented limitation; guard-dangerous.sh restricts
# shell writes).
#
# Main-session Stop (no agent_id): a subagent's hand-back reaches the orchestrator before
# SubagentStop runs, so a SubagentStop refusal can arrive too late (evidence:
# docs/agent-runs/phase-02/work-order-06-probe-result.md). The orchestrator's Stop
# therefore checks its own main.edits AND every other *.edits file of the session (the
# union of all recorded subagent edits). Staleness is judged per file exactly as for the
# owner: an existing file is stale when it is newer than the marker; a recorded file that
# no longer exists is stale only when the edits file that recorded it is newer than the
# marker, so a later passing 'sbt check' covers both. Stale subagent edits are handled like
# the orchestrator's own: BLOCKED-ON/FAILED escape, then 'sbt check' when sbt is on PATH,
# else refuse. Loop guard: when stop_hook_active is true and the only stale files were
# recorded by subagents, the stop is allowed with a warning (the refusal was already
# delivered once). The orchestrator's own stale edits are never relaxed by
# stop_hook_active, and SubagentStop still reads only that agent's own edits file.
set -u

. "$(dirname "$0")/lib-policy.sh"

MODE="${1:-check}"
INPUT="$(cat)"
command -v jq >/dev/null 2>&1 || command -v python3 >/dev/null 2>&1 || {
  echo "verify-tests-ran: jq or python3 is required; failing closed." >&2; exit 2; }

SESSION="$(sc_json_get "$INPUT" .session_id)"
AGENT="$(sc_json_get "$INPUT" .agent_id)"
[ -n "$AGENT" ] || AGENT="main"
SAFE_SESSION="$(printf '%s' "${SESSION:-nosession}" | tr -c 'A-Za-z0-9_.-' '_')"
SAFE_AGENT="$(printf '%s' "$AGENT" | tr -c 'A-Za-z0-9_.-' '_')"
STATE_DIR="${TMPDIR:-/tmp}"
STATE_DIR="${STATE_DIR%/}/scholarchain-hooks/$SAFE_SESSION"
STATE="$STATE_DIR/$SAFE_AGENT.edits"
MARKER="$SC_PROJECT_DIR/.claude/.last-test-run"

is_source() {
  case "$1" in
    *.scala|*.sc|*.sbt|*.java|build.sbt|project/*|modules/*|tests/*|prompts/*|.scalafmt.conf) return 0 ;;
  esac
  return 1
}

if [ "$MODE" = "record" ]; then
  FILE="$(sc_json_get "$INPUT" .tool_input.file_path)"
  [ -n "$FILE" ] || exit 0
  CWD="$(sc_json_get "$INPUT" .cwd)"
  sc_resolve_rel "$FILE" "${CWD:-$SC_PROJECT_DIR}"
  [ "$SC_LOC" = "repo" ] || exit 0
  is_source "$SC_REL" || exit 0
  mkdir -p "$STATE_DIR" 2>/dev/null || exit 0
  printf '%s\n' "$SC_REL" >> "$STATE"
  exit 0
fi

# check mode
# Edits files to judge: this agent's own, plus, on the main-session Stop only, every
# other agent's edits file in this session.
HAVE_SUB=""
if [ "$AGENT" = "main" ] && [ -d "$STATE_DIR" ]; then
  for E in "$STATE_DIR"/*.edits; do
    [ -s "$E" ] && [ "$E" != "$STATE" ] && HAVE_SUB=1
  done
fi
[ -s "$STATE" ] || [ -n "$HAVE_SUB" ] || exit 0

if [ ! -f "$SC_PROJECT_DIR/build.sbt" ]; then
  echo "verify-tests-ran: source files changed but build.sbt does not exist yet, so no tests can run. Report this under TEST RESULTS." >&2
  exit 0
fi

# stale_in <edits-file> <label> : print the recorded files that the marker does not cover.
stale_in() {
  local E="$1" L="$2" REL F OUT=""
  for REL in $(sort -u "$E"); do
    F="$SC_PROJECT_DIR/$REL"
    if [ ! -e "$MARKER" ]; then
      OUT="$OUT $REL$L"
    elif [ -e "$F" ]; then
      [ "$F" -nt "$MARKER" ] && OUT="$OUT $REL$L"
    else
      [ "$E" -nt "$MARKER" ] && OUT="$OUT $REL(deleted)$L"
    fi
  done
  printf '%s' "$OUT"
}

STALE=""
[ -s "$STATE" ] && STALE="$(stale_in "$STATE" "")"
SUB_STALE=""
if [ -n "$HAVE_SUB" ]; then
  for E in "$STATE_DIR"/*.edits; do
    [ -s "$E" ] && [ "$E" != "$STATE" ] || continue
    SUB_STALE="$SUB_STALE$(stale_in "$E" "[subagent:$(basename "$E" .edits)]")"
  done
fi

[ -n "$STALE$SUB_STALE" ] || exit 0

LAST="$(sc_json_get "$INPUT" .last_assistant_message)"
if printf '%s' "$LAST" | grep -Eq 'STATUS:[[:space:]]*(BLOCKED-ON|FAILED)'; then
  echo "verify-tests-ran: stop allowed without fresh tests because the agent reported BLOCKED-ON or FAILED." >&2
  exit 0
fi

# Loop guard for the main-session union only: the refusal for subagent edits is delivered
# once per stop; the orchestrator's own stale edits keep blocking.
if [ -z "$STALE" ] && [ "$(sc_json_get "$INPUT" .stop_hook_active)" = "true" ]; then
  {
    echo "verify-tests-ran: WARNING: stop allowed only to avoid a stop-hook loop. Subagent source changes are still not covered by a passing 'sbt check':$SUB_STALE"
    echo "Do not accept STATUS: COMPLETE for them; treat the result as FAILED and route it back to the owner."
  } >&2
  exit 0
fi

SUB_NOTE=""
[ -n "$SUB_STALE" ] && SUB_NOTE="Entries marked [subagent:<id>] were changed by a subagent. Do not accept its STATUS: COMPLETE: treat the result as FAILED and route it back to the owning agent, then end with STATUS: FAILED or STATUS: BLOCKED-ON."
STALE="$STALE$SUB_STALE"

# One sbt at a time (Phase 5 rulings-04 item 4a). The hook never starts sbt while another
# sbt is running, and two hooks never start sbt together:
#   1. A lock directory, created atomically with mkdir, serializes hook-started runs. A lock
#      whose recorded PID is no longer alive (for example a hook killed at its timeout) is
#      stale and is replaced once.
#   2. While holding the lock, the process list is checked for any running sbt on this
#      machine: an sbt launcher JVM (sbt-launch*.jar, xsbt.boot.Boot) or an sbt or sbtn
#      script as argv[0] or argv[1]. 'ps -A -ww -o pid= -o command=' works on macOS
#      (bash 3.2) and Linux procps, and is bounded by the process count.
# Limits: detection is machine-wide, so an unrelated sbt (another project, an IDE build
# server) also refuses the stop; a process whose command line hides these names is not
# seen; a lock left without a PID is treated as in progress and must be removed by hand.
# If the process list cannot be read, the stop is refused (fail closed). The BLOCKED-ON or
# FAILED escape above is unchanged and is checked first.
SBT_LOCK="${TMPDIR:-/tmp}"; SBT_LOCK="${SBT_LOCK%/}/scholarchain-hooks/sbt-check.lock"
sbt_running() {
  # Print the first process that looks like a running sbt. 0 = found, 1 = none, 3 = unknown.
  local out line pid args a0 a1 rest
  out="$(ps -A -ww -o pid= -o command= 2>/dev/null)" || return 3
  [ -n "$out" ] || return 3
  while IFS= read -r line; do
    line="${line#"${line%%[![:space:]]*}"}"
    pid="${line%%[[:space:]]*}"; args="${line#"$pid"}"; args="${args#"${args%%[![:space:]]*}"}"
    [ "$pid" = "$$" ] && continue
    case "$args" in
      *sbt-launch*.jar*|*xsbt.boot.Boot*) printf '%s %s' "$pid" "$args"; return 0 ;;
    esac
    read -r a0 a1 rest <<EOF2
$args
EOF2
    case "${a0##*/}:${a1##*/}" in
      sbt:*|sbtn:*|*:sbt|*:sbtn) printf '%s %s' "$pid" "$args"; return 0 ;;
    esac
  done <<EOF2
$out
EOF2
  return 1
}
refuse_in_progress() {
  {
    echo "ScholarChain policy BLOCKED completion: an sbt run is already in progress, so this hook did not start another one."
    echo "Running: $1"
    echo "Changed:$STALE"
    [ -n "$SUB_NOTE" ] && echo "$SUB_NOTE"
    echo "Wait for that sbt run to finish, then end your turn again so the hook can run 'sbt check'. If you cannot wait, end with STATUS: BLOCKED-ON or STATUS: FAILED and the evidence, never STATUS: COMPLETE."
  } >&2
  exit 2
}
acquire_sbt_lock() {
  local holder
  mkdir -p "${SBT_LOCK%/*}" 2>/dev/null
  if mkdir "$SBT_LOCK" 2>/dev/null; then printf '%s\n' "$$" > "$SBT_LOCK/pid"; return 0; fi
  holder="$(cat "$SBT_LOCK/pid" 2>/dev/null)"
  case "$holder" in
    ''|*[!0-9]*) refuse_in_progress "another verify-tests-ran hook holds $SBT_LOCK (no PID recorded; remove it by hand if no hook is running)" ;;
  esac
  if kill -0 "$holder" 2>/dev/null; then
    refuse_in_progress "verify-tests-ran hook PID $holder is running sbt check (lock $SBT_LOCK)"
  fi
  rm -rf "$SBT_LOCK"
  if mkdir "$SBT_LOCK" 2>/dev/null; then printf '%s\n' "$$" > "$SBT_LOCK/pid"; return 0; fi
  refuse_in_progress "another verify-tests-ran hook took $SBT_LOCK"
}

# Run the project's tests now. sbt check refreshes the marker only when they pass.
if command -v sbt >/dev/null 2>&1; then
  acquire_sbt_lock
  trap 'rm -rf "$SBT_LOCK"' EXIT
  RUNNING="$(sbt_running)"; SRC=$?
  if [ "$SRC" -eq 0 ]; then refuse_in_progress "$RUNNING"; fi
  if [ "$SRC" -ne 1 ]; then
    {
      echo "ScholarChain policy BLOCKED completion: the process list could not be read, so the hook cannot confirm that no other sbt is running and did not start one."
      echo "Changed:$STALE"
      [ -n "$SUB_NOTE" ] && echo "$SUB_NOTE"
      echo "End with STATUS: BLOCKED-ON or STATUS: FAILED and the evidence, or ask the orchestrator to run 'sbt check' alone."
    } >&2
    exit 2
  fi
  LOG="$STATE_DIR/$SAFE_AGENT.sbt-check.log"
  if (cd "$SC_PROJECT_DIR" && sbt -batch check) >"$LOG" 2>&1; then
    echo "verify-tests-ran: sbt check passed after source changes; stop allowed." >&2
    exit 0
  fi
  {
    echo "ScholarChain policy BLOCKED completion: 'sbt check' FAILED after your source changes."
    echo "Changed:$STALE"
    echo "Last lines of the test output ($LOG):"
    tail -n 40 "$LOG"
    [ -n "$SUB_NOTE" ] && echo "$SUB_NOTE"
    echo "Fix the failure in files you own, or end with STATUS: FAILED or STATUS: BLOCKED-ON and the evidence."
  } >&2
  exit 2
fi

{
  echo "ScholarChain policy BLOCKED completion: source changed after the last passing test run."
  echo "Changed:$STALE"
  if [ -e "$MARKER" ]; then echo "Test marker: .claude/.last-test-run is older than these files."; else echo "Test marker: .claude/.last-test-run does not exist."; fi
  [ -n "$SUB_NOTE" ] && echo "$SUB_NOTE"
  echo "Run 'sbt check'. It refreshes the marker only when tests pass. Then finish your report."
  echo "If tests cannot pass, end with STATUS: FAILED or STATUS: BLOCKED-ON and the evidence, never STATUS: COMPLETE."
} >&2
exit 2
