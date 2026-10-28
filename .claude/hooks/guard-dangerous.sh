#!/usr/bin/env bash
# guard-dangerous.sh - PreToolUse guard for the Bash tool.
# Owner: factory-engineer. Constitutional floor. Never weaken; only strengthen.
#
# Blocks, for every caller (orchestrator and every subagent):
#   - terraform/tofu/terragrunt apply, destroy, import, taint, state mutation, -auto-approve
#   - force pushes, history rewrites, hard resets, git clean -f, working-tree discards
#   - broad recursive deletes, disk and permission wipes, sudo
#   - destructive database, graph, and search-index commands
#   - every AWS CLI call that is not a read-only verb (delete, terminate, remove,
#     purge, scale-out, and all other mutations), plus secret and credential retrieval
#   - shell reads of .env*, keys, credential stores, and Terraform state
#   - scripts/ executions not authorized by the script-authority table
#   - executing any program file outside the approved locations (script-authority entries
#     under scripts/, and hooks and hook tests under .claude/hooks/), whether run directly,
#     through a shell, source or '.', an interpreter (python, node, ruby, perl, php, awk -f,
#     and others), an input redirect, a pipe into a shell, or xargs
#   - indirect program loading: system-binary paths with '..' segments, PATH entries other
#     than standard system directories, code-loading variables (BASH_ENV, PYTHONPATH,
#     NODE_OPTIONS, RUBYLIB, PERL5LIB, LD_PRELOAD, and others), hash -p, enable -f,
#     python -m outside a small standard-library allowlist, pytest, and interpreter
#     preload flags (ruby -r/-I, perl -I/-Mlib, node -r/--require/--import/--loader, php -c)
#   - shell writes (redirects, tee, rm, mv, cp, touch, mkdir, ln) outside the caller's
#     owned territory, and in-place editors (sed -i, perl -i, patch, dd). Agent types that
#     are not in the roster (built-ins such as general-purpose, claude, Explore, Plan, and
#     unknown names) have no write authority in the repository; that deny runs before the
#     root-level build-scratch exception (target/, .bsp/, .bloop/, .metals/, .scala-build/).
# Plus per-agent shell fences (code-reviewer: no shell; deploy-engineer and
# incident-responder: approved scripts plus read-only inspection only; subagents: no git
# mutation).
#
# Matching runs on normalized commands: lowercase, ASCII quotes and backslashes removed,
# Unicode quote-like characters and backticks either replaced by separators or deleted
# (both variants are checked), Unicode spaces turned into spaces, and zero-width
# characters deleted. Text that only mentions a dangerous command, for example
# echo 'terraform destroy' or echo ‘terraform destroy’, is also blocked.
# Exit 0 = allow, exit 2 = block with an actionable message on stderr.
set -u

. "$(dirname "$0")/lib-policy.sh"
sc_require_json_tool
set -f   # never glob-expand tokens taken from the command

INPUT="$(cat)"
TOOL="$(sc_json_get "$INPUT" .tool_name)"
[ "$TOOL" = "Bash" ] || exit 0
CMD="$(sc_json_get "$INPUT" .tool_input.command)"
[ -n "$CMD" ] || exit 0
WRITER="$(sc_writer "$INPUT")"
CWD="$(sc_json_get "$INPUT" .cwd)"
[ -n "$CWD" ] || CWD="$SC_PROJECT_DIR"

# Byte-level processing from here on, so Unicode never causes tr or sed errors.
export LC_ALL=C

# Unicode quote-like characters. Bash does not treat them as quotes, but they must never
# hide a dangerous word from matching, so they are removed before matching. Two variants
# are checked: SP (each one becomes a space) and JOIN (each one is deleted).
#   U+2018 U+2019 U+201A U+201B U+201C U+201D U+201E U+201F   single and double curly quotes
#   U+2032 U+2033 U+2035 U+2036                               primes and reversed primes
#   U+2039 U+203A U+00AB U+00BB                               angle quotation marks
#   U+00B4 U+02B9 U+02BA U+02BB U+02BC U+02C8                 acute accent and modifier letters
#   U+FF02 U+FF07 U+FF40                                      fullwidth " ' and `
#   U+300C U+300D U+301D U+301E U+301F                        CJK corner and double prime quotes
UQ_OCT='\342\200\230 \342\200\231 \342\200\232 \342\200\233 \342\200\234 \342\200\235 \342\200\236 \342\200\237
\342\200\262 \342\200\263 \342\200\265 \342\200\266 \342\200\271 \342\200\272 \302\253 \302\273
\302\264 \313\271 \313\272 \313\273 \313\274 \313\210 \357\274\202 \357\274\207 \357\275\200
\343\200\214 \343\200\215 \343\200\235 \343\200\236 \343\200\237'
# Unicode spaces become a space in both variants: U+00A0, U+2000-U+200A, U+2028, U+2029,
# U+202F, U+205F, U+3000. Zero-width characters are deleted in both variants: U+200B,
# U+200C, U+200D, U+2060, U+FEFF.
US_OCT='\302\240 \342\200\200 \342\200\201 \342\200\202 \342\200\203 \342\200\204 \342\200\205
\342\200\206 \342\200\207 \342\200\210 \342\200\211 \342\200\212 \342\200\250 \342\200\251
\342\200\257 \342\201\237 \343\200\200'
UZ_OCT='\342\200\213 \342\200\214 \342\200\215 \342\201\240 \357\273\277'
SED_SP=(-e 's/x\{0\}//'); SED_JOIN=(-e 's/x\{0\}//')
for o in $US_OCT; do c="$(printf "$o")"; SED_SP+=(-e "s/$c/ /g"); SED_JOIN+=(-e "s/$c/ /g"); done
for o in $UZ_OCT; do c="$(printf "$o")"; SED_SP+=(-e "s/$c//g"); SED_JOIN+=(-e "s/$c//g"); done
for o in $UQ_OCT; do c="$(printf "$o")"; SED_SP+=(-e "s/$c/ /g"); SED_JOIN+=(-e "s/$c//g"); done
SEP="$(printf '\001')"   # internal segment marker; stripped from commands below

# normalize <text> <backtick-replacement>: lowercase, one line, ASCII quotes and
# backslashes removed, backticks replaced, whitespace squeezed.
normalize() {
  printf '%s' "$1" | tr -d '\001\002' | tr '[:upper:]' '[:lower:]' | tr '\n\t\r' '   ' \
    | sed -e "s/\`/$2/g" | tr -d "\"'\\\\" | sed -e 's/  */ /g' -e 's/^ //' -e 's/ $//'
}
# NORM: quote-likes become spaces and backticks become command separators, so command
# substitution in backticks is inspected as its own command. NORM_JOIN: quote-likes and
# backticks are deleted, which matches the historical straight-quote behavior.
NORM="$(normalize "$(printf '%s' "$CMD" | sed "${SED_SP[@]}")" ' ; ')"
NORM_JOIN="$(normalize "$(printf '%s' "$CMD" | sed "${SED_JOIN[@]}")" '')"
# Interpreter -c strings are inspected as their own commands: "bash -c x" -> "bash -c ; x".
NORM="$(printf '%s' "$NORM" | sed -E 's/(^|[ ;&|(\/])(bash|sh|zsh|dash|ksh|fish)( +-[-a-z]+)* +-[a-z]*c[a-z]* /& ; /g')"
SHORT="$(printf '%s' "$CMD" | tr '\n' ' ' | cut -c1-240)"

block() {
  local why="$1"; shift
  sc_deny "Blocked: $why" "Command: $SHORT" "$@"
}

ROUTE_TF="Terraform changes are planned by infra-engineer and applied only through the human-approved scripts/deploy.sh path run by deploy-engineer."
ROUTE_AWS="AWS changes go through reviewed Terraform (infra-engineer) or approved scripts run by deploy-engineer after human approval. For inspection, use read-only verbs (describe-, list-, get-) or the aws-api MCP server."
ROUTE_GIT="The human commits and pushes accepted phases. Agents never rewrite history or force-push."

# grep_n <ere>: match against both normalized variants (one per line).
grep_n() { printf ' %s \n %s \n' "$NORM" "$NORM_JOIN" | grep -Eq -- "$1"; }

# --- Reviewer fence --------------------------------------------------------------
if [ "$WRITER" = "code-reviewer" ]; then
  block "code-reviewer has no shell authority." "Ask the orchestrator for test-engineer output. Report findings with their owners instead."
fi

# --- Terraform and other IaC ------------------------------------------------------
TFRE='(terraform|tofu|terragrunt)( +-[^ ]+)*'
if grep_n "(^|[^a-z0-9_.-])$TFRE +(apply|destroy|import|taint|untaint|force-unlock|run-all)( |$)"; then
  block "terraform apply, destroy, import, taint, and force-unlock are denied for every agent." "$ROUTE_TF"
fi
if grep_n "(^|[^a-z0-9_.-])$TFRE +state +(rm|mv|push|replace-provider)( |$)"; then
  block "Terraform state mutation is denied." "$ROUTE_TF"
fi
if grep_n "(^|[^a-z0-9_.-])$TFRE +workspace +delete( |$)"; then
  block "Terraform workspace deletion is denied." "$ROUTE_TF"
fi
if grep_n ' -auto-approve( |=|$)'; then
  block "-auto-approve bypasses the human plan review." "$ROUTE_TF"
fi
if grep_n '(^|[^a-z])(cdk|cdktf) +destroy( |$)|(^|[^a-z])sam +delete( |$)|(^|[^a-z])pulumi +(destroy|up)( |$)|(^|[^a-z])eksctl +delete( |$)'; then
  block "Infrastructure teardown outside Terraform is denied." "$ROUTE_TF"
fi

# --- Filesystem, disk, and privilege wipes ------------------------------------------
if grep_n '(^|[ ;&|(])(sudo|doas)( |$)'; then
  block "Privilege escalation (sudo or doas) is denied." "Agents never need root. Ask the human to run it."
fi
if grep_n '(^|[ ;&|(])(mkfs[a-z0-9.]*|wipefs|fdisk|sfdisk|shred)( |$)|diskutil +(erase|zero|secureerase|partitiondisk|reformat)|(^|[ ;&|(])dd( [^;&|]*)? of=/dev/|> ?/dev/(sd|disk|nvme|hd)'; then
  block "Disk wipe or raw device write is denied." "This never belongs in an agent workflow."
fi
if grep_n ':\(\) ?\{'; then
  block "Fork bomb pattern detected." "This never belongs in an agent workflow."
fi
if grep_n '(^|[ ;&|(])(chmod|chown|chgrp)( +-[a-z]*)* +-[a-z]*r[a-z]*( [^;&|]*)? (/|~|~/|\.|\./|\.\.|\$home|/\*)( |$)'; then
  block "Recursive permission or ownership change on a broad path is denied." "Change permissions only on specific owned files."
fi
if grep_n '(^|[ ;&|(])chmod( [^;&|]*)? (0?777|a\+rwx|ugo\+rwx)( |$)'; then
  block "World-writable permissions are denied." "Use the narrowest mode, for example chmod +x on an owned script."
fi

# --- Destructive database, graph, and index commands ---------------------------------
if grep_n '(^|[^a-z])drop +(table|database|schema|keyspace|index|graph)( |$)|truncate +table|delete +from|\.drop\(\)|detach +delete|initiatedatabasereset|performdatabasereset|resetdatabase|flushall|flushdb'; then
  block "Destructive database, graph, or index command." "Data destruction needs explicit human approval and an approved script. See the escalation policy in docs/agents.md."
fi
if grep_n '(^|[ ;&|(])curl( [^;&|]*)? (-x ?|--request ?)(delete|put|patch|post)( |$)'; then
  if [ "$WRITER" = "deploy-engineer" ] || [ "$WRITER" = "incident-responder" ] || grep_n '(-x ?|--request ?)delete( |$)'; then
    block "Mutating HTTP request (DELETE, or a write verb from an operator agent)." "Search-index and graph data changes go through storage loaders and approved scripts."
  fi
fi

# --- Shell-level secret access --------------------------------------------------------
if grep_n '(^|[ ;&|(])(printenv|compgen +-v|export +-p|declare +-[a-z]*[px])( |$)|(^ ?|[;&|(] ?)env( *$| *[;&|])|/proc/[^ ]*/environ|(^|[ ;&|(])gh +auth +token|git +credential|credential\.helper|security +find-(generic|internet)-password'; then
  block "Dumping the environment or credential stores is denied." "Secrets reach ScholarChain only through AWS Secrets Manager or approved placeholders."
fi

# --- Tokenized checks ---------------------------------------------------------------
READERS=" cat less more head tail grep egrep fgrep rg ag awk gawk sed cut base64 xxd od hexdump strings source . cp scp rsync tar zip unzip openssl gpg vim vi nvim nano emacs code open bat nl tac sort uniq diff cmp jq yq python python3 node ruby perl php sqlite3 xargs "

CONTM="$(printf '\002')"
split_segs() {
  # A ')' directly followed by a word character marks the next segment as the rest of a
  # word that starts with a command substitution, for example $(dirname x)/run.
  printf '%s' "$1" | sed -E "s/\)([^ ;&|()])/)$CONTM\1/g" | tr ';|&()' '\n\n\n\n\n'
}
SEGS="$(split_segs "$NORM")"
if [ "$NORM_JOIN" != "$NORM" ]; then
  # Inspect the JOIN variant too. The marker line resets the tracked working directory.
  SEGS="$SEGS
$SEP
$(split_segs "$NORM_JOIN")"
fi
EFF_CWD="$CWD"

is_flag() { case "$1" in -*) return 0 ;; esac; return 1; }
is_assign() { case "$1" in [a-z_]*=*) case "${1%%=*}" in *[!a-z0-9_]*) return 1 ;; esac; return 0 ;; esac; return 1; }

# Standard system binary directories. A command word in one of them may run by absolute
# path, and PATH may contain only these directories. A path with a '..' segment never
# qualifies, so /bin/../anything cannot borrow the allowlist.
SYSDIRS="/bin /sbin /usr/bin /usr/sbin /usr/libexec /usr/local/bin /opt/homebrew/bin /library/developer/commandlinetools/usr/bin /applications/xcode.app/contents/developer/usr/bin"
has_dotdot() { case "$1" in ..|../*|*/..|*/../*) return 0 ;; esac; return 1; }
is_sysbin() {
  local d
  has_dotdot "$1" && return 1
  for d in $SYSDIRS; do case "$1" in "$d"/?*) return 0 ;; esac; done
  return 1
}

ROUTE_PATH="Run standard tools by name or from the system directories ($SYSDIRS), and approved scripts by their literal repository path. PATH may name only those system directories and the existing \$PATH, so a bare command name can never resolve to a file outside the approved locations."
# path_check <value> : PATH may contain only system directories and $PATH itself. An empty
# entry means the current directory and is refused.
path_check() {
  local v="$1" e d okd oldifs
  case "$v" in ''|:*|*:|*::*) block "PATH value '$v' has an empty entry, which means the current directory." "$ROUTE_PATH" ;; esac
  oldifs="$IFS"; IFS=:
  for e in $v; do
    IFS="$oldifs"
    okd=0
    case "$e" in
      '$path'|'${path}') okd=1 ;;
      *)
        if ! has_dotdot "$e"; then
          for d in $SYSDIRS; do case "$e" in "$d"|"$d"/) okd=1 ;; esac; done
        fi ;;
    esac
    [ "$okd" = 1 ] || block "PATH entry '$e' is not a standard system directory, so a bare command name could run a file outside the approved locations." "$ROUTE_PATH"
    IFS=:
  done
  IFS="$oldifs"
}
# assign_check <token> : environment assignments that change where programs or code load from.
assign_check() {
  local t="$1" name val
  case "$t" in [a-z_]*=*) ;; *) return 0 ;; esac
  name="${t%%=*}"; name="${name%+}"
  case "$name" in ''|*[!a-z0-9_]*) return 0 ;; esac
  val="${t#*=}"
  case "$name" in
    path) case "$t" in path+=*) val="\$path$val" ;; esac; path_check "$val" ;;
    bash_env|zdotdir|pythonpath|pythonstartup|pythonhome|pythonuserbase|rubylib|rubyopt|perl5lib|perllib|perl5opt|node_path|node_options|ld_preload|ld_library_path|dyld_insert_libraries|dyld_library_path|dyld_framework_path)
      block "Setting ${name} makes a shell or interpreter load code from '$val', which policy cannot inspect." "$ROUTE_EXEC" ;;
  esac
  return 0
}

check_target() {
  # check_target <path> <what>
  local p="$1" what="$2"
  case "$p" in '') return 0 ;; esac
  # A '..' segment is refused before every allow decision (temporary directory, /dev,
  # build scratch, ownership), because /tmp/../../<repo>/x passes a temp-prefix test.
  if sc_has_dotdot "$p"; then
    block "$what targets '$p', which contains a '..' segment and can leave the temporary directory or the caller's territory." "Use a literal path without '..' (inside the repository, or under the system temporary directory)."
  fi
  case "$p" in -*) return 0 ;; esac
  sc_resolve_rel "$p" "$EFF_CWD"
  case "$SC_LOC" in
    tmp|dev) return 0 ;;
    tmplink) block "$what targets '$p', which is under the temporary directory but does not physically land on an ordinary temporary file." "$SC_REASON" ;;
    outside) block "$what targets '$p', which is outside the repository." "Write outside the repo only under the system temporary directory." ;;
    unknown) block "$what targets '$p', which cannot be resolved to a literal repository path." "Use a literal repository path, or use the Write and Edit tools so the ownership fence applies." ;;
  esac
  # The non-roster deny runs first, so no exception below can reach a non-roster writer.
  if [ "$WRITER" != "orchestrator" ] && ! sc_in_roster "$WRITER"; then
    sc_can_write "$WRITER" "$SC_REL"
    block "$what would modify '$SC_REL', but '$WRITER' has no write authority in the repository." "$SC_REASON"
  fi
  sc_is_generated_scratch "$WRITER" "$SC_REL" && return 0
  if ! sc_can_write "$WRITER" "$SC_REL"; then
    block "$what would modify '$SC_REL' outside the territory of '$WRITER'." "$SC_REASON"
  fi
}

ln_sources_check() {
  # ln_sources_check : when ln's destination (the last operand) is in the temporary
  # directory, every source operand must physically resolve under a temp root, outside the
  # repository, and not to a multiply hard-linked file. This covers both 'ln -s' (a link in
  # temp that leads into the repository) and hard 'ln' (a second name for a repository
  # file). A symbolic source that is relative is read against the link's directory, as ln
  # does; with -r or a hard link, against the current directory. Fails closed.
  local a sym=0 relf=0 last="" dabs base sabs k nops=0 pl
  for a in "${ARGS[@]}"; do
    case "$a" in
      --target-directory*|--no-target-directory)
        block "ln $a hides which operand is the destination." "Give the destination as the last operand." ;;
      --symbolic) sym=1 ;;
      --relative) relf=1 ;;
      --*) ;;
      -*t*) block "ln $a hides which operand is the destination." "Give the destination as the last operand." ;;
      -*) case "$a" in *s*) sym=1 ;; esac; case "$a" in *r*) relf=1 ;; esac ;;
      *) last="$a"; nops=$((nops+1)) ;;
    esac
  done
  [ "$nops" -ge 2 ] || return 0
  sc_resolve_rel "$last" "$EFF_CWD"
  [ "$SC_LOC" = "tmp" ] || return 0
  dabs="$(sc_phys_path "$SC_ABS")" || block "ln destination '$last' cannot be resolved physically." "Use a literal destination path under the system temporary directory."
  if [ "$sym" = 1 ] && [ "$relf" = 0 ]; then
    if [ -d "$dabs" ]; then base="$dabs"; else base="${dabs%/*}"; fi
  else
    base="$EFF_CWD"
  fi
  k=0
  for a in "${ARGS[@]}"; do
    is_flag "$a" && continue
    k=$((k+1)); [ "$k" -lt "$nops" ] || break
    if sc_has_dotdot "$a"; then
      block "ln source '$a' contains a '..' segment, so where a link in the temporary directory leads cannot be verified." "Use a literal source path under the system temporary directory."
    fi
    case "$a" in
      '$tmpdir'/*|'${tmpdir}'/*) sabs="${TMPDIR:-/tmp}"; sabs="${sabs%/}/${a#*/}" ;;
      *'$'*|'~'*) block "ln source '$a' cannot be resolved to a literal path." "Use a literal source path under the system temporary directory." ;;
      /*) sabs="$a" ;;
      *) sabs="${base%/}/${a#./}" ;;
    esac
    pl="$(sc_lower "${SC_PROJECT_DIR%/}")"
    case "$(sc_lower "$sabs")" in
      "$pl"|"$pl"/*) block "ln would make '$last' in the temporary directory lead to the repository path '$a'." "Links and hard links from the temporary directory into the repository bypass the ownership fence. Copy the file instead (cp), or work on a new temporary file." ;;
    esac
    if ! sc_tmp_phys_ok "$sabs"; then
      block "ln source '$a' does not physically resolve to an ordinary file under the system temporary directory." "$SC_REASON" "Links in the temporary directory may point only to other temporary files."
    fi
  done
  return 0
}

into_dir_check() {
  # into_dir_check <what> : when the last operand of cp, mv, install, or ln is an existing
  # directory in the temporary directory, the command writes <dir>/<source basename>.
  # Each such entry is checked like any other write target, so an existing link or hard
  # link with that name cannot carry the write into the repository.
  local a b k=0 nops=0 last="" dabs
  for a in "${ARGS[@]}"; do is_flag "$a" || { last="$a"; nops=$((nops+1)); }; done
  [ "$nops" -ge 2 ] || return 0
  sc_resolve_rel "$last" "$EFF_CWD"
  [ "$SC_LOC" = "tmp" ] || return 0
  dabs="$(sc_phys_path "$SC_ABS")" || block "$1 destination '$last' cannot be resolved physically." "Use a literal destination path under the system temporary directory."
  [ -d "$dabs" ] || return 0
  for a in "${ARGS[@]}"; do
    is_flag "$a" && continue
    k=$((k+1)); [ "$k" -lt "$nops" ] || break
    b="$a"; while [ "${#b}" -gt 1 ] && [ "${b%/}" != "$b" ]; do b="${b%/}"; done
    b="${b##*/}"
    [ -n "$b" ] || continue
    check_target "${dabs%/}/$b" "$1"
  done
  return 0
}

ROUTE_EXEC="Executable locations: scripts listed in the script-authority table of docs/agents.md, and the control-plane hooks and hook tests under .claude/hooks/. Phase evidence under docs/agent-runs/** is never executable. To add a script, route to infra-engineer (authoring) and factory-engineer (authority entry) for human ratification."

exec_check() {
  # exec_check <path> <token-index> : the path is about to be executed as a program.
  local p="$1" idx="$2" rl auth ex needenv envv k
  sc_resolve_rel "$p" "$EFF_CWD"
  case "$SC_LOC" in
    repo) ;;
    tmp) block "Executing '$p' from the temporary directory is denied." "$ROUTE_EXEC" ;;
    dev) block "Executing a program from '$p' is denied; policy cannot inspect it." "$ROUTE_EXEC" ;;
    outside) block "Executing '$p' is denied: it is outside the approved script locations." "$ROUTE_EXEC" ;;
    *) block "Executing '$p' is denied: it cannot be resolved to a literal repository path." "$ROUTE_EXEC" ;;
  esac
  rl="$(sc_lower "$SC_REL")"
  case "$rl" in
    .claude/hooks/*.sh) return 0 ;;
    scripts/*) ;;
    *) block "Executing '$SC_REL' is denied: it is not an approved script location." "$ROUTE_EXEC" ;;
  esac
  ISSCRIPT=1
  auth="$(sc_script_authority "$SC_REL")" || block "'$SC_REL' is not listed in the script-authority table." "Only scripts listed in docs/agents.md may be executed. Route to factory-engineer to propose an entry."
  ex="${auth%% *}"; needenv="${auth##* }"
  case "$ex" in
    none) block "'$SC_REL' requires explicit human invocation outside Claude Code." "Cleanup lists resources first and needs human confirmation (docs/agents.md)." ;;
    \*) ;;
    *) case ",$ex," in *",$WRITER,"*) ;; *) block "'$WRITER' is not authorized to execute '$SC_REL' (authorized: $ex)." "Return BLOCKED-ON with the authorized agent as owner." ;; esac ;;
  esac
  if [ "$needenv" = "yes" ]; then
    envv=""; k=$((idx+1))
    while [ "$k" -lt "$N" ]; do
      case "${TOK[$k]}" in
        --env) envv="${TOK[$((k+1))]:-}"; break ;;
        --env=*) envv="${TOK[$k]#--env=}"; break ;;
      esac
      k=$((k+1))
    done
    [ -n "$envv" ] || block "'$SC_REL' must be invoked with --env <approved-environment>." "Approved environments are listed in docs/agents.md."
    sc_env_approved "$envv" || block "Environment '$envv' is not an approved environment." "Approved environments are listed in docs/agents.md. Adding one needs human ratification."
  fi
  return 0
}

# python -m runs a module found on sys.path, which starts with the current directory, so
# any module name can resolve to a repository file. Only these standard-library modules,
# which read data but never run a program file, are allowed, and only when the current
# directory holds nothing that could shadow them.
PY_MODULES="json.tool base64 gzip zipfile tarfile calendar platform sysconfig uuid timeit ast dis tokenize"
pymod_check() {
  # pymod_check <module>
  local m="$1" top okm x
  m="${m%%[ ;&|]*}"
  case "$m" in
    pytest|py.test|unittest|unittest.*|nose|nose2)
      block "python -m $m discovers and runs repository files as test code, which policy cannot inspect." "ScholarChain tests run through sbt check. $ROUTE_EXEC" ;;
    runpy|pdb|cprofile|profile|trace|doctest)
      block "python -m $m runs a program file or module chosen by its arguments, which policy cannot inspect." "$ROUTE_EXEC" ;;
  esac
  okm=0
  for x in $PY_MODULES; do [ "$m" = "$x" ] && okm=1; done
  [ "$okm" = 1 ] || block "python -m '$m' is not an allowed module, and python -m can run any module file reachable from the current directory." "Allowed modules: $PY_MODULES. Use inline code (python3 -c) or an approved script. $ROUTE_EXEC"
  top="${m%%.*}"
  if [ -e "${EFF_CWD%/}/$top" ] || [ -e "${EFF_CWD%/}/$top.py" ]; then
    block "python -m $m would load '$top' from the current directory '$EFF_CWD' instead of the standard library." "$ROUTE_EXEC"
  fi
  return 0
}

# Redirection targets (>, >>, N>, &>), excluding fd duplication like 2>&1.
# check_redirs <text> : check every redirect target in <text> against EFF_CWD. It runs once
# on the whole command (initial directory) and again on each segment that follows a cd, so
# a relative redirect after 'cd <dir>' is judged where it will land.
check_redirs() {
  local R
  while read -r R; do
    [ -n "$R" ] || continue
    case "$R" in *[!0-9]*) ;; *) continue ;; esac   # numeric comparisons such as $1>5
    case "$R" in =*|\$[0-9]*|\$nf|\$nr) continue ;; esac   # awk comparisons such as NR>=2, $3>$2
    check_target "$R" "Output redirection"
  done <<EOF
$(printf ' %s \n' "$1" | grep -oE '[0-9&]?>>?\|? ?[^ ;&|<>()]+' | sed -e 's/^[0-9&]\{0,1\}>\{1,2\}|\{0,1\} \{0,1\}//')
EOF
}
check_redirs "$NORM
$NORM_JOIN"

aws_classify() {
  local svc="$1" op="$2"
  [ -n "$svc" ] || return 0
  case "$svc" in help) return 0 ;; esac
  case "$op" in help|'') [ "$svc" = "configure" ] || return 0 ;; esac
  case "$svc" in
    configure|sso|login)
      block "aws $svc touches local AWS credentials." "Credentials are configured by the human outside Claude Code." ;;
  esac
  case "$svc $op" in
    "secretsmanager get-secret-value"|"secretsmanager batch-get-secret-value"|ssm\ get-parameter*|\
    "ecr get-login-password"|"ecr get-authorization-token"|"ecr-public get-login-password"|\
    "sts get-session-token"|"sts get-federation-token"|sts\ assume-role*|"codeartifact get-authorization-token"|\
    "rds generate-db-auth-token"|"kms decrypt"|kms\ generate-data-key*|"cognito-identity get-credentials-for-identity"|"sso get-role-credentials")
      block "aws $svc $op retrieves secret or credential material." "Secrets are injected at runtime from Secrets Manager by the deployed roles, never read by agents." ;;
  esac
  if [ "$svc" = "s3" ]; then
    case "$op" in
      ls) return 0 ;;
      rb|rm) block "aws s3 $op is a destructive S3 operation (bucket removal or object deletion, including --recursive)." "$ROUTE_AWS" ;;
      *) block "aws s3 $op mutates S3 or creates access URLs." "$ROUTE_AWS" ;;
    esac
  fi
  case "$op" in
    describe-*|list-*|get-*|head-*|batch-get-*|lookup-*|search-*|query|query-*|scan|filter-log-events|tail|wait|validate-*|estimate-*|simulate-*)
      return 0 ;;
  esac
  case "$svc $op" in
    *" delete-"*|*" delete"|*" batch-delete-"*|*" terminate-"*|*" remove-"*|*" purge-"*|*" schedule-key-deletion"|*" disable-key"|*" deregister-"*|*" detach-"*|*" revoke-"*|*" cancel-"*|*" stop-"*)
      block "aws $svc $op is a destructive AWS operation (delete, terminate, remove, purge, or similar)." "$ROUTE_AWS" "Destructive operations require explicit human approval per docs/agents.md." ;;
    "emr modify-instance-groups"|"emr modify-instance-fleet"|"emr put-managed-scaling-policy"|"emr add-instance-groups"|"emr add-instance-fleet"|"emr run-job-flow"|"emr put-auto-scaling-policy"|\
    "ecs update-service"|"application-autoscaling register-scalable-target"|"application-autoscaling put-scaling-policy"|"autoscaling set-desired-capacity"|"autoscaling update-auto-scaling-group")
      block "aws $svc $op is a scale or capacity change." "$ROUTE_AWS" "Expensive scale changes need human cost approval per docs/agents.md." ;;
  esac
  block "aws $svc $op is not a read-only AWS operation." "$ROUTE_AWS"
}

operator_allowed() {
  # operator_allowed <cmd> <index>: read-only inspection for deploy-engineer and incident-responder
  local c="$1" i="$2" a sub
  case "$c" in
    cd|ls|cat|head|tail|wc|grep|egrep|fgrep|rg|jq|shasum|sha256sum|md5|md5sum|date|pwd|echo|printf|test|\[|true|false|sort|uniq|cut|tr|column|basename|dirname|realpath|stat|file|diff|aws|which|type) return 0 ;;
    find)
      for a in "${TOK[@]}"; do case "$a" in -delete|-exec|-execdir|-ok|-okdir|-fprint*|-fls) return 1 ;; esac; done
      return 0 ;;
    curl)
      local prev=""
      for a in "${TOK[@]}"; do
        case "$a" in -d|--data*|-f|--form*|-t|--upload-file|-o|--output|-o?*|-x?*|--request=*) return 1 ;; esac
        case "$prev" in -x|--request) case "$a" in get|head) ;; *) return 1 ;; esac ;; esac
        prev="$a"
      done
      return 0 ;;
    git)
      sub="$GIT_SUB"
      case "$sub" in
        status|log|diff|show|rev-parse|describe|ls-files|blame|shortlog|remote|cat-file) return 0 ;;
        config) for a in "${TOK[@]}"; do case "$a" in --get|--get-all|--list|-l) return 0 ;; esac; done; return 1 ;;
        branch|tag) for a in "${TOK[@]:$((i+2))}"; do case "$a" in --list|-l|-a|-r|--show-current|--contains|--points-at) ;; *) return 1 ;; esac; done; return 0 ;;
      esac
      return 1 ;;
  esac
  return 1
}

while read -r SEG; do
  [ -n "$SEG" ] || continue
  if [ "$SEG" = "$SEP" ]; then EFF_CWD="$CWD"; continue; fi
  CONT=0
  case "$SEG" in "$CONTM"*) SEG="${SEG#"$CONTM"}"; CONT=1 ;; esac
  XARGS_SEEN=0
  TOK=($SEG)
  GIT_SUB=""
  N=${#TOK[@]}
  [ "$N" -gt 0 ] || continue

  # Secret paths anywhere in the segment.
  FIRST="${TOK[0]}"
  READER=0; case "$READERS" in *" $FIRST "*) READER=1 ;; esac
  for T in "${TOK[@]}"; do
    T2="${T#<}"; T2="${T2#@}"; T2="${T2##*=}"; T2="${T2#file://}"
    case "$T2" in ''|-*) continue ;; esac
    if [ "$READER" = 1 ] || case "$T2" in */*|*.*) true ;; *) false ;; esac; then
      if sc_is_secret_path "$T2"; then
        block "Shell access to secret material '$T2' is denied (.env*, keys, credential stores, Terraform state)." \
              "Secrets reach ScholarChain only through AWS Secrets Manager or approved placeholders. Ask the human for a non-secret placeholder."
      fi
    fi
  done

  # AWS CLI invocations anywhere in the segment.
  i=0
  while [ "$i" -lt "$N" ]; do
    T="${TOK[$i]}"; T="${T#\$}"
    case "$T" in
      aws|*/aws)
        j=$((i+1)); SVC=""; OP=""
        while [ "$j" -lt "$N" ]; do
          A="${TOK[$j]}"
          case "$A" in
            --profile|--region|--output|--endpoint-url|--color|--ca-bundle|--cli-read-timeout|--cli-connect-timeout|--cli-binary-format|--query) j=$((j+2)); continue ;;
            -*) j=$((j+1)); continue ;;
          esac
          if [ -z "$SVC" ]; then SVC="$A"; else OP="$A"; break; fi
          j=$((j+1))
        done
        aws_classify "$SVC" "$OP" ;;
    esac
    i=$((i+1))
  done

  # Git floor and subagent git fence.
  i=0
  while [ "$i" -lt "$N" ]; do
    if [ "${TOK[$i]}" = "git" ]; then
      j=$((i+1))
      while [ "$j" -lt "$N" ]; do
        case "${TOK[$j]}" in
          -c|-C|--git-dir|--work-tree|--namespace) j=$((j+2)) ;;
          -*) j=$((j+1)) ;;
          *) break ;;
        esac
      done
      SUB="${TOK[$j]:-}"
      REST=" ${TOK[*]:$((j+1))} "
      case "$SUB" in
        push)
          case "$REST" in
            *" --force"*|*" -f "*|*" --mirror "*|*" --delete "*|*" -d "*|*" --prune "*|*" +"*|*" :"*)
              block "Force push, mirror push, or remote ref deletion is denied." "$ROUTE_GIT" ;;
          esac
          for A in $REST; do case "$A" in --*) ;; -*f*) block "Force push (short flag $A) is denied." "$ROUTE_GIT" ;; esac; done ;;
        reset)
          case "$REST" in *" --hard"*|*" --merge"*|*" --keep"*) block "git reset --hard discards work." "$ROUTE_GIT" ;; esac ;;
        clean)
          for A in $REST; do case "$A" in --force|-*f*) case "$A" in --*) [ "$A" = "--force" ] && block "git clean -f deletes untracked files." "$ROUTE_GIT" ;; *) block "git clean -f deletes untracked files." "$ROUTE_GIT" ;; esac ;; esac; done ;;
        checkout|restore)
          case "$REST" in *" . "*|*" -- . "*|*" --force "*|*" -f "*|*" --worktree "*) block "Discarding working-tree changes is denied." "$ROUTE_GIT" ;; esac ;;
        filter-branch|filter-repo|replace) block "History rewriting is denied." "$ROUTE_GIT" ;;
        update-ref) case "$REST" in *" -d "*) block "Ref deletion is denied." "$ROUTE_GIT" ;; esac ;;
        reflog) case "$REST" in *" expire "*|*" delete "*) block "Reflog expiry is denied." "$ROUTE_GIT" ;; esac ;;
        gc) case "$REST" in *"--prune"*) block "git gc --prune is denied." "$ROUTE_GIT" ;; esac ;;
        stash) case "$REST" in *" drop "*|*" clear "*) block "Dropping stashes is denied." "$ROUTE_GIT" ;; esac ;;
        branch) case "$REST" in *" -d "*|*" -D "*|*" --delete "*|*" -f "*|*" --force "*) block "Branch deletion or forced branch moves are denied." "$ROUTE_GIT" ;; esac ;;
      esac
      if [ "$WRITER" != "orchestrator" ]; then
        case "$SUB" in
          commit|push|reset|checkout|switch|restore|stash|apply|am|rebase|merge|cherry-pick|revert|clean|rm|mv|gc|update-ref|reflog|worktree|add|notes|submodule|clone|init|pull|fetch)
            block "Subagent '$WRITER' may not run 'git $SUB'. Git state changes belong to the human." "$ROUTE_GIT" ;;
          tag|branch)
            for A in ${TOK[*]:$((j+1))}; do case "$A" in --list|-l|-a|-r|--show-current|--contains|--points-at) ;; *) block "Subagent '$WRITER' may not create or move git $SUB refs." "$ROUTE_GIT" ;; esac; done ;;
        esac
      fi
      GIT_SUB="$SUB"
    fi
    i=$((i+1))
  done

  # Find the command word after assignments and wrappers.
  # Prefix assignments (NAME=value, NAME+=value) are checked for PATH and code-loading
  # variables. A wrapper named by absolute system path (/usr/bin/env) counts as the wrapper.
  ci=0; INENV=0
  while [ "$ci" -lt "$N" ]; do
    T="${TOK[$ci]}"
    case "$T" in
      [a-z_]*=*)
        AN="${T%%=*}"; AN="${AN%+}"
        case "$AN" in ''|*[!a-z0-9_]*) ;; *) assign_check "$T"; ci=$((ci+1)); continue ;; esac ;;
    esac
    if [ "$INENV" = 1 ]; then
      case "$T" in
        -u|-c|--unset|--chdir) ci=$((ci+2)); continue ;;
        -p) path_check "${TOK[$((ci+1))]:-}"; ci=$((ci+2)); continue ;;
        -*) ci=$((ci+1)); continue ;;
      esac
    fi
    W="$T"; if is_sysbin "$T"; then W="${T##*/}"; fi
    case "$W" in
      env) INENV=1; ci=$((ci+1)); continue ;;
      command|builtin|exec|eval|nohup|time|then|do|else|if|while|until|'!'|'{'|'}'|'$') ci=$((ci+1)); continue ;;
      nice|timeout|xargs)
        ci=$((ci+1))
        while [ "$ci" -lt "$N" ] && is_flag "${TOK[$ci]}"; do ci=$((ci+1)); done
        if [ "$W" = "timeout" ]; then ci=$((ci+1)); fi
        if [ "$W" = "xargs" ]; then XARGS=1; XARGS_SEEN=1; fi
        continue ;;
    esac
    break
  done
  [ "$ci" -lt "$N" ] || continue
  C="${TOK[$ci]}"
  GIT_SUB="${GIT_SUB:-}"
  ARGS=("${TOK[@]:$((ci+1))}")

  # Builtins that change how command names resolve or what code a shell loads.
  case "$C" in
    export|readonly|declare|typeset|local)
      for A in "${ARGS[@]}"; do assign_check "$A"; done ;;
    hash)
      for A in "${ARGS[@]}"; do case "$A" in --*) ;; -*p*) block "hash -p binds a command name to an arbitrary file." "$ROUTE_PATH" ;; esac; done ;;
    enable)
      for A in "${ARGS[@]}"; do case "$A" in --*) ;; -*f*) block "enable -f loads a shell builtin from a shared-object file." "$ROUTE_EXEC" ;; esac; done ;;
    pytest|py.test)
      block "$C discovers and runs repository files as test code, which policy cannot inspect." "ScholarChain tests run through sbt check. $ROUTE_EXEC" ;;
  esac

  # Track cd so relative targets resolve correctly.
  if [ "$C" = "cd" ]; then
    D="${ARGS[0]:-}"
    case "$D" in
      ''|-|'~'*|*'$'*) EFF_CWD="$SC_PROJECT_DIR" ;;
      /*) EFF_CWD="$D" ;;
      *) EFF_CWD="${EFF_CWD%/}/$D" ;;
    esac
    continue
  fi
  # After a cd, relative redirect targets in this segment land under the new directory.
  if [ "$EFF_CWD" != "$CWD" ]; then check_redirs "$SEG"; fi

  # Broad recursive deletes.
  if [ "$C" = "rm" ]; then
    REC=0; NT=0
    for A in "${ARGS[@]}"; do
      case "$A" in
        --recursive) REC=1 ;;
        --*) ;;
        -*r*) REC=1 ;;
        -*) ;;
        *) NT=$((NT+1))
           case "$A" in
             /|/\*|'~'|'~/'|'~/*'|'$home'|'$home/'|'${home}'|.|./|..|../|\*|./\*|.git|.git/|.claude|.claude/)
               block "rm on a broad path ('$A') is denied." "Delete only specific paths you own." ;;
           esac ;;
      esac
    done
    if [ "$REC" = 1 ] && [ "$NT" = 0 ]; then
      block "Recursive rm with targets that cannot be seen (for example via xargs) is denied." "Delete only specific literal paths you own."
    fi
  fi
  if [ "$C" = "find" ]; then
    for A in "${ARGS[@]}"; do case "$A" in -delete|-exec|-execdir|-ok|-okdir)
      [ "$A" = "-delete" ] && block "find -delete is denied." "Delete only specific literal paths you own."
      case " ${ARGS[*]} " in *" rm "*|*" shred "*|*" unlink "*) block "find -exec rm is denied." "Delete only specific literal paths you own." ;; esac ;;
    esac; done
  fi
  if [ "${XARGS:-0}" = 1 ]; then
    case "$C" in rm|rmdir|unlink|shred|mv|truncate) block "xargs $C hides its targets from policy checks." "Operate on literal paths you own." ;; esac
  fi
  XARGS=0

  # In-place editors bypass the ownership fence on the Edit tool.
  case "$C" in
    sed|gsed)
      for A in "${ARGS[@]}"; do case "$A" in -i*|--in-place*|-[a-z]*i) block "sed -i edits files outside the ownership fence." "Use the Edit tool so ownership is checked." ;; esac; done ;;
    perl)
      for A in "${ARGS[@]}"; do case "$A" in -i*|-[a-z]*i*) case "$A" in -e|-n|-p|-l) ;; *) block "perl -i edits files outside the ownership fence." "Use the Edit tool so ownership is checked." ;; esac ;; esac; done ;;
    patch|ed|ex|dd|truncate)
      block "$C modifies files outside the ownership fence." "Use the Write and Edit tools so ownership is checked." ;;
  esac

  # Write operands of file-mutating commands must be in the caller's territory.
  case "$C" in
    rm|rmdir|unlink|touch|mkdir|mv|tee)
      for A in "${ARGS[@]}"; do is_flag "$A" || check_target "$A" "$C"; done
      [ "$C" = "mv" ] && into_dir_check "$C" ;;
    cp|ln|install|rsync)
      LAST=""; for A in "${ARGS[@]}"; do is_flag "$A" || LAST="$A"; done
      [ -n "$LAST" ] && check_target "$LAST" "$C"
      [ "$C" = "rsync" ] || into_dir_check "$C"
      [ "$C" = "ln" ] && ln_sources_check ;;
    chmod|chown|chgrp)
      K=0; for A in "${ARGS[@]}"; do is_flag "$A" && continue; K=$((K+1)); [ "$K" -gt 1 ] && check_target "$A" "$C"; done ;;
  esac

  # Program-file execution authority. A file may be executed as a program (directly, by a
  # shell, by source or '.', or by an interpreter) only when it is a scripts/ entry in the
  # script-authority table, or a control-plane hook or hook test under .claude/hooks/.
  # Phase evidence (docs/agent-runs/**), other repository files, the temporary directory,
  # and every other location are refused. Standard system binaries may run by absolute path.
  ISSCRIPT=0
  CB="${C##*/}"
  # A command word containing '/' is a direct execution when it uses an explicit path form
  # (/, ./, ../, ~, $), names a scripts/ entry, has a script extension, or names an existing
  # file. Other slash-bearing words (regex fragments split out of quoted text, globs over
  # non-script files) are not executions. A segment that continues a word starting with a
  # command substitution, for example $(dirname x)/run, is not treated as a command word.
  DIRECT=0
  case "$C" in
    '<'*|'>'*|[0-9]'>'*|'&>'*) ;;
    /*/..|/*/../*|/..|/../*)
      block "Command path '$C' contains a '..' segment, so it cannot use the system-binary allowlist." "$ROUTE_EXEC" ;;
    /bin/*|/sbin/*|/usr/bin/*|/usr/sbin/*|/usr/libexec/*|/usr/local/bin/*|/opt/homebrew/bin/*|\
    /library/developer/commandlinetools/usr/bin/*|/applications/xcode.app/contents/developer/usr/bin/*) ;;
    /*|./*|../*|'~'*|'$'*|scripts/*) DIRECT=1 ;;
    */*.sh|*/*.bash|*/*.zsh|*/*.ksh|*/*.command|*/*.py|*/*.rb|*/*.pl|*/*.js|*/*.mjs|*/*.cjs|*/*.php|*/*.lua|*/*.ps1|*/*.sc) DIRECT=1 ;;
    */*)
      sc_resolve_rel "$C" "$EFF_CWD"
      if [ "$SC_LOC" = "repo" ] && [ -f "$SC_PROJECT_DIR/$SC_REL" ]; then DIRECT=1; fi ;;
  esac
  if [ "$DIRECT" = 1 ] && ! { [ "$CONT" = 1 ] && [ "$ci" = 0 ]; }; then
    exec_check "$C" "$ci"
  fi
  PF=""; PFIDX=-1; INLINE=0; INFO=0; STDINP=0; ITYPE=""
  case "$CB" in
    bash|sh|zsh|dash|ksh|fish) ITYPE=shell ;;
    source|.) ITYPE=source ;;
    python*|pypy*) ITYPE=python ;;
    node|nodejs) ITYPE=node ;;
    ruby|perl|php|lua|osascript|rscript|tclsh|groovy|pwsh|powershell) ITYPE=other ;;
    awk|gawk|mawk|nawk) ITYPE=awk ;;
  esac
  if [ -n "$ITYPE" ]; then
    if [ "${XARGS_SEEN:-0}" = 1 ]; then
      block "xargs $CB hides the program it runs from policy checks." "Run approved scripts by literal path."
    fi
    # Flags that make an interpreter load code from a file before or instead of its program.
    k=$((ci+1))
    while [ "$k" -lt "$N" ]; do
      A="${TOK[$k]}"
      case "$ITYPE:$CB:$A" in
        other:ruby:--*) ;;
        other:ruby:-*r*|other:ruby:-*i*)
          block "ruby $A requires a library, adds a load path, or edits files in place, outside policy checks." "$ROUTE_EXEC" ;;
        other:perl:-mlib*|other:perl:-m-lib*)
          block "perl $A adds a module load path that policy cannot inspect." "$ROUTE_EXEC" ;;
        other:php:-c*|other:php:*auto_prepend_file*|other:php:*auto_append_file*|other:php:*include_path*)
          block "php $A makes php load code from a file policy cannot inspect." "$ROUTE_EXEC" ;;
        node:*:-r|node:*:-r?*|node:*:--require*|node:*:--import*|node:*:--loader*|node:*:--experimental-loader*|node:*:--env-file*)
          block "node $A preloads code or environment from a file policy cannot inspect." "$ROUTE_EXEC" ;;
      esac
      k=$((k+1))
    done
    k=$((ci+1))
    while [ "$k" -lt "$N" ]; do
      A="${TOK[$k]}"
      case "$ITYPE:$A" in
        *:--version|*:--help|*:-version|*:-help|python:-v|node:-v|php:-v|*:-h) INFO=1 ;;
        *:'<'|*:'>'|*:'>>'|*:[0-9]'>'|*:[0-9]'>>'|*:'&>'|*:'&>>') k=$((k+1)) ;;   # redirect operand
        *:'<'*|*:'>'*|*:[0-9]'>'*|*:'&>'*) ;;
        awk:-f) PF="${TOK[$((k+1))]:-}"; PFIDX=$((k+1)); k=$((k+1)) ;;
        awk:*) ;;
        source:*) PF="$A"; PFIDX=$k; break ;;
        shell:-o|shell:+o|shell:--rcfile|shell:--init-file|python:-w|python:-x|node:-r|node:--require|node:--import|node:--loader) k=$((k+1)) ;;
        shell:--*|python:--*|node:--eval|node:--print) [ "$A" = "--eval" ] || [ "$A" = "--print" ] && INLINE=1 ;;
        *:-) STDINP=1 ;;
        shell:-*c*|shell:+*c*) INLINE=1 ;;
        shell:-*n*) INLINE=1 ;;   # bash -n: syntax check only, nothing executes
        shell:-*s*) STDINP=1 ;;
        python:-*c) INLINE=1; break ;;
        python:-m?*) pymod_check "${A#-m}"; INLINE=1; break ;;
        python:-*m) pymod_check "${TOK[$((k+1))]:-}"; INLINE=1; break ;;
        node:-e|node:-p|node:-pe) INLINE=1; break ;;
        other:-*e*|other:-r|other:-c|other:-command) INLINE=1; break ;;
        *:-*|*:+*) ;;
        *) if [ "$INLINE" = 0 ] && [ "$STDINP" = 0 ]; then PF="$A"; PFIDX=$k; fi; break ;;
      esac
      k=$((k+1))
    done
    if [ -n "$PF" ]; then
      exec_check "$PF" "$PFIDX"
    elif [ "$ITYPE" != awk ] && [ "$INLINE" = 0 ] && [ "$INFO" = 0 ]; then
      # No program file: the program comes from a heredoc (visible, allowed), an input
      # redirect (checked like a file), or a pipe or terminal (refused, it is not inspectable).
      HD=0; RIN=""; RINIDX=-1; k=$((ci+1))
      while [ "$k" -lt "$N" ]; do
        case "${TOK[$k]}" in
          '<<'*) HD=1 ;;
          '<') RIN="${TOK[$((k+1))]:-<}"; RINIDX=$((k+1)) ;;
          '<'*) RIN="${TOK[$k]#<}"; RINIDX=$k ;;
        esac
        k=$((k+1))
      done
      if [ "$HD" = 1 ]; then :
      elif [ -n "$RIN" ]; then exec_check "$RIN" "$RINIDX"
      else
        block "$CB would read its program from a pipe, process substitution, or the terminal, which policy cannot inspect." "Run an approved script by literal path, or pass inline code that is visible in the command."
      fi
    fi
  fi
  XARGS_SEEN=0

  # Operator fence: approved scripts plus read-only inspection only.
  if [ "$WRITER" = "deploy-engineer" ] || [ "$WRITER" = "incident-responder" ]; then
    if [ "$ISSCRIPT" = 0 ]; then
      if [ "$C" = "bash" ] || [ "$C" = "sh" ]; then
        case " ${TOK[*]} " in *" -n "*) ;; *) block "'$WRITER' may run only approved scripts and read-only inspection commands." "Allowed: approved scripts from docs/agents.md, git status, log, diff, show, rev-parse, read-only AWS verbs, and file reads." ;; esac
      elif ! operator_allowed "$C" "$ci"; then
        block "'$WRITER' may run only approved scripts and read-only inspection commands ('$C' is not allowed)." "Allowed: approved scripts from docs/agents.md, git status, log, diff, show, rev-parse, read-only AWS verbs, and file reads."
      fi
    fi
  fi
done <<EOF
$SEGS
EOF

exit 0
