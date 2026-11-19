# Phase 10, work order 09 report (service-engineer), recorded by the orchestrator

STATUS: BLOCKED-ON, owner orchestrator (full sbt check pending). check-04 has since passed. No refusals. The agent did not investigate core uPickle readers (rulings-05).

## Files (all new, test scope only)
- `modules/services/src/test/scala/scholarchain/services/ApiExamplesSuite.scala`
- `modules/services/src/test/resources/api-examples/`:
  - `index.json`: route, method, path, query parameters, auth flag, request file or raw body, response file, status, and placeholder bindings;
  - requests: `query-request-sync.json`, `query-request-async.json`;
  - responses: `query-response-sync.json`, `query-response-async.json`, `job-response.json`, `job-result-response.json`, `evidence-response.json`, `explain-response.json`, `graph-node-response.json`, `graph-neighbors-response.json`, `healthz-response.json`, `readyz-response.json`, `metrics-response.json`, and `error-invalid-json-response.json` (the shared error body).

No production file or existing test changed. The orchestrator verified this with `find -newer`.

## Tests (ApiExamplesSuite, 18)
- **12 match tests,** one per example, named "match: <example> (<METHOD> <route>) equals <file>". Each live response from the fakes, through the real routes, must equal its example as a whole `ujson` value after normalization. Each test also checks that the example itself is already normalized.
- **4 decode tests,** using production code:
  - "decode: query request examples through QueryRequestParser.parse, re-encoded unchanged";
  - "decode: job examples rebuilt as JobRecord values and re-rendered by JobViews.json";
  - "decode: the error example rebuilt with ApiError(...).response and its ErrorCode";
  - "decode: the neighbors example's nextCursor through Cursor.decode, re-encoded unchanged".
- **"inventory: exactly the mapped example files, every route covered, no secret or config".** The files in the directory must equal the index. Methods and auth must match `RouteTable`. The examples must cover all 10 routes. No file may contain the test API key, the reasoning marker, or a configured `*_BUCKET` or `*_ENDPOINT` value.
- **"field changes fail: every rename, removal, retype, and addition breaks the match".** It mutates every key at every depth of every live response (rename, remove, retype, add) and asserts that each mutation stops matching the example.

## Normalized paths (type-preserving; any other type is left alone and fails)
- `jobId`, and the jobId inside `links.job`, `links.self` and `links.result`;
- `createdAt`, `startedAt` and `finishedAt` (string to "<timestamp>"; a null stays null);
- `stages.*.latencyMs` (number to 0);
- `auditRef`;
- `error.requestId` and `error.traceId`.

Evidence, node, neighbors (the cursor is deterministic), healthz, readyz and metrics are not normalized.

Harness: a fixed `TestClock`, `CountingIds`, the production rag workflow with the stub LLM, and one request order.

## Agent's narrow runs
- `services/test`: 59/59.
- `scalafmtCheckAll`: success, after one formatting fix.

## Risks
- Embedded core `answer`, `provenance` and `plan` values are covered by the whole-value match only, not decoded with core readers (rulings-05, item 3).
- The examples are tied to fixture values, so an intended change to rag, core or the fixtures needs a deliberate refresh of the examples.
- The evidence example's `queryId` is the async query's, because the later write wins. This is deterministic.
