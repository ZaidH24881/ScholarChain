# Phase 11, work order 03b report (code-reviewer, supplementary review of the WO 03 spark and storage gaps). Archived by the orchestrator on 2026-11-20. The findings below are verbatim; the file lists, the no-finding checks, and COMMANDS RUN are summarized.

STATUS: COMPLETE
OWNER: code-reviewer
VERDICT: REQUEST_CHANGES for the area, because first-pass majors B03-1 to B03-4 are still open. The gap files have 9 minor findings and no new critical or major finding; on their own they would pass.

FILES REVIEWED (summary): every spark file named in the gap list, read in full, plus GraphMeasures 1-480 and 620-674. Storage AnalyticsItems, Ranking, S3Vectors, VectorUnits, Embedding, IdentityEvidence, OpenSearch, the fakes, LocalErDecisions and LocalRuntime, read in full; parts of LocalStandIn, LocalGraph, EmbeddingWork, NeptuneLoad, RuntimeReads, Items, VectorLoader, GraphVectorAdapters, Ports and DynamoDbLoader. Spec metric definitions at lines 60-104 and 1275-1344. ClusterResolutionSuite, and the names of the other spark suites.
NOT COVERED: LocalStandIn 310-500, LocalGraph query evaluation 190-440, the EmbeddingWork runner 355-830, LocalRuntime 90-128, and most spark and storage test bodies.

Metric check against the spec, no finding: C_r is distinct degree over one edge per pair; P_r, T_r, A_r, M_r and W_r = T_r follow spec 1282-1288; components, with the largest-component fraction and the singleton count; d(u,v) is a bounded exact BFS; the bridge measure is the participation coefficient, with its definitions disclosed. The first pass verified coreness.

FINDINGS:

- B03b-1 | item 1 (also 9) | minor
  FILE AND LINE: spark PathAnalysis.scala:142-145; RunSpec.scala:414-419; Export.scala:650-660; SemanticSummaries.scala:484-490
  FAILURE INPUT: paths.configuredPairs lists a pair twice, or a configured pair equals a sampled pair, or a configured (x,x) equals a SAME_RESEARCHER pair.
  EXPECTED IMPACT: duplicate pathResultId and summaryId, then EXPORT_DUPLICATE_KEY and a DynamoDB DUPLICATE_KEY reject, and merged hops in pathEvidenceErrors. The path tables can never load.
  OWNER: spark-engineer

- B03b-2 | item 1 (extends B03-1) | minor
  FILE AND LINE: spark PathAnalysis.scala:198-208, 211
  FAILURE INPUT: componentMaxIterations is reached, so members of one true component keep different labels.
  EXPECTED IMPACT: the pair is marked DIFFERENT_COMPONENT without a BFS and exported as an exact "no path", with no invariant failure on the path. The B03-1 repair covers this, or a convergence guard on the precheck fixes it locally.
  OWNER: spark-engineer

- B03b-3 | item 5 | minor
  FILE AND LINE: spark SemanticSummaries.scala:499-506 and 611-614 (Window.orderBy with no partitionBy over every canonical work)
  FAILURE INPUT: a full DBLP run.
  EXPECTED IMPACT: every row goes to one partition and one task, a bottleneck with a spill or memory risk on EMR. A distributed `orderBy(...).limit(n)` gives the same selection.
  OWNER: spark-engineer

- B03b-4 | item 6 | minor
  FILE AND LINE: spark CanonicalBuilder.scala:236-240; ClusterResolution.scala:115-119; the test ClusterResolutionSuite.scala:71-74 asserts the "max" rule
  FAILURE INPUT: a mention whose only decision is UNRESOLVED; mentions isolated by a violation; a mention joined to a cluster only through a weaker link.
  EXPECTED IMPACT: resolutionConfidence reads 1.0, or the strongest link, for identities that are explicitly uncertain. It never reports the weakest link. The impact is low today because canonical/authored is not in any load manifest, and becomes wrong data once that table is exported.
  OWNER: spark-engineer (rule); entity-resolution-engineer (policy ruling)

- B03b-5 | item 6 (carry-over; spec lines 46 and 61) | minor (accepted and disclosed under phase-09 rulings-03)
  FILE AND LINE: spark Export.scala:58-62, 458-466 (Parquet only); storage local/LocalRuntime.scala:424-426; IdentityEvidence.scala:167-173; rag Resolver.scala:69
  FAILURE INPUT: a question about how certain researcher R's identity is.
  EXPECTED IMPACT: per-researcher identity uncertainty is unavailable from every store, and forResearcher always returns Unavailable. The phase-09 dependency (a JSONL export of CanonicalResearcher and mention resolution) is still open.
  OWNER: spark-engineer (export), then storage-engineer (source)

- B03b-6 | item 7 (also 1) | minor
  FILE AND LINE: storage local/LocalGraph.scala:30-32, 170-176; OpenCypher.scala:230-231, 344-346; NeptuneLoad.scala:807, 853 (updateSingleCardinalityProperties = TRUE)
  FAILURE INPUT: R1 loads Work W with year 2019 and doi D. R2 exports W with an empty year, doi or venueId cell.
  EXPECTED IMPACT: the bulk load re-stamps runId = R2 but keeps R1's year and doi, so R2-scoped reads return the old values as R2 facts. The same applies to Institution.countryCode, Venue.venueType and Researcher.normalizedName. Fix with an explicit null sentinel, or with run-scoped staging.
  OWNER: storage-engineer; spark-engineer if a sentinel is chosen

- B03b-7 | item 11 (also 9) | minor
  FILE AND LINE: storage OpenSearch.scala:23-32
  FAILURE INPUT: SCHOLARCHAIN_OPENSEARCH_ENABLED=true with an endpoint set.
  EXPECTED IMPACT: no main code calls OpenSearchGate.check, so the documented fail-fast does not happen and the setting is accepted silently.
  OWNER: storage-engineer (gate); service-engineer (call it at composition)

- B03b-8 | item 10 | minor
  FILE AND LINE: storage fake/InMemoryStores.scala:312-365, 290, 348; fake/InMemoryGraphVectors.scala:153-158
  FAILURE INPUT: (a) a ranking read just after a reload, while the real GSI lags; (b) an item deleted between pages; (c) a filtered approximate QueryVectors call.
  EXPECTED IMPACT: the fakes are strongly consistent, restart paging at 0, and run exact kNN, so the tests pass on guarantees the real services do not give. In production, rankings can come back short or empty without an error, and vector recall is lower than tested.
  OWNER: storage-engineer (fakes and tests); test-engineer (adversarial lag case)

- B03b-9 | item 9 | minor
  FILE AND LINE: storage RuntimeReads.scala:200-214; max-windows-per-researcher = 10 (core reference.conf:252, rag conf:284)
  FAILURE INPUT: a researcher with more than 10 window rows.
  EXPECTED IMPACT: later windows are dropped without any signal. There is no main-code caller today, so this is latent.
  OWNER: storage-engineer

Checked with no finding (summary): ownership; security (typed Cypher and vector filters, path confinement in the stand-ins, no secrets, regions or access keys); bounded driver collects and checkpointing; S3 Vectors duplicate-key, row-count and hash checks; the write-once embedding cache; Spark and core logical-hash agreement; summary numbers sourced from computed columns; vector hits checked against run and model; a bounded embedding planner.

TEST EVIDENCE CONSIDERED: Phase 10 check-04 as quoted only; no tests run.
FILES CREATED: none. FILES MODIFIED: none.
COMMANDS RUN: 93 read-only Read, Grep and Glob calls, all listed by the reviewer.
ASSUMPTIONS: B03b-6 assumes Neptune keeps an existing property when a cell is empty, as the stand-in encodes; B03b-8 (c) assumes approximate S3 Vectors queries. Neither was verified live (R1, deferred to Phase 14/15).
RISKS: the files under NOT COVERED may hold further defects.
NEXT GATE: owner repair (spark-engineer B03b-1 to 5; storage-engineer B03b-5 to 9; service-engineer B03b-7 wiring; test-engineer B03b-8 lag case) together with the first-pass repairs, then re-review.
