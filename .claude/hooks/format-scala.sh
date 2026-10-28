#!/usr/bin/env bash
# format-scala.sh - PostToolUse formatter for Scala and sbt files.
# Owner: factory-engineer. Constitutional floor: runs after every Write, Edit, or
# MultiEdit. Formats .scala, .sc, and .sbt files with scalafmt using the repository
# .scalafmt.conf. Exits 0 without action when the edited file is not Scala, lies
# outside the repository, or scalafmt or .scalafmt.conf is unavailable. sbt check
# still enforces formatting in that case.
# Exit 2 only when scalafmt itself reports an error, so the agent sees the message.
set -u

. "$(dirname "$0")/lib-policy.sh"

INPUT="$(cat)"
command -v jq >/dev/null 2>&1 || command -v python3 >/dev/null 2>&1 || exit 0
FILE="$(sc_json_get "$INPUT" .tool_input.file_path)"
[ -n "$FILE" ] || exit 0

case "$FILE" in
  *.scala|*.sc|*.sbt) ;;
  *) exit 0 ;;
esac
[ -f "$FILE" ] || exit 0

case "$FILE" in
  "$SC_PROJECT_DIR"/*) ;;
  /*) exit 0 ;;
  *) FILE="$SC_PROJECT_DIR/$FILE" ;;
esac

CONF="$SC_PROJECT_DIR/.scalafmt.conf"
if ! command -v scalafmt >/dev/null 2>&1; then
  echo "format-scala: scalafmt is not on PATH; skipped $FILE. 'sbt check' enforces formatting." >&2
  exit 0
fi
if [ ! -f "$CONF" ]; then
  echo "format-scala: no .scalafmt.conf yet (owned by build-engineer); skipped $FILE." >&2
  exit 0
fi

if OUT="$(scalafmt --config "$CONF" --non-interactive --quiet "$FILE" 2>&1)"; then
  exit 0
fi
{
  echo "format-scala: scalafmt failed on $FILE."
  printf '%s\n' "$OUT" | tail -n 20
  echo "Fix the syntax error in the file you own, then continue."
} >&2
exit 2
