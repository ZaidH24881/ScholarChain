# Work orders 47-50 (F7 services examples, review, adversarial repair, re-review), recorded by the orchestrator

## Work order 47 (service-engineer)
- Changed: explain-response.json (synthesisPrompt answer-synthesis-v4, hash sha256:edbf65a1..., recomputed by the agent), and query-response-sync.json and job-result-response.json (policyVersion v4, 2 places each).
- Results: ApiExamplesSuite 19/19; services/test 112/112.
- Refusal row 57: sed -i was refused, so the edits were made with Edit, the designated tool.

## Work order 48 (code-reviewer): REQUEST_CHANGES
- Major: adversarial test 13 expected a single ```json fence to be rejected, which contradicts F7, so it would fail sbt check. The rest of the F7 change was found correct:
  - the parser accepts exactly one fence and refuses every F7 shape;
  - v4 differs from v3 only in the heading, rule 1, the indented schema illustration and a reminder line;
  - provenance carries v4 and its hash;
  - the fixture equals the real capture.
- Minor (carried): a ModelJsonFenceSuite test name covers two behaviours; the planner prompt's fenced example is a residual risk for the human.

## Work order 49 (test-engineer)
- Test 13 now loops over 7 refused shapes, each rejected and then recovered within the bound.
- New F7 cross-module cases:
  - a single fence is accepted (planner and synthesis);
  - prose plus a fence abstains;
  - every refused shape around synthesis abstains;
  - synthesis recovers on attempt 2.
- adversarialTests/test 209/209. The run was piped through tail, a disclosed deviation; the full check is the run of record.

## Work order 50 (code-reviewer): APPROVE
The major finding is resolved:
- every one of the 7 shapes is refused by the parser as written;
- the tests would fail if tolerance were removed or widened.

The two minor findings are carried.

## Open for the human
Accept, or rule on, the planner prompt's fenced example (query-planner-v1.md:50-62). The planner replied unfenced live, and one fence is now tolerated, but prose around a fence is refused.
