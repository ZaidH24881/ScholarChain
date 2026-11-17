# Phase 5: concurrent sbt incident (2026-11-17, recorded by orchestrator)

## What happened

1. At about 00:28 the orchestrator started a full `sbt -batch check` as the sole sbt it had launched. The start followed the hand-back from work order 31.
2. A second `sbt check` was running at the same time. The human reports two processes, PIDs 10508 and 10288, both started at 12:28 AM, with near-idle CPU. The second was most likely started by the SubagentStop hook (`verify-tests-ran.sh`) when the work order 31 agent finished.
3. `.claude/.last-test-run` was dated 00:24:27, earlier than the orchestrator's run, so an earlier hook-driven check had already passed by then.
4. The human killed both processes. The orchestrator's run exited with code 143 (SIGTERM).
5. The orchestrator re-ran the full check alone. No subagent was running or finishing at that time.
6. The re-run succeeded: core 416/0, entityResolution 227/0, contracts 4/0, hadoop 118/0, adversarial 47/0, and `markTestRun` updated the marker.

## Carry-over (human, rulings-04 item 4a)

This is the same SubagentStop concurrency defect seen in work order 06. The fix belongs in the phase-close `factory-engineer` batch: the hook must not start sbt while another sbt is running. It should refuse the stop, or wait for the running result, instead of launching a second process.
