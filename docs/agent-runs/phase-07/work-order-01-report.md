# Phase 7, work order 01 report (build-engineer), relayed verbatim in substance by the orchestrator

STATUS: BLOCKED-ON (orchestrator: full sbt check pending)

## Changes
- `project/Versions.scala`: new ledger entry `awsSdk = "2.57.8"`.
- `build.sbt`:
  - dependency group `awsSdk`: `software.amazon.awssdk` `s3`, `dynamodb`, `s3vectors`, `neptunedata`, `url-connection-client` at `Versions.awsSdk`, each with `excludeAll(awsSdkHttpExclusions)` (removes `netty-nio-client`, `apache-client`, `apache5-client`);
  - `storage`: `libraryDependencies ++= slf4j +: awsSdk` (compile scope);
  - new configuration `AwsLiveTests` (extends Test) on `storage`, with `--include-tags=AwsLive` and no exclude argument; alias `storageAwsLive` = `storage/AwsLiveTests/test`; `sbt "storage/AwsLiveTests/testOnly <suite>"` for one suite.

## Validation (agent-observed success)
- `storage/update`, `storage/Test/compile`, `verifyLedger` ("51 dependency declarations pinned; ledger mirrors consistent"; scala-library 2.13.16 at ceiling 2.13.16), `scalafmtSbtCheck`: success.
- `storage/Test/testOptions` = `--exclude-tags=AwsLive`; `storage/AwsLiveTests/testOptions` = `--include-tags=AwsLive`; all aggregated `Test/testOptions` still exclude AwsLive; `markTestRun` aggregates only `Test / test`.
- `storageAwsLive` ran and found no tests (storage has no sources yet).
- Storage tests stay unforked; `fork` is false in both configurations.

## Dependency notes
- Explicit versions, no BOM, so `verifyLedger` sees every revision.
- One HTTP client: url-connection-client (HTTP/1.1 only; fits Neptune N4). There is no async client, so storage must build every client with `UrlConnectionHttpClient` and must not use async clients.
- Warnings: slf4j-api 2.0.20 selected over 1.7.36 (harmless); scala3-library 3.3.7 over 3.3.1 (pre-existing).
- New in the services classpath through storage: the SDK core and service jars, url-connection-client, the SDK's shaded `third-party-jackson-core`, reactive-streams 1.0.4, `crt-core` (SPI only). `core` is unchanged.

## Risks
1. No async clients are available.
2. The AwsLive path has never selected a real test.
3. The SDK adds about 30 jars to the services assembly; merge behavior of `META-INF/services` and `codegen-resources` was not checked (`services/assembly` was not run).

## Commands run
21 tool calls, listed in order in the agent's report (reads; 5 edits; sbt `storage/update`, classpath and option `show`s, `storage/evicted`, `storage/Test/compile`, `verifyLedger`, `scalafmtSbtCheck`, `storageAwsLive`; `find modules/storage -name "*.scala"`).

## Orchestrator note
The full `sbt check` is deferred until after work order 03: work order 02 tightens the manifest contract and is expected to break `sparkAnalytics` until Spark is updated. Risk 3 is noted for the code review.
