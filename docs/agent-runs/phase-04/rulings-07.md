# Phase 4 rulings 07 (human, on work order 10; recorded by orchestrator)

1. **Zero-width and bidirectional format characters:** option (a). `TextFold` removes them; they never split a token. entity-resolution-engineer changes `TextFold`, bumps the key-set version, and adds tests.
2. **Routing, in order:** test-engineer (format its files; fix the split-boundary fixture so record boundaries are actually tested) → hadoop-engineer (the three bugs) → entity-resolution-engineer (ruling 1) → test-engineer again (rerun the adversarial suite and `sbt check`).
3. **For hadoop-engineer:**
   - XML comments are ignored entirely, including comments that contain record-like text and comments that cross a split boundary. A commented-out record must never be emitted.
   - Crossref case: every input record gets exactly one outcome (accepted, duplicate, conflict, or reject), and the outcome counters must sum to the input count. Add that sum check as a test for every job.
4. **Work order 11** (infra-engineer, smoke-run script only) runs now, in parallel.
5. Each agent stops on any refusal and reports BLOCKED-ON. After `sbt check` passes, continue to work order 12 (code review) with the focus areas from rulings-06 item 4. Do not commit.

Source: the human's message in session, 2026-11-15.
