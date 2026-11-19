# Phase 9, work order 12: general subject-closure rule in ClaimVerifier (F7 and the class it belongs to)

Owner: `rag-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/rag/**` and `prompts/**` only.

Read first:
- `docs/agent-runs/phase-09/work-order-11-report.md` (F7)
- `rulings-07.md` (the general rule; the human chose a general fix)
- `rulings-06.md`
- your own `work-order-10-report.md`
- `standing-instructions.md`

Process rules are the same as in work order 10:
- Run narrow sbt tasks only: `rag/test`, `rag/Test/compile`, `scalafmtCheckAll`, and `rag/scalafmt rag/Test/scalafmt` if needed. Run one at a time.
- Use no pipes, interpreters or shell variables.
- `rg -F` patterns contain no `|`, `(`, `*`, `$`, `>` or backslash.
- A refusal ends that line of work.

## Required
1. Restructure the value checks in `Verification.scala` so that every value type checked for a claim has exactly one declared tie mode from rulings-07 item 2:
   - (a) single-subject: anchored, or `holdsForAll` over `researcherIds`;
   - (b) pairwise: on a cited EDGE, NO_EDGE, PATH or NO_PATH fact whose ends are all in `researcherIds`.

   Remove every per-claim-kind "any claim researcher" fallback, including `case _ => (own, own.flatMap(_.works))` and the limit of `everyResearcher` to TEAM_SIZE and PUBLICATION. A work taken from a single-subject fact (METRIC, RANKED_METRIC or WORK) is mode (a) whatever the claim kind. A work taken from a pairwise fact is mode (b).
2. Quantities keep their M2 anchors. Confirm that each anchored quantity is compared only with facts whose subject is its anchor (or whose ends are its pair, for pair fields). Fix it if it is not.
3. Fix the header text at :49-50 and the R10 description.
4. Tests. Each must fail without the fix, except the controls:
   - [Ada, Wen1] with Wen1's maximum-team work on METRIC_VALUE, BRIDGE, COMPARISON and TIME_WINDOW claims: UNSUPPORTED each;
   - a pairwise control: a PATH_HOP or edge work on a cited EDGE between Ada and Alan: VERIFIED;
   - a pairwise negative: an edge work where one end is not in `researcherIds`: UNSUPPORTED.
5. Do not change the question set. Say if the gold synthesizer changes.

## Report
- A **coverage table** with one row per value type the verifier checks. Columns:
  - value type (for example quantity fields, pair quantities, community and component IDs, works, path, window, researcherIds);
  - tie mode;
  - Verification.scala line;
  - covering test (file:line).
- The changes, with file:line.
- `sbt -batch rag/test` and `scalafmtCheckAll` results after your last source change.
- `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- `COMMANDS RUN`, listing every tool call.
