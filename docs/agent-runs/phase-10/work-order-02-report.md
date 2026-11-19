# Phase 10, work order 02 report (build-engineer), recorded by the orchestrator

STATUS: BLOCKED-ON. BLOCKED-ON OWNER: orchestrator (full sbt check pending).

## Changes
- `project/Versions.scala`: new entry `val cask = "0.11.3"` (cask_3 released 2025-10-18, Maven Central listing), with a dated provenance comment.
- `build.sbt`: `awsSdkSecretsManager` (`secretsmanager` at `Versions.awsSdk`, with `awsSdkHttpExclusions`); `cask` (`com.lihaoyi %% cask`); `services` dependencies `slf4j, logback, cask, awsSdkSecretsManager`; `Compile / mainClass` and `assembly / mainClass` = `scholarchain.services.Main`. No other project changed.
- `docker/services/Dockerfile`: `EXPOSE 8080`, comments on `SCHOLARCHAIN_SERVICE_ROLE` and the main class; `ENTRYPOINT` unchanged; no `HEALTHCHECK` (curl not guaranteed; ECS/ALB probe `/healthz` and `/readyz`).

## Resolution evidence
- scala3-library requested 3.3.4, resolved 3.3.7 (ledger). scala-library resolved 2.13.16 (ceiling 2.13.16).
- uPickle requested 4.0.2, resolved 4.4.3 (same major; `versionScheme semver-spec`). Release notes not read.
- Undertow `undertow-core` 2.3.18.Final with xnio 3.8.16.Final, jboss-threads 3.5.0.Final, jboss-logging 3.4.3.Final; Java-WebSocket 1.5.3; cask-util, sourcecode 0.4.2, pprint 0.9.0, fansi 0.5.0, geny 1.1.1, castor 0.3.0.
- Evictions (warnings): slf4j-api 2.0.20 over 1.7.x; jboss-logging and jboss-threads as Undertow declares; sourcecode 0.4.2 over 0.3.0/0.4.0 as cask-util declares.
- No netty-nio-client, apache-client, apache5-client or httpclient on the services classpath.

## Validation (one combined run after the last change)
`services/update`, `services/compile` (no sources yet), `verifyLedger` ("54 dependency declarations pinned; ledger mirrors consistent"; "resolved scala-library 2.13.16 (ceiling 2.13.16)"), `scalafmtSbtCheck`: all success.

## Risks
- uPickle 4.0.2 → 4.4.3 checked by version scheme only.
- Assembly merge for Undertow/xnio/jboss jars not yet exercised (no services sources).
- Undertow 2.3.18.Final and Java-WebSocket 1.5.3 have had no vulnerability review.

## Commands
20 tool calls, including one Maven Central directory lookup (`curl -s https://repo1.maven.org/maven2/com/lihaoyi/cask_3/`). No refusals.
