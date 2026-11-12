 Both parts are in place, and nothing is committed. Factory-engineer added the
  acceptance rule to CLAUDE.md and docs/agents.md. It also judged the main-session
  Stop hook change simple enough to build and test, so it implemented it. I re-ran
  the checks myself:
  - Validator: exited 0, with 335 shell-level passes, 0 shell-level failures. The
    only lines containing "FAIL" are names of passing tests.
  - Hook tests: exited 0 with 57 passed, 0 failed: the 41 existing tests plus 16 new
    ones. [Corrected 2026-11-12 per review-01-report.md minor 3; originally "40 existing
    tests plus 17 new".]

  git diff --stat shows four files changed: .claude/hooks/tests/hooktest.sh (+68),
  .claude/hooks/verify-tests-ran.sh (+76/−14), CLAUDE.md (+7, of which 5 are the
  earlier work order 04 section) and docs/agents.md (+4/−1). The full patch is in
  docs/agent-runs/phase-02/work-order-07.patch. These are the key parts.

  The rule (CLAUDE.md, under "Definition of done"; the same text is control rule 11
  in docs/agents.md):
  +A subagent's report reaches the orchestrator before its SubagentStop hook runs,
  so a stop-hook refusal can arrive after a false `STATUS: COMPLETE` (evidence:
  `docs/agent-runs/phase-02/work-order-05-probe-result.md`,
  `docs/agent-runs/phase-02/work-order-06-probe-result.md`). Before accepting
  `STATUS: COMPLETE` from any agent that changed source or build files, the
  orchestrator confirms `.claude/.last-test-run` is newer than every changed file,
  or runs `sbt check` itself. Otherwise the result is treated as `FAILED` and routed
  back to the owner. Source or build files are those the stop hook records:
  `*.scala`, `*.sc`, `*.sbt`, `*.java`, `build.sbt`, `project/**`, `modules/**`,
  `tests/**`, `prompts/**`, and `.scalafmt.conf`. The main-session Stop hook also
  refuses once when any agent's recorded source change in the session is not covered
  by a passing `sbt check` (see `docs/agents.md`).

  The hook (verify-tests-ran.sh, check mode):

  -[ -s "$STATE" ] || exit 0
  +HAVE_SUB=""
  +if [ "$AGENT" = "main" ] && [ -d "$STATE_DIR" ]; then
  +  for E in "$STATE_DIR"/*.edits; do
  +    [ -s "$E" ] && [ "$E" != "$STATE" ] && HAVE_SUB=1
  +  done
  +fi
  +[ -s "$STATE" ] || [ -n "$HAVE_SUB" ] || exit 0
   ...
  +stale_in() {            # per-file staleness, same rules as before
  +  local E="$1" L="$2" REL F OUT=""
  +  for REL in $(sort -u "$E"); do
  +    F="$SC_PROJECT_DIR/$REL"
  +    if [ ! -e "$MARKER" ]; then OUT="$OUT $REL$L"
  +    elif [ -e "$F" ]; then [ "$F" -nt "$MARKER" ] && OUT="$OUT $REL$L"
  +    else [ "$E" -nt "$MARKER" ] && OUT="$OUT $REL(deleted)$L"
  +    fi
  +  done
  +  printf '%s' "$OUT"
  +}
  +[ -s "$STATE" ] && STALE="$(stale_in "$STATE" "")"
  +  for E in "$STATE_DIR"/*.edits; do
  +    [ -s "$E" ] && [ "$E" != "$STATE" ] || continue
  +    SUB_STALE="$SUB_STALE$(stale_in "$E" "[subagent:$(basename "$E" .edits)]")"
  +  done
  +fi
  +[ -n "$STALE$SUB_STALE" ] || exit 0
   ... (BLOCKED-ON / FAILED escape unchanged) ...
  +if [ -z "$STALE" ] && [ "$(sc_json_get "$INPUT" .stop_hook_active)" = "true" ]; 
  then
  +  echo "verify-tests-ran: WARNING: stop allowed only to avoid a stop-hook loop. 
  Subagent source changes are still not covered by a passing 'sbt check':$SUB_STALE"
  >&2
  +  echo "Do not accept STATUS: COMPLETE for them; treat the result as FAILED and 
  route it back to the owner." >&2
  +  exit 0
  +fi
  +SUB_NOTE="Entries marked [subagent:<id>] were changed by a subagent. Do not 
  accept its STATUS: COMPLETE: treat the result as FAILED and route it back to the 
  owning agent, ..."
  (The last line is abridged; in the hook, SUB_NOTE is set only when subagent files
  are stale.) This note is added to both refusal messages, the one after a failed
  sbt check and the one when sbt isn't available.

  How it behaves now:
  - When I end a turn: the hook checks every file any agent in the session changed,
    not just mine. For each stale file it applies the existing order: allow if I
    report BLOCKED-ON or FAILED, otherwise run sbt check, otherwise refuse. 
  - When a subagent stops: unchanged; it still checks only that agent's own edits.
  
  The other changes:

    new behavior.
  - New known limitation 13: the main-session check can't recall a report that has
    already been delivered; it can only stop me from ending the turn on it. After
    one refusal, a repeat attempt to stop is allowed with a warning. It sees only
    edits made through the file tools. A deleted file is timed by its last recorded
    edit, not by the deletion.
  - Tests: the 16 new checks in hooktest.sh cover [corrected 2026-11-12 from "17"]:
    - a stale subagent edit blocking my stop, with the refusal naming
      B.scala[subagent:s2]; 
    - a later passing marker allowing it;
    - a deleted recorded file (C.scala(deleted)[subagent:s3]), blocked and then
      covered;
    - the case where only I made changes, still blocked on a repeat attempt;
    - no endless re-blocking;
    - STATUS: FAILED letting the stop through;
    - a passing sbt stub;
    - a subagent stop still checking only that agent's own edits.
    
  Factory-engineer couldn't run the new tests against the old hook, because the
  safety guard blocks running a copy of a hook. From reading the code, the old hook
  would have allowed the cases that should block.

  Applying the new rule here: factory-engineer changed only .sh and .md files, none
  of which count as source, so its result needs no marker check. Hooks take effect
  as soon as they're written, so the new Stop check is already active in this
  session. I confirmed the marker is newer than every recorded edit, so nothing is
  stale right now.

  Decisions for you:
  1. Ratify the amendment: the rule in both files, the hook change, the tests and
     the new known limitation 13. Then start a fresh session. The work order 04
     "Runtime platform invariants" section in CLAUDE.md is still unratified and
     separate from this change.
  2. Loop guard: after one refusal for subagent edits, a repeat attempt to stop is
     let through with a warning. The stricter option keeps refusing until I state
     FAILED or BLOCKED-ON, but it can loop and re-runs sbt check each time. 
  3. Cost: while a recorded file stays stale, every turn I end without BLOCKED-ON or
     FAILED re-runs sbt check. The hook's time limit is 900 seconds.

  The evidence is in docs/agent-runs/phase-02/:
  - work-order-07-factory-engineer.md
  - work-order-07.patch
  - work-order-07-validate.txt
  - work-order-07-hooktest.txt
