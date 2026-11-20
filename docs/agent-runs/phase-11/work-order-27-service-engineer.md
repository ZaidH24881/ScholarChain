# Phase 11, work order 27: services side of rulings 3, 4, 5, 6, 9, 10

Owner: `service-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `human-rulings.md`, `rulings-round-2-plan.md`.
Territory: `modules/services/**`.

Read first:
- `common-rules.md` (binding) and `human-rulings.md`
- `work-order-23-report.md` (keys), `work-order-25-report.md` (storage run API), `work-order-26-report.md` (shared LLM cap API)
- `work-order-16a-report.md` (B16a-3, B16a-4), `work-order-16b-report.md` (B16b-1)
- `work-order-04-report.md` (B04-4, Phase 14 wiring: WireLogGuard)

## WO 23 outcome (read first)
`work-order-23-report.md` defines these keys:
- `services.query.max-records`, read as `QueryServiceConfig.maxRecords`. Default 100, allowed range 1 to 1000. Decide how it relates to `async-queue-capacity` (100) plus the workers, and document the decision.
- `services.http.read-timeout-ms`, read as `HttpConfig.readTimeoutMs`. Default 10000.

For the startup fit check, call `RuntimeConfigValidation.requestPathFitErrors(c, llmRequestTimeoutMs, llmKey)` with the rag runtime LLM request timeout.

Search ban, restated: use `rg -F` only, with a fixed string that contains none of `(`, `)`, `\`, `$`, `|`, `>`, `;`, `[`, `]`, `*`, `?`.

## WO 25 storage API (read `work-order-25-report.md`)
Readiness uses `ActiveRunPointers.agreedRun(vectorIndexes)`; ready means `Right(run)`. For the 503 mapping, `StorageError.failClosedCode` returns `NO_ACTIVE_RUN`, `RUN_NOT_COMPLETE` or `RUN_MISMATCH`. Services fixtures that write pointers need COMPLETE load states.

## WO 26 shared-cap API (read `work-order-26-report.md`)
At startup, call `ProcessSpendCap.processWide(cfg.llm, serviceLogSink)` once, before any `BudgetedLlm` is built. Pass that instance to every per-query `BudgetedLlm` through its `processCap` parameter. Switch the query path to `CollaborationWorkflow.run`, and map `WorkflowFailure.NotServed` to a 503 carrying its `failClosedCode`. For `LLM_BUDGET_EXHAUSTED`, choose between a 200 typed abstention and a 503, and document the choice. For the startup fit check, call `RuntimeConfigValidation.requestPathFitErrors(core, cfg.llm.requestTimeoutMillis, RuntimeConfig.RequestTimeoutKey)`.

## Required
1. **Ruling 3: readiness.** `/readyz` checks that the active run ID agrees across graph, DynamoDB and the vector manifest, using the storage API from WO 25. On a mismatch, or when there is no COMPLETE run, it returns 503 with a fixed check name. It must not expose run IDs or configuration. The service serves only the active COMPLETE run.
2. **Ruling 4.** A storage "run not COMPLETE" error maps to 503 with a clear typed code (for example `RUN_NOT_COMPLETE`), plus request and trace IDs. It never returns partial data. Add a route-level test for a partially loaded run.
3. **Ruling 5.** Document the in-memory job, idempotency and query-record stores as single-instance and non-durable until Phase 14. Put this in code docs and in any services README or contract doc under `modules/services/**`, and point to the storage key schemas from WO 25.
4. **Ruling 6.** Wire one process-wide LLM cap (WO 26 API) shared across every query in the process. An exhausted cap maps to a structured abstention, or to 503 with the typed code. Choose per the ruling and document the choice. Test it through the route.
5. **Ruling 10:**
   - (b) Replace `InMemoryLimits.MaxRecords` with `services.query.max-records`.
   - (c) Wire the server read/idle timeout key into Undertow, so an unterminated or slow chunked upload, authenticated or not, is cut off within the bound (C02-3, B16a-4). Add a socket test.
   - At startup, fail fast unless the storage call bounds plus the LLM call timeout fit inside the server request timeout. Use the WO 23 keys and the rag LLM timeout. Add a test.
6. **Ruling 9:**
   - (a) B04-4: `us-east-1` → `us-east-2` in the services tests (`ServicesTestSupport.scala:400`, `AuthSuite.scala:97`) and anywhere else in `modules/services/**`.
   - (b) Apply `WireLogGuard` to the Secrets Manager client (logging redaction).
   - (b) B16b-1: make the chunked-413 transport test non-vacuous (assert a typed 413 or an explicit close with no desync) and fix its stale comment.
   - (c) B16a-3: readiness must not return a spurious 503 under concurrent probes. Share one in-flight evaluation, or size the pool and queue for the expected probes. Test with at least 6 concurrent probes.

Each behaviour change needs a module feature test that fails without the change.

## Commands
- `sbt -batch services/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.ServiceIdempotencyAdversarialSuite scholarchain.tests.adversarial.ServiceAuthAdversarialSuite scholarchain.tests.adversarial.RedactionAdversarialSuite scholarchain.tests.adversarial.ConfigOmissionAdversarialSuite"`
- `sbt -batch scalafmtCheckAll`

## Report
Your role's report contract. `STATUS: BLOCKED-ON`, `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
