#!/usr/bin/env bash
# lib-policy.sh - shared helpers for ScholarChain hooks. Sourced, never wired directly.
# Owner: factory-engineer. Constitutional. Compatible with bash 3.2 (macOS default).
#
# Policy data comes from machine-readable blocks in docs/agents.md:
#   ownership-map, agent-roster, approved-environments, script-authority.

SC_PROJECT_DIR="${CLAUDE_PROJECT_DIR:-}"
if [ -z "$SC_PROJECT_DIR" ]; then
  SC_PROJECT_DIR="$(git rev-parse --show-toplevel 2>/dev/null || pwd)"
fi
SC_AGENTS_MD="$SC_PROJECT_DIR/docs/agents.md"

# Factory-owned paths from the ratified factory-engineer role file. Used only as a
# bootstrap when docs/agents.md cannot be parsed, so the owner can repair it.
SC_FACTORY_PATHS="CLAUDE.md docs/agents.md .claude/agents/* .claude/hooks/* .claude/commands/* .claude/settings.json .mcp.json"

sc_lower() { printf '%s' "$1" | tr '[:upper:]' '[:lower:]'; }

# sc_deny <message...> : print an actionable policy message and block (exit 2).
sc_deny() {
  {
    printf 'ScholarChain policy BLOCKED this action.\n'
    printf '%s\n' "$@"
    printf 'Policy source: docs/agents.md and .claude/hooks/. To change policy, route a request to factory-engineer for human ratification.\n'
  } >&2
  exit 2
}

# sc_json_get <json> <.dotted.path> : print a string field, or nothing when absent.
sc_json_get() {
  if command -v jq >/dev/null 2>&1; then
    printf '%s' "$1" | jq -r "$2 // empty" 2>/dev/null
  elif command -v python3 >/dev/null 2>&1; then
    printf '%s' "$1" | python3 -c '
import json, sys
try:
    d = json.load(sys.stdin)
except Exception:
    sys.exit(0)
for k in sys.argv[1].strip(".").split("."):
    d = d.get(k) if isinstance(d, dict) else None
    if d is None:
        break
if d is None or d is False:
    sys.exit(0)
print(d if isinstance(d, str) else json.dumps(d))
' "$2"
  else
    return 3
  fi
}

sc_require_json_tool() {
  if ! command -v jq >/dev/null 2>&1 && ! command -v python3 >/dev/null 2>&1; then
    sc_deny "Neither jq nor python3 is available, so the hook cannot parse its input and fails closed." \
            "Install jq or python3, then retry."
  fi
}

# sc_writer <json> : identity used for ownership decisions.
sc_writer() {
  local t
  t="$(sc_json_get "$1" .agent_type)"
  if [ -n "$t" ]; then printf '%s' "$t"; else printf 'orchestrator'; fi
}

# sc_block <name> : print the non-comment lines of a machine-readable block.
sc_block() {
  [ -f "$SC_AGENTS_MD" ] || return 1
  sed -n "/<!-- $1:begin -->/,/<!-- $1:end -->/p" "$SC_AGENTS_MD" \
    | grep -v '^<!--' | grep -v '^```' | grep -v '^[[:space:]]*#' | grep -v '^[[:space:]]*$'
}

# sc_owner_of <relpath> : print "owner co-writer" for the first matching map entry.
sc_owner_of() {
  local rel_lc glob owner co glob_lc
  rel_lc="$(sc_lower "$1")"
  while read -r glob owner co; do
    [ -n "$glob" ] || continue
    glob_lc="$(sc_lower "$glob")"
    # shellcheck disable=SC2254
    case "$rel_lc" in
      $glob_lc) printf '%s %s' "$owner" "$co"; return 0 ;;
    esac
  done <<EOF
$(sc_block ownership-map)
EOF
  return 1
}

sc_is_tmp_path() {
  local p t
  p="$(sc_lower "$1")"
  t="$(sc_lower "${TMPDIR:-/tmp}")"
  t="${t%/}"
  case "$p" in
    "$t"/*|/tmp/*|/private/tmp/*|/var/folders/*|/private/var/folders/*) return 0 ;;
  esac
  return 1
}

# sc_is_secret_path <path> : 0 when the path (or glob) names a secret-bearing file.
sc_is_secret_path() {
  local p b
  p="$(sc_lower "$1")"
  b="${p##*/}"
  case "$b" in
    .env|.env.*|.env*|.envrc|*.pem|*.key|*.p12|*.pfx|*.jks|*.keystore|*.ppk|\
    id_rsa*|id_dsa*|id_ecdsa*|id_ed25519*|*.tfstate|*.tfstate.*|\
    .netrc|_netrc|.git-credentials|.pgpass|.npmrc|.pypirc|credentials|credentials.json|\
    *service-account*.json|*.secret|*.secrets)
      return 0 ;;
  esac
  case "$p" in
    *.ssh/*|*/.ssh|.ssh|*.aws/*|*/.aws|*.gnupg/*|*.docker/config.json|*.kube/config|\
    secrets/*|*/secrets/*|*/secrets|.secrets/*|*/.secrets/*|*.config/gcloud/*|*.azure/*)
      return 0 ;;
  esac
  return 1
}

# sc_resolve_rel <path> <cwd> : sets SC_REL (repo-relative, lowercase-insensitive match later)
# and SC_LOC to one of: repo | tmp | dev | outside | unknown
sc_resolve_rel() {
  local p="$1" cwd="$2" proj abs
  SC_REL=""; SC_LOC="unknown"
  proj="${SC_PROJECT_DIR%/}"
  [ -n "$cwd" ] || cwd="$proj"
  case "$p" in
    /dev/null|/dev/stdout|/dev/stderr|/dev/fd/*|/dev/tty) SC_LOC="dev"; return 0 ;;
    '~'*) SC_LOC="unknown"; return 0 ;;
  esac
  case "$p" in
    '$tmpdir'/*|'${tmpdir}'/*|'$TMPDIR'/*|'${TMPDIR}'/*) SC_LOC="tmp"; return 0 ;;
    *'$'*) SC_LOC="unknown"; return 0 ;;
  esac
  case "$p" in
    /*) abs="$p" ;;
    *)  abs="${cwd%/}/${p#./}" ;;
  esac
  local abs_lc proj_lc
  abs_lc="$(sc_lower "$abs")"; proj_lc="$(sc_lower "$proj")"
  # Repository paths are checked first so a checkout under a temp directory is still fenced.
  case "$abs_lc" in
    "$proj_lc") SC_REL="."; SC_LOC="repo" ;;
    "$proj_lc"/*) SC_REL="${abs:${#proj}+1}"; SC_LOC="repo" ;;
    *)
      if sc_is_tmp_path "$abs"; then SC_LOC="tmp"; else SC_LOC="outside"; fi
      return 0 ;;
  esac
  SC_REL="${SC_REL#./}"
  case "/$SC_REL/" in
    */../*) SC_LOC="unknown" ;;
  esac
  return 0
}

# Build output and tool caches that any agent may create or remove through the shell.
sc_is_generated_scratch() {
  local r
  r="$(sc_lower "$1")"
  case "$r" in
    target|target/*|*/target|*/target/*|.bsp|.bsp/*|.bloop|.bloop/*|.metals|.metals/*|\
    project/project|project/project/*|.scala-build|.scala-build/*|*/.scala-build/*|\
    .terraform|.terraform/*|*/.terraform|*/.terraform/*)
      return 0 ;;
  esac
  return 1
}

# sc_can_write <writer> <relpath> : 0 when allowed; otherwise sets SC_REASON.
sc_can_write() {
  local writer="$1" rel="$2" res owner co map
  SC_REASON=""
  map="$(sc_block ownership-map 2>/dev/null)"
  if [ -z "$map" ]; then
    if [ "$writer" = "factory-engineer" ]; then
      local fp
      for fp in $SC_FACTORY_PATHS; do
        # shellcheck disable=SC2254
        case "$rel" in $fp) return 0 ;; esac
      done
    fi
    SC_REASON="The ownership map in docs/agents.md is missing or unparseable, so all writes fail closed. Route to factory-engineer to repair docs/agents.md."
    return 1
  fi
  res="$(sc_owner_of "$rel")" || {
    SC_REASON="Path '$rel' has no owner in the ownership map. Ask the orchestrator to escalate ambiguous ownership to the human; factory-engineer then proposes a map amendment."
    return 1
  }
  owner="${res%% *}"; co="${res#* }"; co="${co# }"
  case "$owner" in
    human)
      SC_REASON="Path '$rel' is human-owned (decisions, specification, local settings). No agent or orchestrator tool call may write it; the human edits it directly."
      return 1 ;;
    generated)
      SC_REASON="Path '$rel' is generated by the build (sbt markTestRun). Run 'sbt check' instead of writing it."
      return 1 ;;
    orchestrator)
      if [ "$writer" = "orchestrator" ]; then return 0; fi
      SC_REASON="Path '$rel' is phase evidence assembled by the orchestrator. Subagent '$writer' must return its report as its final message instead."
      return 1 ;;
  esac
  if [ "$writer" = "$owner" ] || { [ -n "$co" ] && [ "$writer" = "$co" ]; }; then
    return 0
  fi
  if [ "$writer" = "orchestrator" ]; then
    SC_REASON="Path '$rel' is owned by '$owner'. The orchestrator must not do specialist work inline; delegate a work order to '$owner'."
  else
    SC_REASON="Path '$rel' is owned by '$owner', not '$writer'. Decline this part and return BLOCKED-ON OWNER: $owner."
  fi
  return 1
}

sc_in_roster() {
  local n
  while read -r n; do [ "$n" = "$1" ] && return 0; done <<EOF
$(sc_block agent-roster)
EOF
  return 1
}

sc_env_approved() {
  local e
  while read -r e; do [ -n "$e" ] && [ "$(sc_lower "$e")" = "$(sc_lower "$1")" ] && return 0; done <<EOF
$(sc_block approved-environments)
EOF
  return 1
}

# sc_script_authority <scripts/name.sh> : prints "executors env-required" or fails.
sc_script_authority() {
  local s ex env
  while read -r s ex env; do
    if [ "$(sc_lower "$s")" = "$(sc_lower "$1")" ]; then printf '%s %s' "$ex" "$env"; return 0; fi
  done <<EOF
$(sc_block script-authority)
EOF
  return 1
}
