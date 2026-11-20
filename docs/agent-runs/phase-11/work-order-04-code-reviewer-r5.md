# Phase 11, work order 04 addendum: Phase 10 carry-overs to verify (R5)

For WO 04 (rag, prompts, services). Read `docs/agent-runs/phase-10/phase-close-report.md` (section 9) and `docs/agent-runs/phase-10/human-gate.md`. For each item below, report `STILL PRESENT` (with file and line), `FIXED`, or `NOT VERIFIABLE`, a severity, and the owning agent.

Seven Phase 10 review minors (service-engineer unless stated):
1. Secret refresh under lock.
2. `ExpiringMap` eviction of in-progress entries, and O(n) insert.
3. Query records keyed by (session, question), not by job.
4. Reservation release on exception.
5. Readiness without a timeout.
6. Replayed 504 body IDs.
7. `InMemoryLimits.MaxRecords` constant (domain-engineer: `services.query.max-records`).

Nested-decode carry-over (service-engineer, rulings-06): decoding the embedded `answer`, `provenance`, and `plan` example values with core's decoders in `ApiExamplesSuite`.

Also report the state of the other section 9 carry-overs you meet in your area (rag: caller constraints into the planner, query-embedding factory, service audit mode, read-limit drift; Phase 14 wiring), classified the same way. WO 03 covers the storage-engineer carry-overs.
