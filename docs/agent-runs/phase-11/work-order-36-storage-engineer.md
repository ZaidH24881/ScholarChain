# Phase 11, work order 36: COMPLETE after a skip-only reload (B35b-1, major) and load-state documentation accuracy (B35b-2/3/4)

Owner: `storage-engineer`, fresh context.
Issued by: orchestrator, 2026-11-20. Authority: `human-rulings.md` rulings 3 and 4 (a COMPLETE run never serves partial data); the final review in `work-order-35ab-reports.md`.
Territory: `modules/storage/**`. `rg` is banned; use Read, `find`, `ls`.

Read first:
- `common-rules.md` (binding)
- `work-order-35ab-reports.md` (B35b-1 to B35b-4)
- `work-order-25-report.md`
- `work-order-34-report.md`
- `modules/storage/docs/storage-contract.md`

## Required
1. **B35b-1 (major).**
   - An entry may be skipped only when its target's load state is COMPLETE for this run.
   - If the state is INCOMPLETE or LOADING, or COMPLETE for another run, the loader must run the compare and re-stamp passes even when CURRENT matches. These passes write only items whose stamp differs.
   - The store becomes COMPLETE only after every item carries this run's stamp.
   - Apply this to DynamoDB, S3 Vectors and Neptune. For Neptune, if a skip cannot be proven safe, reload the elements.
   - Keep the WO 34 property: a reload that writes nothing against a COMPLETE run leaves the state untouched.
   - Add feature tests for each loader: a partial R2 failure, then an R1 reload, then every R1 row readable, or reads fail closed.
   - Show that the tests fail with the fix reverted.
2. **B35b-2 (minor).** Single-store reads must not return a short or empty result when a load starts between the state check and the read. Either re-check the served state after the read, as composed reads already do, and fail closed; or correct the "never" claims in the docs to describe the real window. Prefer the code fix if it is small. Add a test either way.
3. **B35b-3 (minor).** In `storage-contract.md`, disclose that the Neptune loaded count is the manifest rowCount once every job reports LOAD_COMPLETED with fail-on-error. Alternatively, compare it with the loader's reported totals if they are available in the fake.
4. **B35b-4 (minor).** Correct the `LoadState` Scaladoc: compare-and-set prevents lost updates, and the control is one loader at a time per target.
5. Correct `storage-contract.md:38-39` to state the actual skip rule.

## Commands
- `sbt -batch storage/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.StorageFailureAdversarialSuite scholarchain.tests.adversarial.ServingRunAdversarialSuite"`
- `sbt -batch rag/test`
- `sbt -batch scalafmtCheckAll`

## Report
Use your role's contract, with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
