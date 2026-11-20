# Phase 11, work order 27 report (service-engineer): services side of rulings 3, 4, 5, 6, 9 and 10. Archived and summarized by the orchestrator, 2026-11-20. Results are as the agent reported them.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending). No refusals. Nothing under tests/** was changed.
OWNER: service-engineer

## Changes
**Main code:** Api, Resilience, Routes, Server, Ports, Composition, GraphService, Auth and Main.
**Tests:** new `RulingsRoundTwoSuite` (10 tests); ServicesTestSupport (region us-east-2, `freshCap`, `activeRun`); AuthSuite (ARN region); OpsSuite (new `run` check); TransportSuite (B16b-1 rewrite and 4 read-timeout socket tests); `readyz-response.json` (adds `"run": "ok"`).

## Status mapping
- **Fail-closed run errors.** NO_ACTIVE_RUN, RUN_NOT_COMPLETE and RUN_MISMATCH return 503. They come from `StorageError.failClosedCode` and from `WorkflowFailure.NotServed`. The message is fixed, with no run IDs and no partial data. These errors are not retried and do not count toward the breaker.
- **LLM_BUDGET_EXHAUSTED returns 503 with no Retry-After (ruling 6 choice).** The cap has no time window, so this is a process state, not an answer. The 503 is not stored, the Idempotency-Key is released, and readiness stays ready.
- **REQUEST_TIMEOUT returns 408 with Connection: close** when a body is still trickling after `read-timeout-ms`.
- **Async jobs** that fail this way give 409 JOB_FAILED with `details.cause`.

## Readiness
- Checks: auth, runtime, run, circuits. `run` is OK only when `ActiveRunPointers.agreedRun` returns Right.
- Concurrent probes share one in-flight evaluation (B16a-3).
- Readiness passes no per-index vector list. The vector-manifest load state covers every index, and `searchInRun` re-checks at query time.

## Wiring
- `Main.start` creates `ProcessSpendCap.processWide` once and passes it to `RagWorkflow(processCap)`. The query path now uses `CollaborationWorkflow.run`.
- `Main.fitCheck` runs `requestPathFitErrors` and refuses to start on a misfit. A rag configuration that fails to load now also refuses the start.
- `services.http.read-timeout-ms` sets XNIO READ_TIMEOUT, REQUEST_PARSE_TIMEOUT and NO_REQUEST_TIMEOUT, plus a total deadline for reading the body (C02-3 / B16a-4).
- `services.query.max-records` sets the capacity of each in-memory store; evidence capacity is max-records × 10. There is no startup relation to the queue capacity. Both refuse with QUEUE_FULL, and with the defaults max-records is the bound that applies.
- WireLogGuard now wraps the Secrets Manager client.
- Ruling 5 note: the "single-instance and non-durable" text is in code docs (the Ports.scala header and `Stores`), pointing to `storage-contract.md` §3. There is no services README.

## Tests
- `services/test`: 94/94 (was 80).
- Adversarial ServiceIdempotency 8, ServiceAuth 14, Redaction 6, ConfigOmission 9: 37/37.
- `scalafmtCheckAll`: success, after `services/scalafmtAll`.
- **Fails-without, actually run:** with the three timeout options removed, the test "C02-3: an authenticated chunked upload that stalls is cut off within the read timeout" failed (the connection was held 8002 ms).
- The B16a-4 test passed even without the options, because this Undertow version does not drain an unauthenticated body without a bound. It is kept as a regression guard and documented as one.
- The other new tests were argued from the code, not run against reverted code.

## Risks
- The socket tests depend on timing (500 ms bounds with 2500 ms slack).
- The pre-existing UT000002 stderr trace is log noise only and contains no secrets.
- The adversarial suites build `RagWorkflow` with the JVM-wide default cap ($2), which could run out across a JVM. Handed to WO 32.
- An adversarial-test comment still names `InMemoryLimits.MaxRecords` (owner: test-engineer, WO 32).
