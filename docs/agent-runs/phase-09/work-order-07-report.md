# Phase 9, work order 07 report (code-reviewer, narrow re-review), transcribed by the orchestrator

VERDICT: REQUEST_CHANGES.

## Status of M1–M4
- **Closed:** M1(a), M1(b), M1(d), M2 (structured values), M3 (under rulings-04 item 2) and M4 (candidates and rankings), each with file:line evidence in the agent's report.
- **Closed (the minors folded into M1):** minor 1 (removed claims show a marker) and minor 3 (fixed `unsupportedReason` text).
- **Partly closed:** M1(c). See F1.
- **Tests:** each named WO 06 test would fail if its repair were reverted. There is no test for R7, `ExportRecords` or `Csv.split`.

## Findings
- **F1, major (residual of M1(c)).**
  - Where: Verification.scala:251-257 (`checkable` accepts `communityId`, `componentId` or `works` alone), 235-247 (`idOut` matches against the pooled IDs of every cited fitting fact), 198-221; Model.scala:177, 179; GraphStages.scala:320-334.
  - Cause: an ID value is never tied to the claim's subject.
  - Failure: the claim "Ada belongs to community:<neighbour>" cites Ada's NEIGHBOUR_COMMUNITY fact and comes back VERIFIED. Variants:
    - a TEAM_SIZE claim whose `works: [W]` cites any WORK fact of X, with W not in `maximumTeamWorkIds`;
    - a component or community ID taken from the other subject's fact.
  - Repair direction:
    - tie `communityId` and `componentId` to a cited fact about the claim's subject (COMMUNITY or BRIDGE; METRIC for components), with NEIGHBOUR_COMMUNITY only for a claim about the neighbour;
    - tie a TEAM_SIZE work to the METRIC fact's maximumTeamWorkIds;
    - add a test that fails without the fix.
- **F2, minor.** R7 matches only exact, case-sensitive full display names, so "Turing has 5 papers" anchored to Ada is VERIFIED. R7 has no test.
- **F3, minor.** The q03, q11, q12, q15, q22, q23 and q14 expected values come from `FactBuilder.metricQuantities` and `FactBuilder.comparison`, which are workflow code. This is outside rulings-04 item 3, so M4 is not reopened.
- **F4, minor.** `RunRecords`:
  - a CSV row shorter than the header throws outside the Either;
  - a quoted newline is not handled;
  - no test reads real export files.

## Also checked
- Numbered-name resolution cannot silently pick the wrong node.
- R7 fails conservatively.
- The benchmark no longer depends on the resolver or the rank index.

## Commands run
29 calls, all Read, Grep or Glob.
