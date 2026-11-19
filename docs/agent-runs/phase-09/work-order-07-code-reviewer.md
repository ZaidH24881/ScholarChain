# Phase 9, work order 07: narrow re-review of the M1–M4 repair

Owner: `code-reviewer`
Issued by: orchestrator, 2026-11-18
Read-only. Scope: only whether majors M1–M4 from `work-order-05-report.md` are closed, and whether the repair introduced a new major. Do not re-review unchanged code or re-raise the recorded minors.

## Read
- `docs/agent-runs/phase-09/work-order-05-report.md` (the findings)
- `rulings-04.md` (repair rulings; item 2 fixes the M3 approach)
- `work-order-06-report.md` (the repair, the rule table and the claim-kind table)

## Test evidence (you cannot run commands)
`check-04-evidence.txt` is a full `sbt -batch check` after the repair. It exited 0 between 08:07:04 and 08:12:55, with 340 s of sbt time. Every test passed:
- core 567;
- 301;
- storage 173, 1 skipped;
- rag 78;
- 57;
- 118;
- 4;
- 47.

Gold-plans and dry-run output are in the WO 06 report.

## Files changed by the repair
`modules/rag/src/main/scala/scholarchain/rag/runtime/`:
- `Verification.scala`
- `Resolver.scala`
- `Model.scala`
- `Workflow.scala`
- `Pipeline.scala`
- `Planner.scala`
- `Synthesis.scala`
- `benchmark/Generator.scala`
- `benchmark/RunRecords.scala` (new)
- `benchmark/QuestionTemplates.scala`
- `benchmark/Benchmark.scala`
- `benchmark/BenchmarkMain.scala`

`modules/rag/src/main/resources/scholarchain-rag.conf`

`prompts/`:
- `runtime/answer-synthesis-v2.md`
- `schemas/answer-synthesis-output-v2.json`
- `benchmark/collab-benchmark-spec-v2.{json,md}`
- `benchmark/collab-benchmark-v2.json`

Tests under `modules/rag/src/test/scala/scholarchain/rag/`:
- `RuntimeTestSupport`
- `RuntimeFixture`
- `RuntimeStagesSuite`
- `RuntimeWorkflowSuite`
- `RuntimeBenchmarkSuite`

## Questions
1. For each of M1 (a)–(d), M2, M3 and M4: closed, partly closed, or open? Give file:line evidence.
2. Does any test named in the WO 06 report fail without its repair, or would it pass if the repair were reverted?
3. Did the repair add a major? For example:
   - a claim-kind/fact-kind gap that lets a wrong value through;
   - R7 name matching that can be bypassed or that removes correct claims wholesale;
   - an exact numbered-name resolution that can silently pick the wrong node;
   - `RunRecords`/`ExpectedRules` still depending on code under test.
4. Return APPROVE or REQUEST_CHANGES. Each finding needs a severity, file:line, failure input and owner.
