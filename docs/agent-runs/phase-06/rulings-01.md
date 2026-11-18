# Phase 6, rulings 01 (human, 2026-11-17, transcribed by the orchestrator)

Verbatim:

> Rulings: the label-propagation round cap of 100 (threshold unchanged at 0.001) is accepted; report the actual rounds to convergence per window. Spark test time up to about 110 s is accepted as a carry-over if repair 02 can't get lower without weakening tests. I copied the hung-run output to docs/agent-runs/phase-06/wo05-hung-test.output.txt. Continue. Do not commit.

Items:

1. **Label-propagation cap.** The slice cap of 100 rounds is accepted, with the 0.001 threshold unchanged. The report must give the actual number of rounds to convergence for each window.
2. **Spark test time.** `sparkAnalytics/test` may take up to about 110 s, as a carry-over, if repair 02 cannot reduce it without weakening tests.
3. **Evidence.** The hung-run output is archived at `docs/agent-runs/phase-06/wo05-hung-test.output.txt` (copied by the human).
4. Continue. Do not commit.
