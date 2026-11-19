# Phase 10 close report: RESTful microservices (orchestrator, 2026-11-18)

- **Status:** all work orders done; one review round (REQUEST_CHANGES, 2 majors) and the repairs (3 majors in total, one found during repair) are in; final `sbt check` passed. Gate item 4 (request and response examples match contract tests) was found unmet on 2026-11-19. It was repaired by WO 09 (test-only) and is now met, with one ruling-limited scope point; see section 10. check-04 passed. The human accepted the scope and is ratifying Phase 10 (rulings-06, 2026-11-19). Nothing is committed by agents.

## 1. Work orders
| WO | Owner | Content | Result |
|---|---|---|---|
| 01 | domain-engineer | 41 Phase 7 keys + 4 Phase 9 keys + 3 extras + 26 `services` keys (74, additive, config-version 1); `ConfigLoader.loadRuntime` | core 591/591 |
| 02 | build-engineer | Cask 0.11.3 (Undertow 2.3.18), `secretsmanager` (services only), main class `scholarchain.services.Main`, `EXPOSE 8080` | verifyLedger ok |
| 03 | service-engineer | all services, ports, auth, resilience, 38 tests | services 38/38 |
| 04 | code-reviewer | one round | REQUEST_CHANGES: M1, M2 + 7 minors |
| 05 | storage-engineer | `NeighbourhoodReads` + `bounded-neighbourhood` template (M2) | storage 184/185, 1 skipped |
| 06 | service-engineer | M1 constraint abstention; M2 switch to storage read | services 40/40 |
| 07 | service-engineer | default-config fanout fix (rulings-03) | services 41/41 |
| 08 | service-engineer | gate item 4: frozen examples and contract tests | BLOCKED-ON: refusal (regex search), no files changed |
| 09 | service-engineer | gate item 4, re-issued without the refused intent (rulings-05); test code and resources only | services 59/59 |

## 2. Route table
| Method | Path | Role | Auth | Success | Errors |
|---|---|---|---|---|---|
| GET | /healthz | every | none | 200 | — |
| GET | /readyz | every | none | 200 | 503 NOT_READY |
| GET | /metrics | every (if enabled) | API key | 200 JSON | 401; 404 when disabled |
| POST | /v1/query | query | API key | 200 sync; 202 + Location async | 400, 401, 409, 413, 415, 422, 502, 503, 504 |
| GET | /v1/jobs/{jobId} | jobs | API key | 200 | 400, 401, 404 |
| GET | /v1/jobs/{jobId}/result | jobs | API key | 200 | 404, 409 |
| GET | /v1/evidence/{evidenceId} | evidence | API key | 200 | 404 EVIDENCE_NOT_FOUND |
| GET | /v1/graph/nodes/{nodeId} | graph | API key | 200 | 404, 502, 503, 504 |
| GET | /v1/graph/nodes/{nodeId}/neighbors | graph | API key | 200 (cursor pages) | 400, 404, 502, 503, 504 |
| GET | /v1/explain/{queryId} | explain | API key | 200 | 404 QUERY_NOT_FOUND |

One image; role from `SCHOLARCHAIN_SERVICE_ROLE` (query, jobs, evidence, graph, explain, all). Another role's route → typed 404; wrong method → 405 + Allow. X-Request-Id, X-Trace-Id and traceparent on every response.

## 3. Status-code mapping
Error body `{"error":{code,message,requestId,traceId,details?}}`; one status per code:
- 400 INVALID_JSON, INVALID_REQUEST, INVALID_PARAMETER, INVALID_CURSOR, BOUND_EXCEEDED (incl. storage OutOfBounds), INVALID_IDEMPOTENCY_KEY
- 401 UNAUTHORIZED · 405 METHOD_NOT_ALLOWED · 413 PAYLOAD_TOO_LARGE · 415 UNSUPPORTED_MEDIA_TYPE · 422 UNSUPPORTED_CONSTRAINT · 500 INTERNAL_ERROR
- 404 NOT_FOUND, JOB_NOT_FOUND, EVIDENCE_NOT_FOUND, QUERY_NOT_FOUND, NODE_NOT_FOUND
- 409 IDEMPOTENCY_CONFLICT, IDEMPOTENCY_IN_PROGRESS, JOB_NOT_COMPLETE, JOB_FAILED
- 502 DOWNSTREAM_FAILURE · 503 QUEUE_FULL, CIRCUIT_OPEN (Retry-After), NOT_READY · 504 DOWNSTREAM_TIMEOUT, DEADLINE_EXCEEDED
- Abstentions (rag codes, and CONSTRAINT_NOT_SATISFIED) are 200 with status ABSTAINED and no answer.

## 4. Timeout, retry and breaker policy (defaults; keys)
- Sync deadline 15000 ms (`operations.synchronous-deadline-ms`) → 504 with job Location; the job continues.
- Store calls 5000 ms (`operations.downstream-timeout-ms`); graph 5000 ms per request (`services.graph.timeout-ms`); workflow 45000 ms (deadline × (`max-workflow-retries` 2 + 1)).
- Retries 3 (`services.resilience.retry-max-attempts`), backoff min(2000, 100 × 2^(n-1)) ms, retryable errors only; the workflow runs once (rag's LLM client retries transport ≤ 3).
- Breakers workflow / graph / store: 5 consecutive failures open for 30000 ms, 1 half-open trial.
- Async: 2 workers, queue 100 → 503 QUEUE_FULL. Body ≤ 65536 bytes. Graph: depth ≤ 4, page ≤ 100 (default 20), fanout min(graph-limit, max-lookups-per-call) = 50, opaque cursor bound to the request and graph run.

## 5. Dependency graph
core ← entityResolution ← hadoop; core ← sparkAnalytics; core ← storage ← rag; services → core, rag, storage. Nothing depends on services; acyclic. services libraries: Cask 0.11.3 (Undertow), AWS SDK secretsmanager 2.57.8 over url-connection-client, slf4j, logback (runtime), uPickle 4.4.3. Retrieval and traversal logic stay in rag and storage (M2 repaired).

## 6. Authentication
Role-wide API key in `X-Api-Key`; Secrets Manager (`services.auth.api-key-secret-arn`, cached 300000 ms, last good kept) in AWS; the env var named by `services.auth.api-key-env` (default `SCHOLARCHAIN_API_KEY`) locally. Only the SHA-256 digest is held; `MessageDigest.isEqual` on 32-byte digests; one uniform 401; fail closed at startup. Never logged, echoed, or put in metrics or audits (tested with a captured log sink). /healthz and /readyz unauthenticated with fixed check names only.

## 7. Tests
Services 59: ApiExamples 18 (WO 09), QueryApi 13, GraphApi 8, Ops 6, Auth 5, Resilience 4, ExplainEvidence 4, Lifecycle 1 (real loopback server, POST → evidence for every ID → explain). Every prompt-listed test is present. Stub LLM only; no paid call; no network.

| Check | Tests | Failed | Skipped | sbt s |
|---|---|---|---|---|
| check-01 (WO 01–02) | 1,409 | 0 | 1 | 307 |
| check-02 (WO 03) | 1,447 | 0 | 1 | 385 |
| check-03 (WO 05–07) | 1,462 | 0 | 1 | 352 |
| check-04 (final, WO 09) | 1,480 | 0 | 1 | 304 |

## 8. Process record
- Refusals: domain-engineer 1 (regex pattern), orchestrator 1 (regex pattern, `orchestrator-refusals.md`), service-engineer 1 in WO 08 (regex pattern; the intent to discover core uPickle readers was closed by rulings-05); none retried.
- check-02 very likely overlapped a hook-started sbt check (lock present at start); later runs waited for the lock.
- WO 07 command 3 used a pipe against the single-command rule (read-only, not refused).
- Several hook-started sbt checks ran at agent stops; all passed.

## 9. Carry-overs (owners)
- **Review minors (service-engineer):** secret refresh under lock; ExpiringMap eviction of in-progress entries and O(n) insert; query records keyed by (session, question) not job; reservation release on exception; readiness without a timeout; replayed 504 body IDs; `InMemoryLimits.MaxRecords` constant (domain-engineer: `services.query.max-records`).
- **storage-engineer:** DynamoDB adapters for jobs, idempotency, query records, evidence lookup (separate roles 404 until then; only role `all` works end to end); Neptune verification of `bounded-neighbourhood` (UNION ALL per-branch ORDER BY/LIMIT, list IN); remove the `StorageExtraKeys`/`GraphVectorExtraKeys` stopgaps now that core has the keys.
- **rag-engineer:** caller constraints into the planner (today violated → CONSTRAINT_NOT_SATISFIED after a paid run); public query-embedding factory (SEMANTIC_CONTEXT abstains); a "service" audit mode; one source for runtime read limits with storage (core vs rag drift).
- **build-engineer / human:** vulnerability review of Undertow 2.3.18, xnio, Java-WebSocket 1.5.3; uPickle 4.0.2 → 4.4.3 checked by version scheme only.
- **Gate item 4 minor (service-engineer, rulings-06):** decode the embedded `answer`, `provenance` and `plan` example values with core's decoders in `ApiExamplesSuite`.
- **Phase 14 wiring:** the image has no runtime paths or prompts, so a container is live but not ready; `WireLogGuard` not applied to the Secrets Manager client; path IDs with `/` need `%2F`.

## 10. Gate item 4: "Request and response examples match contract tests"
**Status: MET (2026-11-19). The human accepted the narrower decode scope (rulings-06).** The gap was found before ratification (finding preserved under "Original finding") and repaired by WO 09: test code and test resources only, no production change. Verified by check-04: 1,480 tests, 0 failed, 1 skipped, 304 s.

### Frozen examples
Directory: `modules/services/src/test/resources/api-examples/`. `index.json` maps each example to its route, method, path, query parameters, auth flag, request, response file and status.

| Route | Request example | Response example | Status |
|---|---|---|---|
| POST /v1/query (sync) | `query-request-sync.json` | `query-response-sync.json` | 200 |
| POST /v1/query (async) | `query-request-async.json` | `query-response-async.json` | 202 |
| GET /v1/jobs/{jobId} | path in index | `job-response.json` | 200 |
| GET /v1/jobs/{jobId}/result | path in index | `job-result-response.json` | 200 |
| GET /v1/evidence/{evidenceId} | path in index | `evidence-response.json` | 200 |
| GET /v1/graph/nodes/{nodeId} | path in index | `graph-node-response.json` | 200 |
| GET /v1/graph/nodes/{nodeId}/neighbors | path + query in index | `graph-neighbors-response.json` | 200 |
| GET /v1/explain/{queryId} | path in index | `explain-response.json` | 200 |
| GET /healthz, /readyz, /metrics | path in index | `healthz-response.json`, `readyz-response.json`, `metrics-response.json` | 200 |
| Shared error body (POST /v1/query, malformed body) | raw body in index | `error-invalid-json-response.json` | 400 INVALID_JSON |

### Tests: `modules/services/src/test/scala/scholarchain/services/ApiExamplesSuite.scala` (18)
- **Live match (12).** Test names follow the form "match: <example> (<METHOD> <route>) equals <file>", for example "match: query-sync (POST /v1/query) equals query-response-sync.json" and "match: error-invalid-json (POST /v1/query) equals error-invalid-json-response.json".
  - Each one compares the live response, served by the fakes and the stub LLM through the real routes, with its example as a whole JSON value. Key sets must match at every depth, arrays must match in order, and JSON types must match.
  - The comparison runs after narrow, type-preserving normalization of `jobId` (also inside links), `createdAt`, `startedAt`, `finishedAt`, `stages.*.latencyMs`, `auditRef`, `error.requestId` and `error.traceId`.
- **Decode with production code (4):**
  - "decode: query request examples through QueryRequestParser.parse, re-encoded unchanged";
  - "decode: job examples rebuilt as JobRecord values and re-rendered by JobViews.json";
  - "decode: the error example rebuilt with ApiError(...).response and its ErrorCode";
  - "decode: the neighbors example's nextCursor through Cursor.decode, re-encoded unchanged".
- **"field changes fail: every rename, removal, retype, and addition breaks the match".** It mechanically renames, removes, retypes and adds each key at every depth of all 12 live responses, and asserts that each mutation fails the match.
- **"inventory: exactly the mapped example files, every route covered, no secret or config".** All 10 `RouteTable` routes must be covered. The files in the directory must equal the index. No API key, reasoning marker, or configured bucket or endpoint value may appear in any file.

### Scope limit (rulings-05)
- **Not decoded by a core reader:** the embedded core `answer`, `provenance` and `plan` values. Whether core defines readers for them was the intent refused in WO 08, which closed it.
- **No production reader exists for:** the node, health, readiness and metrics bodies.
- **What still covers them:** both groups are checked only by the whole-value match and the field-mutation test, so a renamed, removed, added or retyped field still fails.
- **Ruling (rulings-06, 2026-11-19):** the human accepted this scope. The whole-value match plus the every-field mutation test covers gate item 4. Decoding `answer`, `provenance` and `plan` with core's decoders is a minor carry-over (section 9).

### Original finding (2026-11-19, before WO 09)
**Not met. Phase 10 had no frozen JSON request or response examples, and no contract test checked examples.**

How it was checked (read-only, orchestrator):
- No `*.json` or `*.jsonl` file exists under `modules/services/`, `tests/`, or `docs/` (excluding `docs/agent-runs/`). `modules/services/src/` has only Scala sources, `logback.xml`, and `.gitkeep` files.
- `/v1/` appears outside the services module only in `docs/spec/project-spec.md` and unrelated rag and storage files. No API reference document and no example file exist.
- No test under `tests/**` mentions services; test-engineer has added no cross-module services contract tests.
- None of the 41 services tests loads a fixture file or compares a response body with a stored example.

What does exist (field-level assertions on live responses, not example matching):
- `ExplainEvidenceSuite.scala`, "explain never returns hidden reasoning: allowlisted keys only, and no model text": the closest test to a contract. It fixes the set of keys allowed at any depth of the explain response (`AllowedKeys`), but not their values, types or nesting.
- `ExplainEvidenceSuite.scala`, "evidence: provenance, source record, source URI, graph path or text pointer, supporting values" and "explain: plan, stages, prompt and model versions, evidence, scores, counters, verification": field-by-field checks on the evidence and explain responses.
- `QueryApiSuite.scala`, "successful synchronous query: …", "asynchronous query path: …", "invalid JSON: typed 400 INVALID_JSON carrying the request ID and trace ID", plus the other error tests: status codes and selected fields of the query, job and error bodies.
- `GraphApiSuite.scala` (node, neighborhood, cursor tests) and `OpsSuite.scala` (health, readiness, metrics): the same kind of check.
- `LifecycleSuite.scala`, "full query-to-evidence lifecycle: POST /v1/query, every evidence item, then explain": end to end on a real loopback server, again with field assertions.

The request and response models are defined only by the uPickle codecs in `modules/services/src/main/scala/scholarchain/services/Api.scala` and `Views.scala`, which those tests exercise. A change to an unasserted field, or a renamed field outside the explain allowlist, would pass every test.

To meet the gate, a later work order would:
1. Have service-engineer freeze one request and response example per route, plus the error body, as JSON under `modules/services/src/test/resources/`.
2. Have service-engineer add tests that check those examples both ways: each frozen example decodes with the codecs, and each live response from the fakes matches its example after normalizing generated IDs and timestamps.
3. Optionally have test-engineer add a cross-module contract test under `tests/contracts`.

Resolved: on 2026-11-19 the human ruled to repair this in Phase 10, skipping the optional `tests/contracts` test (rulings-04), and WO 09 delivered it (above).
