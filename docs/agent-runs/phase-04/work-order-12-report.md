# Phase 4 work order 12: code-reviewer report (summary recorded by orchestrator)

Reviewer status: COMPLETE. Verdict: **REQUEST_CHANGES** (4 major, 6 minor). No files changed.

## Major
1. **Work-to-topic link lost.** WorkRecord has no topic field and Topic has no work reference (Records.scala:75-89, :235-240). J07 merges all observations of a topic ID into the smallest record (DownstreamJobs.scala:422-424, 429, 491-502), so the only trace (provenance.sourceRecordId) keeps one work. Sample: `openalex:T10471` with one sourceRecordId. No counter or reject records the loss. Owners: domain-engineer (contract), then hadoop-engineer.
2. **Run ID and policy version do not identify the transformation.** The same label gave the same run ID `run-6408463bd95b4c41dd538e1723dafc25` in work order 09 (rbk-v1) and work order 12 (rbk-v2, after TextFold and 14b changes); the manifest omits entity-resolution versions and any code/build identity (HadoopPipeline.scala:113, :127-155); every record keeps policyVersion "hadoop-v1" (reference.conf:128). Owners: hadoop-engineer; domain-engineer for the policy-version default.
3. **Reducers hold whole blocks in memory.** `Values.sorted` materializes all values (DownstreamJobs.scala:32-34); BlockingReducer decodes the whole block before SPLIT (:179-180); J03 join-key groups (:83); J05 PairObservation carries both full members including WorkRecord (:225-229, Model.scala:110-115). "Prevent pathological common-name or title blocks from overwhelming reducers" is not met. Disclosed in work order 09 but never ruled on. Owner: hadoop-engineer.
4. **Smoke-run execute path blocked.** The filled `scripts/config/bounded-pipeline.dev.conf` (default --config, script :354) is untracked, `git status --porcelain` refuses any untracked file (:499-504), and `.gitignore` has no entry, so `--execute` always refuses unless the account and resource names are committed. Owners: build-engineer (.gitignore, keeping `*.example.conf` and `inputs.conf` tracked), infra-engineer (default path, documentation).

## Minor
5. S3 input paths recorded as full bucket URIs in reject/origin/IDs (Settings.scala:143-147). hadoop-engineer.
6. contentHash null on venues, institutions, topics, identifier links, and the OpenAlex abstract reference (Builders.scala:144, 161, 177, 191). hadoop-engineer.
7. Invalid venues/institutions/topics, topics without id or name, DBLP non-DOI ee, url, crossref dropped with no counter (Builders.scala:163, 179, 193; OpenAlexNormalizer.scala:292-299; DblpNormalizer.scala:229; DblpRecordParser.scala:120-121). hadoop-engineer.
8. DBLP venueType set to the publication type ("article") (DblpNormalizer.scala:124). hadoop-engineer.
9. Literal invisible bidi characters in UnicodeAdversarialSuite.scala:140, 141, 145 (Trojan-Source hazard). test-engineer.
10. Stale rbk-v1/wbk-v1 literals: BlockingAndFeaturesSuite.scala:73-74, 92, 101, 150, 158, 174 (hadoop-engineer); OversizeBlocksSuite.scala:11, 23, 34, 36 and BlockingKey.scala:4 doc (entity-resolution-engineer).

## Focus areas
1. Preserved: work identifiers, author identifiers, affiliations, venues, topic entities, OpenAlex abstract references. Lost: work-to-topic link; ORCID/OpenAlex profile names (domain-engineer); DBLP url, non-identifier ee, crossref, mdate, publtype; OpenAlex mag/pmid/pmcid (no core kinds). Recorded: Crossref abstracts dropped (counted), ORCID email/address drops (counted).
2. TaggedInputSplit reflection (NormalizeJobs.scala:17-28), J02 only, feeds provenance and reject paths. Every failure mode fails J02 loudly; no silent mislabeling found. EMR risk low. Safer alternative: per-source RecordReader wrappers capturing FileSplit.getPath in initialize().
3. Determinism verified (CRC-32 partitioner, ordinal sorts, documented tie-breaks, no clock/random/hashCode, StableHash context keys, sorted RunId.derive, adversarial determinism suite). Residual: run ID ignores code/ER versions; JDK Unicode tables; "Wang"+ZWSP+"0001" folds to surname "wang0001" (untested).
4. Provenance: all sampled records carry sourceDataset, snapshot, sourceRecordId, runId, policyVersion, schemaVersion; match candidates carry rft-v2. contentHash gaps as finding 6. J07 entity merge keeps one observation's provenance.

## Items for human ruling raised by the reviewer
- REJECTED_RECORDS for {A, B, B} falls from 2 to 1 (work-order-14c-report.md): confirm this is consistent with "existing counters unchanged".
- The unrequested NameNormalizer homonym change (work order 15).
- `bash -n` and a dry run of the smoke script outside Claude Code.

## Risks
FileOutputCommitter algorithm v2 could leave partial outputs on job failure (pin v1 or use _SUCCESS/_run-summary.json as completion marker); S3A rename-based commit is slow and non-atomic (consider S3A committers); ORCID one map task per file; the script does not prove the jar was built from the approved commit; `readonly -a` under bash 3.2 unverified.
