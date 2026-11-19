# Phase 9, work order 08: repair of F1 (subject-tied ID values) and the F2 test

Owner: `rag-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/rag/**` and `prompts/**` only.

Read first:
- `docs/agent-runs/phase-09/work-order-07-report.md`
- `rulings-05.md`
- your own `work-order-06-report.md`
- `standing-instructions.md`

Process rules are the same as in work order 06:
- run only narrow sbt tasks (`rag/test`, `rag/Test/compile`, `scalafmtCheckAll`), one at a time;
- `rg -F` patterns must not contain `|`, `(`, `*`, `$`, `>`, or a backslash;
- no interpreters, pipes, or shell variables;
- a refusal ends that line of work (control rule 12).

## Required
1. **F1.** A claim's `communityId`, `componentId`, and `works` values verify only against a cited fact about the claim's subject:
   - A COMMUNITY claim's `communityId` matches only:
     - a COMMUNITY or BRIDGE fact (or a membership-bearing METRIC fact) whose subject is in the claim's researcherIds;
     - or a NEIGHBOUR_COMMUNITY fact, when the claim is explicitly about the neighbour community. Define how the claim states this, and record the rule.
   - `componentId` matches only a COMPONENT or METRIC fact of the claim's subject.
   - A TEAM_SIZE `works` value matches only the subject's METRIC `maximumTeamWorkIds` (or its equivalent field).
   - A PUBLICATION `works` value matches only a WORK fact of a researcher named in the claim.
   - In a two-subject bundle, an ID taken from the other subject's fact is UNSUPPORTED.
   - Update the claim-kind table and the rule text where the meaning changes. The prompt and schema stay v2 unless the output contract changes.
2. **F2.**
   - Make R7 full-name matching case-insensitive (by the existing name fold).
   - Add a test in which a claim names a bundle researcher who is not in its researcherIds, and the claim is removed.
3. **Tests.** Add tests that fail without the fix, each expecting UNSUPPORTED:
   - the NEIGHBOUR_COMMUNITY membership claim;
   - the TEAM_SIZE work that is not in maximumTeamWorkIds;
   - a cross-subject componentId.

## Done criteria
- `sbt -batch rag/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Run `--gold-plans` once only if the gold synthesizer changed. The question set must not change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- In the report, give:
  - the changes, with file:line;
  - the updated rule and claim-kind tables;
  - the tests;
  - `COMMANDS RUN`, listing every tool call.
