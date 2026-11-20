# Phase 11, work order 35c report (code-reviewer: final review of rag, prompts, services and tests). Archived by the orchestrator on 2026-11-20. The verdict and findings are verbatim in substance; COMMANDS RUN (50 read-only calls) is summarized.

STATUS: COMPLETE
VERDICT: **APPROVE**. There are no critical or major findings. Two minors.

## Findings
**B35c-1 (minor).** `modules/services/src/main/scala/scholarchain/services/GraphService.scala:127-128`. `node` reads `reads.researcher(nodeId)` without the agreed-run check that `neighbors` performs (line 229).
- Failure case: if the graph is COMPLETE on run A while DynamoDB is on run B, or not COMPLETE, the node route still returns 200 with run A's node. Meanwhile `/readyz` and `neighbors` return 503.
- No partial data is served. The route is inconsistent with ruling 3, and no test covers it.
- Related: the trait default `RuntimeReads.servingRun = graphRunId` (`Reads.scala:37`) is graph-only.
- Owners: service-engineer (route), rag-engineer (trait default).
- Disposition: CARRIED to Phase 14 (`carry-forward.md`), because ruling 9 allows no second round on a minor.

**B35c-2 (minor).** `repair-log.md` showed fixed items as OPEN or ESCALATED and did not carry them forward: B16b-1, B16a-3, C02-2, B04-7b, C02-3/B16a-4, B16b-2, R5-7, B02b-10, B05-3/B04-3/B02-8, B04b-4, B05-12, B04b-6. Each fix was verified in the code.
- Owner: orchestrator.
- Disposition: FIXED. `repair-log.md` was rewritten with final states on 2026-11-20.

## Rulings check
- **Ruling 3: implemented.** Readiness has a `run` check on `agreedRun`. The workflow checks `servingRun` at the start and again before bundling and before answering. The readiness body has no names. The only gap is B35c-1.
- **Ruling 4: implemented.** Fail-closed codes return 503 with a fixed message. They are not retried, not counted by the breaker, and not stored. Explain returns 404. Partial-load tests exist.
- **Ruling 6: implemented as written.**
  - Key and default 2.00, validated to (0, 25].
  - Reservation is atomic, before each attempt, with settlement in a `finally`.
  - At the cap: no call, 503 LLM_BUDGET_EXHAUSTED with no Retry-After, and the Idempotency-Key is released.
  - The log line carries no secret.
  - One shared cap is created first in Main. Concurrency tests exist.
  - Embeddings are not metered, so they are not counted.
- **Ruling 9:**
  - (a) No us-east-1 remains in rag, services, prompts or tests.
  - (b) WireLogGuard is on the Secrets Manager source.
  - (c) B16a-3 is fixed.
- **Ruling 10:**
  - LLM timeout is 30000, bounded to [1, 300000].
  - The fit check runs at startup.
  - max-records sets store capacities.
  - Read, parse and idle timeouts are wired, and a slow handler is not cut.
- **Ruling 11:** no structural rule was added, and the item is carried to Phase 16.

## R6 (tests/**)
No assertion was weakened.
- The er-v4 `rulesFired` update is still exact equality, with the outcome and path unchanged, and the added rule is true for the fixture.
- The region values moved to non-home regions, per ruling 9a.
- StorageFailure test 11 kept its assertion and now passes because of the WO 34 fix.

## Test evidence considered
check-23 as reported by the orchestrator. Revert proofs exist only for the WO 27 C02-3 stall test and the two WO 34 tests. The other new tests were argued from the code.

## Risks reported
1. I-1 checks one storage call plus one LLM call against the 45 s bound. A query can make several LLM attempts; the 45 s workflow guard cancels the query, and a cancelled call may still be billed, though its reservation is settled at the worst case.
2. The fit check reads the core storage timeout, while the local stand-in uses the rag `local-runtime.*` values. This is carried as B03-6.
3. The cap bound assumes the actual cost is at most the worst-case estimate.
4. Socket and concurrency tests depend on timing.
5. The XNIO READ_TIMEOUT has been verified only at small scale.
