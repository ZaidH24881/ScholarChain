# Phase 4 work order 22: hadoop-engineer report (summary recorded by orchestrator)

STATUS: COMPLETE for narrow tasks (all 101 hadoop tests by suite; `hadoop/scalafmtCheck`, `hadoop/Test/scalafmtCheck` success; cross-module test projects compile). Full `sbt check` and pipeline left to the orchestrator. No refusals; nothing backgrounded. `sbt hadoop/scalafmt hadoop/Test/scalafmt` reformatted 14 files (not recorded by the stop hook, limitation 2; covered by the orchestrator's check).

## 1. Work-topic links
OpenAlex `topics[]` → core `WorkTopicLink` (topicId `openalex:T<digits>`, score if a number in [0, 1], provenance of the source work, composed policy version). Same topic twice on one record collapses (higher score wins; present beats missing). Carried in `SourceEnvelope` `source-envelope-v2` (`topicLinks`); J02 writes `work-topic-links/`; J07 exports `j07-export/work-topic-links/source=OPENALEX/`. Counters: `WORK_TOPIC_LINKS_EMITTED`, `WORK_TOPIC_DROPPED_MISSING_ID`, `WORK_TOPIC_DROPPED_MALFORMED_ID`, `WORK_TOPIC_DROPPED_INVALID_LINK`, `WORK_TOPIC_DUPLICATE_ON_RECORD_COLLAPSED`, `WORK_TOPIC_SCORE_DROPPED_INVALID`. Tests: two works sharing `openalex:T10471` give two links; drops by reason; export equals J02 links.

## 2. Run identity
New `RunIdentity.scala`. Run manifest: codeVersion `scholarchain-hadoop-pipeline-v2`; parameters `build.git-commit`, `build.git-dirty` (classpath `scholarchain-build.properties` or jar manifest; run fails if absent or malformed), `er.researcher-blocking.key-set-version`, `er.work-blocking.key-set-version`, `er.researcher-features.feature-set-version`, `er.work-features.feature-set-version`, `hadoop.record-policy-version`, every `hadoop.*` value, `snapshot.<SOURCE>`, sorted inputs, nonce = label. A valid `run-<32 hex>` label is used as given (documented, tested). Test changes each field one at a time and asserts the run ID changes. Record policy version: `hadoop-v1+rbk-v2+rft-v2+scholarchain-hadoop-pipeline-v2+wbk-v2+wft-v2` (code version as a component; the `hadoop-v1` base is core's default). HadoopPipelineMain arguments unchanged.

## 3. Streaming blocking and features
- J04 secondary sort: key `<entityType>\t<blockKey>` + U+0000 + `1<memberId>`; count marker `<group>` + U+0000 + `0` → `1`. BlockGroupPartitioner (CRC-32 of the group; same partitions as before), BlockSortComparator (markers first, members in ordinal order), BlockGroupingComparator, BlockCountCombiner. Reducer sums markers, plans SPLIT from the count, streams members into contiguous sub-blocks, writes each sub-block when complete; holds at most one sub-block. Failures for blank/repeated/out-of-order IDs and count mismatch.
- J05: mapper holds one candidate block (≤ max-block-size), emits compact `pair-observation-v2` (no WorkRecords); reducer keeps the smallest (leftMemberId, rightMemberId, parentKey) observation and a TreeSet of block keys.
- Equivalence test: SplitPlan + StreamingSplit equal `OversizeBlocks.partition` for n = 1..130, max ∈ {2, 3, 4, 7, 10, 50}.
- Heap test (StreamingBlockHeapSuite): 60,000 "W. Wang" works → two 60,000-member blocks (> 64 MiB encoded), J04 through LocalJobRunner in a forked JVM with `-Xmx64m -XX:+ExitOnOutOfMemoryError`. Old code: exit 3, OutOfMemoryError. New code: passes; 2 oversize blocks, 2,400 candidate blocks, max before split 60,000, after 50.

## 4. DBLP venue type
article → journal; inproceedings, proceedings → conference; incollection, book → book; else None. Tested.

## 5. Version literals
BlockingAndFeaturesSuite uses the constants. Some main sources not searched by the agent (no Grep tool).

## Risks
- SplitPlan reimplements OversizeBlocks' SPLIT arithmetic (guarded by the exhaustive equivalence test); suggests entity-resolution-engineer expose a count-only plan function.
- J03, J06, J07 reducers still use `Values.sorted` (ruling 3 named blocking and features only).
- J04 emits twice as many map records (combiner sums markers).
- Visible to Spark: new `work-topic-links` export; composite policyVersion everywhere; new MatchCandidate IDs; DBLP venueType values. Smoke script: no argument or layout change; run ID changes with commit or dirty state.
