# Phase 11, work order 19 report (service-engineer): frozen examples for v3. Archived and summarized by the orchestrator, 2026-11-20.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending)
OWNER: service-engineer

Changed in `modules/services/src/test/resources/api-examples/` (values only):
- `explain-response.json:78-79`: synthesisPrompt is now `answer-synthesis-v3`, with the hash `sha256:d1748be8…427c8`.
- `query-response-sync.json:54, 70`: policyVersion is now `answer-synthesis-v3`.
- `job-result-response.json:54, 70`: policyVersion is now `answer-synthesis-v3`.

Before editing, `rg -F "answer-synthesis-v2"` found exactly those 5 lines. synthesisSchema stays `answer-synthesis-output-v2`. ApiExamplesSuite.scala is unchanged.

Results: `services/test` Total 80, Failed 0, including ApiExamplesSuite 19/19. `scalafmtCheckAll` passed. No refusals.

The live responses therefore differ from the frozen examples only in these values.
