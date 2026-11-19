# Phase 10, work order 06: repair review majors M1 and M2

Owner: `service-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/services/**` only.

Read first: `docs/agent-runs/phase-10/rulings-02.md`, `work-order-04-report.md` (M1, M2), `work-order-05-report.md` (the new storage read).

Process rules: as in WO 03 (Read and plain single read-only commands; only narrow sbt for `services`, bare, foreground, timeout 600000, one at a time; Write or Edit only; no process tools; no network; a refusal ends that line of work, reported verbatim; do not commit).

## Required
1. **M1 (rulings-02 item 3).** When the executed plan breaks a caller constraint (`windowName` or `operation`), the response is 200 with `status: "ABSTAINED"`, abstention code `CONSTRAINT_NOT_SATISFIED`, the violations listed, and no claims, no answer text, and no answer verification status. The same holds for `GET /v1/jobs/{jobId}/result` of an async run. The explain record may still show the plan and the violation. Disclose in the response that the run executed. Tests: the reviewer's failure input (`{"question":"What is the collaboration profile of Ada Lovelace?","constraints":{"operation":"SHORTEST_PATH"}}`) and a `windowName` mismatch, each asserting the status, the code, and the absence of claims, sync and async; a satisfied constraint still returns ANSWERED.
2. **M2.** Replace `GraphService.expand` with a call to storage's `NeighbourhoodReads.neighbourhood` (WO 05 signature), passing today's configured values. GraphService keeps only parsing, bounds validation, cursor, guard, and response mapping. Map `StorageError.OutOfBounds` to 400 `BOUND_EXCEEDED`; keep the other mappings. Wire the production read through `LocalRuntime.collaboration`; the tests use `InMemoryNeighbourhoods` or the existing fixtures. All existing graph tests must still pass, plus one asserting that a storage `OutOfBounds` becomes `BOUND_EXCEEDED`.
3. Change nothing else; the reviewer's minors are not in scope.

## Done criteria
- `sbt -batch services/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- The report gives the response shape for a violated constraint, the lines removed from GraphService, test counts, every changed file, and `COMMANDS RUN`, listing every tool call.
