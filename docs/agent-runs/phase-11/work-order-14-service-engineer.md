# Phase 11, work order 14: services findings with failing adversarial tests, plus R5 carry-overs (repair loop, round 1)

Owner: `service-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` repair loop; R5; `work-order-08-report.md` failures 1 to 9; `work-order-04-report.md` (R5 carry-overs, B04-5, B04-6); `work-order-10-report.md` (C02-2); `work-order-12-report.md` (B04-7b); `dependency-review.md` (body before authentication).
Territory: `modules/services/**`. Tests under `tests/**` belong to test-engineer. Read them, never edit them.

Read `docs/agent-runs/phase-11/common-rules.md` first; it is binding.
- One command per Bash call. No pipes, redirects, chains or background runs.
- `rg -F` fixed strings must not contain `(`, `)`, a backslash, `$`, `>`, `|` or `;`.
- Run sbt from the repository root, narrow tasks only.

## Findings with failing adversarial tests (`ServiceIdempotencyAdversarialSuite`, `ServiceAuthAdversarialSuite`)
1. **R5-4.** Release the idempotency reservation when the run or the response throws (try/finally). Test: "18. R5-4: ...".
2. **R5-2.** Never evict an in-progress reservation or a running job. If the store is full of in-progress entries, refuse new keys with a typed 503 (QUEUE_FULL or similar) rather than evict. Remove the O(n) scan on insert if you can do it simply. Test: "18. R5-2: ...".
3. **R5-3.** Key query records so that a job's result is its own. Test: "18. R5-3: ...".
4. **R5-6.** A replayed 504 body carries the replaying request's requestId and traceId. Test: "18. R5-6: ...".
5. **B04-6.** `SecretsManagerKeySource` refuses placeholders the same way `EnvKeySource` does, at startup and on refresh. A placeholder never authenticates. Tests: "19. B04-6: ..." (2).
6. **B04-5 and R5-1.** After the TTL, a failing refresh is not retried by every request inside the lock. Back off, keep serving the last good key, and do the refresh outside the request-serializing lock. Test: "19. B04-5: ...".
7. **C02-2.** An oversized chunked body gets the typed 413 PAYLOAD_TOO_LARGE with request and trace IDs, then `Connection: close`. No `UT000002` stack traces. Test: "19. C02-2: ...".
8. **Body before authentication.** Authenticate before reading the request body, so an unauthenticated POST gets 401 without the server waiting for the body. Keep the 413 typed for authenticated requests. Test: "19. an unauthenticated POST is refused without waiting for its body".

## R5 carry-overs without an adversarial test (fix now, or carry forward with a stated reason)
9. **R5-5.** Bound readiness checks with a timeout.
10. **R5-8.** Decode the embedded `answer`, `provenance` and `plan` example values in `ApiExamplesSuite` with core's decoders. If core has no reader for one of them, report that exact type and carry it forward. Do not search core with regex patterns (Phase 10 WO 08 refusal history).
11. **B04-7b.** Correct the `Views.scala:161-164` comment about "no planner error text".

R5-7 (`InMemoryLimits.MaxRecords` → `services.query.max-records`) needs a new core configuration key. That is a contract change, so it is escalated to the human (R9). Do not add the key.

## Requirements
- Each fix gets a module feature test under `modules/services/src/test/**` that fails without the fix. Show this where you can, for example by temporarily reverting the fix as WO 13 did.
- If you believe an adversarial test encodes the wrong expectation (for example the B04-5 bound of 2 calls), stop and explain. Do not code to fit it; the orchestrator escalates disagreements.
- Configuration values come from existing core keys. If a fix needs a new key, stop and report it.

## Commands
- `sbt -batch services/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.ServiceIdempotencyAdversarialSuite scholarchain.tests.adversarial.ServiceAuthAdversarialSuite scholarchain.tests.adversarial.RedactionAdversarialSuite"`
- `sbt -batch scalafmtCheckAll`

## Report
Your role's report contract, with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
