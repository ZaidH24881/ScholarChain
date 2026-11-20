# Phase 11, work order 14 report (service-engineer): 9 services failures and the R5 carry-overs. Archived and summarized by the orchestrator, 2026-11-20. Results are as the agent reported them.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending)
OWNER: service-engineer

Refusal (control rule 12): `rg -n "test\(" .../TestSourceHygieneSuite.scala` was refused. Verbatim: "ScholarChain policy BLOCKED this action. Blocked: Executing 'tests/adversarial/src/test/scala/scholarchain/tests/adversarial/testsourcehygienesuite.scala' is denied: it is not an approved script location." The cause is the known banned-character false positive. The agent did not retry and dropped that line of work: it removed the only `null` from its own test instead. No ruling is needed.

Fixes (`modules/services/src/main/**`):
- **R5-4:** the reservation is released in `finally`.
- **R5-6:** `IdempotentReplay.rebind` makes a replayed 504 carry the replaying request's requestId and traceId. Success replays stay byte for byte.
- **R5-3:** query records are keyed by job (`byJob`), with a latest-per-queryId index for explain.
- **R5-2:** `ExpiringMap` takes an `evictable` predicate. Queued or running jobs and in-progress reservations are never evicted. A store full of them refuses with the new `DownstreamError.Full`, which maps to 503 QUEUE_FULL with Retry-After 1 and is neither retried nor counted by the breaker. The map scans only when full.
- **B04-6:** `SecretsManagerKeySource` refuses blank or placeholder secrets at first read and on refresh.
- **B04-5 and R5-1:** one fetch at a time, outside the monitor. A failed refresh backs off by `min(ttl, retry-base-delay × 2^(n-1), retry-max-delay)` from the existing `services.resilience.retry-*` keys. The last good key is kept.
- **C02-2:** an oversized chunked body gets a typed 413 PAYLOAD_TOO_LARGE with IDs and `Connection: close`, with no UT000002 traces. Undertow's server-wide entity limit was removed; the limit is now set per request for requests without `Transfer-Encoding`. Bodies are read on demand, up to max-body-bytes + 1.
- **Body before auth:** `RequestBody.Deferred` is resolved only in the query handler, after the auth, route and Content-Type checks. 401, 404, 405 and 415 are answered before the body is read, and the connection is closed when the body went unread.
- **R5-5:** `Readiness` puts one overall deadline (`operations.downstream-timeout-ms`) on all checks, on a dedicated bounded pool. A hung check fails and is interrupted.
- **R5-8:** a test was added in `ApiExamplesSuite`, decoding the embedded values with core readers. The evidence example's `supporting.provenance` is rag's supporting-fact shape, not core `Provenance`, so it stays covered by the whole-body match. Nothing is carried forward.
- **B04-7b:** the `Views.scala` comment was corrected.
- No new configuration key. R5-7 is not done (escalated).

Tests:
- New `RepairRoundOneSuite.scala` (14 tests).
- `TransportSuite` +2 (chunked typed 413; unauthenticated 401 without reading the body).
- `ApiExamplesSuite` +1.
- Fails without the fixes: with all 10 fixes reverted, RepairRoundOneSuite and TransportSuite gave 20 tests, 14 failed. 12 of the 14 RepairRoundOneSuite tests failed. The 2 that passed are likely R5-1 and a store-level unit test; their names were not seen because the output was cut off.

Narrow results:
- `services/test`: Total 80, Failed 0.
- Adversarial ServiceIdempotency 8/8, ServiceAuth 14/14. Redaction has 2 failures, both B02b-1 in hadoop (WO 15).
- `scalafmtCheckAll`: success.
- Read-only `javap` inspection of Undertow classes; no refusal.

Risks reported:
1. After a chunked 413, Undertow's blocking close drains whatever the client keeps sending, holding a worker for that time. Memory does not grow. Bounding it needs a server read or idle timeout, which needs a new configuration key. Recorded as C02-3 (minor, service-engineer, needs a config key).
2. R5-2 still scans (O(n)) when the map is full.
3. Under load, `MaxRecords` in-progress entries now give 503 QUEUE_FULL instead of evicting. R5-7 is escalated.
