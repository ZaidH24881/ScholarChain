# Phase 4 work order 22: hadoop-engineer (review 12 repairs)

Owner: hadoop-engineer. Territory: `modules/hadoop/**`. Follow `work-order-17-route.md` for every tool call.

## Inputs from this round (read their reports first)
- domain-engineer, work order 17: the new work-topic link record and the policy-version decision (`work-order-17-report.md`).
- build-engineer, work order 19: manifest attributes `ScholarChain-Git-Commit` / `ScholarChain-Git-Dirty` and the classpath resource `scholarchain-build.properties` (`git.commit`, `git.dirty`) (`work-order-19-report.md`).
- Review: `work-order-12-report.md`. Rulings: `rulings-10.md`.

## Rulings (binding)
1. **Work-topic links (major 1).** Map OpenAlex work topics into the new core work-topic link record (work ID, topic ID, score if present, provenance) and export it under `j07-export/` for Spark, with a counter for links emitted and for topics dropped (and why). Topic entities stay as they are. A topic-ID shared by two works must produce two links; test it.
2. **Run identity (major 2).** Derive the run ID from the run manifest including the git commit hash (from the build resource, or the jar manifest on EMR), the hadoop and entity-resolution policy and key-set versions (`ResearcherBlocking.KeySetVersion`, `WorkBlocking.KeySetVersion`, `ResearcherFeatures.FeatureSetVersion`, `WorkFeatures.FeatureSetVersion`, and the hadoop code/policy version), and the configuration. The policy version on records reflects the real version, per domain-engineer's decision. **Test that changing any one of these changes the run ID.** A label that is already a valid run ID is still used as given (document this). Keep `HadoopPipelineMain`'s arguments and the output layout unchanged (the smoke script depends on them); if one must change, say so explicitly.
3. **Streaming blocking and features (major 3).** Blocking and feature construction must stream (for example a secondary sort on member ID within the block key, with a grouping comparator), never holding a whole block or full work records for every pair in memory. Pair records must not carry full WorkRecords. Keep SPLIT semantics, sub-block membership (contiguous runs of sorted member IDs), counters, outcome identities, and determinism unchanged. **Add a test with a large synthetic common-name block under a small fixed heap** (for example a forked test JVM or a LocalJobRunner task with a small `-Xmx` set through job configuration), large enough that the old in-memory approach would fail, and say how you showed that.
4. **DBLP venue type (minor 8).** `DblpNormalizer.scala:124` sets venueType to the publication type. Derive the venue type correctly (journal for `article`, conference or proceedings for `inproceedings`, and so on) and test it.
5. **Version literals (minor 10).** Replace `rbk-v1`/`wbk-v1` literals in `BlockingAndFeaturesSuite.scala:73-74, 92, 101, 150, 158, 174` and anywhere else in the module, tests and docs, with the constants.
6. All other review-12 minors are carry-overs (rulings-10); do not work on them.

## Verification
Narrow sbt tasks only, one suite per command where possible (for example `sbt -batch "hadoop/testOnly scholarchain.hadoop.<Suite>"`), then `sbt -batch hadoop/scalafmtCheck hadoop/Test/scalafmtCheck`. If a command is moved to the background, stop sbt work and report it as not observed. The orchestrator runs the full check and the local bounded pipeline.

## Report
Your report contract, plus: the work-topic mapping and counters, the run-ID manifest fields, the streaming design (keys, sort and grouping comparators, what each reducer holds in memory), how the heap test proves the bound, and any change visible to Spark or the smoke script.
