# Phase 10, work order 08: frozen API examples and contract tests (gate item 4)

Owner: `service-engineer`
Issued by: orchestrator, 2026-11-19, on the human's instruction (2026-11-19): "Fix gate item 4 in Phase 10."
Territory: `modules/services/src/test/**` only. **Test code and test resources only. No production change** (nothing under `modules/services/src/main/**`, no other module, no build file).

Read first: `docs/agent-runs/phase-10/phase-close-report.md` section 10 (the gap), and the existing suites and `ServicesTestSupport.scala`.

Gate item 4 (spec, Phase 10): "Request and response examples match contract tests."

## Process rules (as in WO 03, 06 and 07)
- Read files with `Read`; search with `rg -F -n` or `find`/`ls`, one command per Bash call, no pipes or compound commands.
- Run narrow sbt only (`sbt -batch services/test`, `sbt -batch services/Test/compile`, `sbt -batch scalafmtCheckAll`), and one sbt at a time. Do not run `sbt check`; the orchestrator runs it. Do not use process tools (`ps`, `kill`, `pkill`).
- A refusal by a hook, permission rule or classifier ends that line of work: report `STATUS: BLOCKED-ON` with the verbatim refusal. Never retry the same intent in another form.
- No paid calls and no network: fakes and the deterministic stub LLM only.

## Required
1. **Freeze examples.** Under `modules/services/src/test/resources/api-examples/`, add one JSON example for each route's request (where the route has a body; for GET routes, the path and any query parameters may be recorded in the example file or a small index) and each route's success response:
   - POST /v1/query: request; sync 200 response; async 202 response.
   - GET /v1/jobs/{jobId} and GET /v1/jobs/{jobId}/result.
   - GET /v1/evidence/{evidenceId}.
   - GET /v1/graph/nodes/{nodeId} and GET /v1/graph/nodes/{nodeId}/neighbors (one page with a cursor).
   - GET /v1/explain/{queryId}.
   - GET /healthz, GET /readyz, GET /metrics.
   - The shared error body (one example, for example 400 INVALID_JSON).
   
   Examples are produced from the fakes and fixtures already used by the suites, use fixed placeholders for generated values (IDs, timestamps, latencies, cursors, hashes that vary per run), and contain no secret, API key or real endpoint.
2. **Tests in both directions**, in a new suite (for example `ApiExamplesSuite.scala`):
   - (a) **Decode:** each frozen example for which a production codec exists decodes with that production codec (the uPickle `ReadWriter`s in `Api.scala` and `Views.scala` or wherever they live), and re-encodes to the same JSON after the placeholder normalization. If a response type has no reader in production code, say so in the report and use the strongest check available without changing production code.
   - (b) **Match:** each live response from the fakes, through the real routes, equals its frozen example after replacing generated IDs, timestamps and other run-varying values with the same placeholders. Compare whole JSON values: key sets, nesting, and JSON types, not selected fields.
   - A renamed, removed, added or retyped field in any response must fail a test. Show this in the report by reasoning about the comparison (one or two concrete cases); do not change production code to demonstrate it.
3. Normalization must be explicit and narrow: list the exact JSON paths or key names that are normalized, and keep their JSON type (a string placeholder for a string, a number for a number) so that retyping still fails.
4. Change nothing else. Do not edit existing tests unless a shared helper must move into `ServicesTestSupport.scala`; say so if you do.

## Done criteria
- `sbt -batch services/test` and `sbt -batch scalafmtCheckAll` pass after your last change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`, and include:
  - every file added or changed;
  - the example-to-route-to-test mapping, with test names;
  - the normalized paths;
  - the test counts;
  - `COMMANDS RUN`, listing every tool call.
