# Phase 4 review 04: code-reviewer re-review (scoped to rulings-05)

Reviewer: code-reviewer, fresh context, read-only. Return the verdict to the orchestrator. Write no files.

## Scope
Review only the work order 07 changes for rulings-05 items 1, 2 and 3. Since review 03, only these two files changed:
- `modules/core/src/main/scala/scholarchain/core/Ids.scala`. The agent says these are scaladoc-only changes to `IdentifierLinkId`, `PrefixSupport.trimAll` and `DblpPersonName`.
- `modules/core/src/test/scala/scholarchain/core/HadoopContractSuite.scala`. This file is untracked, so read it directly. The new tests are at the end and are named "ruling 1a" through "ruling 3".

Do not re-review items that review 03 resolved. The deferred items (findings 6 and 8) are out of scope.

## Read
- `docs/agent-runs/phase-04/review-03-report.md`
- `docs/agent-runs/phase-04/rulings-05.md`
- `docs/agent-runs/phase-04/work-order-07-domain-engineer.md`
- `docs/agent-runs/phase-04/work-order-07-report.md`
- `docs/agent-runs/phase-04/carry-over-hadoop-engineer.md`
- Diffs: `review-03-diff.patch` (before) and `review-04-diff.patch` (after), both of tracked files against HEAD. Compare the `Ids.scala` hunks to confirm the changes are scaladoc-only.
- Production code needed to judge the tests: `Validation.scala` (about lines 780-960), `Ids.scala`, and `Fixtures.scala`.
- Test evidence (you have no shell): `review-04-evidence-check.txt`. This is the orchestrator's `sbt -batch check` from 2026-11-15. It exited 0. Core: 322 passed (HadoopContractSuite 71). Contracts: 4 passed.

## Questions
1. **Ruling 1.** Would each new test, 1a, 1b ×3, 1c and 1d, fail if its target rule were deleted? Check each against these rules:
   - IdentifierLink provenance (Validation.scala:850)
   - the `schema(...)` checks (806, 849, 896)
   - the rejectId format check (920)
   - blank sourceRecordId (910)

   Do the 1b tests go through the validator, not the decoder? Is the 1d deviation the only possible behavior under the current rules, and is it acceptable? The deviation is that blank also triggers `MissingProvenanceField` at `provenance.sourceRecordId`, because the locator must equal it.
2. **Ruling 2.** Is the `IdentifierLinkId` formula unchanged? Does the scaladoc state the one-link-by-design rule, the Hadoop counter, and smallest-rawValue in ordinal order, as rulings-05 requires? Does the test show that two links differing only in rawValue get one ID and both validate?
3. **Ruling 3.** Is the control-character behavior documented on `trimAll` and `DblpPersonName`? Do the tests cover the three reviewer values (`"03vek6s52\u001F"`, `"ISSN 0028-0836\u0001"`, `"\u0001Ada Example"`), and still check that ordinary ASCII and Unicode end spaces are stripped?
4. Did any frozen ID, fixture, or production logic change? Is everything inside `modules/core/**`?
5. Are there any tests that assert too little, for example a test that only checks `isLeft`?

## Output
Return `APPROVE` or `REQUEST_CHANGES`. Put **Blocking (major)** and **Minor** findings in separate lists. Give each finding with file:line, the defect, a failure scenario, and the owning agent. For each of rulings-05 items 1, 2 and 3, state whether it is resolved or not resolved.
