# shellcheck shell=bash
# scripts/lib/common.sh: shared helpers of the ScholarChain operational scripts.
#
# Owner: infra-engineer. Sourced by plan.sh, deploy.sh, rollback.sh, smoke-test.sh, cleanup.sh,
# check.sh, and package.sh. It is never executed on its own, so it is not in the script-authority
# table of docs/agents.md. The CLAUDECODE refusal (P12-R7 as clarified by human-rulings-02 item
# 1) applies only to the scripts that change AWS state or spend money (deploy.sh, rollback.sh,
# run-bounded-pipeline.sh, cleanup.sh); each of them runs the guard itself, before it sources this
# file. The human executes those scripts outside Claude Code; agents prepare the commands and read
# and verify the outputs.
#
# Markers (greppable, always at the start of a line):
#   STEP <name> START          a step begins
#   STEP <name> OK             the step passed
#   STEP <name> FAIL <reason>  the step failed; the script exits non-zero
#   CMD <command>              a command that is about to run (shell-quoted; never a secret)
#   EVIDENCE <text>            failure evidence: the failing command, its exit code, its output
#   RESULT <text>              an outcome
#   WARN <text>                a problem that does not stop the script
#   LEFTOVER <kind> <id> ...   a resource EMR created outside Terraform that is still in the
#                              project VPC (smoke-test.sh and cleanup.sh)
#
# Apply precondition (B08-3): a saved plan records its configuration commit (source_git_sha) and
# whether the tree was clean outside docs/agent-runs/ (source_git_clean). deploy.sh and
# rollback.sh accept HEAD equal to that commit, or a descendant that differs only under
# docs/agent-runs/ (sc_require_plan_commit), and deploy.sh builds the image from a worktree of
# that commit (sc_checkout_commit), never from uncommitted files.
#
# Credentials: only temporary credentials exported into the environment by the human
# (aws configure export-credentials --profile scholarchain --format env). No profile is ever
# passed to an AWS call. Static long-term keys (AKIA...) are refused. No credential or secret value
# is ever printed.

if [[ -n "${SC_COMMON_LOADED:-}" ]]; then
  return 0
fi
SC_COMMON_LOADED=1

# Mirrors the approved-environment block of docs/agents.md (owned by factory-engineer).
readonly -a SC_APPROVED_ENVS=(dev)
# The account's home Region (P12-R2); every other Region is refused.
readonly SC_REGION=us-east-2
readonly SC_TF_DIR=infra/terraform
# Terraform resource types that hold data (flagged in plan summaries, refused in rollback plans).
# shellcheck disable=SC2034 # used by the scripts that source this file
readonly SC_STATEFUL_TYPES_RE='^aws_(s3_bucket|dynamodb_table|neptune_cluster|neptune_cluster_instance|neptune_cluster_snapshot|s3vectors_vector_bucket|s3vectors_index|secretsmanager_secret|secretsmanager_secret_version|ecr_repository)$'
readonly SC_SHA_RE='^[0-9a-f]{40}$'
readonly SC_HEX256_RE='^[0-9a-f]{64}$'
readonly SC_ACCOUNT_RE='^[0-9]{12}$'
# The deployment-role trust entries (B08-1): an IAM role ARN; :root and * are refused separately.
readonly SC_ROLE_ARN_RE='^arn:aws:iam::[0-9]{12}:role/.+$'
# Phase evidence (B08-3): the only paths that may differ between the planned commit and HEAD, or
# be modified or untracked in the tree, when a saved plan is applied.
readonly SC_EVIDENCE_PREFIX=docs/agent-runs/
# Upper bound on the commits between the planned commit and HEAD that are inspected.
readonly SC_MAX_EVIDENCE_COMMITS=200

SC_SCRIPT="${SC_SCRIPT:-scholarchain}"
SC_STEP=""
SC_TMP=""
SC_ROOT=""
SC_EVIDENCE_FILES=()
SC_WORKTREES=()

sc_log()  { printf '[%s] %s\n' "$SC_SCRIPT" "$*"; }
sc_warn() { printf 'WARN %s\n' "$*" >&2; }
sc_result() { printf 'RESULT %s\n' "$*"; }

# Start a step; an open step is closed with OK first.
sc_step() {
  if [[ -n "$SC_STEP" ]]; then
    printf 'STEP %s OK\n' "$SC_STEP"
  fi
  SC_STEP="$1"
  printf 'STEP %s START\n' "$SC_STEP"
}

# Close the open step with OK.
sc_step_done() {
  if [[ -n "$SC_STEP" ]]; then
    printf 'STEP %s OK\n' "$SC_STEP"
    SC_STEP=""
  fi
}

# sc_fail <reason> [exit code]: print the FAIL marker of the open step and exit.
sc_fail() {
  local reason="$1" code="${2:-1}"
  printf 'STEP %s FAIL %s\n' "${SC_STEP:-main}" "$reason" >&2
  SC_STEP=""
  exit "$code"
}

sc_on_err() {
  local rc="$1" line="$2" cmd="$3"
  printf 'EVIDENCE unexpected failure at %s line %s (exit %s): %s\n' "$SC_SCRIPT" "$line" "$rc" "$cmd" >&2
  printf 'STEP %s FAIL unexpected error (exit %s)\n' "${SC_STEP:-main}" "$rc" >&2
  SC_STEP=""
}

sc_on_exit() {
  local wt
  if declare -F sc_exit_hook >/dev/null 2>&1; then
    sc_exit_hook || true
  fi
  # Detached worktrees made by sc_checkout_commit (inside SC_TMP): unregistered before SC_TMP goes.
  for wt in ${SC_WORKTREES[@]+"${SC_WORKTREES[@]}"}; do
    git -C "$SC_ROOT" worktree remove --force "$wt" >/dev/null 2>&1 || true
  done
  if [[ "${#SC_WORKTREES[@]}" -gt 0 ]]; then
    git -C "$SC_ROOT" worktree prune >/dev/null 2>&1 || true
  fi
  if [[ -n "$SC_TMP" && -d "$SC_TMP" ]]; then
    rm -rf -- "$SC_TMP"
  fi
}

# sc_init: temporary directory, traps, and the repository root as the working directory.
sc_init() {
  SC_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd -P)"
  cd "$SC_ROOT" || exit 1
  SC_TMP="$(mktemp -d "${TMPDIR:-/tmp}/scholarchain-${SC_SCRIPT}.XXXXXX")"
  chmod 700 "$SC_TMP"
  trap 'sc_on_err "$?" "$LINENO" "$BASH_COMMAND"' ERR
  trap sc_on_exit EXIT
}

sc_tmpfile() { mktemp "$SC_TMP/$1.XXXXXX"; }

# Print a command as one CMD line (arguments shell-quoted).
sc_cmd_line() {
  local s
  s="$(printf '%q ' "$@")"
  printf 'CMD %s\n' "${s% }"
}

# Print failure evidence for a command: the command, its exit code, and its captured output.
sc_evidence() {
  local rc="$1" file
  shift 2
  local s
  s="$(printf '%q ' "$@")"
  printf 'EVIDENCE command: %s\n' "${s% }" >&2
  printf 'EVIDENCE exit: %s\n' "$rc" >&2
  for file in "${SC_EVIDENCE_FILES[@]}"; do
    if [[ -s "$file" ]]; then
      printf 'EVIDENCE output follows (%s):\n' "${file##*/}" >&2
      cat -- "$file" >&2
    fi
  done
}

# sc_run <command...>: print the command, stream its combined output (never hidden), and fail
# the step with evidence when it exits non-zero.
sc_run() {
  local out rc
  out="$(sc_tmpfile run)"
  sc_cmd_line "$@"
  if "$@" 2>&1 | tee "$out"; then rc=0; else rc=$?; fi
  if [[ "$rc" -ne 0 ]]; then
    SC_EVIDENCE_FILES=("$out")
    sc_evidence "$rc" -- "$@"
    sc_fail "command exited $rc: $1"
  fi
}

# sc_capture <var> <command...>: run a command and store its stdout in <var>. Its stderr is
# printed. On a non-zero exit the step fails with the command, exit code, stdout, and stderr.
sc_capture() {
  local __var="$1"
  shift
  local o e rc
  o="$(sc_tmpfile out)"
  e="$(sc_tmpfile err)"
  sc_cmd_line "$@"
  if "$@" >"$o" 2>"$e"; then rc=0; else rc=$?; fi
  if [[ "$rc" -ne 0 ]]; then
    SC_EVIDENCE_FILES=("$o" "$e")
    sc_evidence "$rc" -- "$@"
    sc_fail "command exited $rc: $1"
  fi
  if [[ -s "$e" ]]; then
    cat -- "$e" >&2
  fi
  printf -v "$__var" '%s' "$(<"$o")"
}

# sc_try <outvar> <errvar> <command...>: run a command, store stdout and stderr, return its exit
# status (for expected not-found errors). Call it in a condition.
sc_try() {
  local __o="$1" __e="$2"
  shift 2
  local o e rc
  o="$(sc_tmpfile out)"
  e="$(sc_tmpfile err)"
  sc_cmd_line "$@"
  if "$@" >"$o" 2>"$e"; then rc=0; else rc=$?; fi
  printf -v "$__o" '%s' "$(<"$o")"
  printf -v "$__e" '%s' "$(<"$e")"
  return "$rc"
}

# sc_member <needle> <items...>: true when needle equals one of the items.
sc_member() {
  local needle="$1" x
  shift
  for x in "$@"; do
    if [[ "$x" == "$needle" ]]; then
      return 0
    fi
  done
  return 1
}

sc_require_tools() {
  local t
  for t in "$@"; do
    if ! command -v "$t" >/dev/null 2>&1; then
      sc_fail "required tool not found: $t"
    fi
  done
}

# sc_check_env <name>: only the approved environments of docs/agents.md are accepted.
sc_check_env() {
  local e="$1" x
  if [[ -z "$e" ]]; then
    sc_fail "--env <name> is required (approved: ${SC_APPROVED_ENVS[*]})" 2
  fi
  for x in "${SC_APPROVED_ENVS[@]}"; do
    if [[ "$x" == "$e" ]]; then
      return 0
    fi
  done
  sc_fail "environment '$e' is not approved (approved: ${SC_APPROVED_ENVS[*]})" 2
}

# Refuse any Region other than us-east-2 and pin both Region variables for child processes.
sc_guard_region() {
  local v
  for v in AWS_REGION AWS_DEFAULT_REGION; do
    if [[ -n "${!v:-}" && "${!v}" != "$SC_REGION" ]]; then
      sc_fail "$v=${!v} is refused; only $SC_REGION is allowed (P12-R2)"
    fi
  done
  export AWS_REGION="$SC_REGION" AWS_DEFAULT_REGION="$SC_REGION"
  sc_log "region=$SC_REGION"
}

# Require exported temporary credentials; refuse static long-term keys. Prints no credential.
sc_guard_credentials() {
  local v
  if [[ -n "${AWS_PROFILE:-}${AWS_DEFAULT_PROFILE:-}" ]]; then
    sc_warn "AWS_PROFILE or AWS_DEFAULT_PROFILE is set; it is unset for this run so only the exported credentials are used"
  fi
  unset AWS_PROFILE AWS_DEFAULT_PROFILE
  for v in AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN; do
    if [[ -z "${!v:-}" ]]; then
      sc_fail "$v is not set; export temporary credentials first: eval \"\$(aws configure export-credentials --profile scholarchain --format env)\""
    fi
  done
  if [[ "$AWS_ACCESS_KEY_ID" == AKIA* ]]; then
    sc_fail "a static long-term access key (AKIA...) is refused; use temporary credentials"
  fi
  if [[ "$AWS_ACCESS_KEY_ID" != ASIA* ]]; then
    sc_warn "the access key ID does not have the temporary-credential prefix ASIA"
  fi
  if [[ -n "${AWS_CREDENTIAL_EXPIRATION:-}" ]]; then
    sc_log "temporary credentials expire at $AWS_CREDENTIAL_EXPIRATION"
  fi
  sc_log "credentials: temporary, from the environment (values not printed)"
}

# sc_caller_account <var>: read-only STS call.
sc_caller_account() {
  local __var="$1" acct
  sc_capture acct aws sts get-caller-identity --region "$SC_REGION" --query Account --output text
  if [[ ! "$acct" =~ $SC_ACCOUNT_RE ]]; then
    sc_fail "unexpected caller account value: $acct"
  fi
  printf -v "$__var" '%s' "$acct"
}

# sc_expect_account <12 digits>: the caller account must equal the account the human supplied.
sc_expect_account() {
  local expected="$1" actual
  if [[ ! "$expected" =~ $SC_ACCOUNT_RE ]]; then
    sc_fail "the expected account must be 12 digits, was '$expected'" 2
  fi
  sc_caller_account actual
  if [[ "$actual" != "$expected" ]]; then
    sc_fail "caller account $actual does not match the expected account $expected"
  fi
  sc_log "account=$actual (matches the expected account)"
}

# sc_check_role_arn <arn> <account>: a role ARN of <account>; never the root, never a wildcard.
sc_check_role_arn() {
  local arn="$1" account="$2"
  if [[ ! "$arn" =~ $SC_ROLE_ARN_RE || "$arn" == *":root"* || "$arn" == *"*"* ]]; then
    sc_fail "'$arn' is not an IAM role ARN of the form arn:aws:iam::<12 digits>:role/<path and name> (no :root, no *)" 2
  fi
  if [[ "$arn" != "arn:aws:iam::${account}:role/"* ]]; then
    sc_fail "role ARN $arn is not in the caller account $account"
  fi
}

# sc_caller_role_arn <var> <account>: the IAM role ARN (with its path) of the caller's assumed-role
# session, read-only (B08-1): the role name from sts get-caller-identity
# (arn:aws:sts::<account>:assumed-role/<name>/<session>), then iam get-role for the ARN with path.
sc_caller_role_arn() {
  local __var="$1" account="$2" caller rest name arn
  sc_capture caller aws sts get-caller-identity --region "$SC_REGION" --query Arn --output text
  if [[ "$caller" != "arn:aws:sts::${account}:assumed-role/"* ]]; then
    sc_fail "the caller $caller is not an assumed-role session; pass --deployment-trust-role-arn <role arn>"
  fi
  rest="${caller#"arn:aws:sts::${account}:assumed-role/"}"
  name="${rest%%/*}"
  if [[ -z "$name" || "$name" == "$rest" ]]; then
    sc_fail "could not read the role name from the caller ARN $caller"
  fi
  sc_capture arn aws iam get-role --role-name "$name" --query Role.Arn --output text
  sc_check_role_arn "$arn" "$account"
  printf -v "$__var" '%s' "$arn"
}

sc_git_sha() {
  local __var="$1" sha
  sha="$(git -C "$SC_ROOT" rev-parse HEAD)"
  if [[ ! "$sha" =~ $SC_SHA_RE ]]; then
    sc_fail "git rev-parse HEAD did not return a 40-character SHA: $sha"
  fi
  printf -v "$__var" '%s' "$sha"
}

# sc_git_dirty <var>: "true" when the tree has changes or untracked files.
sc_git_dirty() {
  local __var="$1" s
  s="$(git -C "$SC_ROOT" status --porcelain --untracked-files=all)"
  if [[ -n "$s" ]]; then
    printf -v "$__var" '%s' true
  else
    printf -v "$__var" '%s' false
  fi
}

# Refuse a dirty tree or untracked files (deployment precondition).
sc_require_clean_tree() {
  local s
  s="$(git -C "$SC_ROOT" status --porcelain --untracked-files=all)"
  if [[ -n "$s" ]]; then
    printf 'EVIDENCE git status --porcelain:\n%s\n' "$s" >&2
    sc_fail "the Git tree is dirty or has untracked files; commit or remove them first"
  fi
  sc_log "git tree clean"
}

# sc_tree_changes_outside_evidence <var>: one path per line of every tracked change against HEAD
# (staged or not, renames split into delete and add) and every untracked, not ignored file whose
# path is not under docs/agent-runs/. Empty when only phase evidence differs.
sc_tree_changes_outside_evidence() {
  local __var="$1" d u f out=""
  d="$(sc_tmpfile git-diff)"
  u="$(sc_tmpfile git-untracked)"
  if ! git -C "$SC_ROOT" diff --name-only --no-renames -z HEAD -- >"$d"; then
    sc_fail "git diff --name-only HEAD failed"
  fi
  if ! git -C "$SC_ROOT" ls-files --others --exclude-standard -z >"$u"; then
    sc_fail "git ls-files --others failed"
  fi
  while IFS= read -r -d '' f; do
    if [[ -n "$f" && "$f" != "$SC_EVIDENCE_PREFIX"* ]]; then out+="modified: $f"$'\n'; fi
  done <"$d"
  while IFS= read -r -d '' f; do
    if [[ -n "$f" && "$f" != "$SC_EVIDENCE_PREFIX"* ]]; then out+="untracked: $f"$'\n'; fi
  done <"$u"
  printf -v "$__var" '%s' "$out"
}

# sc_git_clean_outside_evidence <var>: "true" when sc_tree_changes_outside_evidence is empty.
sc_git_clean_outside_evidence() {
  local __var="$1" changes
  sc_tree_changes_outside_evidence changes
  if [[ -z "$changes" ]]; then
    printf -v "$__var" '%s' true
  else
    printf -v "$__var" '%s' false
  fi
}

# sc_require_plan_commit <sha>: the apply precondition of B08-3 (human-rulings-03, orchestrator
# default). HEAD is <sha>, or a descendant of it in which every commit after <sha> touches only
# docs/agent-runs/ (checked per commit, merges against each parent, and as a net diff); and the
# tree has no modified or untracked file outside docs/agent-runs/. Anything else is refused.
sc_require_plan_commit() {
  local sha="$1" head list commits c f bad="" n=0
  if [[ ! "$sha" =~ $SC_SHA_RE ]]; then
    sc_fail "the planned commit '$sha' is not a 40-character Git SHA"
  fi
  if ! git -C "$SC_ROOT" cat-file -e "${sha}^{commit}" 2>/dev/null; then
    sc_fail "the planned commit $sha is not in this repository"
  fi
  sc_git_sha head
  if [[ "$head" != "$sha" ]]; then
    if ! git -C "$SC_ROOT" merge-base --is-ancestor "$sha" "$head"; then
      sc_fail "HEAD $head is not the planned commit $sha or a descendant of it"
    fi
    list="$(sc_tmpfile git-paths)"
    commits="$(git -C "$SC_ROOT" rev-list "${sha}..${head}")"
    while IFS= read -r c; do
      if [[ -z "$c" ]]; then continue; fi
      n=$((n + 1))
      if (( n > SC_MAX_EVIDENCE_COMMITS )); then
        sc_fail "more than $SC_MAX_EVIDENCE_COMMITS commits between $sha and HEAD; plan again at HEAD"
      fi
      if ! git -C "$SC_ROOT" diff-tree --no-commit-id --name-only --no-renames -r -m -z "$c" >"$list"; then
        sc_fail "git diff-tree failed for commit $c"
      fi
      while IFS= read -r -d '' f; do
        if [[ -n "$f" && "$f" != "$SC_EVIDENCE_PREFIX"* ]]; then bad+="commit $c: $f"$'\n'; fi
      done <"$list"
    done <<<"$commits"
    if ! git -C "$SC_ROOT" diff --name-only --no-renames -z "$sha" "$head" -- >"$list"; then
      sc_fail "git diff --name-only $sha $head failed"
    fi
    while IFS= read -r -d '' f; do
      if [[ -n "$f" && "$f" != "$SC_EVIDENCE_PREFIX"* ]]; then bad+="diff $sha..HEAD: $f"$'\n'; fi
    done <"$list"
    if [[ -n "$bad" ]]; then
      printf 'EVIDENCE paths outside %s changed after the planned commit:\n%s' "$SC_EVIDENCE_PREFIX" "$bad" >&2
      sc_fail "HEAD $head differs from the planned commit $sha outside $SC_EVIDENCE_PREFIX; plan again at HEAD"
    fi
    sc_log "HEAD $head descends from the planned commit $sha through $n commit(s) that touch only $SC_EVIDENCE_PREFIX"
  else
    sc_log "HEAD is the planned commit $sha"
  fi
  sc_tree_changes_outside_evidence bad
  if [[ -n "$bad" ]]; then
    printf 'EVIDENCE changes outside %s in the tree:\n%s' "$SC_EVIDENCE_PREFIX" "$bad" >&2
    sc_fail "the tree has modified or untracked files outside $SC_EVIDENCE_PREFIX; commit or remove them first"
  fi
  sc_log "tree: no change outside $SC_EVIDENCE_PREFIX"
}

# sc_checkout_commit <var> <sha>: a detached, read-only-use worktree of <sha> under SC_TMP, so a
# build uses exactly the committed files of the planned commit, never uncommitted ones (B08-3).
# Removed again at exit (sc_on_exit).
sc_checkout_commit() {
  local __var="$1" sha="$2" dir
  dir="$SC_TMP/source-${sha:0:12}"
  sc_run git -C "$SC_ROOT" worktree add --detach "$dir" "$sha"
  SC_WORKTREES+=("$dir")
  if [[ "$(git -C "$dir" rev-parse HEAD)" != "$sha" ]]; then
    sc_fail "worktree $dir is not at $sha"
  fi
  printf -v "$__var" '%s' "$dir"
}

sc_sha256() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum -- "$1" | awk '{print $1}'
  else
    shasum -a 256 -- "$1" | awk '{print $1}'
  fi
}

sc_abs_path() {
  local p="$1"
  printf '%s/%s' "$(cd "$(dirname "$p")" && pwd -P)" "$(basename "$p")"
}

# terraform init with the committed lock file (local state; never a state command).
sc_tf_init() {
  sc_run terraform -chdir="$SC_TF_DIR" init -input=false -lockfile=readonly
}

# sc_tf_outputs <dest file>: terraform output -json (local state read; no AWS call).
sc_tf_outputs() {
  local dest="$1" e rc
  e="$(sc_tmpfile err)"
  sc_cmd_line terraform -chdir="$SC_TF_DIR" output -json
  if terraform -chdir="$SC_TF_DIR" output -json >"$dest" 2>"$e"; then rc=0; else rc=$?; fi
  if [[ "$rc" -ne 0 ]]; then
    SC_EVIDENCE_FILES=("$e")
    sc_evidence "$rc" -- terraform -chdir="$SC_TF_DIR" output -json
    sc_fail "terraform output failed"
  fi
  if ! jq -e 'type == "object" and length > 0' "$dest" >/dev/null; then
    sc_fail "terraform output -json is empty: no applied state for this environment"
  fi
}

# sc_out <outputs file> <output name> [jq filter on .value]: one raw output value; fails if null.
sc_out() {
  local file="$1" name="$2" filter="${3:-.}" v
  v="$(jq -r --arg n "$name" ".[\$n].value | $filter // empty" "$file")"
  if [[ -z "$v" ]]; then
    sc_fail "terraform output $name ($filter) is missing or null"
  fi
  printf '%s' "$v"
}

# sc_plan_json <plan file> <dest file>: terraform show -json of a saved plan.
sc_plan_json() {
  local plan="$1" dest="$2" e rc
  e="$(sc_tmpfile err)"
  sc_cmd_line terraform -chdir="$SC_TF_DIR" show -json "$plan"
  if terraform -chdir="$SC_TF_DIR" show -json "$plan" >"$dest" 2>"$e"; then rc=0; else rc=$?; fi
  if [[ "$rc" -ne 0 ]]; then
    SC_EVIDENCE_FILES=("$e")
    sc_evidence "$rc" -- terraform -chdir="$SC_TF_DIR" show -json "$plan"
    sc_fail "terraform show -json failed for $plan"
  fi
  if ! jq -e '.format_version and (.resource_changes | type == "array" or . == null)' "$dest" >/dev/null; then
    sc_fail "terraform show -json did not return a plan document"
  fi
}

# jq program: add/change/destroy counts as Terraform counts them (a replace is one add and one
# destroy). Data-source reads and no-ops are not counted.
# shellcheck disable=SC2016 # jq program, not a shell expansion
readonly SC_JQ_COUNTS='
  [.resource_changes[]? | .change.actions] as $a
  | "add=\([$a[] | select(index("create"))] | length) change=\([$a[] | select(. == ["update"])] | length) destroy=\([$a[] | select(index("delete"))] | length)"'

# jq program: resources that are deleted or replaced, one per line, stateful types flagged.
# shellcheck disable=SC2016,SC2034 # jq program, not a shell expansion; used by the callers
readonly SC_JQ_DELETES='
  .resource_changes[]? | select(.change.actions | index("delete"))
  | "\(.address) type=\(.type) actions=\(.change.actions | join(","))\(if (.type | test($re)) then " STATEFUL" else "" end)"'

# sc_plan_var <plan json> <variable>: the raw value of one plan variable (empty when absent).
sc_plan_var() {
  jq -r --arg n "$2" '.variables[$n].value // empty | if type == "array" then join(",") else tostring end' "$1"
}

# sc_verify_plan_common <plan file> <sha256> <image tag or ""> <env> <account> <json dest>: the checks
# every apply path makes before it applies a saved plan. Besides the checksum, environment,
# Region, and account, the plan must record its configuration commit (source_git_sha, with
# source_git_clean = true: no change outside docs/agent-runs/ at plan time) and must carry
# deployment_trusted_role_arns, each a role ARN of the account (B08-1, B08-3). The caller then
# checks the commit against HEAD (sc_require_plan_commit).
sc_verify_plan_common() {
  local plan="$1" want_sha="$2" want_tag="$3" env="$4" account="$5" json="$6" got v a n src
  if [[ ! -f "$plan" || -L "$plan" ]]; then
    sc_fail "plan file not found or a symbolic link: $plan"
  fi
  if [[ ! "$want_sha" =~ $SC_HEX256_RE ]]; then
    sc_fail "--plan-sha256 must be 64 lower-case hex characters" 2
  fi
  got="$(sc_sha256 "$plan")"
  if [[ "$got" != "$want_sha" ]]; then
    sc_fail "plan checksum mismatch: file $got, approved $want_sha"
  fi
  sc_log "plan sha256=$got (matches the approved checksum)"
  sc_plan_json "$plan" "$json"
  if jq -e '.errored == true' "$json" >/dev/null; then
    sc_fail "the saved plan is marked errored"
  fi
  src="$(sc_plan_var "$json" source_git_sha)"
  if [[ ! "$src" =~ $SC_SHA_RE ]]; then
    sc_fail "plan source_git_sha is '$src': the plan does not record its configuration commit (make it with scripts/plan.sh)"
  fi
  if [[ "$(sc_plan_var "$json" source_git_clean)" != true ]]; then
    sc_fail "plan source_git_clean is not true: the plan was made with changes outside $SC_EVIDENCE_PREFIX; commit them and plan again"
  fi
  # An empty <image tag> means: the image must be the planned commit itself (deploy).
  if [[ -z "$want_tag" ]]; then
    want_tag="$src"
  fi
  v="$(jq -r '.variables.image_tag.value // empty' "$json")"
  if [[ "$v" != "$want_tag" ]]; then
    sc_fail "plan image_tag is '$v', expected $want_tag"
  fi
  v="$(jq -r '.variables.environment.value // empty' "$json")"
  if [[ "$v" != "$env" ]]; then
    sc_fail "plan environment is '$v', expected $env"
  fi
  v="$(jq -r '.variables.region.value // empty' "$json")"
  if [[ "$v" != "$SC_REGION" ]]; then
    sc_fail "plan region is '$v', expected $SC_REGION"
  fi
  v="$(jq -r '(.variables.allowed_account_ids.value // []) | join(",")' "$json")"
  if [[ "$v" != "$account" ]]; then
    sc_fail "plan allowed_account_ids is '$v', expected exactly $account (plan.sh pins the account)"
  fi
  n="$(jq -r '(.variables.deployment_trusted_role_arns.value // []) | length' "$json")"
  if [[ "$n" -lt 1 ]]; then
    sc_fail "the plan has no deployment_trusted_role_arns value"
  fi
  while IFS= read -r a; do
    sc_check_role_arn "$a" "$account"
  done < <(jq -r '.variables.deployment_trusted_role_arns.value[]' "$json")
  sc_log "plan variables: image_tag=$want_tag environment=$env region=$SC_REGION allowed_account_ids=$account source_git_sha=$src source_git_clean=true"
  sc_log "plan deployment_trusted_role_arns: $(sc_plan_var "$json" deployment_trusted_role_arns)"
  sc_log "plan counts: $(jq -r "$SC_JQ_COUNTS" "$json")"
}

# sc_ecr_repository_uri <var> <repository name>: read-only.
sc_ecr_repository_uri() {
  local __var="$1" name="$2" uri
  sc_capture uri aws ecr describe-repositories --region "$SC_REGION" --repository-names "$name" \
    --query 'repositories[0].repositoryUri' --output text
  if [[ -z "$uri" || "$uri" == None ]]; then
    sc_fail "ECR repository $name not found"
  fi
  printf -v "$__var" '%s' "$uri"
}

# sc_ecr_image_digest <var> <repository name> <tag>: the digest, or empty when the tag is absent.
sc_ecr_image_digest() {
  local __var="$1" repo="$2" tag="$3" out err
  if sc_try out err aws ecr describe-images --region "$SC_REGION" --repository-name "$repo" \
    --image-ids "imageTag=$tag" --query 'imageDetails[0].imageDigest' --output text; then
    printf -v "$__var" '%s' "$out"
    return 0
  fi
  if [[ "$err" == *ImageNotFoundException* ]]; then
    printf -v "$__var" '%s' ""
    return 0
  fi
  printf 'EVIDENCE %s\n' "$err" >&2
  sc_fail "ecr describe-images failed for $repo:$tag"
}

# sc_build_image <full image reference> <git sha> [source dir]: build the services image for
# linux/arm64 from docker/services/Dockerfile with the services assembly jar as app.jar (the
# dockerLocal layout). The source dir (default: the repository root) must be a checkout of
# <git sha>; deploy.sh passes a worktree of the planned commit (sc_checkout_commit).
sc_build_image() {
  local ref="$1" sha="$2" src="${3:-$SC_ROOT}" ctx arch head
  local -a jars=()
  head="$(git -C "$src" rev-parse HEAD)"
  if [[ "$head" != "$sha" ]]; then
    sc_fail "build source $src is at $head, not $sha"
  fi
  sc_log "build source=$src (commit $sha)"
  cd "$src" || sc_fail "cannot enter $src"
  sc_run sbt -batch services/assembly
  shopt -s nullglob
  jars=(modules/services/target/scala-*/scholarchain-services-assembly.jar)
  shopt -u nullglob
  if [[ "${#jars[@]}" -ne 1 ]]; then
    sc_fail "expected exactly one services assembly jar, found ${#jars[@]}"
  fi
  sc_log "services jar=${jars[0]} sha256=$(sc_sha256 "${jars[0]}")"
  ctx="$(mktemp -d "$SC_TMP/docker-context.XXXXXX")"
  cp -- "${jars[0]}" "$ctx/app.jar"
  sc_run docker build --platform linux/arm64 -f docker/services/Dockerfile \
    --label "org.opencontainers.image.revision=$sha" --tag "$ref" "$ctx"
  sc_capture arch docker image inspect --format '{{.Architecture}}' "$ref"
  if [[ "$arch" != arm64 ]]; then
    sc_fail "image $ref has architecture '$arch', expected arm64"
  fi
  cd "$SC_ROOT" || sc_fail "cannot return to $SC_ROOT"
  sc_log "image $ref built (linux/arm64) from commit $sha"
}

# sc_ecr_push <repository name> <repository uri> <tag>: push <uri>:<tag> unless the tag exists
# (the repository is immutable). The registry login lives in a temporary Docker config that is
# removed at exit, so no registry credential stays on disk.
sc_ecr_push() {
  local repo="$1" uri="$2" tag="$3" digest registry dcfg rc
  sc_ecr_image_digest digest "$repo" "$tag"
  if [[ -n "$digest" && "$digest" != None ]]; then
    sc_result "image $uri:$tag already exists (digest $digest); push skipped"
    return 0
  fi
  registry="${uri%%/*}"
  dcfg="$(mktemp -d "$SC_TMP/docker-config.XXXXXX")"
  sc_cmd_line aws ecr get-login-password --region "$SC_REGION" "|" docker --config "$dcfg" login --username AWS --password-stdin "$registry"
  if aws ecr get-login-password --region "$SC_REGION" \
    | docker --config "$dcfg" login --username AWS --password-stdin "$registry"; then rc=0; else rc=$?; fi
  if [[ "$rc" -ne 0 ]]; then
    sc_fail "docker login to $registry failed (exit $rc)"
  fi
  sc_run docker --config "$dcfg" push "$uri:$tag"
  sc_ecr_image_digest digest "$repo" "$tag"
  if [[ -z "$digest" || "$digest" == None ]]; then
    sc_fail "image $uri:$tag not found in ECR after the push"
  fi
  sc_result "pushed $uri:$tag digest $digest"
}

# sc_http_expect <url> <expected status> <attempts>: GET with a bounded number of attempts.
sc_http_expect() {
  local url="$1" want="$2" attempts="$3" i code body
  body="$(sc_tmpfile http)"
  for ((i = 1; i <= attempts; i++)); do
    sc_cmd_line curl -sS -o "$body" -w '%{http_code}' --max-time 10 "$url"
    code="$(curl -sS -o "$body" -w '%{http_code}' --max-time 10 "$url" || true)"
    sc_log "GET $url attempt $i/$attempts status=$code"
    if [[ "$code" == "$want" ]]; then
      cat -- "$body"
      printf '\n'
      return 0
    fi
    if (( i < attempts )); then
      sleep 6
    fi
  done
  printf 'EVIDENCE last response body of %s:\n' "$url" >&2
  cat -- "$body" >&2
  printf '\n' >&2
  return 1
}

# sc_verify_revision <cluster> <service> <git sha> <api endpoint>: the deployed revision runs the
# image tagged with <git sha>, at least one task runs, and /healthz answers through the API.
sc_verify_revision() {
  local cluster="$1" service="$2" sha="$3" api="$4" svc td image running tasks n bad
  sc_run aws ecs wait services-stable --region "$SC_REGION" --cluster "$cluster" --services "$service"
  sc_capture svc aws ecs describe-services --region "$SC_REGION" --cluster "$cluster" --services "$service" --output json
  td="$(jq -r '.services[0].taskDefinition // empty' <<<"$svc")"
  running="$(jq -r '.services[0].runningCount // 0' <<<"$svc")"
  sc_log "service $service taskDefinition=$td runningCount=$running deployments=$(jq -r '.services[0].deployments | length' <<<"$svc")"
  if [[ -z "$td" ]]; then
    sc_fail "service $service has no task definition"
  fi
  sc_capture image aws ecs describe-task-definition --region "$SC_REGION" --task-definition "$td" \
    --query 'taskDefinition.containerDefinitions[0].image' --output text
  if [[ "$image" != *":$sha" ]]; then
    sc_fail "task definition $td runs image $image, expected tag $sha"
  fi
  if (( running < 1 )); then
    sc_fail "service $service runs $running tasks, expected at least 1"
  fi
  sc_capture tasks aws ecs list-tasks --region "$SC_REGION" --cluster "$cluster" --service-name "$service" \
    --desired-status RUNNING --query taskArns --output json
  n="$(jq 'length' <<<"$tasks")"
  if (( n < 1 )); then
    sc_fail "no RUNNING task found for $service"
  fi
  local -a arns=()
  local a
  while IFS= read -r a; do
    if [[ -n "$a" ]]; then arns+=("$a"); fi
  done < <(jq -r '.[]' <<<"$tasks")
  sc_capture tasks aws ecs describe-tasks --region "$SC_REGION" --cluster "$cluster" --tasks "${arns[@]}" --output json
  bad="$(jq -r --arg sha "$sha" --arg td "$td" '[.tasks[] | select(.taskDefinitionArn != $td or ([.containers[] | select((.image | endswith(":" + $sha)) | not)] | length > 0))] | length' <<<"$tasks")"
  if [[ "$bad" != 0 ]]; then
    printf 'EVIDENCE %s\n' "$(jq -c '[.tasks[] | {taskArn, taskDefinitionArn, lastStatus, images: [.containers[].image]}]' <<<"$tasks")" >&2
    sc_fail "$bad running task(s) do not run $td with image tag $sha"
  fi
  sc_log "running tasks: $n, all on $td with image tag $sha"
  if ! sc_http_expect "${api%/}/healthz" 200 10; then
    sc_fail "/healthz did not answer 200 through $api"
  fi
  sc_result "deployed revision verified: image tag $sha, $running running task(s), /healthz 200"
}

# ---------------------------------------------------------------------------------------------
# EMR-created network resources (human-rulings-02 item 5). On emr-spark-8 private-subnet
# clusters EMR creates its service interface endpoint in the cluster VPC, and the managed policy
# may also create default EMR security groups. Neither is in Terraform. Terraform manages only the
# S3 and DynamoDB gateway endpoints in the project VPC (P12-R4 b), so every endpoint of any other
# type in that VPC is treated as EMR-created. They are found by VPC ID, never by state address.
# All helpers below are read-only.
# ---------------------------------------------------------------------------------------------

# sc_project_emr_clusters <var> <env> <name prefix> <project tag value>: IDs (one per line) of
# the non-terminated clusters tagged Project/Environment or named with the project prefix.
sc_project_emr_clusters() {
  local __var="$1" env="$2" prefix="$3" project="$4" clist cid cinfo found=""
  sc_capture clist aws emr list-clusters --region "$SC_REGION" --active --query 'Clusters[].[Id,Name,Status.State]' --output json
  while IFS= read -r cid; do
    if [[ -z "$cid" ]]; then continue; fi
    sc_capture cinfo aws emr describe-cluster --region "$SC_REGION" --cluster-id "$cid" \
      --query '{name: Cluster.Name, state: Cluster.Status.State, tags: Cluster.Tags}' --output json
    if jq -e --arg p "$project" --arg e "$env" --arg n "$prefix" \
      '(.name | startswith($n)) or ((.tags // []) | (any(.Key == "Project" and .Value == $p) and any(.Key == "Environment" and .Value == $e)))' \
      <<<"$cinfo" >/dev/null; then
      sc_log "EMR cluster $cid $(jq -c '{name, state}' <<<"$cinfo")"
      found+="$cid"$'\n'
    fi
  done < <(jq -r '.[]?[0]' <<<"$clist")
  printf -v "$__var" '%s' "$found"
}

# sc_project_vpcs <var> <env> <project tag value>: IDs (one per line) of the VPCs tagged
# Project/Environment (the naming fallback when no Terraform state is left).
sc_project_vpcs() {
  local __var="$1" env="$2" project="$3" vlist
  sc_capture vlist aws ec2 describe-vpcs --region "$SC_REGION" \
    --filters "Name=tag:Project,Values=$project" "Name=tag:Environment,Values=$env" \
    --query 'Vpcs[].VpcId' --output json
  printf -v "$__var" '%s' "$(jq -r '.[]?' <<<"$vlist")"
}

# sc_vpc_emr_endpoints <var> <vpc id> [excluded endpoint id...]: JSON array of the endpoints in
# the VPC whose type is not Gateway and that are not gone (deleted, rejected, expired), minus the
# excluded IDs. Each item: {id, type, service, state}.
sc_vpc_emr_endpoints() {
  local __var="$1" vpc="$2"
  shift 2
  local eraw eexcl
  eexcl="$(jq -cn '$ARGS.positional' --args "$@")"
  sc_capture eraw aws ec2 describe-vpc-endpoints --region "$SC_REGION" --filters "Name=vpc-id,Values=$vpc" --output json
  printf -v "$__var" '%s' "$(jq -c --argjson ex "$eexcl" '[.VpcEndpoints[]?
    | select(.VpcEndpointType != "Gateway")
    | select((.State // "" | ascii_downcase) as $s | (["deleted", "rejected", "expired"] | index($s)) | not)
    | select(.VpcEndpointId as $i | ($ex | index($i)) | not)
    | {id: .VpcEndpointId, type: .VpcEndpointType, service: .ServiceName, state: .State}]' <<<"$eraw")"
}

# sc_vpc_emr_security_groups <var> <vpc id> [excluded group id...]: JSON array of the
# EMR-managed security groups in the VPC: name ElasticMapReduce-* or a tag key aws:elasticmapreduce:*,
# never the VPC default group, minus the excluded IDs (the Terraform-managed groups). Each item:
# {id, name}.
sc_vpc_emr_security_groups() {
  local __var="$1" vpc="$2"
  shift 2
  local graw gexcl
  gexcl="$(jq -cn '$ARGS.positional' --args "$@")"
  sc_capture graw aws ec2 describe-security-groups --region "$SC_REGION" --filters "Name=vpc-id,Values=$vpc" --output json
  printf -v "$__var" '%s' "$(jq -c --argjson ex "$gexcl" '[.SecurityGroups[]?
    | select(.GroupName != "default")
    | select(.GroupId as $g | ($ex | index($g)) | not)
    | select((.GroupName | startswith("ElasticMapReduce-")) or any((.Tags // [])[]; .Key | startswith("aws:elasticmapreduce:")))
    | {id: .GroupId, name: .GroupName}]' <<<"$graw")"
}
