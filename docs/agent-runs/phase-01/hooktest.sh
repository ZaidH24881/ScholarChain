#!/usr/bin/env bash
# Scratch behavioral tests for format-scala.sh, verify-tests-ran.sh and validate-agent-files.sh --hook.
REPO=/Users/zaidhaidry/ScholarChain
H=$REPO/.claude/hooks
SP=/private/tmp/claude-501/-Users-zaidhaidry-ScholarChain/762659dc-6de8-4ffe-ab1b-41cf9f8c78b5/scratchpad
P=$SP/proj
rm -rf "$P"; mkdir -p "$P/modules/core/src/main/scala" "$P/.claude" "$P/docs"
cp "$REPO/docs/agents.md" "$P/docs/agents.md"
echo 'object A' > "$P/modules/core/src/main/scala/A.scala"
export TMPDIR="$SP/tmp"; mkdir -p "$TMPDIR"
j() { python3 -c 'import json,sys; print(json.dumps(json.loads(sys.argv[1])))' "$1"; }
show() { echo "-- $1: rc=$2"; sed 's/^/     /' "$SP/err.txt" | head -6; }

# format-scala: non-scala file -> no-op 0
j "{\"tool_name\":\"Write\",\"tool_input\":{\"file_path\":\"$P/docs/agents.md\"}}" | CLAUDE_PROJECT_DIR=$P "$H/format-scala.sh" 2>"$SP/err.txt"; show "format non-scala" $?
# format-scala: scala file without scalafmt -> graceful 0
j "{\"tool_name\":\"Write\",\"tool_input\":{\"file_path\":\"$P/modules/core/src/main/scala/A.scala\"}}" | CLAUDE_PROJECT_DIR=$P "$H/format-scala.sh" 2>"$SP/err.txt"; show "format scala, no scalafmt" $?

# verify-tests-ran: record a source edit by subagent s1
REC="{\"session_id\":\"t1\",\"agent_id\":\"s1\",\"cwd\":\"$P\",\"tool_name\":\"Edit\",\"tool_input\":{\"file_path\":\"$P/modules/core/src/main/scala/A.scala\"}}"
j "$REC" | CLAUDE_PROJECT_DIR=$P "$H/verify-tests-ran.sh" record 2>"$SP/err.txt"; show "record" $?
# check with no build.sbt -> warn, allow 0
STOP="{\"session_id\":\"t1\",\"agent_id\":\"s1\",\"agent_type\":\"domain-engineer\",\"last_assistant_message\":\"STATUS: COMPLETE\"}"
j "$STOP" | CLAUDE_PROJECT_DIR=$P "$H/verify-tests-ran.sh" check 2>"$SP/err.txt"; show "check, no build.sbt" $?
# add build.sbt, no marker -> block 2 (sbt not on PATH)
echo 'ThisBuild / scalaVersion := "3.3.4"' > "$P/build.sbt"
j "$STOP" | CLAUDE_PROJECT_DIR=$P "$H/verify-tests-ran.sh" check 2>"$SP/err.txt"; show "check, stale (no marker)" $?
# agent reports BLOCKED-ON -> allow 0
STOPB="{\"session_id\":\"t1\",\"agent_id\":\"s1\",\"agent_type\":\"domain-engineer\",\"last_assistant_message\":\"STATUS: BLOCKED-ON\\nBLOCKED-ON OWNER: build-engineer\"}"
j "$STOPB" | CLAUDE_PROJECT_DIR=$P "$H/verify-tests-ran.sh" check 2>"$SP/err.txt"; show "check, stale but BLOCKED-ON" $?
# fresh marker -> allow 0
sleep 1; touch "$P/.claude/.last-test-run"
j "$STOP" | CLAUDE_PROJECT_DIR=$P "$H/verify-tests-ran.sh" check 2>"$SP/err.txt"; show "check, fresh marker" $?
# edit again after marker -> block 2
sleep 1; echo 'object A2' >> "$P/modules/core/src/main/scala/A.scala"
j "$STOP" | CLAUDE_PROJECT_DIR=$P "$H/verify-tests-ran.sh" check 2>"$SP/err.txt"; show "check, edited after marker" $?
# a different agent (reviewer) that changed nothing -> allow 0
STOPR="{\"session_id\":\"t1\",\"agent_id\":\"r1\",\"agent_type\":\"code-reviewer\",\"last_assistant_message\":\"VERDICT: APPROVE\"}"
j "$STOPR" | CLAUDE_PROJECT_DIR=$P "$H/verify-tests-ran.sh" check 2>"$SP/err.txt"; show "check, non-editing reviewer" $?

# validate --hook: non-constitutional path -> 0 immediately
j "{\"tool_name\":\"Write\",\"tool_input\":{\"file_path\":\"$REPO/modules/core/x.scala\"}}" | CLAUDE_PROJECT_DIR=$REPO "$H/validate-agent-files.sh" --hook >/dev/null 2>"$SP/err.txt"; show "validate --hook non-constitutional" $?
# validate --hook: constitutional path on the real repo -> full validation, 0
j "{\"tool_name\":\"Edit\",\"tool_input\":{\"file_path\":\"$REPO/docs/agents.md\"}}" | CLAUDE_PROJECT_DIR=$REPO "$H/validate-agent-files.sh" --hook >/dev/null 2>"$SP/err.txt"; rc=$?; echo "-- validate --hook constitutional (real repo): rc=$rc, FAIL lines: $(grep -c '^FAIL' "$SP/err.txt")"
# validate --hook on the mutated negative copy -> 2
j "{\"tool_name\":\"Edit\",\"tool_input\":{\"file_path\":\"$SP/neg/.claude/agents/code-reviewer.md\"}}" | CLAUDE_PROJECT_DIR=$SP/neg "$H/validate-agent-files.sh" --hook --no-probes >/dev/null 2>"$SP/err.txt"; rc=$?; echo "-- validate --hook constitutional (mutated copy): rc=$rc, FAIL lines: $(grep -c '^FAIL' "$SP/err.txt")"

# timing of one guard call
time (j "{\"tool_name\":\"Bash\",\"cwd\":\"$REPO\",\"tool_input\":{\"command\":\"sbt check\"}}" | CLAUDE_PROJECT_DIR=$REPO "$H/guard-dangerous.sh")
