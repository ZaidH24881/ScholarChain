# Phase 10, work order 01 report (domain-engineer), recorded by the orchestrator

STATUS: BLOCKED-ON. BLOCKED-ON OWNER: orchestrator (full sbt check pending).

## Summary
- Added to core: the 41 Phase 7 keys (22 from WO 04, 19 from WO 05), the 4 Phase 9 retrieval keys, a 26-key `services` section, and 3 extras listed in storage's own stopgap lists (`models.embedding-provider`, `s3-vectors.max-metadata-list-values`, `retrieval.max-rank-results`). Total `RuntimeKeys` = 74, all additive under `config-version = 1`.
- Design: no existing record changed shape (storage tests construct `ScholarChainConfig` and `RetrievalConfig` positionally). New entry point `ConfigLoader.loadRuntime(env)` returns `ScholarChainRuntimeConfig(core, storage, dynamoDb, neptuneLoader, s3Vectors, embedding, reads, services)`; `core` equals what `load` returns. `ConfigLoader.load` is unchanged and reads none of the new keys.
- Services keys (defaults): `services.role` all (env `SCHOLARCHAIN_SERVICE_ROLE`; query|jobs|evidence|graph|explain|all), `http.bind-host` 0.0.0.0, `http.port` 8080 (`SCHOLARCHAIN_HTTP_PORT`), `http.max-body-bytes` 65536, `http.worker-threads` 16; `auth.header-name` X-Api-Key, `auth.api-key-env` SCHOLARCHAIN_API_KEY (name only), `auth.api-key-secret-arn` OPTIONAL (`SCHOLARCHAIN_API_KEY_SECRET_ARN`, never echoed), `auth.secret-cache-ttl-ms` 300000; `query.max-question-chars` 1000, `async-queue-capacity` 100, `async-workers` 2, `job-ttl-seconds` 3600, `idempotency-ttl-seconds` 86400; `graph.max-depth` 4, `default-page-size` 20, `max-page-size` 100, `timeout-ms` 5000, `allowed-edge-types` [COAUTHORED_WITH, AUTHORED]; `resilience.retry-max-attempts` 3, `retry-base-delay-ms` 100, `retry-max-delay-ms` 2000, `circuit-breaker-failure-threshold` 5, `circuit-breaker-open-ms` 30000, `circuit-breaker-half-open-calls` 1; `metrics.enabled` true (`SCHOLARCHAIN_METRICS_ENABLED`). Deadlines reuse `operations.synchronous-deadline-ms` and `operations.downstream-timeout-ms`.
- Typed accessors for services: `rc.services.{role: ServiceRole, http, auth, query, graph, resilience, metrics}`, deadlines from `rc.core.operations`.

## Files
- Created: `modules/core/src/main/scala/scholarchain/core/config/RuntimeConfig.scala`, `RuntimeConfigValidation.scala`, `modules/core/src/test/scala/scholarchain/core/config/RuntimeConfigSuite.scala` (24 tests).
- Modified: `modules/core/src/main/resources/scholarchain-reference.conf`, `modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala` (17 env bindings, `RuntimeRequiredKeys`, `RuntimeKeys`, `loadRuntime`, `prefixStr`, four patterns made package-private).

## Tests
- `sbt -batch core/test`: 591 total, 591 passed, 0 failed (567 + 24).
- `sbt -batch scalafmtCheckAll`: success after `sbt -batch fmt`.

## Refusal (not retried)
Command: `rg -n` with an alternation regex over modules and tests. Verbatim: "ScholarChain policy BLOCKED this action. Blocked: Executing 'modules' is denied: it is not an approved script location." The agent states the pattern broke the work order's `rg -F` rule. Policy owners: factory-engineer and the human.

## Risks recorded by the agent
1. Neptune loader poll values (0 ms, 5 polls) are stand-in values; a real load must set them by file.
2. `neptune.loader.iam-role-arn` is optional in core but storage's loader needs it.
3. `dynamodb.query-session-ttl-seconds` 3600 (rag local-runtime) vs 86400 in storage tests.
4. `s3-vectors.dimension` 1024 must match the embedding model.
5. Not added (outside scope): storage `EmbeddingExtraKeys`, rag `RagConfig.ProposedCoreKeys`.
6. `sbt fmt` reformatted 4 core files from the shell (known limitation 2).
7. Storage stopgaps (`StorageExtraKeys`, `GraphVectorExtraKeys`) remain; removal belongs to storage-engineer.

The agent's full report, including its 67-entry COMMANDS RUN list, is in the session record.
