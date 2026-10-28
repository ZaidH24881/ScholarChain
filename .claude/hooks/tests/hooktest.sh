#!/usr/bin/env bash
# hooktest.sh - self-contained behavioral tests for format-scala.sh, verify-tests-ran.sh,
# the guard-dangerous.sh build-scratch exception (cases that need filesystem fixtures,
# such as symbolic links), and validate-agent-files.sh --hook, including validation of
# mutated negative copies.
# Owner: factory-engineer. Constitutional. Run by validate-agent-files.sh, or by hand:
#
#   bash .claude/hooks/tests/hooktest.sh
#
# Every fixture lives under one fresh mktemp directory in the system temporary directory.
# The script removes only that directory on exit, never writes to the repository, and
# never refers to any other session's files. A stub 'sbt' on PATH keeps results
# independent of whether sbt is installed.
# Exit 0 = every check passed. Exit 1 = at least one check failed.
set -u

H="$(cd "$(dirname "$0")/.." && pwd)"
REPO="${CLAUDE_PROJECT_DIR:-$(cd "$H/../.." && pwd)}"
BASE="${TMPDIR:-/tmp}"; BASE="${BASE%/}"
WORK="$(mktemp -d "$BASE/scholarchain-hooktest.XXXXXX")" || { echo "FAIL  hooktest: mktemp failed under $BASE"; exit 1; }
case "$WORK" in
  "$BASE"/scholarchain-hooktest.?*) ;;
  *) echo "FAIL  hooktest: unexpected temporary directory '$WORK'"; exit 1 ;;
esac
cleanup() {
  case "$WORK" in
    "$BASE"/scholarchain-hooktest.?*) rm -rf "$WORK" ;;
  esac
}
trap cleanup EXIT INT TERM
export SC_HOOKTEST_ACTIVE=1   # tells validate-agent-files.sh not to recurse into this script

command -v python3 >/dev/null 2>&1 || { echo "FAIL  hooktest: python3 is required"; exit 1; }

FAILS=0; PASSES=0
ERR="$WORK/err.txt"
: > "$ERR"
check() {
  # check <name> <expected-rc> <actual-rc>
  if [ "$3" = "$2" ]; then
    PASSES=$((PASSES+1)); echo "PASS  hooktest: $1 (rc=$3)"
  else
    FAILS=$((FAILS+1)); echo "FAIL  hooktest: $1 (expected rc=$2, got rc=$3)"
    sed 's/^/      /' "$ERR" | head -8
  fi
}
check_grep() {
  # check_grep <name> <ere> <file>
  if grep -Eq -- "$2" "$3"; then
    PASSES=$((PASSES+1)); echo "PASS  hooktest: $1"
  else
    FAILS=$((FAILS+1)); echo "FAIL  hooktest: $1 (no line matching /$2/)"
  fi
}
payload() {
  # payload <json-template> : substitutes @P@ and @REPO@ and re-serializes as compact JSON.
  python3 -c 'import json,sys
t = sys.argv[1].replace("@P@", sys.argv[2]).replace("@REPO@", sys.argv[3])
print(json.dumps(json.loads(t)))' "$1" "$P" "$REPO"
}
run_gd() {
  # run_gd <agent> <command> [tmpdir] : guard-dangerous.sh on a Bash payload against the fixture project.
  python3 -c 'import json,sys
print(json.dumps({"agent_type":sys.argv[1],"cwd":sys.argv[2],"tool_name":"Bash","tool_input":{"command":sys.argv[3]}}))' "$1" "$WORK" "$2" \
    | CLAUDE_PROJECT_DIR="$P" TMPDIR="${3:-$TMPDIR}" "$H/guard-dangerous.sh" >/dev/null 2>"$ERR"
}
run_gp() {
  # run_gp <agent> <tool> <file_path> [tmpdir] : guard-paths.sh on a file-tool payload against the fixture project.
  python3 -c 'import json,sys
print(json.dumps({"agent_type":sys.argv[1],"cwd":sys.argv[2],"tool_name":sys.argv[3],"tool_input":{"file_path":sys.argv[4]}}))' "$1" "$WORK" "$2" "$3" \
    | CLAUDE_PROJECT_DIR="$P" TMPDIR="${4:-$TMPDIR}" "$H/guard-paths.sh" >/dev/null 2>"$ERR"
}

# --- Fixtures ----------------------------------------------------------------------
P="$WORK/proj"
mkdir -p "$P/modules/core/src/main/scala" "$P/.claude" "$P/docs" "$WORK/bin" "$WORK/tmp"
cp "$REPO/docs/agents.md" "$P/docs/agents.md"
printf 'object A\n' > "$P/modules/core/src/main/scala/A.scala"
touch -t 202601010000 "$P/modules/core/src/main/scala/A.scala"
printf '#!/bin/sh\nexit 1\n' > "$WORK/bin/sbt"; chmod +x "$WORK/bin/sbt"   # failing tests
export PATH="$WORK/bin:$PATH"
export TMPDIR="$WORK/tmp"   # verify-tests-ran.sh keeps its per-session state here

echo "== hooktest: fixtures under $WORK"

# --- format-scala.sh ---------------------------------------------------------------
payload '{"tool_name":"Write","tool_input":{"file_path":"@P@/docs/agents.md"}}' \
  | CLAUDE_PROJECT_DIR="$P" "$H/format-scala.sh" 2>"$ERR"
check "format-scala: non-Scala file is a no-op" 0 $?
payload '{"tool_name":"Write","tool_input":{"file_path":"@P@/modules/core/src/main/scala/A.scala"}}' \
  | CLAUDE_PROJECT_DIR="$P" "$H/format-scala.sh" 2>"$ERR"
check "format-scala: Scala file without scalafmt or .scalafmt.conf exits 0" 0 $?

# --- verify-tests-ran.sh -----------------------------------------------------------
payload '{"session_id":"t1","agent_id":"s1","cwd":"@P@","tool_name":"Edit","tool_input":{"file_path":"@P@/modules/core/src/main/scala/A.scala"}}' \
  | CLAUDE_PROJECT_DIR="$P" "$H/verify-tests-ran.sh" record 2>"$ERR"
check "verify-tests-ran: record a source edit" 0 $?

STOP='{"session_id":"t1","agent_id":"s1","agent_type":"domain-engineer","last_assistant_message":"STATUS: COMPLETE"}'
STOPB='{"session_id":"t1","agent_id":"s1","agent_type":"domain-engineer","last_assistant_message":"STATUS: BLOCKED-ON\nBLOCKED-ON OWNER: build-engineer"}'
STOPR='{"session_id":"t1","agent_id":"r1","agent_type":"code-reviewer","last_assistant_message":"VERDICT: APPROVE"}'

payload "$STOP" | CLAUDE_PROJECT_DIR="$P" "$H/verify-tests-ran.sh" check 2>"$ERR"
check "verify-tests-ran: no build.sbt yet warns and allows" 0 $?

printf 'ThisBuild / scalaVersion := "3.3.4"\n' > "$P/build.sbt"
payload "$STOP" | CLAUDE_PROJECT_DIR="$P" "$H/verify-tests-ran.sh" check 2>"$ERR"
check "verify-tests-ran: stale (no marker) and sbt check fails -> block" 2 $?

payload "$STOPB" | CLAUDE_PROJECT_DIR="$P" "$H/verify-tests-ran.sh" check 2>"$ERR"
check "verify-tests-ran: stale but agent reports BLOCKED-ON -> allow" 0 $?

touch -t 202601010100 "$P/.claude/.last-test-run"
payload "$STOP" | CLAUDE_PROJECT_DIR="$P" "$H/verify-tests-ran.sh" check 2>"$ERR"
check "verify-tests-ran: marker newer than edits -> allow" 0 $?

printf 'object A2\n' >> "$P/modules/core/src/main/scala/A.scala"
touch -t 202601010200 "$P/modules/core/src/main/scala/A.scala"
payload "$STOP" | CLAUDE_PROJECT_DIR="$P" "$H/verify-tests-ran.sh" check 2>"$ERR"
check "verify-tests-ran: edited after marker and sbt check fails -> block" 2 $?

printf '#!/bin/sh\nexit 0\n' > "$WORK/bin/sbt"   # passing tests
payload "$STOP" | CLAUDE_PROJECT_DIR="$P" "$H/verify-tests-ran.sh" check 2>"$ERR"
check "verify-tests-ran: edited after marker but sbt check passes -> allow" 0 $?
printf '#!/bin/sh\nexit 1\n' > "$WORK/bin/sbt"

payload "$STOPR" | CLAUDE_PROJECT_DIR="$P" "$H/verify-tests-ran.sh" check 2>"$ERR"
check "verify-tests-ran: non-editing reviewer -> allow" 0 $?

# --- guard-dangerous.sh build-scratch exception ------------------------------------
# A symbolic link named target must not carry the scratch exception into owned territory.
mkdir -p "$P/docs/agent-runs" "$P/.bloop"
ln -s docs "$P/target"
payload '{"agent_type":"domain-engineer","cwd":"@P@","tool_name":"Bash","tool_input":{"command":"echo x > target/agent-runs/notes.md"}}' \
  | CLAUDE_PROJECT_DIR="$P" "$H/guard-dangerous.sh" >/dev/null 2>"$ERR"
check "guard-dangerous: scratch path through a symlink (target -> docs) is blocked" 2 $?
payload '{"agent_type":"domain-engineer","cwd":"@P@","tool_name":"Bash","tool_input":{"command":"echo x > .bloop/notes.txt"}}' \
  | CLAUDE_PROJECT_DIR="$P" "$H/guard-dangerous.sh" >/dev/null 2>"$ERR"
check "guard-dangerous: real root-level scratch directory (.bloop) is allowed for a roster agent" 0 $?
payload '{"agent_type":"general-purpose","cwd":"@P@","tool_name":"Bash","tool_input":{"command":"echo x > .bloop/notes.txt"}}' \
  | CLAUDE_PROJECT_DIR="$P" "$H/guard-dangerous.sh" >/dev/null 2>"$ERR"
check "guard-dangerous: root-level scratch directory is blocked for a non-roster agent" 2 $?

# --- Temporary-directory writes are judged by physical location -------------------------
# Links and hard links in the temporary directory must not carry a write into the project.
# Every fixture is under $WORK; the absent-file checks only send payloads, nothing is written.
T="$WORK/tmp"
mkdir -p "$T/other" "$T/drop"
printf 'x\n' > "$P/CLAUDE.md"
ln -s "$P" "$T/sc-link"                       # symlink in temp -> project root
ln "$P/CLAUDE.md" "$T/hard"                   # hard link in temp -> project file
ln -s "$P/new-file.txt" "$T/dangling"         # dangling symlink in temp -> project path
ln -s "$P/docs/agents.md" "$T/drop/a.txt"    # entry inside a temp directory -> project file
ln -s "$T/other" "$T/ok-link"                 # symlink in temp -> elsewhere in temp
printf 'y\n' > "$T/other/a.txt"
NEWNAME="scholarchain-hooktest-absent-$$.txt"

run_gp general-purpose Write "$T/sc-link/.claude/settings.json"
check "guard-paths: Write to <temp-link-to-project>/.claude/settings.json is blocked (general-purpose)" 2 $?
run_gp factory-engineer Write "$T/sc-link/.claude/settings.json"
check "guard-paths: Write to <temp-link-to-project>/.claude/settings.json is blocked (factory-engineer)" 2 $?
run_gd general-purpose "echo x > $T/sc-link/.claude/settings.json"
check "guard-dangerous: echo x > <temp-link-to-project>/.claude/settings.json is blocked" 2 $?
run_gd domain-engineer "cd $T/sc-link && echo x > .claude/settings.json"
check "guard-dangerous: cd <temp-link-to-project> then a relative redirect is blocked" 2 $?
run_gd general-purpose "echo x | tee $T/sc-link/CLAUDE.md"
check "guard-dangerous: tee into <temp-link-to-project>/CLAUDE.md is blocked" 2 $?
run_gd general-purpose "echo x > $T/hard"
check "guard-dangerous: shell write to a temp hard link of a project file is blocked" 2 $?
run_gp general-purpose Write "$T/hard"
check "guard-paths: Write to a temp hard link of a project file is blocked" 2 $?
run_gp general-purpose Write "$T/dangling"
check "guard-paths: Write to a dangling temp symlink that points into the project is blocked" 2 $?
run_gd general-purpose "cp $T/other/a.txt $T/drop"
check "guard-dangerous: cp into a temp directory whose entry links into the project is blocked" 2 $?
run_gd general-purpose "ln -s $P $T/new-link"
check "guard-dangerous: ln -s <project> <temp> is blocked" 2 $?
run_gd domain-engineer "ln $P/CLAUDE.md $T/hard2"
check "guard-dangerous: ln <project-file> <temp> (hard link) is blocked" 2 $?
run_gd general-purpose "ln -s $T/hard $T/via-hard"
check "guard-dangerous: ln -s to a multiply hard-linked temp file is blocked" 2 $?
run_gd general-purpose "ln -s $T/other $T/ok-link2"
check "guard-dangerous: ln -s <temp> <temp> is allowed" 0 $?
run_gp general-purpose Write "$T/ok-link/x.txt"
check "guard-paths: Write through a temp symlink that points elsewhere in temp is allowed" 0 $?
run_gd general-purpose "echo x > $T/ok-link/x.txt"
check "guard-dangerous: shell write through a temp symlink that points elsewhere in temp is allowed" 0 $?
run_gp general-purpose Write "$BASE/$NEWNAME" "$BASE"
check "guard-paths: Write of a new file under the real TMPDIR is allowed" 0 $?
run_gp general-purpose Write "/tmp/$NEWNAME" "$BASE"
check "guard-paths: Write of a new file under /tmp is allowed" 0 $?
run_gd general-purpose "echo x > \$TMPDIR/$NEWNAME" "$BASE"
check "guard-dangerous: echo x > \$TMPDIR/<new file> (real TMPDIR) is allowed" 0 $?
run_gd general-purpose "echo x > $BASE/$NEWNAME" "$BASE"
check "guard-dangerous: echo x > <real TMPDIR>/<new file> is allowed" 0 $?
run_gd general-purpose "echo x > /tmp/$NEWNAME" "$BASE"
check "guard-dangerous: echo x > /tmp/<new file> is allowed" 0 $?

# --- validate-agent-files.sh --hook --------------------------------------------------
payload '{"tool_name":"Write","tool_input":{"file_path":"@REPO@/modules/core/x.scala"}}' \
  | CLAUDE_PROJECT_DIR="$REPO" "$H/validate-agent-files.sh" --hook >/dev/null 2>"$ERR"
check "validate --hook: non-constitutional path exits 0 immediately" 0 $?

payload '{"tool_name":"Edit","tool_input":{"file_path":"@REPO@/docs/agents.md"}}' \
  | CLAUDE_PROJECT_DIR="$REPO" "$H/validate-agent-files.sh" --hook --no-probes >/dev/null 2>"$ERR"
RC=$?
check "validate --hook: constitutional path on the real repository passes" 0 "$RC"
if grep -q '^FAIL' "$ERR"; then
  FAILS=$((FAILS+1)); echo "FAIL  hooktest: real repository validation printed FAIL lines:"; grep '^FAIL' "$ERR" | sed 's/^/      /'
fi

# Negative copies of the control plane, each with one deliberate defect.
make_copy() {
  # make_copy <dir>
  mkdir -p "$1/.claude" "$1/docs"
  cp -R "$REPO/.claude/agents" "$REPO/.claude/hooks" "$REPO/.claude/commands" "$1/.claude/"
  cp "$REPO/.claude/settings.json" "$1/.claude/settings.json"
  cp "$REPO/CLAUDE.md" "$1/CLAUDE.md"
  cp "$REPO/docs/agents.md" "$1/docs/agents.md"
  cp "$REPO/.mcp.json" "$1/.mcp.json"
}
mutate() {
  # mutate <file> <sed-expression> : rewrite a fixture file (never a repository file).
  case "$1" in "$WORK"/*) ;; *) echo "FAIL  hooktest: refusing to mutate '$1' outside $WORK"; exit 1 ;; esac
  sed -e "$2" "$1" > "$1.new" && mv "$1.new" "$1"
}

N1="$WORK/neg-reviewer-write"
make_copy "$N1"
mutate "$N1/.claude/agents/code-reviewer.md" 's/^tools: Read, Grep, Glob$/tools: Read, Grep, Glob, Write, Bash/'
check_grep "negative copy 1: code-reviewer was given Write and Bash" '^tools: Read, Grep, Glob, Write, Bash$' "$N1/.claude/agents/code-reviewer.md"
payload "{\"tool_name\":\"Edit\",\"tool_input\":{\"file_path\":\"$N1/.claude/agents/code-reviewer.md\"}}" \
  | CLAUDE_PROJECT_DIR="$N1" "$H/validate-agent-files.sh" --hook --no-probes >/dev/null 2>"$ERR"
check "validate --hook: mutated copy 1 (reviewer with write tools) fails" 2 $?
check_grep "validate --hook: mutated copy 1 reports the reviewer fence" '^FAIL .*fence: code-reviewer has no Write' "$ERR"

N2="$WORK/neg-report-contract"
make_copy "$N2"
mutate "$N2/.claude/agents/domain-engineer.md" 's/^COMMANDS RUN:.*$/COMMANDS RUN:/'
check_grep "negative copy 2: domain-engineer COMMANDS RUN contract reverted" '^COMMANDS RUN:$' "$N2/.claude/agents/domain-engineer.md"
payload "{\"tool_name\":\"Edit\",\"tool_input\":{\"file_path\":\"$N2/.claude/agents/domain-engineer.md\"}}" \
  | CLAUDE_PROJECT_DIR="$N2" "$H/validate-agent-files.sh" --hook --no-probes >/dev/null 2>"$ERR"
check "validate --hook: mutated copy 2 (weak COMMANDS RUN contract) fails" 2 $?
check_grep "validate --hook: mutated copy 2 reports the report-contract check" '^FAIL .*domain-engineer.*COMMANDS RUN' "$ERR"

echo "== hooktest summary: $PASSES passed, $FAILS failed"
[ "$FAILS" -eq 0 ] || exit 1
exit 0
