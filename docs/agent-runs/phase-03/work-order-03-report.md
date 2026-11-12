# Phase 03 — Work order 03 — domain-engineer report (accepted)

STATUS: COMPLETE. Orchestrator verification:
- **Marker:** `.claude/.last-test-run` (mtime 1794470364) is newer than the newest file under `modules/core/src` (ConfigLoaderSuite.scala, 1794470351).
- **Write scope:** `git status` shows domain-engineer writes only under `modules/core/**`.
- **Independent check:** recomputing the coauthor-edge ID with Python hashlib, using the reported length-prefixed formula, reproduces `ce:f42f23da3f6ae233c7f0d2f20bd6bbe5`.

## Test result (agent-reported tail)
- core: Passed: Total 132, Failed 0 (StableId 17, Validation 17, WireContract 50, Serialization 32, ConfigLoader 16).
- tests/contracts: Passed 3.
- markTestRun updated the marker. `sbt -batch check` EXIT=0.

## Files
modules/core/src/main/scala/scholarchain/core/:
- Enums.scala, StableHash.scala, Ids.scala, SchemaVersions.scala, Json.scala, Records.scala, Validation.scala
- config/ScholarChainConfig.scala, config/ConfigLoader.scala

modules/core/src/main/resources/:
- scholarchain-reference.conf (config-version = 1)

modules/core/src/test/:
- 6 suites
- 12 frozen wire JSON files under resources/wire/

## Schema versions
Every record is at v1:
- work-v1, author-mention-v1, researcher-v1, authorship-v1, publication-team-v1
- pair-candidate-v1, coauthor-edge-v1, researcher-metrics-v1
- venue-v1, institution-v1, topic-v1
- match-decision-v1, graph-node-v1, graph-edge-v1
- evidence-v1, evidence-bundle-v1
- query-plan-v1, answer-claim-v1, answer-response-v1, run-manifest-v1

The packaged config file is config-version 1.

## Stable ID formulas
`idHash(domain, parts...)` is the first 32 hex characters of SHA-256 over `"<n>#" + Σ "<utf8len>:<part>"`, with the domain as the first part.

- **work:** the first available of:
  - `doi:<normalized>`
  - `arxiv:<id without version>`
  - `dblp:<key>`, `openalex:W…`, or `s2:<40hex>`
- **mention:** `am:` + idHash(author-mention/v1, sourceType, sourceRecordId, position)
- **researcher:** the first available of:
  - `orcid:<iD>`, checked with Mod 11-2
  - `openalex:A…`
  - `sc:r:v1:` + idHash(researcher/v1, smallest member mention ID)
- **coauthor edge:** `ce:` + idHash(coauthor-edge/v1, a, b, windowStart, windowEnd, policyVersion), with a and b canonically ordered
- **graph edge:** `ge:` + idHash(graph-edge/v1, edgeType, from, to, policyVersion, count, sorted distinct evidence IDs); undirected types use canonical endpoint order
- **evidence:** `ev:` + idHash(evidence/v1, entityId, snapshot, documentType, ordinal, contentHash)
- **bundle:** `eb:` + idHash(evidence-bundle/v1, queryId, count, sorted evidence IDs)
- **run:** `run-` + idHash(run/v1, the RunManifest content and a caller nonce). It never uses a clock. It uses `-` instead of `:` so the ID is safe in Hadoop paths.

## Pair canonicalization
`researcherA < researcherB` by ordinal `String.compareTo` on the full namespaced ID. Unordered pairs and self-pairs are rejected. The same rule applies to undirected GraphEdge (fromId < toId), and PublicationTeam.researcherIds are sorted and distinct.

## Configuration precedence
Highest first:
1. Environment variables (`ConfigLoader.EnvBindings`)
2. The HOCON file named by `SCHOLARCHAIN_CONFIG_FILE`
3. The packaged `scholarchain-reference.conf`

The loader never reads system properties. Blank values and `CHANGE_ME` count as missing.

Required keys, with no default anywhere:
- environment, AWS Region, account ID
- the raw, curated, graph, and rag buckets
- the Neptune endpoint, the DynamoDB table prefix, the vector bucket
- the embedding, synthesis, and verification model IDs

Defaults exist only in the versioned file: thresholds (spec example values, calibration pending), graph windows (file only), bridge and community parameters, retrieval bounds, and operations bounds.

## Assumptions
- `SourceType.SCHOLARCHAIN` marks derived records.
- Every record except RunManifest carries Provenance, and `provenance.schemaVersion` must equal the record's version.
- The policy version lives in provenance.

## Risks
- With DOI precedence, distinct source records that share a DOI merge.
- The `sc:r:v1` ID changes if the smallest mention in a cluster changes.
- Spark should use explicit schemas, because JSON writes whole-number doubles without a fraction.
- Provenance is repeated in every record, which makes the JSON verbose.
- The tripwire output line needs triage by test-engineer.

## Open questions for downstream owners
The full list is in the agent report. In summary:
- hadoop-engineer: DOI collisions, and the input for the WorkRecord content hash.
- entity-resolution-engineer: the reason-code vocabulary, and threshold calibration.
- spark-engineer: the weight definition, and the bridge metric names.
- storage-engineer: Neptune direction.
- rag-engineer: the QueryPlan window default.
- service-engineer: the gaps between the REST shapes and core.
