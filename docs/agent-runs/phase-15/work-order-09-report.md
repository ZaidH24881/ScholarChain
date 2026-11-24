# Work order 09 report: service-engineer (saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (full `sbt check`; an expected adversarial-test conflict routed to WO 14). Created services/SharedRecords.scala, RolesAndRecordsSuite, HybridServingSuite. Modified Main, ServingRuntime, Composition, Routes, QueryService, Ports; tests OpsSuite, ServingStartupSuite, ServicesTestSupport.

- Roles: query = query and jobs; graph; evidence = evidence and explain; all, jobs, explain as before. graph, evidence, explain need no LLM client or model key (item 6 done): the model-key secrets can be dropped from the reader task definitions.
- Records: own memory first, then DynamoDB. Miss 404; DynamoDB failure 503 NOT_READY; breaker 503 CIRCUIT_OPEN. Writes before the job is reported finished, bounded; a failed write is not retried, so that query's evidence answers 404 from the evidence service.
- aws backend: hybrid; refusals NO_ACTIVE_RUN, RUN_NOT_COMPLETE, RUN_MISMATCH, AWS_CONFIG, AWS_OPEN_FAILED; unready for the life of the task (the load must be COMPLETE before the switch).
- `load-stores`, `verify-stores` dispatched on args(0). Startup line `services.started` with role, requestRecords, semanticQueryVectors; hybrid adds `"serving":"backend=aws-hybrid graph=neptune vectors=s3-vectors analytics=image"`.

Tests: services/test 137 passed, 0 failed (137 total); scalafmtCheckAll passed. One intermediate failure was the test's own size bound. New tests not mutation-checked. One Undertow UT000002 stack trace printed, not investigated. sbt check, cross-module tests and container not run.

Not proven: the success path of RagRuntime.ports with the new wiring (a container start is the real proof); any real AWS call; IAM for query-records (WO 11 read it as sufficient).

Local container checks (human): `docker run --rm scholarchain-services:local load-stores` (usage, exit 2); graph role without a model key on a data image expects /readyz 200.

Deviations: one compound call, regex searches, searches outside modules, scalafmtAll and services/test beyond testOnly. No refusals.
