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
#           sbt on PATH, block until the agent has run the tests itself.
#
# The check allows stopping without fresh tests only when the agent's final message
# reports STATUS: BLOCKED-ON or STATUS: FAILED, never COMPLETE. When no build.sbt exists
# yet, tests cannot run; the hook warns and allows the stop. Edits made only through
# shell commands are not recorded (documented limitation; guard-dangerous.sh restricts
# shell writes).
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
[ -s "$STATE" ] || exit 0

if [ ! -f "$SC_PROJECT_DIR/build.sbt" ]; then
  echo "verify-tests-ran: source files changed but build.sbt does not exist yet, so no tests can run. Report this under TEST RESULTS." >&2
  exit 0
fi

STALE=""
for REL in $(sort -u "$STATE"); do
  F="$SC_PROJECT_DIR/$REL"
  if [ ! -e "$MARKER" ]; then
    STALE="$STALE $REL"
  elif [ -e "$F" ]; then
    [ "$F" -nt "$MARKER" ] && STALE="$STALE $REL"
  else
    [ "$STATE" -nt "$MARKER" ] && STALE="$STALE $REL(deleted)"
  fi
done

[ -n "$STALE" ] || exit 0

LAST="$(sc_json_get "$INPUT" .last_assistant_message)"
if printf '%s' "$LAST" | grep -Eq 'STATUS:[[:space:]]*(BLOCKED-ON|FAILED)'; then
  echo "verify-tests-ran: stop allowed without fresh tests because the agent reported BLOCKED-ON or FAILED." >&2
  exit 0
fi

# Run the project's tests now. sbt check refreshes the marker only when they pass.
if command -v sbt >/dev/null 2>&1; then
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
    echo "Fix the failure in files you own, or end with STATUS: FAILED or STATUS: BLOCKED-ON and the evidence."
  } >&2
  exit 2
fi

{
  echo "ScholarChain policy BLOCKED completion: source changed after the last passing test run."
  echo "Changed:$STALE"
  if [ -e "$MARKER" ]; then echo "Test marker: .claude/.last-test-run is older than these files."; else echo "Test marker: .claude/.last-test-run does not exist."; fi
  echo "Run 'sbt check'. It refreshes the marker only when tests pass. Then finish your report."
  echo "If tests cannot pass, end with STATUS: FAILED or STATUS: BLOCKED-ON and the evidence, never STATUS: COMPLETE."
} >&2
exit 2
