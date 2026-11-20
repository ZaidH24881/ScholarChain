# Phase 11, work order 32 report (test-engineer): adversarial reruns and new cases. Archived and summarized by the orchestrator, 2026-11-20. Results are as reported by the agent.

STATUS: BLOCKED-ON (storage-engineer repair of test 11, then the full check). No refusals. rg was never used.
OWNER: test-engineer

Files (all under `tests/adversarial`):
- New: `ServingRunAdversarialSuite.scala` (9 tests).
- Modified: StorageFailure (fixtures: COMPLETE load states, v3.1 manifests, an optional vector writer, plus 2 new tests), MatchPolicy (test 9 expectation updated for er-v4, plus 2 ruling-1 tests), ConfigOmission (B16b-2 regions, plus a ruling-10b test), ServiceIdempotency (comment), ServicesAdversarialSupport and RagAdversarialSupport (one LLM cap per fixture; optional reads, activeRun and readTimeout).
- No existing assertion changed, apart from the documented er-v4 `rulesFired` update. That update is still an exact-equality check; the outcome and path assertions are unchanged.

Results: `adversarialTests/test`, read from 23 JUnit XML files: **total 204, passed 203, failed 1**. That is 190 plus 14 new tests, which add about 0.5 s. `scalafmtCheckAll` succeeded after `adversarialTests/Test/scalafmt`.

Failure:
- Test: StorageFailureAdversarialSuite "11. a stale-model reload without new embeddings is partial; the old run stays active; new-model search fails closed" (line 712). Owner: storage-engineer.
- Observed: `RunNotComplete(s3-vectors/researcher-profile-v1, run 1, run 2, INCOMPLETE)` for both searches.
- Expected (assertion unchanged): the v2 search returns `EmbeddingModelMismatch`, and the v1 search keeps serving run 1.
- Cause: the v2 reload rejects all 3 units as NOT_EMBEDDED and writes nothing (no vectors, no CURRENT, no pointer move). Even so, `VectorIndexLoader.load` records LOADING before pass 2 and then INCOMPLETE, because `begun` is true. This takes the untouched COMPLETE run 1 offline.
- This contradicts VectorLoader's own documentation: "An entry that wrote nothing and is not clean leaves its state as it was." It is a regression introduced by WO 25 and is routed to WO 34.

Coverage of the new cases:
- **Ruling 3, count mismatch:** recounted short → INCOMPLETE. Search fails with a typed error, `agreed` fails, and `advance` is refused. The run is served again once the counts agree.
- **Ruling 3/4, partial PutVectors:** INCOMPLETE; the pointer stays and neither run is read. A clean reload repairs it.
- **Ruling 3 readiness:** `/readyz` returns 503 with `run` failing and no names in the body for any single-store mismatch, an all-stores mismatch, a missing load state, or a short vector count. It returns 200 once the stores agree.
- **Ruling 4:** an in-flight or short DynamoDB load, a load starting mid-synthesis, and a rollover mid-question all give a typed 503. There is no answer content and no model call; explain returns 404.
- **Ruling 6:** 16 concurrent queries against a cap of 3.5 questions get 200 or 503 LLM_BUDGET_EXHAUSTED, with no Retry-After. The cap is never committed past its limit. Spend is at most the cap plus one call. At the cap there is no model call and the logs contain no secret.
- **Ruling 10c:** with a 300 ms read timeout, an unauthenticated stalled or trickling chunked upload gets 401 and the connection is closed within the bound. A half-sent request head is closed at about 300 ms.
- **Ruling 1:** two distinct Editorials across 8 spellings never merge, with GENERIC_TITLE_NO_MERGE fired. The same venue and year without a matching key does not merge, and different DOIs are REJECTED. A specific-title control pair does merge. The same Editorial matched by DOI is ACCEPTED on the exact-ID path.
- **Ruling 10b:** invalid `services.query.max-records` values fail with the key named; 1 and 1000 load; `Main.start` refuses 1001.
- **B16b-2:** home region us-east-2; the non-home regions are us-west-2, eu-central-1 and ap-southeast-2. No us-east-1 remains.

Deviations: one `grep` on `scholarchain-rag.conf`; the work order allowed Read, find and ls only. One synthetic step in the ruling-1 DOI test, documented in the test.
Risks: the R10c and R6 tests depend on timing.
