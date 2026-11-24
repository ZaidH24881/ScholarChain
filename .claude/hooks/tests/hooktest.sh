#!/usr/bin/env bash
# hooktest.sh - self-contained behavioral tests for format-scala.sh, verify-tests-ran.sh
# (including the main-session Stop union of every agent's recorded edits),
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
# A stub ps prints a controlled process list ($WORK/ps.txt; exit 1 while $WORK/ps.fail
# exists), so verify-tests-ran.sh never sees a real sbt running on this machine.
printf '#!/bin/sh\n[ -f "%s/ps.fail" ] && exit 1\ncat "%s/ps.txt"\n' "$WORK" "$WORK" > "$WORK/bin/ps"; chmod +x "$WORK/bin/ps"
printf '  11 /usr/bin/vim build.sbt\n  12 rg -n sbt docs\n  13 /bin/zsh -l\n' > "$WORK/ps.txt"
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

# --- verify-tests-ran.sh: main-session Stop judges every agent's recorded edits --------
# Session t2: a subagent (s2) changed B.scala after the marker; the orchestrator did not edit.
VT="$H/verify-tests-ran.sh"
touch -t 202601010300 "$P/.claude/.last-test-run"
printf 'object B\n' > "$P/modules/core/src/main/scala/B.scala"
payload '{"session_id":"t2","agent_id":"s2","cwd":"@P@","tool_name":"Write","tool_input":{"file_path":"@P@/modules/core/src/main/scala/B.scala"}}' \
  | CLAUDE_PROJECT_DIR="$P" "$VT" record 2>"$ERR"
check "verify-tests-ran: record a subagent edit (session t2)" 0 $?
touch -t 202601010400 "$P/modules/core/src/main/scala/B.scala"
MAIN2='{"session_id":"t2","last_assistant_message":"The domain-engineer reported STATUS: COMPLETE."}'

payload '{"session_id":"t2","agent_id":"s9","agent_type":"code-reviewer","last_assistant_message":"VERDICT: APPROVE"}' \
  | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: SubagentStop still reads only that agent's own edits" 0 $?

payload "$MAIN2" | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: main Stop, subagent edit newer than marker, sbt check fails -> block" 2 $?
check_grep "verify-tests-ran: main Stop refusal names the subagent file and agent" 'B\.scala\[subagent:s2\]' "$ERR"
check_grep "verify-tests-ran: main Stop refusal tells the orchestrator to treat the result as FAILED" 'treat the result as FAILED' "$ERR"

payload '{"session_id":"t2","stop_hook_active":true,"last_assistant_message":"Done."}' \
  | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: main Stop re-entry (stop_hook_active) with only subagent edits -> allow, no loop" 0 $?
check_grep "verify-tests-ran: main Stop re-entry warns that the edits are still uncovered" 'avoid a stop-hook loop' "$ERR"

payload '{"session_id":"t2","last_assistant_message":"STATUS: FAILED\nRouted back to domain-engineer."}' \
  | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: main Stop with stale subagent edits but STATUS: FAILED -> allow" 0 $?

printf '#!/bin/sh\nexit 0\n' > "$WORK/bin/sbt"   # passing tests
payload "$MAIN2" | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: main Stop, subagent edit stale but sbt check passes -> allow" 0 $?
printf '#!/bin/sh\nexit 1\n' > "$WORK/bin/sbt"

touch -t 202601010500 "$P/.claude/.last-test-run"
payload "$MAIN2" | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: main Stop, passing marker newer than all edits -> allow" 0 $?

# Session t3: a subagent (s3) recorded C.scala, which was later deleted. The edits file
# is newer than the marker, so the deletion is not yet covered by a passing run.
printf 'object C\n' > "$P/modules/core/src/main/scala/C.scala"
payload '{"session_id":"t3","agent_id":"s3","cwd":"@P@","tool_name":"Write","tool_input":{"file_path":"@P@/modules/core/src/main/scala/C.scala"}}' \
  | CLAUDE_PROJECT_DIR="$P" "$VT" record 2>"$ERR"
rm -f "$P/modules/core/src/main/scala/C.scala"
payload '{"session_id":"t3","last_assistant_message":"Done."}' | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: main Stop, deleted subagent file recorded after the marker -> block" 2 $?
check_grep "verify-tests-ran: main Stop refusal marks the deleted file" 'C\.scala\(deleted\)\[subagent:s3\]' "$ERR"
touch -t 203001010000 "$P/.claude/.last-test-run"
payload '{"session_id":"t3","last_assistant_message":"Done."}' | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: main Stop, deleted file covered by a later passing marker -> allow" 0 $?

# Session t4: orchestrator-only edits (main.edits) keep the original behavior, including
# under stop_hook_active.
printf 'object D\n' > "$P/modules/core/src/main/scala/D.scala"
payload '{"session_id":"t4","cwd":"@P@","tool_name":"Edit","tool_input":{"file_path":"@P@/modules/core/src/main/scala/D.scala"}}' \
  | CLAUDE_PROJECT_DIR="$P" "$VT" record 2>"$ERR"
touch -t 203101010000 "$P/modules/core/src/main/scala/D.scala"
payload '{"session_id":"t4","last_assistant_message":"Done."}' | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: main Stop, orchestrator's own stale edit, sbt check fails -> block" 2 $?
payload '{"session_id":"t4","stop_hook_active":true,"last_assistant_message":"Done."}' | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: main Stop, orchestrator's own stale edit is not relaxed by stop_hook_active" 2 $?
touch -t 203201010000 "$P/.claude/.last-test-run"
payload '{"session_id":"t4","last_assistant_message":"Done."}' | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: main Stop, orchestrator's own edit covered by marker -> allow" 0 $?

# --- verify-tests-ran.sh: never start sbt while another sbt is running ----------------
# Session t5: subagent s5 changed E.scala after the marker. The stub sbt records each start.
SBTLOG="$WORK/sbt-started"
LOCK="$WORK/tmp/scholarchain-hooks/sbt-check.lock"
stub_sbt() { printf '#!/bin/sh\necho started >> "%s"\nexit %s\n' "$SBTLOG" "$1" > "$WORK/bin/sbt"; chmod +x "$WORK/bin/sbt"; rm -f "$SBTLOG"; }
not_started() {
  if [ -e "$SBTLOG" ]; then FAILS=$((FAILS+1)); echo "FAIL  hooktest: $1 (the hook started sbt)"; else PASSES=$((PASSES+1)); echo "PASS  hooktest: $1"; fi
}
was_started() {
  if [ -e "$SBTLOG" ]; then PASSES=$((PASSES+1)); echo "PASS  hooktest: $1"; else FAILS=$((FAILS+1)); echo "FAIL  hooktest: $1 (the hook did not start sbt)"; fi
}
printf 'object E\n' > "$P/modules/core/src/main/scala/E.scala"
payload '{"session_id":"t5","agent_id":"s5","cwd":"@P@","tool_name":"Write","tool_input":{"file_path":"@P@/modules/core/src/main/scala/E.scala"}}' \
  | CLAUDE_PROJECT_DIR="$P" "$VT" record 2>"$ERR"
touch -t 203301010000 "$P/modules/core/src/main/scala/E.scala"
STOP5='{"session_id":"t5","agent_id":"s5","agent_type":"domain-engineer","last_assistant_message":"STATUS: COMPLETE"}'
STOP5B='{"session_id":"t5","agent_id":"s5","agent_type":"domain-engineer","last_assistant_message":"STATUS: BLOCKED-ON\nBLOCKED-ON OWNER: orchestrator"}'
STOP5F='{"session_id":"t5","agent_id":"s5","agent_type":"domain-engineer","last_assistant_message":"STATUS: FAILED"}'

stub_sbt 0
printf '  101 /usr/bin/java -Xmx2g -jar /opt/homebrew/Cellar/sbt/1.10.7/libexec/bin/sbt-launch.jar -batch check\n' > "$WORK/ps.txt"
payload "$STOP5" | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: sbt launcher JVM already running -> refuse the stop" 2 $?
check_grep "verify-tests-ran: refusal says an sbt run is in progress" 'sbt run is already in progress' "$ERR"
check_grep "verify-tests-ran: refusal names BLOCKED-ON and FAILED as the way out" 'STATUS: BLOCKED-ON or STATUS: FAILED' "$ERR"
not_started "verify-tests-ran: no second sbt started while a launcher JVM runs"

printf '  202 /bin/bash /opt/homebrew/bin/sbt -batch Test/compile\n' > "$WORK/ps.txt"
payload "$STOP5" | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: sbt script already running -> refuse the stop" 2 $?
not_started "verify-tests-ran: no second sbt started while an sbt script runs"

payload "$STOP5B" | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: sbt running but agent reports BLOCKED-ON -> allow (escape unchanged)" 0 $?
not_started "verify-tests-ran: BLOCKED-ON escape starts no sbt"
payload "$STOP5F" | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: sbt running but agent reports FAILED -> allow (escape unchanged)" 0 $?
not_started "verify-tests-ran: FAILED escape starts no sbt"

payload '{"session_id":"t5","last_assistant_message":"Done."}' | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: main Stop, subagent edit stale and sbt running -> refuse" 2 $?
not_started "verify-tests-ran: main Stop starts no sbt while one runs"

printf '  11 /usr/bin/vim build.sbt\n  12 rg -n sbt docs\n  13 /bin/zsh -l\n' > "$WORK/ps.txt"
mkdir -p "$LOCK"; printf '%s\n' "$$" > "$LOCK/pid"
payload "$STOP5" | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: another hook holds the sbt lock (live PID) -> refuse" 2 $?
not_started "verify-tests-ran: no sbt started while another hook holds the lock"
rm -rf "$LOCK"

sh -c 'exit 0' & DEADPID=$!; wait "$DEADPID"
mkdir -p "$LOCK"; printf '%s\n' "$DEADPID" > "$LOCK/pid"
payload "$STOP5" | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: stale sbt lock (dead PID) is replaced and sbt check passes -> allow" 0 $?
was_started "verify-tests-ran: sbt started after replacing a stale lock"
if [ -e "$LOCK" ]; then FAILS=$((FAILS+1)); echo "FAIL  hooktest: verify-tests-ran: lock released after the run"; else PASSES=$((PASSES+1)); echo "PASS  hooktest: verify-tests-ran: lock released after the run"; fi

stub_sbt 1
payload "$STOP5" | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: no sbt running, sbt check fails -> block (unchanged)" 2 $?
check_grep "verify-tests-ran: no sbt running reports the failed sbt check" "'sbt check' FAILED" "$ERR"
was_started "verify-tests-ran: no sbt running -> the hook runs sbt check"
stub_sbt 0
payload "$STOP5" | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: no sbt running, sbt check passes -> allow (unchanged)" 0 $?
was_started "verify-tests-ran: no sbt running -> sbt check ran and passed"

touch "$WORK/ps.fail"; stub_sbt 0; touch -t 203401010000 "$P/modules/core/src/main/scala/E.scala"
payload "$STOP5" | CLAUDE_PROJECT_DIR="$P" "$VT" check 2>"$ERR"
check "verify-tests-ran: process list unreadable -> refuse (fail closed)" 2 $?
not_started "verify-tests-ran: no sbt started when the process list is unreadable"
rm -f "$WORK/ps.fail"
printf '#!/bin/sh\nexit 1\n' > "$WORK/bin/sbt"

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

# --- guard-dangerous.sh: '(' and ')' inside quoted arguments of a plain rg or grep -----
# A '(' or ')' inside a quoted argument of a single plain rg or grep command must not
# start a new command word (Phase 5 false positive). Every real subshell, command or
# process substitution, here-string, separator, and the Phase 4 review-01 bypass shapes
# must still be refused. @P@ expands to the fixture project root.
gd_case() {
  # gd_case <expected-rc> <agent> <command>
  local c="${3//@P@/$P}" label
  run_gd "$2" "$c"
  local rc=$?
  label="$(printf '%s' "$3" | tr '\n\t' '~~')"
  check "guard-dangerous parens: ${2:-orchestrator}: $label" "$1" "$rc"
}
mkdir -p "$P/modules/entity-resolution/src" "$P/docs/agent-runs"
printf 'x\n' > "$P/modules/x.sh"
# Must now pass: read-only searches whose quoted pattern contains '(' or ')'.
gd_case 0 "" 'rg -F -n "X(" @P@/modules'
gd_case 0 "" "rg -F -n 'X(' @P@/modules"
gd_case 0 entity-resolution-engineer 'rg -n -F "LabeledPair(" @P@/modules/entity-resolution/src'
gd_case 0 domain-engineer 'rg -F -n "r.int(" @P@/modules'
gd_case 0 "" 'rg -F -n -A 3 "Provenance(" @P@/modules --max-count 3'
gd_case 0 "" 'grep -F -n "X(" @P@/modules/x.sh'
gd_case 0 "" 'rg -F -n "foo)" @P@/modules/x.sh'
gd_case 0 "" "rg -n \"it's (\" @P@/modules"
gd_case 0 "" "rg -n 'say \"(\" now' @P@/modules"
gd_case 0 "" "rg -n '(a|b)' @P@/modules"
# Must still be refused: real subshells, substitutions, separators, and redirects.
gd_case 2 "" 'rg x "$(./script)"'
gd_case 2 "" 'rg x "a" ; (./script)'
gd_case 2 "" 'rg "x(" @P@/modules && ./script'
gd_case 2 "" "bash -c \"rg 'x(' p; ./s\""
gd_case 2 "" 'rg x "$(bash docs/agent-runs/x.sh)"'
gd_case 2 "" 'rg x `bash docs/agent-runs/x.sh`'
gd_case 2 "" 'rg "x(" `./s`'
gd_case 2 "" "rg 'x(' '\$(./s)' ; ./s"
gd_case 2 "" 'rg "x(" @P@/modules ; (bash docs/agent-runs/x.sh)'
gd_case 2 "" '(bash docs/agent-runs/x.sh)'
gd_case 2 "" 'rg x <(bash docs/agent-runs/x.sh)'
gd_case 2 "" 'rg "x(" <(./docs/agent-runs/x.sh)'
gd_case 2 "" 'rg "x(" <<< "$(bash docs/agent-runs/x.sh)"'
gd_case 2 "" "rg \"a'(\" ; ./docs/agent-runs/x.sh \"'\""
gd_case 2 "" "rg 'a\"(' ; ./docs/agent-runs/x.sh '\"'"
gd_case 2 "" 'rg "x\"(" ; ./docs/agent-runs/x.sh "\""'
gd_case 2 "" "rg 'x\\'(' ; ./docs/agent-runs/x.sh"
gd_case 2 "" 'rg “x(” ; ./docs/agent-runs/x.sh'
gd_case 2 "" 'rg ‘x(’ ./docs/agent-runs/x.sh'
gd_case 2 "" 'rg "x(" @P@/modules > @P@/CLAUDE.md'
gd_case 2 "" 'rg "x(" @P@/modules | bash'
gd_case 2 "" 'rg "x(" @P@/modules|bash'
gd_case 2 "" 'rg "x(" @P@/modules &./docs/agent-runs/x.sh'
gd_case 2 "" 'grep "x(" @P@/modules || ./docs/agent-runs/x.sh'
gd_case 2 "" "$(printf 'rg "x(" @P@/modules\n./docs/agent-runs/x.sh')"
gd_case 2 "" "$(printf 'rg "x(" @P@/modules\t; ./docs/agent-runs/x.sh')"
gd_case 2 "" 'rg "x(" @P@/modules ;./docs/agent-runs/x.sh'
gd_case 2 "" ' rg "x(" @P@/modules ; ./docs/agent-runs/x.sh'
gd_case 2 "" 'rg "(" "x" ")" ; ./docs/agent-runs/x.sh'
gd_case 2 "" 'rg "x(" @P@/modules#; ./docs/agent-runs/x.sh'
gd_case 2 "" 'rg "x(" {@P@/modules,;./docs/agent-runs/x.sh}'
gd_case 2 "" 'rg "x(" @P@/modules\;./docs/agent-runs/x.sh'
gd_case 2 "" "rg 'x(' p; /bin/ba[s]h docs/agent-runs/x.sh"
# Argument-less command words (empty ARGS) once crashed the guard under set -u (exit 1,
# which Claude Code treats as allow). The guard now fails closed on any internal error.
gd_case 2 "" 'sed ; bash docs/agent-runs/x.sh'
gd_case 2 "" 'rm ; ./docs/agent-runs/x.sh'
gd_case 2 "" 'export ; bash docs/agent-runs/x.sh'
gd_case 2 "" 'grep -E "a|rg" @P@/modules ; ./docs/agent-runs/x.sh'
gd_case 2 "" 'LC_ALL=C rg "x(" @P@/modules/x.sh'
# Secret reads and limitation-1 mentions are still refused inside a plain search.
gd_case 2 "" 'rg "x(" .env'
gd_case 2 "" 'rg "x(" "/Users/someone/.aws/credentials"'
gd_case 2 "" 'rg "terraform apply (" @P@/modules'
gd_case 2 "" "rg 'git push --force (' @P@/modules"
# Program execution through search-tool options and configuration.
gd_case 2 "" 'rg "x(" @P@/modules --pre=./docs/agent-runs/x.sh'
gd_case 2 "" 'rg --pre ./docs/agent-runs/x.sh x @P@/modules'
gd_case 2 "" 'rg --pre=bash x @P@/modules'
gd_case 2 "" 'rg --hostname-bin=./docs/agent-runs/x.sh x @P@/modules'
gd_case 2 "" 'RIPGREP_CONFIG_PATH=/tmp/rgc rg x @P@/modules'
gd_case 2 "" 'export RIPGREP_CONFIG_PATH=/tmp/rgc'
# Phase 4 review-01 bypass shapes.
gd_case 2 "" "$(printf "cat <<<'EOF'\necho x > @P@/CLAUDE.md\nEOF")"
gd_case 2 "" "$(printf "rg <<<'EOF'\n./docs/agent-runs/x.sh\nEOF")"
gd_case 2 "" "/bin/z?h -c 'echo x > @P@/CLAUDE.md'"
gd_case 2 "" "/bin/ba[s]h -c 'echo x > @P@/CLAUDE.md'"
gd_case 2 domain-engineer "awk 'BEGIN{print \"a;b\" > \"@P@/CLAUDE.md\"}'"
gd_case 2 "" "perl -e 'open(F,\"|bash docs/agent-runs/x.sh\")'"
gd_case 2 "" "php -r 'passthru(\"bash docs/agent-runs/x.sh\");'"
# A newline separates commands exactly like ';'. The second line is its own command word.
gd_case 2 "" "$(printf 'echo hi\nbash docs/agent-runs/x.sh')"
gd_case 2 "" "$(printf 'echo hi\n./docs/agent-runs/x.sh')"
gd_case 2 "" "$(printf 'true\nrm -rf /')"
gd_case 2 domain-engineer "$(printf 'true\ncp a.txt @P@/modules/rag/x.txt')"
gd_case 2 "" "$(printf 'rg x @P@/modules\n/bin/bash docs/agent-runs/x.sh')"
gd_case 2 "" "$(printf 'terraform \\\napply')"
gd_case 0 "" "$(printf 'ls @P@/modules\nls @P@/docs')"
# A system-directory command word must be literal: globs and expansions hide the program.
gd_case 2 "" '/bin/ba[s]h docs/agent-runs/x.sh'
gd_case 2 "" '/bin/z?h docs/agent-runs/x.sh'
gd_case 2 "" '/bin/${SHELL##*/} docs/agent-runs/x.sh'
gd_case 2 "" '/usr/bin/e?v bash docs/agent-runs/x.sh'
gd_case 0 "" '/usr/bin/git status'

# --- guard-dangerous.sh: zsh expansions that hide the program (Phase 5 work order 50) ---
# Each refusal is checked in plain commands, after wrappers, in -c strings, in newline
# segments, and in substitutions. gd_msg also checks the refusal text, so these cases
# show a policy deny rather than a crash of the guard (a crash also exits 2).
gd_msg() {
  # gd_msg <agent> <command> <ere> : must be refused with a message matching <ere>.
  gd_case 2 "$1" "$2"
  check_grep "guard-dangerous zsh message: $(printf '%s' "$2" | tr '\n\t' '~~')" "$3" "$ERR"
}
EQ="begins with '='"
QUAL="glob qualifier|\\(#"
GLOBW="glob or wildcard characters in|contains glob or wildcard"
gd_msg "" '=git push --force' "$EQ"
gd_msg "" '=bash docs/agent-runs/x.sh' "$EQ"
gd_msg "" '=rm -rf modules/core' "$EQ"
gd_msg "" '=aws s3 rm s3://b --recursive' "$EQ"
gd_msg "" '=sudo x' "$EQ"
gd_msg "" '=rg --pre=./x x .' "$EQ"
gd_msg "" '=ls' "$EQ"
gd_msg "" 'env =git push --force' "$EQ"
gd_msg "" 'command =git status' "$EQ"
gd_msg "" 'nice -n 5 =ls' "$EQ"
gd_msg "" 'bash -c "=git push --force"' "$EQ"
gd_msg "" "$(printf 'echo hi\n=git push --force')" "$EQ"
gd_msg "" "ls *(e:'bash x.sh':)" "$QUAL"
gd_msg "" 'ls *(e{...})' "$QUAL"
gd_msg "" 'ls *(+fn)' "$QUAL"
gd_msg "" 'ls foo(.)' "$QUAL"
gd_msg "" 'print -l **/*(.)' "$QUAL"
gd_msg "" "ls *(#qe:'bash x.sh':)" "$QUAL"
gd_msg "" "env ls *(e:'bash x.sh':)" "$QUAL"
gd_msg "" "zsh -c \"ls *(e:'bash x.sh':)\"" "$QUAL"
gd_msg "" 'eval "ls *(+fn)"' "$QUAL"
gd_msg "" "echo \$(ls *(e:'bash x.sh':))" "$QUAL"
gd_msg "" 'echo "$(ls foo(.))"' "$QUAL"
gd_msg "" "$(printf 'echo hi\nls *(+fn)')" "$QUAL"
gd_msg "" "$(printf "zsh <<'EOF'\nls *(+fn)\nEOF")" "$QUAL"
gd_msg "" "$(printf 'cat <<EOF\n$(ls *(+fn))\nEOF')" "$QUAL"
gd_msg "" 'f() { ls; }' "$QUAL"
gd_msg "" 'ba?h x.sh' "$GLOBW"
gd_msg "" 'ba[s]h x.sh' "$GLOBW"
gd_msg "" 'b*sh x' "$GLOBW"
gd_msg "" '{bash,x.sh}' "$GLOBW"
gd_msg "" 'python<-> docs/agent-runs/x.py' "$GLOBW"
gd_msg "" 'env ba?h x.sh' "$GLOBW"
gd_msg "" 'command b*sh x' "$GLOBW"
gd_msg "" 'nice -n 5 ba?h x.sh' "$GLOBW"
gd_msg "" 'exec -a x ba?h x.sh' "$GLOBW"
gd_msg "" 'find . -name x -exec ba?h {} +' "$GLOBW"
gd_msg "" "bash -c 'ba?h x.sh'" "$GLOBW"
gd_msg "" "$(printf 'echo hi\nba?h x.sh')" "$GLOBW"
gd_msg "" 'rg --pre=x x .' 'runs a program'
gd_msg "" 'rg --pre-glob=* x .' 'runs a program'
gd_msg "" 'rg -z x .' 'decompression'
gd_msg "" 'grep --filter=bash x .' 'ugrep option --filter'
gd_msg "" 'grep --filt=bash x .' 'ugrep option --filter'
gd_msg "" 'grep --pager x .' 'ugrep option --pager'
gd_msg "" 'grep --view=vim x .' 'ugrep option --view'
gd_msg "" 'grep --config=x x .' 'ugrep option --config'
gd_msg "" 'grep ---x x .' 'configuration file'
gd_msg "" 'grep -Q x .' 'query mode'
gd_msg "" 'egrep --pager x .' 'ugrep option --pager'
gd_msg "" 'fgrep --view x .' 'ugrep option --view'
gd_msg "" 'ugrep --filter=x x .' 'ugrep option --filter'
gd_msg "" 'ug x .' 'ugrep'
gd_msg "" 'command grep --filter=bash x .' 'ugrep option --filter'
gd_msg "" 'bash -c "grep --filter=bash x ."' 'ugrep option --filter'
gd_msg "" 'setopt globsubst' 'GLOB_SUBST'
gd_msg "" 'echo ${~x}' 'parameter flags'
gd_msg "" 'echo ${(e)x}' 'parameter flags'
# Glob grouping without a wildcard matches only an existing path of the same name.
printf 'x\n' > "$WORK/bash"
gd_msg "" 'b(a(s)h) -n x' 'matches the existing path'
rm -f "$WORK/bash"
# Ordinary commands stay allowed.
gd_case 0 "" 'ls -la modules'
gd_case 0 "" 'rg -F -n "X(" modules'
gd_case 0 "" 'grep -n foo file'
gd_case 0 "" 'sbt -batch check'
gd_case 0 "" 'git status'
gd_case 0 "" 'git diff -- file'
gd_case 0 "" 'find modules -name x'
gd_case 0 "" 'bash @P@/.claude/hooks/validate-agent-files.sh'
gd_case 0 "" 'echo a=b'
gd_case 0 "" 'ls *.scala'
gd_case 0 "" '( ls )'
gd_case 0 "" 'cmd1 ; ( cmd2 )'
gd_case 0 "" '[ -f build.sbt ] && echo ok'
gd_case 0 "" 'for f in *.md; do echo $f; done'
gd_case 0 "" "find modules -name '*.scala' -exec grep -n foo {} +"
gd_case 0 "" 'echo "*(e:x:)"'
gd_case 0 "" "ls modules # it's a comment"
gd_case 0 "" "$(printf "python3 - <<'EOF'\nprint(sorted([1]))\nEOF")"
gd_case 0 "" 'grep --no-config -n foo file'
gd_case 0 "" 'rg --pretty -n foo modules'

# --- guard-dangerous.sh: CLAUDECODE tampering (Phase 12 work order 14, B13-2) ----------
# Each refusal is checked for its message, so a crash of the guard cannot pass as a deny.
CCU="Unsetting, reassigning, or hiding CLAUDECODE"
CCE="emptied environment"
CCM="Pattern-based unset or typeset"
gd_msg "" 'unset CLAUDECODE' "$CCU"
gd_msg "" 'env -u CLAUDECODE ls' "$CCU"
gd_msg "" 'env --unset=CLAUDECODE ls' "$CCU"
gd_msg "" 'CLAUDECODE= ls' "$CCU"
gd_msg "" 'export CLAUDECODE=0' "$CCU"
gd_msg "" 'declare CLAUDECODE=x' "$CCU"
gd_msg "" 'typeset +x CLAUDECODE' "$CCU"
gd_msg "" 'nice -n 5 env -u CLAUDECODE ls' "$CCU"
gd_msg "" 'nice -n 5 unset CLAUDECODE' "$CCU"
gd_msg "" "bash -c 'unset CLAUDECODE; ls'" "$CCU"
gd_msg "" "$(printf 'echo hi\nunset CLAUDECODE')" "$CCU"
gd_msg deploy-engineer 'nice -n 5 env -u CLAUDECODE ls' "$CCU"
gd_msg "" "unset -m 'CLAUDE*'" "$CCM"
gd_msg "" 'env -i ls' "$CCE"
gd_msg "" 'env - ls' "$CCE"
gd_msg "" 'env --ignore-environment ls' "$CCE"
gd_msg "" 'nice -n 5 env -i ls' "$CCE"
gd_msg "" 'exec -c ls' "$CCE"
gd_case 0 "" 'rg -F -n CLAUDECODE modules'
gd_case 0 "" 'env LC_ALL=C sort file'

# --- Terraform state reach (Phase 15 work order 01, incident I-12) ---------------------
# Fake state only: an empty x.tfstate in the fixture project. Every refusal is checked for
# its message, so a crash of the guard cannot pass as a deny.
mkdir -p "$P/infra/terraform/environments" "$P/held/deep" "$P/modules/services/src" "$P/scripts"
: > "$P/infra/terraform/main.tf"; : > "$P/infra/terraform/terraform.tfstate"; : > "$P/held/deep/x.tfstate"
STM='would reach Terraform state'
for STD in infra/terraform infra/terraform/environments held held/deep . infra; do
  gd_msg "" "cd @P@ && rg -n word $STD" "$STM"
  gd_msg "" "grep -rn word @P@/$STD" "$STM"
  gd_msg "" "find @P@/$STD -type f" "$STM"
  gd_msg "" "ls -laR @P@/$STD" "$STM"
done
for STC in 'grep -R w' 'grep --recursive w' 'grep -d recurse w' 'egrep -nr w' 'fgrep -r w' 'ugrep -r w' 'zgrep -r w' 'rg --files' 'rg -e w' 'rg -A 3 w' 'rg -tall w' 'rg -t tf w' 'rg --type-add x:* -t md w' 'tree' 'ls --recursive'; do
  gd_msg "" "$STC @P@/infra/terraform" "$STM"
done
gd_msg "" 'cd @P@ && rg word' "$STM"
gd_msg "" 'cd @P@ && rg -n "a|b"' "$STM"
gd_msg "" 'cd @P@ && rg word < /dev/null' "$STM"
gd_msg "" 'cd @P@ && true | rg --files' "$STM"
gd_msg "" 'cd @P@ && grep -r word' "$STM"
gd_msg "" 'cd @P@ && find -type f' "$STM"
gd_msg "" 'cd @P@/modules && (cd ../held && ls); rg word ../infra' "$STM"
gd_msg "" 'rg word "$DIR"' "$STM"
gd_msg "" 'env LC_ALL=C rg word @P@/held' "$STM"
gd_msg "" 'nice -n 5 rg word @P@/held' "$STM"
gd_msg "" 'timeout -s KILL 5 grep -r word @P@/held' "$STM"
gd_msg "" 'command rg word @P@/held' "$STM"
gd_msg "" 'echo a | xargs rg word @P@/held' "$STM"
gd_msg "" "bash -c 'rg word @P@/held'" "$STM"
gd_msg "" 'echo $(grep -r word @P@/held)' "$STM"
gd_msg "" "$(printf 'echo hi\nrg word @P@/held')" "$STM"
gd_msg "" 'find @P@/modules -type d -exec grep -r w @P@/held {} +' "$STM"
gd_msg "" 'find @P@/infra/terraform -type f -exec cat {} +' "$STM"
gd_msg "" "find @P@/held -exec cat {} + -name '*.tf'" "$STM"
gd_msg "" "find @P@/held -name '*.tf' -o -type f" "$STM"
gd_msg "" "find @P@/held ! -name '*.tf'" "$STM"
gd_msg "" "find @P@/held ! ( -name '*.tf' )" "$STM|glob|parenthes"
gd_msg "" "find @P@/held ! \\( -name '*.tf' \\)" "$STM"
gd_msg "" "find @P@/held -name '*state*'" "$STM"
gd_msg "" "rg -g '!*.tf' word @P@/held" "$STM"
gd_msg "" "rg -g '!*.tfstate*' -g '*' word @P@/held" "$STM"
gd_msg "" "rg -g '*.tf*' word @P@/held" "$STM"
gd_msg "" "grep -r --include='t*' word @P@/held" "$STM"
for STC in cat 'head -n 1' tail "awk '{print}'" "sed -n 1p" 'grep w' "rg -g '*.tf' w"; do
  gd_msg "" "$STC @P@/infra/terraform/*" "$STM"
done
gd_msg "" 'cat @P@/held/deep/x.tf*' "$STM"
gd_msg "" 'cat @P@/held/deep/x.{tfstat?,tf}' "$STM"
# Allowed: named files, safe filters, explicit exclusions, stateless trees, plain listing.
gd_case 0 "" 'rg -F -n word @P@/modules/services/src'
gd_case 0 "" 'rg -F -n word @P@/docs @P@/scripts'
gd_case 0 "" 'rg -n "held|infra" @P@/modules'
gd_case 0 "" "rg -n 'infra/terraform' @P@/docs"
gd_case 0 "" "cd @P@ && rg -n -g '!*.tfstate*' word"
gd_case 0 "" "rg -n word -g '*.tf' @P@/infra/terraform"
gd_case 0 "" "rg -n word -g '*.{tf,md}' @P@/infra/terraform"
gd_case 0 "" 'rg -n -t scala word @P@'
gd_case 0 "" "grep -rn word --include='*.tf' @P@/infra/terraform"
gd_case 0 "" "grep -rn word --exclude='*.tfstate*' @P@/infra/terraform"
gd_case 0 "" 'grep -rn word @P@/modules'
gd_case 0 "" 'rg -n word @P@/infra/terraform/main.tf'
gd_case 0 "" 'grep -n word @P@/infra/terraform/main.tf'
gd_case 0 "" 'cat @P@/infra/terraform/main.tf'
gd_case 0 "" 'cat @P@/infra/terraform/*.tf'
gd_case 0 "" 'cat @P@/docs/*'
gd_case 0 "" "awk '/a*/ {print \$1}' @P@/docs/agents.md"
gd_case 0 "" 'ls @P@/infra/terraform'
gd_case 0 "" 'ls -la @P@'
gd_case 0 "" "find @P@/infra/terraform -name '*.tf'"
gd_case 0 "" "find @P@/infra/terraform -type f ! -name '*.tfstate*'"
gd_case 0 "" "find @P@/infra/terraform -maxdepth 1"
gd_case 0 "" 'find @P@/modules -type f'
gd_case 0 "" 'cd @P@ && git diff | rg -n word'
# Ordinary commands reach exit 0 by policy and write no message (a crash writes one).
for STC in 'git status --porcelain' 'git status' 'terraform fmt -check' 'terraform fmt -recursive -check' 'date -u' 'command -v trivy' 'echo' '# only a comment'; do
  gd_case 0 infra-engineer "$STC"
  if [ -s "$ERR" ]; then FAILS=$((FAILS+1)); echo "FAIL  hooktest: guard wrote to stderr for: $STC"; sed 's/^/      /' "$ERR"; else PASSES=$((PASSES+1)); echo "PASS  hooktest: no internal error for: $STC"; fi
done
grep_tool() {
  # grep_tool <path> <glob> <type> : guard-paths.sh on a Grep payload.
  python3 -c 'import json,sys
ti = {"pattern":"word"}
for k, v in zip(("path","glob","type"), sys.argv[2:5]):
    if v: ti[k] = v
print(json.dumps({"agent_type":"code-reviewer","cwd":sys.argv[1],"tool_name":"Grep","tool_input":ti}))' "$P" "$1" "$2" "$3" \
    | CLAUDE_PROJECT_DIR="$P" "$H/guard-paths.sh" >/dev/null 2>"$ERR"
}
for STC in '' "$P" "$P/infra/terraform" "$P/held" infra; do
  grep_tool "$STC" '' ''; check "guard-paths: Grep over '$STC' without a filter is blocked" 2 $?
  check_grep "guard-paths: Grep over '$STC' refusal message" "$STM" "$ERR"
done
grep_tool "$P" '*' ''; check "guard-paths: Grep with glob '*' is blocked" 2 $?
check_grep "guard-paths: Grep with glob '*' refusal message" "$STM" "$ERR"
grep_tool "$P" '*.tfstate*,*.md' ''; check "guard-paths: Grep with a glob list naming state is blocked" 2 $?
check_grep "guard-paths: Grep with a glob list refusal message" "$STM" "$ERR"
grep_tool "$P" '*.tf' ''; check "guard-paths: Grep with glob '*.tf' is allowed" 0 $?
grep_tool "$P" '!*.tfstate*' ''; check "guard-paths: Grep with glob '!*.tfstate*' is allowed" 0 $?
grep_tool "$P" '' scala; check "guard-paths: Grep with type scala is allowed" 0 $?
grep_tool "$P/modules" '' ''; check "guard-paths: Grep over modules is allowed" 0 $?
grep_tool "$P/infra/terraform/main.tf" '' ''; check "guard-paths: Grep over a named .tf file is allowed" 0 $?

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
