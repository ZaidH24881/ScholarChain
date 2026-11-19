# Phase 10, work order 03: ScholarChain RESTful microservices

Owner: `service-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/services/**` only.

Read first:
- `docs/agent-runs/phase-10/prompt.md` (the human's full requirements; every item there is required),
- `docs/agent-runs/phase-10/standing-instructions.md`,
- `docs/agent-runs/phase-10/rulings-01.md`,
- `docs/agent-runs/phase-10/work-order-01-report.md` (the core `loadRuntime` and `services.*` keys),
- `docs/agent-runs/phase-10/work-order-02-report.md` (the HTTP library chosen, the Secrets Manager client, the main class),
- `docs/agent-runs/phase-09/phase-close-report.md` (the Graph-RAG workflow `collab-workflow-v1`, abstention codes, audit records),
- the relevant parts of `docs/spec/project-spec.md` (REST API and runtime sections).

Process rules (carried from Phases 6–9):
- Reading: Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple literal patterns: no backslashes, parentheses, `$`, `>`, `|`, `*`). No pipes or redirects.
- Bash: only narrow sbt (`sbt -batch services/test`, `sbt -batch "services/testOnly scholarchain.services.X"`, `sbt -batch services/compile`, `sbt -batch fmt`, `sbt -batch scalafmtCheckAll`), bare and in the foreground, timeout 600000, one at a time. Never the full `sbt check`, never `dockerLocal`, never a running server outside tests.
- Edits: Write or Edit only.
- No process tools. 8 GB RAM. No network; no paid model calls.
- A refusal ends that line of work: report it verbatim and do not retry.
- Do not commit.

## Required

1. **Main class** `scholarchain.services.Main`: loads `ConfigLoader.loadRuntime`, builds the runtime composition, and starts the HTTP server for `services.role` (query, jobs, evidence, graph, explain, or all). One image, independently scalable roles (Phase 14). `/healthz` and `/readyz` (and `/metrics` when `services.metrics.enabled`) are served on every role; a role serves only its own `/v1` routes and answers others with the typed 404.
2. **Routes** (path-versioned, JSON in and out, thin: parse, call an application service or port, map the result):
   - Query: `POST /v1/query` — validate the request (question length, allowed constraints from the rag plan allowlist; an unsupported constraint is a typed 4xx, not an abstention), create a query ID and an idempotency record, run `collab-workflow-v1` synchronously within `operations.synchronous-deadline-ms` or asynchronously (request field, e.g. `mode: "sync" | "async"`), return the answer or a job reference (`202` with `Location: /v1/jobs/{jobId}`).
   - Jobs: `GET /v1/jobs/{jobId}`, `GET /v1/jobs/{jobId}/result` — state, created/started/finished timestamps, stage, typed errors, result link.
   - Evidence: `GET /v1/evidence/{evidenceId}` — provenance, source record, source URI, graph path or text pointer, compact supporting content; missing evidence is a typed 404.
   - Graph: `GET /v1/graph/nodes/{nodeId}`, `GET /v1/graph/nodes/{nodeId}/neighbors` — depth, edge types, and page size bounded by `services.graph.*`; opaque cursor pagination; per-request timeout `services.graph.timeout-ms`.
   - Explain: `GET /v1/explain/{queryId}` — QueryPlan, stages executed, prompt versions and hashes, model versions, evidence IDs, score components, counters, verification status. Never hidden reasoning (thinking is disabled; audits hold token counts only; prove by test that no field carries free-form model reasoning).
   - Operations: `GET /healthz` (liveness, no dependencies), `GET /readyz` (dependencies initialized, secret loaded, circuit breakers not open), `GET /metrics` (counters in a plain text or JSON form you justify).
3. **HTTP behaviour**: request IDs (accept a well-formed `X-Request-Id` or generate one) and trace IDs (accept W3C `traceparent` or generate), echoed in headers and in every error body; `Idempotency-Key` on POST (same key + same body → same response and no second workflow run; same key + different body → typed 409; TTL from config); typed error model `{error: {code, message, requestId, traceId, details?}}` with one documented status-code mapping; timeouts, bounded retries (only for retryable downstream errors), and a circuit breaker around each downstream port, all from `services.resilience.*` and `operations.*`; bounded body size; bounded async queue (full queue → typed 503 with `Retry-After`).
4. **Authentication**: API key in the header `services.auth.header-name`. In AWS the key comes from Secrets Manager (`services.auth.api-key-secret-arn`, SDK `secretsmanager`, cached for `secret-cache-ttl-ms`); locally from the environment variable named by `services.auth.api-key-env`. Compared in constant time (`MessageDigest.isEqual` on hashes, so length is not leaked). Missing or wrong key → 401 with no hint; the key is never logged, echoed, or put in an error, metric, or audit. Fail closed at startup if no key source is configured. `/healthz`, `/readyz` (and `/metrics`, decide and justify) are unauthenticated and expose no secrets or configuration. One role-wide key is the authorization model for the course deployment; say so.
5. **Logging**: SLF4J, structured, with request ID and trace ID; no secrets, no API keys, no full question text above a bounded preview (justify).
6. **Ports, not logic**: retrieval and analytics logic stay in rag and storage. Job and idempotency state go through a port with an in-memory implementation for local and tests and a note of the DynamoDB `QuerySession` mapping for Phase 14 (use storage's existing port if one fits; do not add storage code — report any storage gap with storage-engineer as owner). The LLM is reached only through rag's existing client abstraction; tests use a deterministic stub.
7. **Tests** (MUnit, fakes and the deterministic stub LLM only, no paid calls, no network beyond a loopback test server): every item in the prompt's "Required tests" list, each named so it can be found, including the full query-to-evidence lifecycle through the real routes on a real loopback server with bounded fixtures (POST /v1/query → answer with evidence IDs → GET /v1/evidence/{id} for each → GET /v1/explain/{queryId}). Each behaviour test must fail without the behaviour (no non-null-only assertions). Also: role selection, constant-time comparison wiring, no key in logs or responses (capture the log appender), cursor round-trip, bounds rejected, circuit breaker opening and half-open recovery, async queue full.

## Done criteria

- `sbt -batch services/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- The report gives: the route table (method, path, role, auth, success and error statuses); the status-code mapping; the timeout, retry, and circuit-breaker policy with values and config keys; the module dependency graph actually used; the authentication method; the job and idempotency design; the test list with exact counts; gaps with owners; every created and changed file; `COMMANDS RUN`, listing every tool call.
