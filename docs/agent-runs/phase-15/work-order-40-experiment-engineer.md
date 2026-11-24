# Work order 40: experiment-engineer, derive.py F1 and F2 (from WO 37)

Read common-rules.md and work-order-37-report.md (section 1, F1 and F2). Write only experiments/scripts/derive.py and experiments/README.md. Time-box 40 minutes. Execute nothing: no python on derive.py, no reproduction of its logic.

1. F1: the poll in the activity's own second is not "before"; effect_s uses poll end. Apply the proposed diff after checking it by reading; correct docstring line 595. If t_end is absent (older shapes), the behaviour must be defined and tested. Note the clamp `max(0.0, ...)`: a negative lag (clock offset or same-second poll) must not be silently shown as 0.0 without saying so; export a flag column or a missing.csv note (append columns, do not shift existing slices).
2. F2: the 60 s slack applies only before the first activity (as the docstring says).
3. F3 and F5 (labels only): add a tables.md or README note that the llm-latency ALL row mixes query POSTs and job polls and counts JOB_NOT_COMPLETE 409s as failed, and that runs.csv git_sha is the runner commit. Do not change the counting.
4. README: the plain requests file is in ~/scholarchain-runs/phase-15/d-raw/, not `<run-id>/`.
5. Self-test cases: a poll in the activity's own second for a scale-in (3->2) and a scale-out; a poll with t_end; a second activity whose reference must not use a minute before the first activity. Each must fail on the old code (say why by reading).
6. Re-read every other user of the changed rows (task counts, timelines, task-count-check) and say none shifts.

Report STATUS: BLOCKED-ON with the human's self-test command and what it must print. List changed line ranges for the reviewer.
