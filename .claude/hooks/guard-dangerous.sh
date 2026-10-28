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
#   - scripts/*.sh executions not authorized by the script-authority table
#   - shell writes (redirects, tee, rm, mv, cp, touch, mkdir, ln) outside the caller's
#     owned territory, and in-place editors (sed -i, perl -i, patch, dd)
# Plus per-agent shell fences (code-reviewer: no shell; deploy-engineer and
# incident-responder: approved scripts plus read-only inspection only; subagents: no git
# mutation).
#
# Matching runs on a normalized command (lowercase, quotes removed). Text that only
# mentions a dangerous command, for example echo 'terraform destroy', is also blocked.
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

NORM="$(printf '%s' "$CMD" | tr '[:upper:]' '[:lower:]' | tr '\n\t\r' '   ' | tr -d "\"'\\\\\`" | sed -e 's/  */ /g' -e 's/^ //' -e 's/ $//')"
SHORT="$(printf '%s' "$CMD" | tr '\n' ' ' | cut -c1-240)"

block() {
  local why="$1"; shift
  sc_deny "Blocked: $why" "Command: $SHORT" "$@"
}

ROUTE_TF="Terraform changes are planned by infra-engineer and applied only through the human-approved scripts/deploy.sh path run by deploy-engineer."
ROUTE_AWS="AWS changes go through reviewed Terraform (infra-engineer) or approved scripts run by deploy-engineer after human approval. For inspection, use read-only verbs (describe-, list-, get-) or the aws-api MCP server."
ROUTE_GIT="The human commits and pushes accepted phases. Agents never rewrite history or force-push."

grep_n() { printf ' %s ' "$NORM" | grep -Eq -- "$1"; }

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

SEGS="$(printf '%s' "$NORM" | tr ';|&()' '\n\n\n\n\n')"
EFF_CWD="$CWD"

is_flag() { case "$1" in -*) return 0 ;; esac; return 1; }
is_assign() { case "$1" in [a-z_]*=*) case "${1%%=*}" in *[!a-z0-9_]*) return 1 ;; esac; return 0 ;; esac; return 1; }

check_target() {
  # check_target <path> <what>
  local p="$1" what="$2"
  case "$p" in ''|-*) return 0 ;; esac
  sc_resolve_rel "$p" "$EFF_CWD"
  case "$SC_LOC" in
    tmp|dev) return 0 ;;
    outside) block "$what targets '$p', which is outside the repository." "Write outside the repo only under the system temporary directory." ;;
    unknown) block "$what targets '$p', which cannot be resolved to a literal repository path." "Use a literal repository path, or use the Write and Edit tools so the ownership fence applies." ;;
  esac
  sc_is_generated_scratch "$SC_REL" && return 0
  if ! sc_can_write "$WRITER" "$SC_REL"; then
    block "$what would modify '$SC_REL' outside the territory of '$WRITER'." "$SC_REASON"
  fi
}

# Redirection targets (>, >>, N>, &>), excluding fd duplication like 2>&1.
REDIRS="$(printf ' %s ' "$NORM" | grep -oE '[0-9&]?>>?\|? ?[^ ;&|<>()]+' | sed -e 's/^[0-9&]\{0,1\}>\{1,2\}|\{0,1\} \{0,1\}//')"
while read -r R; do
  [ -n "$R" ] || continue
  case "$R" in *[!0-9]*) ;; *) continue ;; esac   # numeric comparisons such as $1>5
  case "$R" in =*|\$[0-9]*|\$nf|\$nr) continue ;; esac   # awk comparisons such as NR>=2, $3>$2
  check_target "$R" "Output redirection"
done <<EOF
$REDIRS
EOF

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
  ci=0
  while [ "$ci" -lt "$N" ]; do
    T="${TOK[$ci]}"
    if is_assign "$T"; then ci=$((ci+1)); continue; fi
    case "$T" in
      env|command|builtin|exec|nohup|time|then|do|else|if|while|until|'!'|'{'|'}'|'$') ci=$((ci+1)); continue ;;
      nice|timeout|xargs)
        ci=$((ci+1))
        while [ "$ci" -lt "$N" ] && is_flag "${TOK[$ci]}"; do ci=$((ci+1)); done
        if [ "$T" = "timeout" ]; then ci=$((ci+1)); fi
        if [ "$T" = "xargs" ]; then XARGS=1; fi
        continue ;;
    esac
    break
  done
  [ "$ci" -lt "$N" ] || continue
  C="${TOK[$ci]}"
  GIT_SUB="${GIT_SUB:-}"
  ARGS=("${TOK[@]:$((ci+1))}")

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
      for A in "${ARGS[@]}"; do is_flag "$A" || check_target "$A" "$C"; done ;;
    cp|ln|install|rsync)
      LAST=""; for A in "${ARGS[@]}"; do is_flag "$A" || LAST="$A"; done
      [ -n "$LAST" ] && check_target "$LAST" "$C" ;;
    chmod|chown|chgrp)
      K=0; for A in "${ARGS[@]}"; do is_flag "$A" && continue; K=$((K+1)); [ "$K" -gt 1 ] && check_target "$A" "$C"; done ;;
  esac

  # Script execution authority.
  SCRIPT=""; SIDX=-1
  case "$C" in
    bash|sh|zsh|dash|source|.)
      SYN=0; k=$((ci+1))
      while [ "$k" -lt "$N" ] && is_flag "${TOK[$k]}"; do
        case "${TOK[$k]}" in -*n*) [ "$C" != "source" ] && [ "$C" != "." ] && SYN=1 ;; esac
        k=$((k+1))
      done
      if [ "$SYN" = 0 ] && [ "$k" -lt "$N" ]; then SCRIPT="${TOK[$k]}"; SIDX=$k; fi ;;
    *) SCRIPT="$C"; SIDX=$ci ;;
  esac
  ISSCRIPT=0
  if [ -n "$SCRIPT" ]; then
    case "$SCRIPT" in
      *.sh|*/scripts/*|scripts/*)
        sc_resolve_rel "$SCRIPT" "$EFF_CWD"
        if [ "$SC_LOC" = "repo" ]; then
          case "$(sc_lower "$SC_REL")" in
            scripts/*)
              ISSCRIPT=1
              AUTH="$(sc_script_authority "$SC_REL")" || block "'$SC_REL' is not listed in the script-authority table." "Only scripts listed in docs/agents.md may be executed. Route to factory-engineer to propose an entry."
              EXEC="${AUTH%% *}"; NEEDENV="${AUTH##* }"
              case "$EXEC" in
                none) block "'$SC_REL' requires explicit human invocation outside Claude Code." "Cleanup lists resources first and needs human confirmation (docs/agents.md)." ;;
                \*) ;;
                *) case ",$EXEC," in *",$WRITER,"*) ;; *) block "'$WRITER' is not authorized to execute '$SC_REL' (authorized: $EXEC)." "Return BLOCKED-ON with the authorized agent as owner." ;; esac ;;
              esac
              if [ "$NEEDENV" = "yes" ]; then
                ENVV=""; k=$((SIDX+1))
                while [ "$k" -lt "$N" ]; do
                  case "${TOK[$k]}" in
                    --env) ENVV="${TOK[$((k+1))]:-}"; break ;;
                    --env=*) ENVV="${TOK[$k]#--env=}"; break ;;
                  esac
                  k=$((k+1))
                done
                [ -n "$ENVV" ] || block "'$SC_REL' must be invoked with --env <approved-environment>." "Approved environments are listed in docs/agents.md."
                sc_env_approved "$ENVV" || block "Environment '$ENVV' is not an approved environment." "Approved environments are listed in docs/agents.md. Adding one needs human ratification."
              fi ;;
          esac
        fi ;;
    esac
  fi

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
