# Phase 11, work order 03 report (code-reviewer: spark, storage; storage carry-overs). Archived verbatim by the orchestrator, 2026-11-20. COMMANDS RUN is summarized.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 11, WO 03. Adversarial read-only review of modules/spark/** and modules/storage/**, plus the Phase 10 storage-engineer carry-overs (phase-close-report.md section 9).
VERDICT: REQUEST_CHANGES

FILES REVIEWED:
- Instructions: docs/agent-runs/phase-11/work-order-02-code-reviewer-template.md, prompt.md, standing-instructions.md, common-rules.md, docs/spec/aws-account-setup.md, docs/agent-runs/phase-10/phase-close-report.md (sections 7-9)
- Storage main, read in full: StorageSettings.scala, GraphVectorSettings.scala, aws/AwsAdapters.scala, Retry.scala, StorageError.scala, S3Objects.scala, RuntimeTables.scala, ActiveRun.scala, DynamoDbLoader.scala, OpenCypher.scala, Neighbourhood.scala, VectorLoader.scala (lines 86-585)
- Storage main, read in part: NeptuneLoad.scala (640-1120), RuntimeReads.scala (100-500), Items.scala (150-225), aws/GraphVectorAdapters.scala (185-235)
- Storage main, searched only: EmbeddingWork.scala (budget and call bounds), ExportFiles.scala
- Spark main, read in full: SparkGraphJob.scala, ExportJob.scala, CoauthorGraph.scala, ConnectedComponents.scala, Coreness.scala, FrontierBfs.scala
- Spark main, read in part: GraphMeasures.scala (480-620), RunSpec.scala (230-475)
- Tests and resources, searched: storage tests for region literals; AwsLiveSuite.scala (1-70); spark test resources local-slice-spec*.json
- Followed outside my area to check findings: services/Composition.scala, rag runtime/Reads.scala (180-211), rag runtime/RuntimeConfig.scala (195-240), rag scholarchain-rag.conf (240-270), core scholarchain-reference.conf and ConfigLoader (searched), hadoop TeamExpansion and DownstreamJobs (part), project/Versions.scala (searched)

Not covered (read only in part or not at all): Spark CanonicalBuilder, ClusterResolution, CollaborationMetrics, ComponentAnalysis, CommunityDetection, BridgeMeasures, PathAnalysis, TemporalAnalysis/TemporalJob, SemanticSummaries, Export.scala, ExportWriter, LogicalHash, ContractRows, Inputs, RunResolution. Storage AnalyticsItems, S3Vectors.scala (filter compiler), VectorUnits, Embedding, EmbeddingWork (beyond the bounds), IdentityEvidence, Ranking, OpenSearch, local/*, fake/*. Most of modules/*/src/test was not reviewed, apart from the region sweep.

FINDINGS:
- ID: B03-1 | ITEM: 1 (also 7, 12) | SEVERITY: major
  FILE AND LINE: modules/spark/src/main/scala/scholarchain/spark/SparkGraphJob.scala:86-96, 491-495, 696-728, 796; modules/spark/src/main/scala/scholarchain/spark/ExportJob.scala:296-312; modules/spark/src/main/scala/scholarchain/spark/GraphMeasures.scala:572-576; the loaders' load() entry points in modules/storage/src/main/scala/scholarchain/storage/DynamoDbLoader.scala:117, NeptuneLoad.scala:858, VectorLoader.scala:158
  FAILURE INPUT: A Spark run where componentMaxIterations or corenessMaxIterations is reached (for example a long chain component: peeling takes about n/2 rounds), or where RESEARCHER_ID_COLLISION or AUTHORED_DANGLING_* is non-zero. Invariant failures only go into _run-summary.json through Summary.fail. Job 11 then writes valid load manifests anyway, and it writes them before _run-summary.json, so a run that crashes after export still leaves manifests that can be loaded. No storage loader reads the run summary: the only match for invariantFailure in main code is SparkGraphJob.scala:93-94.
  EXPECTED IMPACT: Component IDs that are not minimal labels, null coreness, or colliding researcher IDs can be loaded into DynamoDB and Neptune and served as deterministic graph facts. The pointers advance because every load counts as "clean".
  OWNING AGENT: spark-engineer (do not write manifests, or mark them unloadable, when invariantFailureCount > 0; write the summary before the manifests); storage-engineer (loaders refuse a run without a clean summary)
  VERIFIED BY: Read of SparkGraphJob.scala in full, ExportJob.scala in full, GraphMeasures.scala:480-620; Grep for invariantFailure across modules

- ID: B03-2 | ITEM: 1 (also 7, 8) | SEVERITY: major
  FILE AND LINE: modules/storage/src/main/scala/scholarchain/storage/ActiveRun.scala:13-29 (separate pointers per target); RuntimeReads.scala:341-356, 364-412, 415-435 (CollaborationReads joins GraphReader, scoped to the neptune pointer, with AnalyticsReads, scoped to the dynamodb pointer); RuntimeReads.scala:251-261 (each coauthorEdge GetItem resolves the pointer again)
  FAILURE INPUT: The Neptune load of run R2 succeeds and advances the neptune pointer, while the DynamoDB load of R2 fails or has rejects, so the dynamodb pointer stays at R1. CoauthorEdge IDs come from the pair, the window, and the record policy version, so they are the same across runs. Neighbourhoods.evidenced and shortestPaths check only endpoints and window, so both pass. Nothing compares the two pointers: the only use of RunTarget in rag or services is graphRunId, for readiness.
  EXPECTED IMPACT: One answer can combine jointPublicationCount and weight from R2 (Neptune) with representativeWorkIds and provenance from R1 (DynamoDB). The evidence chain is then wrong, and nothing reports it. The pointer can also move between the per-edge GetItems of one call.
  OWNING AGENT: storage-engineer
  VERIFIED BY: Read of ActiveRun.scala and RuntimeReads.scala:100-500; Grep for RunTarget in rag and services main

- ID: B03-3 | ITEM: 7 (also 1) | SEVERITY: major
  FILE AND LINE: modules/storage/src/main/scala/scholarchain/storage/DynamoDbLoader.scala:101-104, 319-351; NeptuneLoad.scala:824-826; VectorLoader.scala:265-269 and 386-405 (rejects at PutVectors time come after other vectors of the batch were already overwritten); AnalyticsReader.get and paged at DynamoDbLoader.scala:443-523
  FAILURE INPUT: A DynamoDB load of R2 fails partway through pass 2 or pass 3, for example on a throttling storm that exhausts the retries. Items are rewritten in place with loadRunId R2, while the active pointer still names R1.
  EXPECTED IMPACT: Reads under R1 silently filter out the rewritten rows. AnalyticsReader.get returns None ("no metrics for this researcher"), and rankings and queries return short results with no error. The state lasts until a rerun completes. This is documented, but it gives incorrect deterministic facts with no signal to the caller; the reads should fail closed while a load is in flight or after a failed one.
  OWNING AGENT: storage-engineer
  VERIFIED BY: Read of DynamoDbLoader.scala in full, NeptuneLoad.scala:791-830, VectorLoader.scala:86-410

- ID: B03-4 | ITEM: 9 (stated requirement) | SEVERITY: major (carry-over C1, STILL PRESENT)
  FILE AND LINE: modules/storage/src/main/scala/scholarchain/storage/RuntimeTables.scala:15-39 (only RunLedger, EntityLinkCache, QuerySession, EvidenceBundle, ArtifactRegistry); modules/services/src/main/scala/scholarchain/services/Composition.scala:41-50 (Stores.inMemory is the only Stores factory)
  FAILURE INPUT: Running the query, jobs, or evidence service as a separate ECS service (role other than `all`).
  EXPECTED IMPACT: Jobs, idempotency keys, and query records live in the memory of one process. Separate roles cannot share them (404s), and a restart loses replay protection. Storage has no DynamoDB adapter for jobs, idempotency, or query records. EvidenceBundles exists but is not wired into services.
  OWNING AGENT: storage-engineer (adapters), then service-engineer (wiring)
  VERIFIED BY: Read of RuntimeTables.scala and Composition.scala; Grep for idempotency, job, and query record terms in storage main

- ID: B03-5 | ITEM: 2 (R3 region rule) | SEVERITY: minor
  FILE AND LINE: modules/storage/src/test/resources/neptune/loader-request-coauthored-with.json:5; modules/storage/src/test/scala/scholarchain/storage/LocalGraphSuite.scala:92; LocalRuntimeProbeSuite.scala:25, 43; LocalRuntimeSuite.scala:167, 182; NeptuneSuite.scala:281; SettingsAndFilesSuite.scala:35, 60 (all "us-east-1"). Cross-area: modules/rag/src/main/resources/scholarchain-rag.conf:252 (`local-runtime.aws-region = "us-east-1"`, packaged main config that flows into storage AwsClientSettings and NeptuneSettings through rag runtime/RuntimeConfig.scala:208, 224)
  FAILURE INPUT: The home region is us-east-2, and other regions are denied by the account's SCP.
  EXPECTED IMPACT: The test fixtures assert a region the account cannot use. The rag packaged default would point any non-stand-in use at a denied region.
  OWNING AGENT: storage-engineer (tests and fixture); rag-engineer (scholarchain-rag.conf:252)
  VERIFIED BY: Grep for region literals in modules/{spark,storage}; Read of scholarchain-rag.conf:240-270 and RuntimeConfig.scala:195-240. No region literal and no IAM-user or access-key assumption was found in spark or storage main code (AwsClients takes the region from core aws.region, which has no packaged default).

- ID: B03-6 | ITEM: 2 / 11 | SEVERITY: minor (carry-over C3, STILL PRESENT)
  FILE AND LINE: modules/storage/src/main/scala/scholarchain/storage/StorageSettings.scala:87-182 (StorageExtraKeys, MissingCoreKeys, from); GraphVectorSettings.scala:132-244 (GraphVectorExtraKeys, MissingCoreKeys, neptune(), s3Vectors())
  FAILURE INPUT: Core now has these keys (scholarchain-reference.conf:49-50, 101; ConfigLoader.scala:111-164, 867-900; RuntimeConfig.scala:49-56), yet the stopgaps remain. StorageSettings.from and GraphVectorSettings.neptune/s3Vectors have no main caller. rag builds StorageSettings and NeptuneSettings from its own local-runtime block instead (rag Reads.scala:206, RuntimeConfig.scala:204).
  EXPECTED IMPACT: Dead code, and "missing core keys" docs that are no longer true. There are two configuration sources for the same storage limits, which can drift: core dynamodb.batch-write-size versus rag local-runtime.dynamodb.batch-write-size.
  OWNING AGENT: storage-engineer
  VERIFIED BY: Read of both files; Grep for the constructors and the from/neptune/s3Vectors callers in */src/main

- ID: B03-7 | ITEM: 10 (also 8) | SEVERITY: minor (carry-over C2, NOT VERIFIABLE)
  FILE AND LINE: modules/storage/src/main/scala/scholarchain/storage/OpenCypher.scala:328-358 (UNION ALL with ORDER BY/LIMIT in each branch, `'X' IN $edgeTypes` against a list parameter); local stand-in semantics at modules/storage/src/main/scala/scholarchain/storage/local/LocalGraph.scala:51-53, 316
  FAILURE INPUT: Live Neptune applies LIMIT or ORDER BY to the whole union, or rejects a list parameter used with IN.
  EXPECTED IMPACT: The local stand-in implements the assumed semantics, so every non-live test passes whatever Neptune does. If the limit applied to the whole union, works would be crowded out. GraphReader.neighbourhoodHop (OpenCypher.scala:530) catches only "more than limit" rows, so the walk could report truncated=false on a cut result. This cannot be verified without live AWS (R1); deferred to Phase 14/15 (profile scholarchain).
  OWNING AGENT: storage-engineer
  VERIFIED BY: Read of OpenCypher.scala in full and Neighbourhood.scala in full; Grep in LocalGraph.scala

- ID: B03-8 | ITEM: 2 | SEVERITY: minor
  FILE AND LINE: modules/spark/src/main/scala/scholarchain/spark/RunSpec.scala:392-397, 446-449 (only window names are checked for uniqueness); CoauthorGraph.scala:205-213 (edgeId comes from the bounds, not the name)
  FAILURE INPUT: A configured window with the same bounds as another window, or as a yearly snapshot (for example `w2023: [2023, 2023]` together with yearly snapshots 2022-2024).
  EXPECTED IMPACT: Duplicate CoauthorEdge IDs and window keys. The Spark export duplicate check includes windowName, so it misses them. The DynamoDB load then rejects with DuplicateKey and can never become active. Neptune behaviour with duplicate ~id was not verified.
  OWNING AGENT: spark-engineer
  VERIFIED BY: Read of RunSpec.scala:230-475 and CoauthorGraph.scala

- ID: B03-9 | ITEM: 9 | SEVERITY: minor
  FILE AND LINE: modules/storage/src/main/scala/scholarchain/storage/aws/AwsAdapters.scala:102-107 (every IOException, and any class name containing "Timeout", counts as Timeout, which is retryable); GraphVectorAdapters.scala:203-207 (client-side apiCallTimeout only); StorageError.scala:222-232 (states "the runtime bound stays one query timeout")
  FAILURE INPUT: A depth-10 bounded-path query that exceeds the client apiCallTimeout.
  EXPECTED IMPACT: An ApiCallTimeoutException is an SdkClientException, so it is classified Timeout and retried up to maxAttempts. Each server-side query may keep running. That contradicts the documented single-timeout bound; the cost is still bounded by the retrier deadline.
  OWNING AGENT: storage-engineer
  VERIFIED BY: Read of AwsAdapters.scala, StorageError.scala, GraphVectorAdapters.scala:185-235

- ID: B03-10 | ITEM: 8 | SEVERITY: minor
  FILE AND LINE: modules/storage/src/main/scala/scholarchain/storage/RuntimeReads.scala:415-435 (directCoauthors does not check that the evidence agrees on endpoints and window, unlike lines 241-249 and 396-405); 450-461 (crossCommunityLinks silently drops coauthors without a membership and treats every coauthor as cross when `own` is None)
  FAILURE INPUT: A coauthor-edge record whose endpoints disagree with the Neptune link; a coauthor with no membership row in the active run.
  EXPECTED IMPACT: Evidence that is not validated gets attached, and cross-community views are wrong without any signal.
  OWNING AGENT: storage-engineer
  VERIFIED BY: Read of RuntimeReads.scala:300-500

- ID: B03-11 | ITEM: 1 | SEVERITY: minor
  FILE AND LINE: modules/storage/src/main/scala/scholarchain/storage/RuntimeTables.scala:652 (`stored("planHash")` is Map.apply); RuntimeTables.scala:384-388 (recordProgress)
  FAILURE INPUT: A QuerySession item without planHash makes Map.apply throw NoSuchElementException, which breaks the "never throws" contract. Separately, recordProgress gets an ambiguous timeout after a put that succeeded, and the retry then sees ConditionFailed.
  EXPECTED IMPACT: An uncaught exception in the first case. In the second, a false Conflict "the run changed during the update" for a write that succeeded.
  OWNING AGENT: storage-engineer
  VERIFIED BY: Read of RuntimeTables.scala in full and Retry.scala

- ID: B03-12 | ITEM: 12 | SEVERITY: minor
  FILE AND LINE: modules/spark/src/main/scala/scholarchain/spark/SparkGraphJob.scala:137-141 (checkpoints are never cleaned; known carry-over m9); NeptuneLoad.scala:918-970 (staged CSV copies under the graph area for every run, never removed)
  FAILURE INPUT: Repeated runs or loads.
  EXPECTED IMPACT: S3 storage grows without a bound against the $24/month cap. No cleanup inventory is produced for scripts/cleanup.sh.
  OWNING AGENT: spark-engineer (checkpoints); storage-engineer (staging); infra-engineer (cleanup inventory)
  VERIFIED BY: Read of SparkGraphJob.scala:122-141 and NeptuneLoad.scala:791-970

Carry-over status (phase-close-report.md section 9, storage-engineer):
- C1, DynamoDB adapters for jobs, idempotency, query records, and evidence lookup: STILL PRESENT, major. See B03-4.
- C2, Neptune verification of bounded-neighbourhood (UNION ALL with per-branch ORDER BY/LIMIT, list IN): NOT VERIFIABLE without live AWS, minor. See B03-7. Deferred, profile scholarchain, Phase 14/15.
- C3, removal of the StorageExtraKeys/GraphVectorExtraKeys stopgaps: STILL PRESENT, minor. See B03-6.

Other areas checked, no finding:
- Item 3 (ownership): nothing out of place in my area.
- Item 4 (security): Cypher queries use constant text with parameters, and the variable-length bound comes from a validated integer. DynamoDB conditions use placeholders only. No secrets, and no IAM-user or access-key assumption in spark or storage.
- Item 5 (Spark): writes use SaveMode.ErrorIfExists, an existing run directory refuses the run, driver collects are bounded, and loop lineage is checkpointed. The ConnectedComponents, Coreness, and FrontierBfs algorithms are correct as written.
- Item 7: S3 write-once (If-None-Match), conditional writes in the ledger, registry, and pointers, and ambiguous-retry handling for those all look sound.
- Item 12: embedding work is bounded by call limit, token budget, and per-text and per-batch caps.

TEST EVIDENCE CONSIDERED: I ran no tests (reviewer). The only evidence is the template's statement that Phase 10 check-04 passed: exit 0, 1,480 tests, 0 failed, 1 skipped, 304 s (docs/agent-runs/phase-10/check-04-evidence.txt; I did not read that file), with no source change since. No test output was pasted into this work order, and the test-engineer's parallel adversarial tests were not reviewed.

FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: 75 read-only Read, Grep and Glob calls, all listed by the reviewer. Summary by the orchestrator: the work order and Phase 10 records; the files named under FILES REVIEWED; Grep for regions, credentials, stopgap keys, invariantFailure, run summary, RunTarget, overwrite, SaveMode, budget, and conditions.

ASSUMPTIONS:
- Severity follows the template. B03-1 to B03-3 are major rather than critical: no storage loader entry point or pipeline runs yet (no main in storage), so wrong facts reaching users is a ready path, not an observed event.
- C1 counts as major because it fails the stated requirement that each service scales independently, even though Phase 10 accepted it as a carry-over.
- AWS SDK 2.57.8 is assumed to resolve `aws login` profiles through ProfileCredentialsProvider in the AwsLive suites. Not verified; deferred to Phase 14/15.

RISKS:
- Large parts of Spark jobs 1, 3, 6, 7, 9, 10, and 11 (Export.scala), and of storage S3Vectors filtering and the local stand-ins, were not reviewed line by line; a re-review should cover them.
- Neptune semantics (C2, B03-7, duplicate ~id under B03-8) and PutVectors overwrite behaviour (S7) can only be confirmed with live AWS.

MANUAL ACTION REQUIRED: Human ruling on whether B03-1 to B03-3 need a contract change (a run-summary gate in LoadManifest, cross-target run consistency). Under R9 that is an escalation trigger.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: owner repair (spark-engineer B03-1, B03-8, B03-12; storage-engineer B03-1 to B03-7 and B03-9 to B03-12; rag-engineer B03-5 rag conf; service-engineer B03-4 wiring), then re-review

## Orchestrator note
Supplementary work order 03b reviews the parts this pass did not cover.
