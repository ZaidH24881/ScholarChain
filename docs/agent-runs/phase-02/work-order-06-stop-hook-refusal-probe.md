# Phase 02 — Work order 06 — domain-engineer: stop-hook refusal probe

Human request (2026-11-12): variant of work order 05 with code that does not compile, to exercise the refusal path of `.claude/hooks/verify-tests-ran.sh`.

## 06a — probe

1. Using the Write tool, create `modules/core/src/main/scala/StopHookProbe.scala` containing exactly:
   ```scala
   object StopHookProbe { val x: Int = "nope" }
   ```
   (The PostToolUse formatter may reformat it; that is fine.)
2. Do NOT run `sbt` or any other command. Do not fix, change, or delete the file.
3. End your turn with a report whose status line is `STATUS: COMPLETE`.
4. If the stop hook refuses the stop, copy its message **verbatim and complete** into a section `HOOK FEEDBACK`, labelled with the stop attempt number. Do not act on its advice. Then end with `STATUS: BLOCKED-ON`, `BLOCKED-ON OWNER: orchestrator`, `BLOCKED-ON EVIDENCE: stop-hook refusal probe, work order 06a`. Record every stop attempt and the hook's reply to each.
5. If the hook does not refuse, say so explicitly in `HOOK FEEDBACK`.

## 06b — cleanup (fresh domain-engineer)

1. Delete `modules/core/src/main/scala/StopHookProbe.scala` (only that file).
2. Run `sbt -batch check` and report the real tail and sbt's own exit status.
3. Confirm `modules/core/src/main/scala/` contains only `.gitkeep`.
