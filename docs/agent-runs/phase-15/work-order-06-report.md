# Work order 06 report: domain-engineer (saved by the orchestrator; command list summarized, findings in substance)

STATUS: BLOCKED-ON (owner: orchestrator; only the full `sbt check` is pending)

Files modified (modules/core/src): main config/{ServingConfig,RuntimeConfig,RuntimeConfigValidation,ConfigLoader}.scala; main/resources/scholarchain-reference.conf; test config/{ServingConfigSuite,RuntimeConfigSuite}.scala.

## Accessors (package scholarchain.core.config)
- `ConfigLoader.loadServing(env)` -> `ServingConfig.requestRecords: RequestRecords` (`Memory`, `DynamoDb`; key services.runtime.request-records, env SCHOLARCHAIN_REQUEST_RECORDS, default memory).
- `ServingConfig.semanticQueryVectors: SemanticQueryVectors` (`Disabled`, `StoredDocument`; env SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS, default disabled).
- `ServingConfig.backend: ServingBackend` unchanged.
- `ConfigLoader.loadRuntime(env)` -> `ScholarChainRuntimeConfig.dynamoDb.indexPrefix: String` (key dynamodb.index-prefix, env SCHOLARCHAIN_DYNAMODB_INDEX_PREFIX, default ""; pattern [A-Za-z0-9_.-]*). It is on DynamoDbRuntimeConfig, not core.dynamoDb.
- Unknown enum values are typed errors; a blank env value counts as unset.

## Loader keys
- `neptune.loader.iam-role-arn` was already bound (SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN): `neptuneLoader.iamRoleArn: Option[String]`.
- Added env bindings only: SCHOLARCHAIN_NEPTUNE_LOADER_POLL_INTERVAL_MS (`neptuneLoader.statusPollIntervalMs: Long`, default 0) and SCHOLARCHAIN_NEPTUNE_LOADER_MAX_STATUS_POLLS (`neptuneLoader.maxStatusPolls: Int`, default 5). The defaults suit the stand-in; a real load must set both (suggested 5000 and 360). The interval has no upper bound.
- All other loader and s3-vectors keys exist (file defaults or env bindings), unchanged.

## Results
Core config suites 160 passed, 0 failed (7 new tests, 4 updated); core/scalafmtCheckAll success. Other core suites and other modules not compiled. New tests were not run against the old code. RuntimeKeys count 76 -> 77. No schema version or stable ID change.

## Risks
Local runs use rag index-prefix "local-"; WO 07/09 must use dynamoDb.indexPrefix for AWS.

## Refusal and deviation
One refusal (refusals.md row 3), followed by the designated `Read`. Compound read-only Bash calls deviated from the common rules.
