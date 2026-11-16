STATUS: BLOCKED-ON. The blocking owner is you: I need your routing decision,
  and my own read of the failure was refused by the hook (rule 12). The repair
  round is FAILED for now.

  sbt check after work order 22 (my run, exit 1; the Stop hook's run matched):

  ┌───────────────────┬───────────────────────────────────────────────────┐
  │      Project      │                      Result                       │
  ├───────────────────┼───────────────────────────────────────────────────┤
  │ entity resolution │ 101/101 passed                                    │
  ├───────────────────┼───────────────────────────────────────────────────┤
  │ core              │ 348/348 passed                                    │
  ├───────────────────┼───────────────────────────────────────────────────┤
  │ hadoop            │ 101/101 passed                                    │
  ├───────────────────┼───────────────────────────────────────────────────┤
  │ contracts         │ 4/4 passed                                        │
  ├───────────────────┼───────────────────────────────────────────────────┤
  │ adversarial       │ 43 of 44 passed; GiantTeamAdversarialSuite failed │
  └───────────────────┴───────────────────────────────────────────────────┘

  The stack trace points at the pipeline run inside the suite
  (GiantTeamAdversarialSuite.scala:50, reached from line 64). So the pipeline
  itself most likely throws in the cross-module test setup, rather than an
  assertion failing. Work order 22 changed the run-identity code, J04's key
  format, the policy version and J05's records, and hadoop-engineer compiled the
  adversarial project but didn't run it. One candidate: the new requirement
  that the build-identity resource be present. But I haven't seen the actual
  failure message.

  My refusal: I tried to pull the failure message out of the suite's JUnit
  report with grep. The hook refused it: "Output redirection would modify ']*'
  outside the territory of 'orchestrator'". The > in my pattern was read as a
  redirect, the known false positive. I've stopped, and I haven't read the
  report any other way.

  Decision for you: how to diagnose and fix this. I recommend option 1.
  1. A fresh test-engineer work order using your designated route from the
     start. It reads the JUnit report with the Read tool, runs the suite on its
     own, and identifies the cause. It fixes the test only if the test is wrong;
     otherwise it reports the cause, and I send the fix to hadoop-engineer.
  2. A fresh hadoop-engineer work order that runs GiantTeamAdversarialSuite on
     its own and fixes the cause if it is in modules/hadoop.
  3. You read the report yourself: tests/adversarial/target/test-reports/TEST-sc
     holarchain.tests.adversarial.GiantTeamAdversarialSuite.xml. Then tell me
     the owner.

  Under your one-repair-round rule, this falls inside the current round: the
  failure is a regression introduced by it, not a new review finding. Once sbt 
  check passes, the local pipeline and the scoped re-review follow. The record
  is in docs/agent-runs/phase-04/work-order-22-orchestrator-check.md. Nothing is
  committed.
