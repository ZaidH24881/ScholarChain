Rulings on work order 10:

Zero-width and bidirectional formatting characters: option (a). TextFold removes them (they never split a token); entity-resolution-engineer changes TextFold, bumps the key-set version, and adds tests.
Approved routing, in order: test-engineer (format its files and fix the split-boundary fixture so record boundaries are actually tested); hadoop-engineer (the three bugs); entity-resolution-engineer (ruling 1); test-engineer again (rerun the adversarial suite and sbt check).
For hadoop-engineer: XML comments are ignored entirely, including comments that contain record-like text and comments that cross a split boundary; a commented-out record must never be emitted. For the Crossref case: every input record gets exactly one outcome (accepted, duplicate, conflict, or reject), and the outcome counters must sum to the input count; add that sum check as a test for every job.
Run work order 11 (infra-engineer, smoke-run script only) now, in parallel.
Each agent stops on any refusal and reports BLOCKED-ON. After sbt check passes, continue to work order 12 (code review) with the focus areas from my last message. Do not commit.
