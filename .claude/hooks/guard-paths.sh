#!/usr/bin/env bash
# guard-paths.sh - PreToolUse guard for file tools (Read, Write, Edit, MultiEdit,
# NotebookEdit, Grep, Glob).
# Owner: factory-engineer. Constitutional floor: secret-read denial and the
# one-writer-per-artifact ownership fence (including constitutional files).
# Exit 0 = allow, exit 2 = block with an actionable message on stderr.
set -u

# Fail closed: Claude Code runs the tool call on any exit code other than 2, so an internal
# error (for example an unbound variable under set -u) must become a deny.
guard_exit() {
  local rc=$?
  if [ "$rc" -ne 0 ] && [ "$rc" -ne 2 ]; then
    echo "ScholarChain policy BLOCKED this action: guard-paths.sh stopped with an internal error (exit $rc), so it fails closed. Report the call to factory-engineer." >&2
    exit 2
  fi
}
trap guard_exit EXIT

. "$(dirname "$0")/lib-policy.sh"
sc_require_json_tool

INPUT="$(cat)"
TOOL="$(sc_json_get "$INPUT" .tool_name)"
WRITER="$(sc_writer "$INPUT")"
CWD="$(sc_json_get "$INPUT" .cwd)"
[ -n "$CWD" ] || CWD="$SC_PROJECT_DIR"

secret_block() {
  sc_deny "Reading or writing secret material is forbidden: '$1'." \
          "Secrets reach ScholarChain only through AWS Secrets Manager or approved non-secret placeholders (CLAUDE.md)." \
          "Terraform state and plan files (*.tfstate*, *.tfplan*) are denied too; use the human-recorded plan summary instead." \
          "If you need a configuration value, ask the human to provide a non-secret placeholder in the work order."
}

case "$TOOL" in
  Read|NotebookRead)
    P="$(sc_json_get "$INPUT" .tool_input.file_path)"
    [ -n "$P" ] || P="$(sc_json_get "$INPUT" .tool_input.notebook_path)"
    if [ -n "$P" ] && sc_is_secret_path "$P"; then secret_block "$P"; fi
    exit 0 ;;
  Grep|Glob)
    for F in .tool_input.path .tool_input.glob .tool_input.pattern; do
      V="$(sc_json_get "$INPUT" "$F")"
      [ -n "$V" ] || continue
      if [ "$TOOL" = "Grep" ] && [ "$F" = ".tool_input.pattern" ]; then continue; fi
      if sc_is_secret_path "$V"; then secret_block "$V"; fi
    done
    # Terraform state reach (Phase 15 work order 01): a Grep over a directory that reaches
    # state needs a type or glob that excludes it. Glob lists names only (limitation 19).
    if [ "$TOOL" = "Grep" ]; then
      P="$(sc_json_get "$INPUT" .tool_input.path)"
      case "$P" in '') P="$CWD" ;; '~') P="$HOME" ;; '~/'*) P="$HOME/${P#??}" ;; /*) ;; *) P="${CWD%/}/$P" ;; esac
      G="$(sc_json_get "$INPUT" .tool_input.glob)"
      TY="$(sc_json_get "$INPUT" .tool_input.type)"
      if [ -d "$P" ]; then
        SAFE=0
        case "$G" in
          '') if [ -n "$TY" ] && sc_state_type_safe "$TY"; then SAFE=1; fi ;;
          '!*.tfstate*'|'!*tfstate*'|'!**/*.tfstate*'|'!**/*tfstate*') SAFE=1 ;;
          *) if sc_state_glob_safe "$G"; then SAFE=1; fi ;;
        esac
        if [ "$SAFE" = 0 ] && sc_state_reaches "$P"; then
          sc_deny "Grep over '$P' would reach Terraform state." "Add glob '!*.tfstate*', a glob such as '*.tf', or a type such as scala, or name the file." "$SC_STATE_ROUTE"
        fi
      fi
    fi
    exit 0 ;;
  Write|Edit|MultiEdit|NotebookEdit)
    ;;
  *)
    exit 0 ;;
esac

P="$(sc_json_get "$INPUT" .tool_input.file_path)"
[ -n "$P" ] || P="$(sc_json_get "$INPUT" .tool_input.notebook_path)"
[ -n "$P" ] || sc_deny "$TOOL call has no file path; cannot verify ownership."

if sc_is_secret_path "$P"; then secret_block "$P"; fi

if [ "$WRITER" = "code-reviewer" ]; then
  sc_deny "code-reviewer is a reviewer-class agent and has no write authority." \
          "Report the finding with its owning agent instead of editing '$P'."
fi

# A '..' segment is refused before every allow decision (temporary directory, ownership,
# orchestrator territory), because /tmp/../../<repo>/x passes a temp-prefix test.
if sc_has_dotdot "$P"; then
  sc_deny "$TOOL path '$P' contains a '..' segment, which can leave the temporary directory or the caller's territory." \
          "Use a literal path without '..' (inside the repository, or under the system temporary directory)."
fi

# A temp-prefix path is accepted (tmp) only when its physical location, links included, is
# under a temp root, outside the repository, and not a multiply hard-linked file.
sc_resolve_rel "$P" "$CWD"
case "$SC_LOC" in
  tmp) exit 0 ;;
  tmplink)
    sc_deny "$TOOL path '$P' is under the temporary directory, but its physical location is not an ordinary temporary file." \
            "$SC_REASON" ;;
  repo) ;;
  outside)
    sc_deny "'$P' is outside the repository. Agents may write outside the repo only under the system temporary directory." ;;
  *)
    sc_deny "Cannot resolve '$P' to a repository path (relative '..' segments or unexpanded variables). Use a literal path inside the repository." ;;
esac

REL="$SC_REL"

# Append-only raw experiment results.
REL_LC="$(sc_lower "$REL")"
case "$REL_LC" in
  experiments/*/raw/*)
    if [ "$TOOL" != "Write" ]; then
      sc_deny "Raw experiment results are immutable: '$REL' cannot be edited." \
              "Start a new run directory and record why the earlier run is superseded."
    fi
    if [ -e "$SC_PROJECT_DIR/$REL" ]; then
      sc_deny "Raw experiment results are immutable: '$REL' already exists and cannot be overwritten." \
              "Write the new data to a new run directory."
    fi ;;
esac

if ! sc_can_write "$WRITER" "$REL"; then
  sc_deny "$SC_REASON" "Ownership map: docs/agents.md (first matching entry wins)."
fi
exit 0
