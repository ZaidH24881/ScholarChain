# Phase 9, work order 02 report (storage-engineer), transcribed by the orchestrator

STATUS: BLOCKED-ON
BLOCKED-ON OWNER: orchestrator (full sbt check pending); spark-engineer for gap G2 (researcher ranking)

## Result
- **Stand-in.** The public stand-in `scholarchain.storage.local.LocalRuntime.open(sparkRunRoot, vectorStoreDir, auditDir, settings, clock, sleeper)` loads the real Spark run through the real `NeptuneBulkLoader` (an in-memory `LocalNeptuneGraph`) and the real `DynamoDbManifestLoader`. It sets the `neptune` and `dynamodb` pointers, and reads the Phase 8 vector store **read-only**: the marker is checked and writes are refused. Audit writes go to `auditDir`. A reflection test checks that no public method returns a fake or SDK type.
- **Surface.** `graph: GraphReader`, `analytics: AnalyticsReads`, `collaboration: CollaborationReads`, `vectorSearch: VectorSearch`, `semanticContext: SemanticContextStore`, `pointers`, `querySessions`, `evidenceBundles`, `auditObjects`, `auditWriteOnce`, and `report`.
- **`bounded-path` fixed.** It returns only simple paths, shortest first, up to `limit`, with per-hop weight, joint count, and first and last year (`GraphHop`). There is a new `shortestPaths(a, b, w, depth, limit)`.
- **New reads.** `AnalyticsReads` gives metrics, metrics across windows, compareWindows, membership, bridge, component, community, coauthorEdge(s), pathResult, and pathHops. `CollaborationReads` gives shortestPaths, directCoauthors (with `representativeWorkIds`), crossCommunityLinks, neighbourCommunities, and componentOf. The query timeout (`neptune.query-timeout-ms`) is enforced.
- **Text and in-memory semantics.** Golden equivalence tests cover each template. They can differ only in tie order (equal-length paths; the 2-row pair case).
- **Fixture fix.** The work order 01 fixture now uses `answer-response-v2`.

## Real Phase 8 run (gated probe, one open)
- Graph: Researcher 15,510, Work 5,421, COAUTHORED_WITH 82,282, AUTHORED 20,378.
- Tables: coauthor-edges 82,282; researcher-metrics, researcher-bridges, and community-membership 29,880 each; communities 6,541; components 5,537; path-results 84; path-hops 77.
- Vectors: 500, 100, 5,419, 8, and 12. Every pointer names `run-038f46c4fec96549c8eff2ff2e90d2d7`.
- **Load 25.5 s. Heap after GC: 90 → 816 MB of a 1,024 MB sbt heap.** A real-data run needs `-Xmx2g`.

## Gaps (spark-engineer)
- **G1** (not blocking per storage, but required by the prompt): no source identifiers beyond the namespaced ID, no affiliations, and no ER decision or confidence in any export.
- **G2, blocking.** No ranking read exists: the port has no Scan, and Neptune researcher nodes carry only `name`, `normalizedName`, and `mentionCount` (checked by the orchestrator in the researcher CSV header). It blocks `RANK_RESEARCHERS` and bridge ranking.
- **G3:** no neighbours or members keyed by `communityId`.
- **G4:** `temporal/` outputs are not exported. `compareWindows` serves the temporal comparison from two metric rows.

## Proposed core configuration keys
`retrieval.max-path-results`, `retrieval.analytics-max-query-pages`, `retrieval.max-windows-per-researcher`, `retrieval.max-lookups-per-call`.

## Files
- Created:
  - `storage/local/LocalGraph.scala`
  - `storage/local/LocalRuntime.scala`
  - `storage/RuntimeReads.scala`
  - test suites `LocalGraphSuite`, `RuntimeReadsSuite`, `LocalRuntimeSuite`, `LocalRuntimeProbeSuite` (gated)
- Modified:
  - `OpenCypher.scala`
  - `fake/InMemoryGraphVectors.scala` (it now delegates to `LocalNeptuneGraph`)
  - `test/resources/opencypher/bounded-path.cypher`
  - `test/.../Fixtures.scala`

## Tests
- `sbt -batch storage/test`: 166 total, 165 passed, 1 skipped (gated probe), 0 failed, 7 s.
- `scalafmtCheckAll`: success after `sbt fmt`.

## Refusals and departures
- **Refusal:** a shell `rg` whose pattern held `|` and `(` was refused (`Blocked: Executing 'modules/storage/src/main/scala/scholarchain/storage/s3objects.scala' is denied: it is not an approved script location.`). It was not retried; the agent read the file with Read.
- **Departures:**
  - the probe used `-D` on the sbt command line;
  - `sbt fmt` reformatted 4 storage files from the shell.

## Assumptions to verify in Phase 14
- Neptune supports the list-comprehension simple-path predicate in `bounded-path`.
- A Neptune timeout is reported as `TimeLimitExceededException` with status 500.

## Commands run
About 100 tool calls, listed in full in the agent's report.
