# Phase 11, work order 24: load manifests and run integrity under ruling 3; cost minors under ruling 9

Owner: `spark-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `human-rulings.md` (rulings 3 and 9b) and `rulings-round-2-plan.md`.
Territory: `modules/spark/**`.

Read first:
- `common-rules.md` (binding)
- `human-rulings.md`
- `work-order-23-report.md` (the new load-manifest contract fields and version)
- `work-order-03-report.md` (B03-1, B03-12)
- `work-order-03b-report.md` (B03b-2, B03b-3)

## WO 23 outcome (read first)
`work-order-23-report.md`: the current version is now `load-manifest-v3.1`. Spark `Export.scala` (`manifestErrors`) and `PipelineSuite` build manifests with the 8-argument constructor plus `current`, so they now fail validation until you set `runId` and `expectedCounts` (`StoreCounts(neptune, dynamoDb, s3Vectors)`, rows per serving store). Use `LoadManifest.runSetErrors` on the run's manifest set.
Search ban, restated: use `rg -F` only, with fixed strings that contain none of `(`, `)`, `\`, `$`, `|`, `>`, `;`, `[`, `]`, `*`, `?`.

## Required
1. **Ruling 3 / B03-1.**
   - Export writes the new contract fields into every load manifest: the run ID and the expected per-store counts for graph, DynamoDB and the vector manifest, all from the exported data.
   - When `invariantFailureCount > 0`, the job writes no loadable manifest. Either write none and fail the job, or write manifests that the contract marks as not loadable; follow WO 23's contract.
   - Write `_run-summary.json` before any manifest.
   - B03b-2 (non-converged components exported as an exact "no path") is covered by this rule. Add a test showing that a run which hits the component iteration cap produces no loadable manifest.
2. **B03-12 (cost).** Remove checkpoint directories once the job no longer needs them (on success, and best-effort on failure), or bound and list them in the run summary for cleanup. Choose the safest option and explain it. Write-once outputs are never deleted.
3. **B03b-3 (EMR cost).** In `SemanticSummaries.scala:499-506` and `611-614`, replace the unpartitioned `Window.orderBy` over every canonical work with a distributed top-K. The selection and its order must stay identical, and a test must prove they are the same.

Each change needs a known-graph or pipeline test that fails without it. Use DataFrame and Java APIs only (Scala 3 rule).

## Commands
- `sbt -batch sparkAnalytics/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.GraphKnownCasesAdversarialSuite scholarchain.tests.adversarial.ResolvedGraphAdversarialSuite"`
- `sbt -batch scalafmtCheckAll`

## Report
Report with your role's contract, `STATUS: BLOCKED-ON`, `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
