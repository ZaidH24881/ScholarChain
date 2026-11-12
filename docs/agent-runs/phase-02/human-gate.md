# Phase 2 Human Gate

## Review
Build and skeleton reviewed by code-reviewer: review 01 REQUEST_CHANGES (1 major), review 02 APPROVE.
sbt Test/compile and sbt check pass from a clean state (3 passed, 1 AwsLive ignored); the marker updates.

## Rulings
- Spark runtime: ruling 1 was reopened. The target is now emr-spark-8.0.0 (Spark 4.0.2, Scala 2.13.16,
  Corretto 17), replacing EMR 7.14, because review 01 showed Scala 3 + shaded Scala + Spark on Scala 2.12
  breaks ordinary DataFrame calls.
- Container images target linux/arm64 (enforced by --platform); Fargate must request ARM64.
- Scala 3.3.7 and munit 1.3.3 downgrades approved (scala-library must not be newer than 2.13.16).
- Orchestrator acceptance rule and main-session stop check (work order 07) ratified; limitations 13
  and 14 accepted.
- Stop-hook probe deferred from Phase 1: PASS (refusal works; the late-refusal gap found and fixed).

## Carry-over
- REQUIRED before any Hadoop jobs: confirm whether MapReduce runs on emr-spark-8.0.0 and how the
  Hadoop job jar gets scala-library.
- EMR smoke run of a sample Spark job as early as infrastructure allows.
- Shared AwsLive tag and opt-in for live AWS tests; scripts/check.sh (infra-engineer).
- hadoop/entityResolution purity enforcement; the verifyLedger comment overstatement.
- services needs a main class (service-engineer).
- MCP servers still not connecting (uv, Docker, env vars).

## Ratification
I ratify Phase 2, including work orders 04, 07, and 09 and the text fixes.
Ratified by Zaid Haidry, 2026-11-12.
