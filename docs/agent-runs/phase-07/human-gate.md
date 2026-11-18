# Phase 7 Human Gate

## Review
Storage ports, adapters, loaders, and contract tests (work orders 01–05). Code review round 1: REQUEST_CHANGES
(M1: a load with rejected lines recorded as complete; M2: Neptune reloads could keep stale property values).
Both fixed; narrow re-review APPROVE. Last full sbt check: 1,190 passed, 0 failed, 249 s.

## What was built
- Phase 6 carry-overs fixed: scalar DynamoDB keys and vector metadata (JSON Lines exports, load-manifest-v3);
  loaders decide "changed" by logical hash only; write-once S3 objects close the concurrent-write gap.
- S3: versioned prefixes, run manifests, content hashes and source references on objects.
- DynamoDB: RunLedger, EntityLinkCache, QuerySession, EvidenceBundle, ArtifactRegistry, plus eight Spark lookup
  tables; explicit keys, conditional writes, TTL only on QuerySession and EntityLinkCache.
- Neptune: golden-header checks, coauthor-edge endpoint and evidence validation before load, six read-only
  parameterized openCypher queries with injection and no-write tests.
- S3 Vectors: the five required indexes; compact metadata capped at 2 KB with long text in S3; batches of at
  most 500; retries; duplicate keys rejected.
- IAM action list per role for infra-engineer; read-only Neptune access for the runtime role.
- OpenSearch not implemented (optional; documented; enabling it fails at startup).

## Rulings
- No AWS account yet: all tests in sbt check use in-memory fakes and golden files; live AWS tests are tagged and
  run only through storageAwsLive, deferred to Phases 14–15.
- Service limits fetched from current AWS documentation by the orchestrator (service-limits.md, with URLs).
- Researcher and Work records are not loaded into DynamoDB; they live in Neptune and S3.
- The 41 missing core config keys are deferred to the services phase (domain-engineer).
- This Mac has 8 GB RAM: no parallel test groups or JVMs.

## Process
Three refusals, none retried. The stop hook started five full checks; the orchestrator waited for each.

## Carry-over
- Before Phase 9: stale rows and vectors from earlier runs are never deleted and cannot be distinguished at
  query time.
- 41 core config keys (services phase); storageAwsLive passes vacuously without the live profile;
  AFFILIATED_WITH, RESOLVES_TO, DERIVED_FROM, SUPPORTED_BY not exported by Spark; limited vector filters;
  PutVectors overwrite behavior to confirm in a live run.

## Ratification
I ratify Phase 7.
Ratified by Zaid Haidry, 2026-11-18.
