# ScholarChain API reference

Owner: `documentation-engineer` (Phase 17, work order 01, 2026-11-26 UTC). Sources, read on
2026-11-26: the route table and pipeline in
[`Routes.scala`](../modules/services/src/main/scala/scholarchain/services/Routes.scala), the
error model in [`Api.scala`](../modules/services/src/main/scala/scholarchain/services/Api.scala),
[`QueryService.scala`](../modules/services/src/main/scala/scholarchain/services/QueryService.scala),
[`GraphService.scala`](../modules/services/src/main/scala/scholarchain/services/GraphService.scala),
[`Auth.scala`](../modules/services/src/main/scala/scholarchain/services/Auth.scala), the
defaults in [`scholarchain-reference.conf`](../modules/core/src/main/resources/scholarchain-reference.conf)
(lines 286 to 352), and the API Gateway resources in
[`infra/terraform/modules/runtime/main.tf`](../infra/terraform/modules/runtime/main.tf) (lines 579
to 640) and [`readers.tf`](../infra/terraform/modules/runtime/readers.tf) (lines 239 to 284).
Response bodies are shown from recorded output where one exists. The field lists of the
result, evidence, and explain views come from recorded responses, not from `Views.scala`, which
this work order did not read (see its report).

## 1. Services and routes

One image; the role (`SCHOLARCHAIN_SERVICE_ROLE`) selects what a task serves
(`RouteTable.serves`). The deployed `query` role also serves the jobs routes (their state lives in
its memory) and the `evidence` role also serves explain. A route of another role answers the typed
404 `NOT_FOUND`, exactly like an unknown route.

| Method | Path | Deployed service | Auth | API Gateway route (dev) |
|---|---|---|---|---|
| GET | `/healthz` | every role | no | `GET /healthz` (query service) |
| GET | `/readyz` | every role | no | `GET /readyz` (query); `GET /svc/graph/readyz` and `GET /svc/evidence/readyz` (rewritten to `/readyz` of that service) |
| GET | `/metrics` | every role | yes | **not routed** (main.tf comment, line 583) |
| POST | `/v1/query` | query | yes | `ANY /v1/{proxy+}` |
| GET | `/v1/jobs/{jobId}` | query | yes | `ANY /v1/{proxy+}` |
| GET | `/v1/jobs/{jobId}/result` | query | yes | `ANY /v1/{proxy+}` |
| GET | `/v1/graph/nodes/{nodeId}` | graph | yes | `GET /v1/graph/{proxy+}` |
| GET | `/v1/graph/nodes/{nodeId}/neighbors` | graph | yes | `GET /v1/graph/{proxy+}` |
| GET | `/v1/evidence/{evidenceId}` | evidence | yes | `GET /v1/evidence/{proxy+}` |
| GET | `/v1/explain/{queryId}` | evidence | yes | `GET /v1/explain/{proxy+}` |

Ingress: API Gateway HTTP API, then a VPC link, then Cloud Map service discovery (no load
balancer), HTTPS on the default execute-api endpoint. Integration timeout 29,000 ms on every
integration. Throttling: the default stage settings for the query and readyz routes, and 300 rps
rate and 300 burst for the three reader routes, with detailed route metrics
(`reader_throttling_*` in [`dev.tfvars`](../infra/terraform/environments/dev.tfvars); the default
query throttle is 10/20 per [`docs/reproduce.md`](reproduce.md), section 15.2).

Backends in the final deployment (deploy 03): query `aws` (hybrid: graph from Neptune, vectors
from S3 Vectors, analytics from the image); graph and evidence `image-standin`
([deploy 03 report](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md)).

## 2. Request pipeline

Every request, in order (`Routes.scala` header): request and trace IDs; route lookup;
authentication for every `/v1` path and `/metrics`, before the role filter, so an unauthenticated
caller learns nothing about which routes exist; the role filter; the handler; ID headers on the
response; one access-log line and counters. An unexpected exception is the typed 500.

**Identifiers.** `X-Request-Id` is accepted if it matches `^[A-Za-z0-9._:-]{1,128}$`, else a new
`req-<32 hex>` is made. A W3C `traceparent` (version 00, non-zero IDs) sets the trace ID, else a
random one is made. Every response carries `X-Request-Id`, `X-Trace-Id`, and `traceparent`. Path
identifiers must be printable ASCII without spaces, 1 to 512 characters (`INVALID_PARAMETER`
otherwise).

**Authentication.** One role-wide API key in the header `X-Api-Key`
(`services.auth.header-name`). In AWS the key is read from Secrets Manager
(`services.auth.api-key-secret-arn`, cached 300,000 ms); locally from the variable named by
`services.auth.api-key-env` (default `SCHOLARCHAIN_API_KEY`). Only its SHA-256 digest is held,
compared with `MessageDigest.isEqual`. A missing or wrong key gets one identical
`401 UNAUTHORIZED`; a key source that cannot be read gives `503 NOT_READY` with `Retry-After: 1`.
There are no per-user identities or scopes.

## 3. Error model

Every error body is `{"error": {"code", "message", "requestId", "traceId", "details"?}}`;
`details` holds only identifiers, parameter names, and bounds. Each code has one status:

| Status | Codes |
|---|---|
| 400 | `INVALID_JSON`, `INVALID_REQUEST`, `INVALID_PARAMETER`, `INVALID_CURSOR`, `BOUND_EXCEEDED`, `INVALID_IDEMPOTENCY_KEY` |
| 401 | `UNAUTHORIZED` |
| 404 | `NOT_FOUND`, `JOB_NOT_FOUND`, `EVIDENCE_NOT_FOUND`, `QUERY_NOT_FOUND`, `NODE_NOT_FOUND` |
| 405 | `METHOD_NOT_ALLOWED` (with `Allow`) |
| 408 | `REQUEST_TIMEOUT` (body not received within 10,000 ms) |
| 409 | `IDEMPOTENCY_CONFLICT`, `IDEMPOTENCY_IN_PROGRESS`, `JOB_NOT_COMPLETE`, `JOB_FAILED` |
| 413 | `PAYLOAD_TOO_LARGE` (body over 65,536 bytes) |
| 415 | `UNSUPPORTED_MEDIA_TYPE` (POST without `application/json`) |
| 422 | `UNSUPPORTED_CONSTRAINT` |
| 500 | `INTERNAL_ERROR` |
| 502 | `DOWNSTREAM_FAILURE` |
| 503 | `QUEUE_FULL`, `CIRCUIT_OPEN`, `NOT_READY`, `NO_ACTIVE_RUN`, `RUN_NOT_COMPLETE`, `RUN_MISMATCH`, `LLM_BUDGET_EXHAUSTED` |
| 504 | `DOWNSTREAM_TIMEOUT`, `DEADLINE_EXCEEDED` |

API Gateway itself can answer without this envelope. Experiment F recorded 871 code-less 500s
(35 bytes) and 6 code-less 503s (33 bytes) while no graph task was running
([`summary.md`](../experiments/results/summary.md), "Which component answered").

## 4. Routes

### `GET /healthz`
`200 {"status":"ok"}` as soon as the listener is bound. Not a readiness signal.

### `GET /readyz`
`200 {"status":"ready","checks":{...}}` or `503 {"status":"not_ready","checks":{...}}`; each named
check is `ok` or `failing`, no values. All checks together are bounded by
`operations.downstream-timeout-ms` (5,000 ms); concurrent probes share one evaluation. Recorded
example (deploy 10, Phase 14): `{"status":"ready","checks":{"auth":"ok","runtime":"ok","run":"ok","circuits":"ok"}}`
after four 503s during startup ([deploy 10 report](../releases/deployments/dev-20261123T090555Z-f159038ac0d1.md), line 86).

### `GET /metrics` (authenticated; not routed by API Gateway)
`{"counters":{...},"circuitBreakers":{...},"queueDepth":n}`; `404` when
`services.metrics.enabled` is false.

### `POST /v1/query`
- Headers: `X-Api-Key`; `Content-Type: application/json`; optional `Idempotency-Key`
  (printable ASCII, 1 to 255 characters, else `400 INVALID_IDEMPOTENCY_KEY`).
- Body: a JSON object with only these keys: `question` (string, not empty, at most 1,000 code
  points), `mode` (`"sync"`, the default, or `"async"`), `sessionId` (optional,
  `^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$`), `constraints` (optional object; only `windowName`, a
  configured window, and `operation`, an allowlisted query operation; any other key is
  `422 UNSUPPORTED_CONSTRAINT` before any workflow stage runs). An unknown top-level key is
  `400 INVALID_REQUEST`.
- `mode: "async"`: `202` with the job view and `Location: /v1/jobs/<jobId>`.
- `mode: "sync"`: waits up to `operations.synchronous-deadline-ms` (15,000 ms). On time: `200`
  with the result. Late: `504 DEADLINE_EXCEEDED`, `details` `{jobId, queryId, location, deadlineMs}`,
  `Location` header; the job continues.
- A full workflow queue (2 workers, capacity 100): `503 QUEUE_FULL` with `Retry-After`.
- Idempotency: the same key and the same body replays the stored response with
  `Idempotent-Replayed: true` (200, 202, and the 504 deadline response are stored; anything else
  releases the key); the same key with another body is `409 IDEMPOTENCY_CONFLICT`; a key still
  running is `409 IDEMPOTENCY_IN_PROGRESS` (`Retry-After: 1`). Idempotency records last 86,400 s
  (`idempotency-ttl-seconds`) and are held in the query task's memory. Recorded: smoke 03's replay
  returned the stored 504, not the finished answer
  ([deploy 03 report](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md), section 6).
- Result fields (recorded, [`smoke-answer-03.json`](agent-runs/phase-15/smoke-answer-03.json)):
  `apiVersion`, `queryId`, `jobId`, `status` (`ANSWERED` or `ABSTAINED`), `verificationStatus`,
  `abstention`, `answer` (`schemaVersion`, `queryId`, `summary`, `window`, `researchers[]` with
  metrics and `claimIds`, `claims[]` with `claimId`, `text`, `evidenceIds`, `verificationStatus`,
  `uncertainty`, `provenance`), `evidenceIds`, `constraints`, `links` (`job`, `explain`,
  `evidence[]`). A removed claim keeps its ID and evidence IDs and shows
  `[removed: this claim failed deterministic verification]`.

### `GET /v1/jobs/{jobId}`
The job view: `apiVersion`, `jobId`, `queryId`, `mode`, `state`, `stage`, `createdAt`,
`startedAt`, `finishedAt`, `error` (`code`, `message`) or null, `links` (`self`, `explain`, and
`result` once succeeded). `404 JOB_NOT_FOUND` for an unknown or expired job. Jobs last
`job-ttl-seconds` (3,600 s) in the query task's memory.

### `GET /v1/jobs/{jobId}/result`
`200` with the result once the job succeeded; `409 JOB_NOT_COMPLETE` (`details.state`) while it
runs; `409 JOB_FAILED` (`details.cause`) after a failure; `404 QUERY_NOT_FOUND` when the result
has expired. Recorded: in experiment D, four `409` polls preceded a `200`
([`summary.md`](../experiments/results/summary.md), experiment D).

### `GET /v1/graph/nodes/{nodeId}`
`{"apiVersion":"v1","nodeId","nodeType":"RESEARCHER","label","mentionCount","links":{"neighbors"}}`;
`404 NODE_NOT_FOUND`. No LLM call.

### `GET /v1/graph/nodes/{nodeId}/neighbors`
Query parameters: `window` (a configured window name, default configured), `depth` (1 to
`services.graph.max-depth` = 4, default 1), `edgeTypes` (comma list within
`COAUTHORED_WITH`, `AUTHORED`), `pageSize` (1 to 100, default 20), `cursor` (opaque). Out of
range is `400 BOUND_EXCEEDED`; a cursor of another request or graph run is
`400 INVALID_CURSOR`. Response: `apiVersion`, `nodeId`, `window`, `depth`, `edgeTypes`, `items[]`
(`edgeType`, `depth`, `fromId`, `toId`, `node`, `edge` with `graphEdgeId`, `coauthorEdgeId`,
`jointPublicationCount`, `weight`, `firstCollaborationYear`, `lastCollaborationYear` for coauthor
items), `page` (`pageSize`, `returned`, `total`, `truncated`, `nextCursor`). Only a COMPLETE run
is served; otherwise `503 NO_ACTIVE_RUN`, `RUN_NOT_COMPLETE`, or `RUN_MISMATCH`, never partial
data. Graph calls are bounded by `services.graph.timeout-ms` (5,000 ms).

### `GET /v1/evidence/{evidenceId}`
The evidence record. Recorded example
([`smoke-evidence-deploy/5d926f6bf07c5bc9255cb255bc4b90fb.json`](agent-runs/phase-15/smoke-evidence-deploy/5d926f6bf07c5bc9255cb255bc4b90fb.json)):
`apiVersion`, `evidenceId`, `queryId`, `context` (`graph` or `semantic`), `evidenceType` (for
example `METRIC_RECORD`), `entityId`, `workId`, `sourceUri`, `sourceRecord`, `provenance`
(dataset, snapshot, source record ID, run ID, policy version, content hash, schema version),
`graphPath`, `score`, `textPointer`, `supporting` (the structured quantities). Read first from the
task's memory, then from the DynamoDB `query-records` table (`request_records = "dynamodb"`).
`404 EVIDENCE_NOT_FOUND` when absent or expired (3,600 s); a DynamoDB failure is
`503 NOT_READY` or `503 CIRCUIT_OPEN`.

### `GET /v1/explain/{queryId}`
The evidence chain of one answer, never chain-of-thought. Recorded fields
([`smoke-explain-03.json`](agent-runs/phase-15/smoke-explain-03.json)): `apiVersion`, `queryId`,
`workflowVersion`, `graphRunId`, `snapshot`, `questionHash`, `plan`, `stages[]` (stage and
latency), `promptVersions` (with sha256), `schemaVersions`, `modelVersions` (`claude-haiku-5-5`),
`metricVersions`, `templates`, `evidenceIds`, `scoreComponents`, `counters` (LLM calls, tokens,
claims kept and removed), `verification` (per claim: kind, status, rules), `abstention`,
`auditRef`, `reasoning` ("not recorded: model thinking is disabled and no reasoning is stored").
`404 QUERY_NOT_FOUND`; same storage behaviour as evidence.

## 5. Timeouts and bounds (defaults, `scholarchain-reference.conf`)

| Setting | Value |
|---|---|
| Synchronous query deadline | 15,000 ms |
| Downstream call timeout; readiness bound | 5,000 ms |
| Request body read timeout | 10,000 ms |
| Body size | 65,536 bytes |
| Question length | 1,000 code points |
| Workflow workers, queue | 2, 100 |
| Job, idempotency TTL | 3,600 s, 86,400 s |
| In-memory store capacity | 100 records each |
| Retries | at most 3 attempts, 100 ms base, 2,000 ms maximum delay |
| Circuit breaker | opens after 5 failures for 30,000 ms, 1 half-open call |
| API Gateway integration timeout | 29,000 ms |
