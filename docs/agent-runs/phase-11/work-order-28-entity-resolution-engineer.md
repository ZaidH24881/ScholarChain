# Phase 11, work order 28: generic-title rule (ruling 1), weak coauthor evidence (ruling 2), adjudication cost (ruling 9b)

Owner: `entity-resolution-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `human-rulings.md` rulings 1, 2 and 9.
Territory: `modules/entity-resolution/**`.

Read first:
- `common-rules.md` (binding)
- `human-rulings.md` (rulings 1 and 2 verbatim)
- `work-order-02-report.md` (B02-1, B02-2, with arithmetic)
- `work-order-02b-report.md` (B02b-7)
- `work-order-01-report.md` (MatchPolicyAdversarialSuite expectations, which must keep passing)

## Required
1. **Ruling 1 (B02-1).**
   - Generic or boilerplate titles may not match on title evidence. The list includes Editorial, Preface, Foreword, Introduction, Guest Editorial, Front Matter, Erratum, Corrigendum, In Memoriam, Message from the Chairs, and similar. Keep the list in configuration or in the ER policy doc.
   - Such works match only on DOI equality, or on venue + year + pages/key agreement. Otherwise there is no merge.
   - Write it in the ER policy doc as a policy amendment, dated 2026-11-20 and naming ruling 1. Bump the policy version per your versioning rules.
   - Tests: two distinct Editorials do not merge; the same Editorial by DOI merges; the venue + year + pages case merges.
2. **Ruling 2 (B02-2). One round only.**
   - A coauthor collision matched only by surname+initial is weak evidence. On its own it may not push a pair over the merge threshold.
   - A merge needs at least one additional independent signal: a shared resolved coauthor ID, ORCID, affiliation, or venue/topic overlap, as already defined.
   - Implement this inside the scoring function, and add a test with the WO 02 B02-2 arithmetic case ("Wei Wang 0001"/"0003" with one `zhang|y` collision), which must no longer be ACCEPTED.
   - Report before/after merge counts on the Phase 6/7 local slice, using the existing local slice and evaluation tooling (no network, no paid calls).
   - If this cannot be done inside the scoring function plus tests in this round, stop. Report it as a disclosed limitation for Phase 16 and still report the before/after counts you could compute.
3. **Ruling 9b (B02b-7, cost).** In `AdjudicateMain.scala`, persist paid adjudication replies and cache entries incrementally, or validate output writability before the first paid call. A write failure after paid calls must never lose the replies. Add a test with a stub transport and no paid calls.

The existing `MatchPolicyAdversarialSuite` tests must keep passing, unchanged.

## Commands
- `sbt -batch entityResolution/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.MatchPolicyAdversarialSuite scholarchain.tests.adversarial.CommonNameBlockingAdversarialSuite"`
- Any narrow local-slice or evaluation task your module provides, for the counts.
- `sbt -batch scalafmtCheckAll`

## Report
Use your role's report contract, and include the before/after counts. Set `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
