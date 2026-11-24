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

# sc_has_dotdot <path> : 0 when the path has a '..' segment anywhere. Write guards refuse
# such paths before any allow decision, because a prefix test cannot see where '..' leads:
# /tmp/../../repo/x starts with /tmp/ but names a repository file.
sc_has_dotdot() {
  case "$1" in ..|../*|*/..|*/../*) return 0 ;; esac
  return 1
}

# sc_is_tmp_path <abs> : prefix test only. Callers must refuse '..' paths first.
sc_is_tmp_path() {
  local p t
  sc_has_dotdot "$1" && return 1
  p="$(sc_lower "$1")"
  t="$(sc_lower "${TMPDIR:-/tmp}")"
  t="${t%/}"
  case "$p" in
    "$t"/*|/tmp/*|/private/tmp/*|/var/folders/*|/private/var/folders/*) return 0 ;;
  esac
  return 1
}

# sc_phys_dir <dir> : print the physical path of an existing directory (every symbolic link
# resolved), or fail. Portable to bash 3.2; no GNU-only realpath or readlink -f.
sc_phys_dir() { ( CDPATH='' cd -P -- "$1" 2>/dev/null && pwd -P ); }

# sc_phys_path <abs> : print the physical location that a write to <abs> would reach, or
# fail when it cannot be determined. A target that is itself a symbolic link is followed,
# so the link is judged by where it points. The deepest existing ancestor
# is resolved physically and the missing tail is appended. The shell guard lowercases
# commands, so on a case-sensitive filesystem a missing component is matched
# case-insensitively: exactly one match is followed as the real entry, and more than one
# match is ambiguous. Fails closed when an ancestor is a dangling link or not a directory,
# when the missing tail has '.', '..', or empty segments, on an ambiguous or glob-like
# name, and after 64 resolution steps.
sc_phys_path() {
  local p="$1" n=0 lnk dir tail first rest m pd
  case "$p" in /*) ;; *) return 1 ;; esac
  while :; do
    n=$((n+1)); [ "$n" -le 64 ] || return 1
    while [ "${#p}" -gt 1 ] && [ "${p%/}" != "$p" ]; do p="${p%/}"; done
    if [ -L "$p" ]; then
      lnk="$(readlink "$p" 2>/dev/null)" || return 1
      [ -n "$lnk" ] || return 1
      case "$lnk" in /*) p="$lnk" ;; *) p="${p%/*}/$lnk" ;; esac
      continue
    fi
    if [ -d "$p" ]; then sc_phys_dir "$p"; return $?; fi
    dir="${p%/*}"; [ -n "$dir" ] || dir="/"
    tail="${p##*/}"
    while [ ! -d "$dir" ]; do
      if [ -L "$dir" ] || [ -e "$dir" ]; then return 1; fi
      tail="${dir##*/}/$tail"
      dir="${dir%/*}"; [ -n "$dir" ] || dir="/"
    done
    [ -n "$tail" ] || return 1
    sc_has_dotdot "$tail" && return 1
    case "/$tail/" in */./*|*//*) return 1 ;; esac
    first="${tail%%/*}"
    if [ ! -e "$dir/$first" ] && [ ! -L "$dir/$first" ]; then
      case "$first" in *[][*?\\]*) return 1 ;; esac
      m="$(find "$dir" -mindepth 1 -maxdepth 1 -iname "$first" 2>/dev/null | head -2)"
      case "$m" in
        '') ;;
        *"
"*) return 1 ;;
        *) rest=""; case "$tail" in */*) rest="/${tail#*/}" ;; esac
           p="$m$rest"; continue ;;
      esac
    fi
    pd="$(sc_phys_dir "$dir")" || return 1
    printf '%s/%s' "${pd%/}" "$tail"
    return 0
  done
}

# sc_tmp_phys_ok <abs> : 0 when a write to <abs>, already accepted by the temp-prefix test,
# physically lands under a temp root (TMPDIR, /tmp, /var/folders, each resolved physically,
# so /tmp -> /private/tmp and /var -> /private/var on macOS still pass), outside the
# repository (also resolved physically), and not on an existing file with more than one
# hard link. Otherwise sets SC_REASON and fails. Fails closed when resolution fails.
sc_tmp_phys_ok() {
  local abs="$1" phys plc proj r rp inroot=0 out
  SC_REASON=""
  phys="$(sc_phys_path "$abs")" || {
    SC_REASON="The physical location of '$abs' cannot be determined (a dangling or looping link, a non-directory ancestor, an ambiguous name, or an unusual segment), so the write is refused."
    return 1
  }
  plc="$(sc_lower "$phys")"
  proj="$(sc_phys_dir "$SC_PROJECT_DIR")" || {
    SC_REASON="The repository root cannot be resolved physically, so temporary-directory writes fail closed."
    return 1
  }
  proj="$(sc_lower "${proj%/}")"
  case "$plc" in
    "$proj"|"$proj"/*)
      SC_REASON="'$abs' reaches '$phys' inside the repository through a symbolic link. Write repository files by their repository path so the ownership fence applies."
      return 1 ;;
  esac
  for r in "${TMPDIR:-/tmp}" /tmp /private/tmp /var/folders /private/var/folders; do
    rp="$(sc_phys_dir "$r")" || continue
    rp="$(sc_lower "${rp%/}")"
    [ -n "$rp" ] || continue
    case "$plc" in "$rp"/?*) inroot=1; break ;; esac
  done
  if [ "$inroot" != 1 ]; then
    SC_REASON="'$abs' reaches '$phys', which is outside the system temporary directory, through a symbolic link."
    return 1
  fi
  if [ -e "$phys" ] && [ ! -d "$phys" ]; then
    out="$(find "$phys" -maxdepth 0 -links +1 -print 2>/dev/null)" || {
      SC_REASON="The hard-link count of '$phys' cannot be read, so the write is refused."
      return 1
    }
    if [ -n "$out" ]; then
      SC_REASON="'$abs' is a file with more than one hard link, so it may be another name for a repository file. Write a new temporary file instead."
      return 1
    fi
  fi
  return 0
}

# sc_is_secret_path <path> : 0 when the path (or glob) names a secret-bearing file.
# Terraform plan files (*.tfplan, *.tfplan.*) count as secret material like Terraform state,
# because a saved plan can hold sensitive values (Phase 13 gate ruling 4; Phase 14 work order 13).
sc_is_secret_path() {
  local p b
  p="$(sc_lower "$1")"
  b="${p##*/}"
  case "$b" in
    .env|.env.*|.env*|.envrc|*.pem|*.key|*.p12|*.pfx|*.jks|*.keystore|*.ppk|\
    id_rsa*|id_dsa*|id_ecdsa*|id_ed25519*|*.tfstate|*.tfstate.*|*.tfplan|*.tfplan.*|\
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

# --- Terraform state reach (Phase 15 work order 01, incident I-12) ---------------------
# Shared by guard-dangerous.sh (recursive shell search and listing) and guard-paths.sh (Grep).
SC_STATE_ROUTE="Terraform state (*.tfstate*) must not be reached by a recursive search or listing. Name the files or directories (rg -F -n word modules/services/src), or exclude state or use a filter that cannot match it: rg -F -n word -g '!*.tfstate*' infra/terraform; rg -F -n word -g '*.tf' infra/terraform; grep -rn word --include='*.tf' infra/terraform; find infra/terraform -name '*.tf'. ls <dir> (not recursive) is allowed. Known limitation 19 in docs/agents.md lists what this check covers."

# sc_state_glob_safe <glob> : 0 when the glob cannot match a state file: its last component
# ends in a literal listed extension, or in .{a,b} with only listed extensions.
sc_state_glob_safe() {
  local v b pre items e oldifs
  v="$(sc_lower "$1")"
  case "$v" in *tfstate*|*' '*) return 1 ;; esac
  b="${v##*/}"
  case "$b" in
    *.\{*\}) pre="${b%.\{*}"; items="${b##*.\{}"; items="${items%\}}" ;;
    *.*) pre="${b%.*}"; items="${b##*.}" ;;
    *) return 1 ;;
  esac
  case "$pre" in *[,{}]*) return 1 ;; esac
  case "$items" in ''|,*|*,|*,,*|*[!a-z0-9,]*) return 1 ;; esac
  case "$b" in *.\{*\}) ;; *,*) return 1 ;; esac
  oldifs="$IFS"; IFS=,
  for e in $items; do
    case "$e" in
      scala|sbt|sc|java|tf|tfvars|hcl|sh|bash|zsh|py|rb|js|mjs|ts|md|txt|json|jsonl|yaml|yml|toml|conf|properties|xml|csv|tsv|sql|html|css|svg|avsc|log) ;;
      *) IFS="$oldifs"; return 1 ;;
    esac
  done
  IFS="$oldifs"
  return 0
}

# sc_state_type_safe <type> : 0 when the search-tool file type cannot match a state file.
sc_state_type_safe() {
  case "$1" in scala|java|py|python|sh|md|markdown|yaml|json|toml|sql|html|css|js|ts|xml|csv|txt) return 0 ;; esac
  return 1
}

# sc_state_reaches <existing dir> : 0 when a recursive read from <dir> could reach Terraform
# state: the directory is, is inside, or contains infra/terraform, or holds a *.tfstate* name
# at any depth. Fails closed (0) when that cannot be determined in time.
sc_state_reaches() {
  local d tf out rc
  d="$(sc_phys_dir "$1")" || return 0
  d="$(sc_lower "${d%/}")"
  tf="$(sc_phys_dir "$SC_PROJECT_DIR")" || return 0
  tf="$(sc_lower "${tf%/}/infra/terraform")"
  case "$d/" in "$tf"/*) return 0 ;; esac
  if [ -d "${SC_PROJECT_DIR%/}/infra/terraform" ]; then case "$tf/" in "$d"/*) return 0 ;; esac; fi
  [ "$SECONDS" -lt 10 ] || return 0
  out="$(perl -e 'alarm 4; exec @ARGV; exit 127' find -H "$1" -iname '*.tfstate*' -print 2>/dev/null)"; rc=$?
  [ -n "$out" ] && return 0
  case "$rc" in 0|1) return 1 ;; esac
  return 0
}

# sc_resolve_rel <path> <cwd> : sets SC_REL (repo-relative, lowercase-insensitive match later),
# SC_ABS (the absolute path, when known), and SC_LOC to one of:
# repo | tmp | tmplink | dev | outside | unknown
# A path with a '..' segment is always unknown, whatever prefix it starts with, so it can
# never be labelled tmp, dev, or repo. A path that passes the temp-prefix test is labelled
# tmp only when sc_tmp_phys_ok accepts its physical location; otherwise it is tmplink and
# SC_REASON says why.
sc_resolve_rel() {
  local p="$1" cwd="$2" proj abs
  SC_REL=""; SC_LOC="unknown"; SC_ABS=""
  proj="${SC_PROJECT_DIR%/}"
  [ -n "$cwd" ] || cwd="$proj"
  sc_has_dotdot "$p" && return 0
  case "$p" in
    /dev/null|/dev/stdout|/dev/stderr|/dev/fd/*|/dev/tty) SC_LOC="dev"; return 0 ;;
    '~'*) SC_LOC="unknown"; return 0 ;;
  esac
  case "$p" in
    '$tmpdir'/*|'${tmpdir}'/*|'$TMPDIR'/*|'${TMPDIR}'/*)
      abs="${TMPDIR:-/tmp}"; SC_ABS="${abs%/}/${p#*/}"
      if sc_tmp_phys_ok "$SC_ABS"; then SC_LOC="tmp"; else SC_LOC="tmplink"; fi
      return 0 ;;
    *'$'*) SC_LOC="unknown"; return 0 ;;
  esac
  case "$p" in
    /*) abs="$p" ;;
    *)  abs="${cwd%/}/${p#./}" ;;
  esac
  SC_ABS="$abs"
  local abs_lc proj_lc
  abs_lc="$(sc_lower "$abs")"; proj_lc="$(sc_lower "$proj")"
  # Repository paths are checked first so a checkout under a temp directory is still fenced.
  case "$abs_lc" in
    "$proj_lc") SC_REL="."; SC_LOC="repo" ;;
    "$proj_lc"/*) SC_REL="${abs:${#proj}+1}"; SC_LOC="repo" ;;
    *)
      if sc_is_tmp_path "$abs"; then
        if sc_tmp_phys_ok "$abs"; then SC_LOC="tmp"; else SC_LOC="tmplink"; fi
      else
        SC_LOC="outside"
      fi
      return 0 ;;
  esac
  SC_REL="${SC_REL#./}"
  case "/$SC_REL/" in
    */../*) SC_LOC="unknown" ;;
  esac
  return 0
}

# sc_is_generated_scratch <writer> <relpath> : 0 when a roster agent or the orchestrator
# may create or remove <relpath> through the shell even though no ownership entry grants it.
# Only root-level build output and IDE caches qualify: target/, .bsp/, .bloop/, .metals/,
# and .scala-build/ at the repository root. Nothing under src/, docs/, .claude/, project/,
# modules/, tests/, or any other owned tree matches; module build output such as
# modules/core/target is writable only by the module owner through the ownership map.
# Non-roster writers never qualify, so this exception can never widen the deny-all rule.
# A path that passes through a symbolic link that already exists when the hook runs never
# qualifies, so a pre-existing link named target cannot redirect writes into owned
# territory. A link created earlier in the same command is not seen (docs/agents.md,
# known limitation 10).
sc_is_generated_scratch() {
  local writer="$1" rel="$2" r cur rest part
  if [ "$writer" != "orchestrator" ] && ! sc_in_roster "$writer"; then return 1; fi
  r="$(sc_lower "$rel")"
  case "$r" in
    target|target/*|.bsp|.bsp/*|.bloop|.bloop/*|.metals|.metals/*|.scala-build|.scala-build/*) ;;
    *) return 1 ;;
  esac
  case "/$r/" in */../*|*/./*) return 1 ;; esac
  cur="${SC_PROJECT_DIR%/}"; rest="$rel"
  while [ -n "$rest" ]; do
    part="${rest%%/*}"
    if [ "$part" = "$rest" ]; then rest=""; else rest="${rest#*/}"; fi
    [ -n "$part" ] || continue
    cur="$cur/$part"
    [ -L "$cur" ] && return 1
    [ -e "$cur" ] || return 0
  done
  return 0
}

# sc_can_write <writer> <relpath> : 0 when allowed; otherwise sets SC_REASON.
# A writer that is neither "orchestrator" nor a roster agent (Claude Code built-in agent
# types such as general-purpose, claude, Explore, Plan, and any unknown name) has no write
# authority in the repository. Callers allow only the system temporary directory.
sc_can_write() {
  local writer="$1" rel="$2" res owner co map
  SC_REASON=""
  if [ "$writer" != "orchestrator" ] && ! sc_in_roster "$writer"; then
    SC_REASON="Agent type '$writer' is not in the ScholarChain agent roster (docs/agents.md). Built-in agent types never do artifact work and have no write authority in the repository, including docs/agent-runs/**; only the system temporary directory is writable. Return the result to the orchestrator, which routes artifact work to the owning roster agent."
    return 1
  fi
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
      SC_REASON="Path '$rel' is human-owned (decisions, specification, approval records, local settings). No agent or orchestrator tool call may write it; the human edits it directly."
      return 1 ;;
    generated)
      SC_REASON="Path '$rel' is generated, never written by a tool call: .claude/.last-test-run by sbt markTestRun (run 'sbt check'), evidence/<utc>-<sha12>/ by scripts/collect-evidence.sh, evidence/<name>-cloudwatch/ by the human-run scripts/archive-evidence.sh, releases/deployments/*.json by the human-run scripts/deploy.sh and scripts/rollback.sh, releases/pipeline-runs/*.json by the human-run scripts/run-bounded-pipeline.sh, and releases/load-runs/*.json by the human-run scripts/load-stores.sh. deploy-engineer writes the deployment report as releases/deployments/*.md instead."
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
