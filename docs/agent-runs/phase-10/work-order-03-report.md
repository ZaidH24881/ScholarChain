# Phase 10, work order 03 report (service-engineer), recorded by the orchestrator

STATUS: BLOCKED-ON. BLOCKED-ON OWNER: orchestrator (full sbt check pending). No refusals, no network, no paid calls.

## Files (all new, under modules/services/src/)
main/scala/scholarchain/services/: Api.scala, Observability.scala, Resilience.scala, Auth.scala, Ports.scala, Views.scala, QueryService.scala, GraphService.scala, Routes.scala, Server.scala, Composition.scala, Main.scala; main/resources/logback.xml.
test/scala/scholarchain/services/: ServicesTestSupport.scala, QueryApiSuite.scala (12), AuthSuite.scala (5), OpsSuite.scala (6), GraphApiSuite.scala (6), ResilienceSuite.scala (4), ExplainEvidenceSuite.scala (4), LifecycleSuite.scala (1).

## Tests
`sbt -batch services/test`: Total 38, Failed 0, Passed 38 (after the last source change). `scalafmtCheckAll`: success.

## Route table
| Method | Path | Role | Auth | Success | Errors |
|---|---|---|---|---|---|
| GET | /healthz | every | none | 200 | — |
| GET | /readyz | every | none | 200 | 503 |
| GET | /metrics | every (when enabled) | API key | 200 | 401; 404 when disabled |
| POST | /v1/query | query | API key | 200 sync; 202 + Location async | 400, 401, 409, 413, 415, 422, 502, 503, 504 |
| GET | /v1/jobs/{jobId} | jobs | API key | 200 | 400, 401, 404 |
| GET | /v1/jobs/{jobId}/result | jobs | API key | 200 | 404, 409 |
| GET | /v1/evidence/{evidenceId} | evidence | API key | 200 | 404 |
| GET | /v1/graph/nodes/{nodeId} | graph | API key | 200 | 404, 502, 503, 504 |
| GET | /v1/graph/nodes/{nodeId}/neighbors | graph | API key | 200 | 400, 404, 502, 503, 504 |
| GET | /v1/explain/{queryId} | explain | API key | 200 | 404 |

Auth runs before the role filter on /v1 paths. Another role's route → typed 404; wrong method → 405 with Allow. Every response carries X-Request-Id, X-Trace-Id, traceparent.

## Status-code mapping (enum ErrorCode, one status per code)
400 INVALID_JSON, INVALID_REQUEST, INVALID_PARAMETER, INVALID_CURSOR, BOUND_EXCEEDED, INVALID_IDEMPOTENCY_KEY · 401 UNAUTHORIZED · 404 NOT_FOUND, JOB_NOT_FOUND, EVIDENCE_NOT_FOUND, QUERY_NOT_FOUND, NODE_NOT_FOUND · 405 METHOD_NOT_ALLOWED · 409 IDEMPOTENCY_CONFLICT, IDEMPOTENCY_IN_PROGRESS, JOB_NOT_COMPLETE, JOB_FAILED · 413 PAYLOAD_TOO_LARGE · 415 UNSUPPORTED_MEDIA_TYPE · 422 UNSUPPORTED_CONSTRAINT · 500 INTERNAL_ERROR · 502 DOWNSTREAM_FAILURE · 503 QUEUE_FULL, CIRCUIT_OPEN (both Retry-After), NOT_READY · 504 DOWNSTREAM_TIMEOUT, DEADLINE_EXCEEDED. Abstentions are 200 with status ABSTAINED. Supported constraints: windowName, operation; others → 422 before any stage runs.

## Timeout, retry, breaker policy (defaults)
- Sync deadline `operations.synchronous-deadline-ms` 15000 → 504 DEADLINE_EXCEEDED with the job Location; the job continues.
- Per-call timeouts: stores `operations.downstream-timeout-ms` 5000; graph `services.graph.timeout-ms` 5000 (whole expansion); workflow 15000 × (max-workflow-retries 2 + 1) = 45000.
- Retries `services.resilience.retry-max-attempts` 3, backoff min(2000, 100 × 2^(n-1)), no jitter; retryable errors only; workflow port retries once only (rag's BudgetedLlm already retries transport at most 3 times).
- Breakers "workflow", "graph", "store": open after 5 consecutive unhealthy failures, 30000 ms open, 1 half-open trial; open → 503 CIRCUIT_OPEN and readiness failing.
- Async: 2 workers, queue 100; full → 503 QUEUE_FULL. Body 65536 bytes (Content-Length, bounded read, Undertow MAX_ENTITY_SIZE).
- Graph: depth ≤ 4, edge types ⊆ allowed list, page ≤ 100 (default 20), fanout and totals ≤ retrieval.graph-limit; opaque base64url cursor bound to request hash and graph run.

## Authentication
One role-wide API key in `X-Api-Key`; Secrets Manager (`api-key-secret-arn`, cached `secret-cache-ttl-ms`, last good kept on failed refresh) in AWS, env var named by `api-key-env` locally. Fails closed at startup (no source, blank, placeholder, unreadable). Only the SHA-256 digest is held; `MessageDigest.isEqual` on two 32-byte digests. Same 401 for missing or wrong. /healthz, /readyz unauthenticated with fixed check names only; /metrics authenticated (JSON). Logs: JSON lines with requestId/traceId; question as length + SHA-256 only.

## Dependencies used
services → core (config, records, Json, StableHash), rag (runtime workflow, planner, synthesizer, BudgetedLlm, transports, RuntimeReads, audit, prompts; embedding ApiKey/JdkHttpTransport/WireLogGuard; context; config; ingest LocalSettings), storage (Clock, Sleeper, StorageError, link/work records, VectorIndexSpecs, LocalRuntime). Libraries: cask (Undertow), secretsmanager over url-connection-client, slf4j, logback, uPickle. Nothing depends on services.

## Jobs and idempotency
Idempotency-Key (printable ASCII 1–255) reserved against SHA-256(body): finished replay with `Idempotent-Replayed: true`; in progress 409; different body 409; TTL `idempotency-ttl-seconds`. Jobs `job-` + 32 hex: QUEUED → RUNNING → SUCCEEDED/FAILED with timestamps, stage, error, result link; TTL `job-ttl-seconds`. In-memory bounded stores; DynamoDB QuerySession mapping documented in Ports.scala for Phase 14.

## Risks and gaps (agent)
1. Main.start and RagRuntime.ports have no test.
2. In-memory stores are not shared across role processes; only role `all` sees the whole lifecycle until DynamoDB stores exist.
3. Query embeddings not wired (rag provider factory package-private): SEMANTIC_CONTEXT abstains MISSING_EVIDENCE.
4. Neighborhood expansion is composed in services over RuntimeReads.
5. Workflow timeout interrupts but cannot stop interrupt-ignoring rag code.
6. `InMemoryLimits.MaxRecords = 10000` is a constant, not configuration.
7. Path IDs with "/" need %2F, which Undertow does not decode by default.
8. `sbt fmt` edited 17 services files from the shell (known limitation 2).
9. Undertow, xnio, Java-WebSocket: no vulnerability review.
Gaps: storage-engineer (evidence and job lookups, DynamoDB adapters, AWS RuntimeReads, bounded neighborhood read); rag-engineer (public query-embedding factory, constraints into the planner, a "service" audit mode); domain-engineer (`services.query.max-records`).

The full 138-entry COMMANDS RUN list is in the session record.
