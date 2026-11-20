# Phase 11, work order 25: COMPLETE runs, fail-closed reads, key schemas, and storage minors (rulings 3, 4, 5, 9)

Owner: `storage-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `human-rulings.md` (rulings 3, 4, 5, 9) and `rulings-round-2-plan.md`.
Territory: `modules/storage/**`.

Read first:
- `common-rules.md` (binding)
- `human-rulings.md`
- `work-order-23-report.md` (contract fields and new keys)
- `work-order-24-report.md` (manifest behaviour)
- `work-order-03-report.md` (B03-1, B03-2, B03-3, B03-4, B03-5, B03-12)
- `work-order-05-report.md` (B05-4, B05-7)

## Re-issue note (2026-11-20)
The first issue stopped before any change because a banned-character search was refused. Read `work-order-25-first-issue-report.md`; you may adopt its proposed design.
**`rg` is banned outright for this work order.** Read files with Read and list them with `find`/`ls` (one plain command per call). Do not use `rg`, `grep` or any other search command. This is the designated-tool approach (control rule 12), the same mitigation used in Phase 5 WO 39.

## WO 23 outcome (read first)
`work-order-23-report.md`: the current manifest version is `load-manifest-v3.1`. Storage `Fixtures.scala` and the loader suites build manifests that now fail validation until they carry `runId` and `expectedCounts`. Use `StoreCounts.mismatches(loaded)`, `LoadRunStatus.afterLoad(expected, loaded)` and `LoadManifest.runSetErrors` to decide COMPLETE.
The search ban is restated: use `rg -F` only, with fixed strings that contain none of `(`, `)`, `\`, `$`, `|`, `>`, `;`, `[`, `]`, `*`, `?`.

## Required
1. **Ruling 3 (B03-1, B03-2).**
   - A run is marked COMPLETE only when every store's loaded count equals the manifest's expected count for that store. This covers the graph (Neptune), DynamoDB, and the vector manifest.
   - A manifest marked not loadable (WO 24) is refused.
   - Active-run selection exposes only the active **COMPLETE** run.
   - Provide a read that reports the active run ID per store (graph, DynamoDB, vector manifest), so that services readiness can check they agree (WO 27).
   - Runtime reads must never mix runs. Either scope every runtime read to one agreed COMPLETE run ID, or fail.
2. **Ruling 4 (B03-3).** A read against a run that is not COMPLETE (in flight, partially loaded, or failed) returns a typed StorageError that services maps to 503 with a clear code. It never returns partial data. Add a test that simulates a partial DynamoDB load (an R2 load failing part-way while R1 is active) and asserts the typed error, with no short or empty results.
3. **Ruling 5 (B03-4).** Write the key schemas for the jobs, idempotency and query-records tables into the storage contract doc. Use the existing storage contract documentation under `modules/storage/**`, or create one there. For each table give the PK/SK, the TTL attribute, and the conditional-write rules (for example reservation put-if-absent, state transitions with a revision condition, and no eviction of in-progress entries). Phase 12 Terraform must be able to create the tables from this doc. Do not implement the adapters.
4. **Ruling 9a (B03-5, B05-4).** Replace `us-east-1` with `us-east-2` in the storage tests and in `modules/storage/src/test/resources/neptune/loader-request-coauthored-with.json`. Change no test's meaning.
5. **Ruling 9b.**
   - **B05-7:** the AwsLive suites must resolve credentials the way the approved path does. Under `aws login`, the app gets credentials from exported environment variables, so use the default chain, or a profile provider that supports login sessions, with profile `scholarchain` and region `us-east-2`. Do not run the live suites (R1).
   - **B03-12 (staging):** remove staged Neptune CSV copies after the bulk load completes (best-effort), or list them for cleanup. Never delete source or write-once outputs.

Each behaviour change needs a feature test that fails without it.

## Commands
- `sbt -batch storage/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.StorageFailureAdversarialSuite"`
- `sbt -batch rag/test` (rag consumes storage)
- `sbt -batch scalafmtCheckAll`

## Report
Use your role's contract. List the new or changed storage API that WO 27 must call. Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
