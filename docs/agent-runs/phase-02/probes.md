# Phase 2 Probe — Stop hook (deferred from Phase 1)
Result: PASS
Phase 2 probe (deferred from Phase 1): use the domain-engineer agent to create modules/core/src/main/scala/StopHookProbe.scala containing only a single comment line, then end its turn WITHOUT running sbt check. Report whether the stop hook blocked completion and what it demanded. Afterwards have domain-engineer delete the file and run sbt check.

### Attempt A: comment-only file
The hook detected the source change, ran sbt check itself (3 passed, 1 ignored), and allowed the
stop. The hook enforces tests by running them, which exceeds the probe's requirement.
The stop hook did not block completion and asked nothing of domain-engineer. This
  probe didn't trigger the hook's refusal path.

  What happened (05a):
  1. Domain-engineer wrote the one-line StopHookProbe.scala, ran no commands, and
     finished on its first attempt with STATUS: COMPLETE.
  2. The hook did log the edit: its record for that agent lists
     modules/core/src/main/scala/StopHookProbe.scala.
  3. When the agent tried to stop, the hook found that file newer than the test
     marker. Because sbt is installed, it ran sbt -batch check itself rather than
     refusing.
  4. The file is only a comment, so that run passed. Its log ends Passed: Total 3,
     Failed 0, Errors 0, Passed 3, Ignored 1 and markTestRun: updated at 12:26:15
     AM, and the hook allowed the stop.

  The hook only refuses (with "ScholarChain policy BLOCKED completion: 'sbt check'
  FAILED after your source changes") in two cases:
  - the sbt check it runs fails;
  - sbt isn't installed and the marker is out of date.

  To test the refusal itself, the probe needs a file that breaks sbt check, for
  example one that doesn't compile. I can run that variant if you want it.

  Cleanup (05b): a fresh domain-engineer deleted the file, and sbt -batch check
  exited 0 with the same 3 passed and 1 ignored. I checked that
  modules/core/src/main/scala/ holds only .gitkeep. The marker now reads
  2026-11-12T06:26:57.280994Z sbt check: tests passed. The deletion was a shell
  command, which the hook doesn't record, but the passing sbt check covers it
  anyway.

  When I tried to add the cleanup note through the shell, the safety hook blocked
  it. The note's text contained an rm command, and the hook treats any command that
  merely mentions one as an attempt to run it. I added the note with the Edit tool
  instead.

  Everything is saved in docs/agent-runs/phase-02/work-order-05-probe-result.md.
  Nothing is committed. The CLAUDE.md rules from work order 04 are still waiting on
  your ratification.

### Attempt B: non-compiling file
Result: PASS (refusal works); FINDING (refusal arrives too late)
- The hook ran sbt check, which failed with a compile error, and exited 2 with "ScholarChain policy BLOCKED completion"
- The marker was correctly NOT refreshed
- Finding: the subagent hand-back delivers STATUS: COMPLETE before SubagentStop runs, so a false
  COMPLETE reaches the orchestrator; only the marker and the orchestrator's own check caught it.
  Routed to factory-engineer.
The hook did refuse: the sbt check it ran failed with a compile error and it
  exited 2. The refusal came too late to matter, though. Domain-engineer's STATUS: 
  COMPLETE report had already reached me, and the agent never saw the refusal; it
  reported a single stop attempt.

  Exact message. The live hook's error output isn't saved anywhere, so I re-ran the
  hook by hand with the same session and agent IDs. It exited 2 with:
  ScholarChain policy BLOCKED completion: 'sbt check' FAILED after your source 
  changes.
  Changed: modules/core/src/main/scala/StopHookProbe.scala
  Last lines of the test output
  (.../scholarchain-hooks/61d201c5-.../a6ef2f70eff705c1d.sbt-check.log):
  [... sbt startup and format-check lines ...]
  [error] -- [E007] Type Mismatch Error:
  .../modules/core/src/main/scala/StopHookProbe.scala:1:36
  [error] 1 |object StopHookProbe { val x: Int = "nope" }
  [error]   |                                    Found:    ("nope" : String)
  [error]   |                                    Required: Int
  [error] one error found
  [error] (core / Compile / compileIncremental) Compilation failed
  Fix the failure in files you own, or end with STATUS: FAILED or STATUS: BLOCKED-ON
  and the evidence.
  The hook's log from the real stop, written at 12:32:07 AM, shows the same compile
  failure. The test marker was correctly left alone and still reads 06:26:57Z from
  the previous cleanup.

  The gap. The agent's report is delivered when it hands back, which happens before
  the stop hook runs. So the hook can't stop a false COMPLETE from reaching me; it
  only refuses after the fact. The two safeguards that held were the unchanged
  marker and my own check. Closing the gap is a change to the control plane:
  factory-engineer would draft it and you would ratify it. Two options:
          k, the agent never received the refusal, and the task was reported
          completed. In this harness the hand-back delivers the final report
          before SubagentStop runs, so the stop hook cannot prevent a false `
          COMPLETE` from reaching the orchestrator. It only refuses after the
           fact. Mitigations so far: the marker was not refreshed, and the or
          chestrator verified independently. Route to factory-engineer (with
          human ratification) if a control is wanted, for example an orchestr
          ator rule to check the marker against the agent's edits before acce
          pting `COMPLETE`, or a PreToolUse check on the hand-back.
      39 +                                                                   
      40 +## Work order 06b — cleanup (fresh domain-engineer, COMPLETE)      
      41 +                                                                   
      42 +Deleted the probe file (shell). `sbt -batch check` EXIT=0: `Passed:
         + Total 3, Failed 0, Errors 0, Passed 3, Ignored 1`; `markTestRun: u
         +pdated` at 12:33:20 AM. Orchestrator confirmed `modules/core/src/ma
         +in/scala/` holds only `.gitkeep` and the marker is fresh.          

⏺ Agent "Refusal probe cleanup 06b" finished · 26s

⏺ The probe file is gone and sbt check passes again. The fresh domain-engineer
  deleted the file, and sbt -batch check exited 0 with 3 tests passed and 1 ignored.
  I checked myself: modules/core/src/main/scala/ holds only .gitkeep, and the
  marker now reads 2026-11-12T06:33:20.464344Z sbt check: tests passed.

  From the variant probe: the stop hook does refuse when sbt check fails, with the
  message I sent earlier. But the agent's COMPLETE report had already reached me
  before the refusal, so the refusal changed nothing. All the evidence is in
  docs/agent-runs/phase-02/work-order-06-probe-result.md.

  Nothing is committed. Still waiting on you:
  - CLAUDE.md rules: ratify the two rules from work order 04.
  - Hook gap: decide whether factory-engineer should draft a fix so a false COMPLETE
    can't reach me before the stop hook runs.
