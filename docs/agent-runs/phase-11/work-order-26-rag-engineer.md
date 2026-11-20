# Phase 11, work order 26: process-wide LLM cap (ruling 6), rag region and bounds (ruling 9)

Owner: `rag-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `human-rulings.md` rulings 6 and 9.
Territory: `modules/rag/**`, `prompts/**`.

Read first:
- `common-rules.md` (binding)
- `human-rulings.md`
- `work-order-04-report.md` (B04-2, B04-3)
- `work-order-04b-report.md` (B04b-4)
- `work-order-23-report.md` (new core keys)
- `work-order-25-report.md` (storage run API, if rag reads change)

## WO 23 outcome (read first)
`work-order-23-report.md`: rag `RagTestSupport.scala` builds load manifests that fail v3.1 validation. Update them so they carry `runId` and `expectedCounts`. Services runs the startup fit check `RuntimeConfigValidation.requestPathFitErrors`, which passes when the LLM request timeout is 35000 or less with the defaults. Your new default must meet this.
Search ban, restated: use `rg -F` only, with fixed strings that contain none of `(`, `)`, `\`, `$`, `|`, `>`, `;`, `[`, `]`, `*`, `?`.

## WO 25 outcome (read `work-order-25-report.md`)
Storage now fails closed. Every store pointer needs a COMPLETE load state (see `LoadStates` and the storage test `Fixtures.completeState` pattern), and manifests must be v3.1. 8 rag tests (SmokeSuite and IngestionMainSuite) fail because the rag fixtures (`RagTestSupport.RunFixture`, SmokeSuite) build v3 manifests and pointers without load states. Fix these in your territory. If rag reads compose graph and DynamoDB data, use `CollaborationReads.withAgreedRun`, `VectorSearch.searchInRun` and the typed `RunNotComplete` / `RunMismatch` errors. Map them to a typed abstention or to an error the services layer turns into 503; never return partial data.

## Required
1. **Ruling 6 (B04-2).**
   - Add the key `scholarchain-rag.runtime.llm.max-total-usd-per-process` with default `2.00`. Validate it (positive, bounded) and fail fast on bad values. Document it in `scholarchain-rag.conf`.
   - Add a process-wide cumulative spend accumulator that every LLM call path in the runtime goes through: the planner, synthesis, and any adjudication path used by the runtime.
   - Before each call, atomically reserve that call's maximum cost against the cap. Reconcile with the actual cost afterwards.
   - If the reservation would exceed the cap: make no LLM call, return a structured abstention with a clear error code (for example `LLM_BUDGET_EXHAUSTED`), and write one log line that contains no secrets, prompt text or model text.
   - If query-embedding cost is already metered, count it too.
   - The per-query budget (`BudgetedLlm`) stays as well.
   - Expose a factory for one process-wide instance, so that services can share it across queries (WO 27 wires it).
   - Tests:
     - Many concurrent queries cannot overshoot the cap by more than one call's maximum cost. Use a deterministic stub LLM and a concurrency test with bounded threads.
     - At the cap there is no call and the abstention is typed.
     - The log line has no secrets.
2. **Ruling 9a (B05-3, B04-3):** change `scholarchain-rag.conf:252` `aws-region = "us-east-1"` to `us-east-2`, and fix any other `us-east-1` in `modules/rag/**` and `prompts/**`.
2b. **Ruling 10 fit condition (`rulings-interpretation-01.md` I-1).** Lower the runtime LLM `request-timeout-ms` default (`scholarchain-rag.conf:199`, currently 60000) so that `storage.aws.api-call-timeout-ms` (10000) plus it fits inside the services workflow bound of 45000 ms. Use 30000 or less. Keep the validation consistent, and expose the value so that services can run the startup check.
3. **Ruling 9b (B04b-4, bounded runtime):** a planner `limit` may only lower a bound, never raise one. The neighbour-community count must never exceed its configured `neighbour-limit`. Configuration validation must ensure that no valid configuration exceeds `max-lookups-per-call`. Add tests.

## Commands
- `sbt -batch rag/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.RagModelOutputAdversarialSuite scholarchain.tests.adversarial.RagRetrievalAdversarialSuite"`
- `sbt -batch services/test`
- `sbt -batch scalafmtCheckAll`

## Report
Use your role's contract. Give the exact public API for the shared cap that WO 27 needs. Set `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
