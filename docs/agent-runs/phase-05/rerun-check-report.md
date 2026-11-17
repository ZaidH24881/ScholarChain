 The full check passes when run alone, and I've sent the label join and
  evaluation (work order 32). Thanks for creating the freeze marker and for
  killing the two stuck sbt processes.

  Full check (rerun alone, with no subagent running or finishing at the time):
  
  ┌───────────────────┬──────────────┐    
  │      Project      │ Tests passed │
  ├───────────────────┼──────────────┤
  │ core              │ 416          │
  ├───────────────────┼──────────────┤
  │ entity-resolution │ 227          │
  ├───────────────────┼──────────────┤
  │ contracts         │ 4            │
  ├───────────────────┼──────────────┤
  │ hadoop            │ 118          │
  ├───────────────────┼──────────────┤
  │ adversarial       │ 47           │
  └───────────────────┴──────────────┘

  Nothing failed, and markTestRun updated the marker. This covers work orders 26
  and 28–31.

  The concurrency incident is recorded in
  docs/agent-runs/phase-05/sbt-concurrency-incident-2026-11-17.md. My first run
  (exit 143) overlapped a check that the SubagentStop hook most likely started
  when work order 31's agent finished. It's the same defect as in work order 06,
  and it stays in the phase-close factory-engineer batch.

  Work order 32 (entity-resolution-engineer, now running):
  1. Join: LabelJoinMain merges your labeled copy into the full v4 queue, checking
     it against the provenance checksums, and writes
     target/er-eval-v4/review-queue-v4.joined.tsv. If the join refuses, the agent
     stops and reports the exact message instead of repairing anything.
  2. Main evaluation: EvaluateGoldMain runs on the test split, using the er-v2
     predictions stored with the queue. It makes no LLM calls.
  3. Cross-check: a second run re-decides every pair from the slice run under the
     same policy, and should match step 2.

  The agent may read only the three v4 files in gold/. It can't change anything
  there, and it writes only under target/er-eval-v4/.

  What the report will contain:

  - label coverage per stratum, checked against your counts;
  - absent strata;
    rate, for researcher and work pairs separately and by match path, plus
    per-stratum figures; 
  - threshold sensitivity and suggested thresholds from the calibration split
    only, not applied;
  - every test-split false positive and false negative, with source record IDs;
  - caveats:
    - 175 decided pairs against the spec's 200, with the 170 minimum cited as the
      instructor's public Teams-channel guidance in
      docs/spec/instructor-approvals.md;
    - the missing-at-random assumption;
    - small strata;
    - no LLM-adjudicated decisions yet.

  Then code-reviewer reviews steps (a), (b) and the evaluation, followed by the
  phase-close batch. Your security review of the adjudication client is still
  required before any real call. Nothing has been committed.

  STATUS: BLOCKED-ON (work order 32, the join and evaluation, is running)

✻ Waiting for 1 background agent to finish

