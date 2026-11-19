# Phase 10, work order 01: missing core configuration keys and the services section

Owner: `domain-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/core/**` only.

Read `docs/agent-runs/phase-10/standing-instructions.md` and `docs/agent-runs/phase-10/rulings-01.md` (items 2 and 3) first. Process rules (carried from Phases 6–9):
- Reading: Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple literal patterns: no backslashes, parentheses, `$`, `>`, `|`, `*`). No pipes or redirects.
- Bash: only narrow sbt (`sbt -batch core/test`, `sbt -batch "core/testOnly scholarchain.core.X"`, `sbt -batch fmt`, `sbt -batch scalafmtCheckAll`), bare and in the foreground, timeout 600000, one at a time. Never the full `sbt check`.
- Edits: Write or Edit only.
- No process tools. 8 GB RAM.
- A refusal ends that line of work: report it verbatim and do not retry.
- Do not commit.

## Required

1. **Phase 7 carry-over (41 keys).** Add to `scholarchain-reference.conf`, to the typed configuration in `scholarchain.core.config`, and to `ConfigLoader` every key listed in:
   - `docs/agent-runs/phase-07/work-order-04-report.md`, section "Missing core configuration keys";
   - `docs/agent-runs/phase-07/work-order-05-report.md`, section "Missing core configuration keys (in addition to work order 04's)".
   The current stopgap is `StorageExtraKeys` / `StorageSettings.MissingCoreKeys` in `modules/storage` (read it; do not edit it; storage-engineer removes the stopgap later). Use the default values that storage passes today wherever one exists, and keep the same semantics. Bucket names, endpoints, and ARNs stay REQUIRED or OPTIONAL with no default, per the file header rule. Count the keys you add and reconcile the count with 41; explain any difference.
2. **Phase 9 carry-over (4 keys).** Add `retrieval.max-path-results`, `retrieval.analytics-max-query-pages`, `retrieval.max-windows-per-researcher`, `retrieval.max-lookups-per-call` (proposed in `docs/agent-runs/phase-09/work-order-02-report.md`). Take defaults from the values the rag and storage code use today; cite where.
3. **New `services` section** for the Phase 10 HTTP runtime. Suggested shape (adjust names to your conventions; report the final list):
   - `services.role`: `query | jobs | evidence | graph | explain | all`, default `all`, env `SCHOLARCHAIN_SERVICE_ROLE`; reject any other value.
   - `services.http.bind-host` (default `0.0.0.0`), `services.http.port` (default `8080`, env `SCHOLARCHAIN_HTTP_PORT`), `services.http.max-body-bytes`, `services.http.worker-threads`.
   - `services.auth.header-name` (default `X-Api-Key`), `services.auth.api-key-env` (the NAME of the environment variable used locally, default `SCHOLARCHAIN_API_KEY`; never the key), `services.auth.api-key-secret-arn` (OPTIONAL, env `SCHOLARCHAIN_API_KEY_SECRET_ARN`; when set, the key is read from Secrets Manager), `services.auth.secret-cache-ttl-ms`.
   - `services.query.max-question-chars`, `services.query.async-queue-capacity`, `services.query.async-workers`, `services.query.job-ttl-seconds`, `services.query.idempotency-ttl-seconds`.
   - `services.graph.max-depth`, `services.graph.default-page-size`, `services.graph.max-page-size`, `services.graph.timeout-ms`, `services.graph.allowed-edge-types` (subset of core `EdgeType`).
   - `services.resilience.retry-max-attempts`, `retry-base-delay-ms`, `retry-max-delay-ms`, `circuit-breaker-failure-threshold`, `circuit-breaker-open-ms`, `circuit-breaker-half-open-calls`.
   - `services.metrics.enabled`.
   The synchronous deadline and downstream timeout stay in `operations` (reuse them; do not duplicate). Validate every bound (positive, ordered, upper limits where it matters: e.g. max-page-size <= retrieval.graph-limit, max-depth <= retrieval.max-path-depth).
4. All additions are additive under `config-version = 1` (precedent: the Phase 4 and Phase 5 additions); no existing key changes name, meaning, or shape. Say so in the file comments.
5. Feature tests: for each group, a test that fails without the change (defaults load; env override for `services.role` and the port; invalid role and out-of-bound values rejected with an actionable message; the secret ARN is optional and no secret value is ever read by core).
6. Change nothing else.

## Done criteria

- `sbt -batch core/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- The report gives:
  - every added key with its default, env binding, and validation, grouped, and the reconciliation with 41 + 4;
  - the typed accessor each consumer should use (storage, rag, services);
  - every changed file and the test counts;
  - `COMMANDS RUN`, listing every tool call.
