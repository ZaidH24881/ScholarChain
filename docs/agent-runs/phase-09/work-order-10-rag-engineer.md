# Phase 9, work order 10: repair of F5 (ID values must hold for every claim researcher)

Owner: `rag-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/rag/**` and `prompts/**` only.

## Read first
- `docs/agent-runs/phase-09/work-order-09-report.md` (F5)
- `rulings-06.md` (the rule; the human chose to repair)
- your own `work-order-08-report.md`
- `standing-instructions.md`

## Process rules
Same as work order 08:
- narrow sbt only: `rag/test`, `rag/Test/compile`, `scalafmtCheckAll`, and, if needed for alignment, `rag/scalafmt rag/Test/scalafmt`; one sbt process at a time;
- `rg -F` patterns contain no `|`, `(`, `*`, `$`, `>` or backslash;
- no interpreters, pipes or shell variables;
- a refusal ends that line of work.

## Required
1. Implement rulings-06 item 2 in `Verification.scala`. `communityId`, `componentId`, TEAM_SIZE works and PUBLICATION works match only when the value holds on a cited, subject-tied fact for **every** researcher in the claim's `researcherIds`. Path and edge pairwise values keep their current rules. Update the rule header text.
2. Tests that fail without the fix:
   - researcherIds [Ada, Wen1] with Wen1's communityId: UNSUPPORTED;
   - the same with Wen1's componentId: UNSUPPORTED;
   - the same with Wen1's TEAM_SIZE work and with Wen1's PUBLICATION work: UNSUPPORTED;
   - a positive control: two researchers who share a community, each with a cited COMMUNITY fact: VERIFIED.
3. Do not change the question set. If the gold synthesizer changes, say so; the orchestrator will run gold-plans.

## Done criteria
- `sbt -batch rag/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- The report gives the changes with file:line, the tests, and `COMMANDS RUN` listing every tool call.
