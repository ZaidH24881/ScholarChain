# Phase 11, work order 02 report (code-reviewer: core, hadoop, entity resolution, datasets). Archived verbatim by the orchestrator on 2026-11-20; COMMANDS RUN is summarized.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 11, work order 02 (work order B, area WO 02: modules/core/**, modules/hadoop/**, modules/entity-resolution/**, datasets/**), per docs/agent-runs/phase-11/work-order-02-code-reviewer-template.md
VERDICT: REQUEST_CHANGES

Two major findings remain in this area, both about entity-resolution over-merging. I checked each one against the code and against the configured default thresholds. I could not run anything, and I did not cover the whole area (see "Coverage gaps").

FILES REVIEWED (read in full or in the cited ranges):
- modules/hadoop/src/main/scala/scholarchain/hadoop/dblp/DblpInputFormat.scala, DblpRecordScanner.scala, DblpRecordParser.scala
- modules/hadoop/src/main/scala/scholarchain/hadoop/normalize/DblpNormalizer.scala
- modules/hadoop/src/main/scala/scholarchain/hadoop/jobs/NormalizeJobs.scala, DownstreamJobs.scala, JobSupport.scala
- modules/hadoop/src/main/scala/scholarchain/hadoop/teams/TeamExpansion.scala, blocking/Blocking.scala, identifiers/IdentifierConsolidation.scala
- modules/entity-resolution/src/main/scala/scholarchain/entityresolution/policy/MatchPolicy.scala, ScoringPolicy.scala, SupplementaryFeatures.scala
- modules/entity-resolution/src/main/scala/scholarchain/entityresolution/WorkFeatures.scala, ResearcherFeatures.scala, WorkBlocking.scala, OversizeBlocks.scala
- modules/entity-resolution/src/main/scala/scholarchain/entityresolution/adjudication/SdkTransports.scala, AdjudicationPrompt.scala
- modules/core/src/main/scala/scholarchain/core/StableHash.scala
- modules/core/src/main/scala/scholarchain/core/Records.scala (lines 60-200)
- modules/core/src/main/scala/scholarchain/core/Validation.scala (lines 285-328, 700-714)
- datasets/scripts/lib/common.sh, fetch-openalex.sh, test-validate-manifest.sh (lines 232-246)
- Targeted Grep only: Ids.scala, ConfigLoader.scala, scholarchain-reference.conf, NameNormalizer.scala, PolicyVariant.scala, AdjudicationSchema.scala, DecisionExport.scala, the core config test suites, and datasets/** (region and credential sweeps)
- Read to verify cross-module impact: modules/spark/src/main/scala/scholarchain/spark/CanonicalBuilder.scala (lines 1-60), modules/rag/src/main/resources/scholarchain-rag.conf (lines 240-259), docs/agent-runs/phase-05/rulings-22.md

FINDINGS:

- ID: B02-1 | ITEM: 6 (also 1 and 11)
  SEVERITY: major
  FILE AND LINE: modules/entity-resolution/src/main/scala/scholarchain/entityresolution/policy/MatchPolicy.scala:198-202 (rule `WORK_TITLE_YEAR_AUTHORS_EQUAL`), and classify at lines 252-259. Impact path: modules/spark/src/main/scala/scholarchain/spark/CanonicalBuilder.scala:28-44.
  FAILURE INPUT: Two different DBLP records with the same generic title, for example "Editorial." or "Preface.", the same year (2020), one author each, both by a "Zhang", in two different journals or proceedings, with no DOI and no arXiv ID. Both carry the `wbk-v2:tpy:editorial|2020` blocking key (WorkBlocking.scala:91-93), so they meet in one block or sub-block.
  - The rule then sees: title.exact = 1, year.gap = 0, authors.first_surname_equal = 1, authors.count_gap = 0.
  - It returns a deterministic ACCEPT with confidence 1.0.
  - The rule never checks `venue.same`, the surname Jaccard over all authors, or any other author beyond the first. Rule 4 (identifier disagreement) never fires because neither record has a DOI.
  The same happens for a conference paper and its same-year extended journal version with identical title and author count. The policy's own definition (MatchPolicy.scala:76-81) says those are different works.
  EXPECTED IMPACT: Spark clusters works over ACCEPTED work decisions and builds the team from the union of member records (CanonicalBuilder.scala:28-44: "The distinct canonical researchers of each canonical work").
  - Two single-author editorials by two different Zhangs become one canonical work with a two-person team, so a coauthor edge appears between people who never collaborated.
  - With multi-author records, every author pair across the two teams gets a fabricated joint publication.
  These are wrong deterministic graph facts, recorded with confidence 1.0 and no uncertainty signal. The "Known gaps" list in the MatchPolicy scaladoc (lines 83-89) does not mention this case.
  Tests: MatchPolicySuite.scala:164-169 only checks that a DOI disagreement overrides the rule. No test checks that distinct works with the same title are not merged.
  OWNING AGENT: entity-resolution-engineer (rule and its test). documentation-engineer, if the policy documentation elsewhere repeats the claim.
  VERIFIED BY: Read MatchPolicy.scala (whole file), WorkFeatures.scala (whole file), WorkBlocking.scala (whole file), CanonicalBuilder.scala:1-60; Grep of the test sources for the rule name.

- ID: B02-2 | ITEM: 6
  SEVERITY: major
  FILE AND LINE:
  - Score: modules/entity-resolution/src/main/scala/scholarchain/entityresolution/policy/ScoringPolicy.scala:44, 63-70, 82-86, 141-168
  - Coarse coauthor key: modules/entity-resolution/src/main/scala/scholarchain/entityresolution/ResearcherFeatures.scala:141-147 and 203-204, using `surnameInitialKey` = `surname|firstInitial` (NameNormalizer.scala:33)
  - Accept threshold 0.93: modules/core/src/main/resources/scholarchain-reference.conf:171
  FAILURE INPUT: Two distinct DBLP persons, "Wei Wang 0001" and "Wei Wang 0003", on two different works.
  - Same venue (dblp-venue:conf/cvpr), in 2020 and 2021.
  - Each has one coauthor whose name folds to `zhang|y` ("Yi Zhang" and "Yu Zhang 0002").
  - Under er-v3 the homonym numbers are stripped and ignored (PolicyVariant.scala:37 and 42, per rulings-22 item 1), so the name terms are surname 2.5, initial 1.0, initials 1.0, given name 1.5, full-name Jaro-Winkler 2.0 = 8.0.
  - The score is logit = -6.5 + 8.0 + shared coauthor 1.2 + coauthor Jaccard 1.0 + venue 0.5 + year gap -0.15 + DBLP reliability 2*(0.9-0.8)=0.2 = 4.25, so sigmoid = 0.986.
  - 0.986 is at or above 0.93, so the pair is ACCEPTED on the probabilistic path with confidence 0.986.
  - Even with no venue match, logit is 3.75 and the score is 0.977, still accepted.
  EXPECTED IMPACT: Common-name researchers merge on one surname-and-initial coauthor collision.
  - These collisions are frequent for common surnames like Zhang, Li, Wang, and Kim.
  - The score has no name-frequency or name-commonness term, no penalty for zero true coauthor overlap, and the coauthor identity is only `surname|firstInitial`.
  - The scaladoc marks the weights as "provisional", but they are the shipped default policy and they feed ClusterResolution transitively.
  - So over-merged researchers pass into degree, component, path, and k-core results without any flag at decision time.
  - The removal of the homonym rules was a human ruling. This finding is about the weak evidence that remains, not about putting homonyms back. A fix may need a policy or threshold change, which R9 escalates to the human.
  OWNING AGENT: entity-resolution-engineer
  VERIFIED BY: Read ScoringPolicy.scala, ResearcherFeatures.scala, SupplementaryFeatures.scala (reliability values at lines 42-48), MatchPolicy.scala; Grep of reference.conf (lines 159-172), NameNormalizer.scala (homonym handling at lines 44-46 and 102-126, key at line 33), PolicyVariant.scala; Read rulings-22.md.

- ID: B02-3 | ITEM: 2 (R3)
  SEVERITY: minor
  FILE AND LINE: core test sources hard-code regions other than us-east-2:
  - modules/core/src/test/scala/scholarchain/core/config/ConfigLoaderSuite.scala:11, 217
  - RuntimeConfigSuite.scala:14, 255
  - EntityResolutionConfigSuite.scala:16
  - StrictIntegerConfigSuite.scala:17
  - AdjudicationConfigSuite.scala:14, 140-161, 263-264, 358 (us-east-1, us-west-2, eu-central-1)
  - modules/core/src/test/scala/scholarchain/core/ExportContractSuite.scala:901 (arn:aws:dynamodb:us-east-1:...)
  FAILURE INPUT: Any reader or copier of these fixtures takes us-east-1 as the expected region.
  EXPECTED IMPACT: The fixtures contradict the constitutional home region (docs/spec/aws-account-setup.md). Copied into real config, they hit the service control policy denial. Main code in core holds no region default (scholarchain-reference.conf:10 and 31: the region is required).
  OWNING AGENT: domain-engineer
  VERIFIED BY: Grep over modules/ for region strings; Read AdjudicationConfigSuite.scala:135-164.

- ID: B02-4 | ITEM: 2 (R3)
  SEVERITY: minor
  FILE AND LINE: datasets/scripts/test-validate-manifest.sh:240
  FAILURE INPUT: The negative-test mutation writes `arn:aws:secretsmanager:us-east-1:123456789012:secret:openalex`.
  EXPECTED IMPACT: The test still works, because the mutation only has to look real. But it is a region literal other than us-east-2 in the area, which R3 says to flag. Use us-east-2.
  OWNING AGENT: dataset-engineer
  VERIFIED BY: Read test-validate-manifest.sh:232-246.

- ID: B02-5 | ITEM: 12 (R3; also 2)
  SEVERITY: minor
  FILE AND LINE: modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala:1051, 1081, 1256-1261
  FAILURE INPUT: `SCHOLARCHAIN_AWS_REGION=us-east-1`, or `entity-resolution.bedrock.region = "us-west-2"` while aws.region is us-east-2. Both load successfully; AdjudicationConfigSuite.scala:140-153 shows this is the intended behavior.
  EXPECTED IMPACT: Validation only checks that a region is well-formed (`^[a-z]{2}(-[a-z]+)+-[0-9]+$`). Nothing ties it to the home region, and the Bedrock region can differ from aws.region. A wrong region surfaces only as a runtime AccessDenied from the service control policy, not as a clear config error. A home-region guard would be a contract change, which R9 escalates.
  OWNING AGENT: domain-engineer
  VERIFIED BY: Grep of ConfigLoader.scala (lines 47, 82, 625-657, 743-770, 1051, 1081, 1256-1261).

- ID: B02-6 | ITEM: 4
  SEVERITY: minor
  FILE AND LINE: datasets/scripts/fetch-openalex.sh:95-99
  FAILURE INPUT: `--author 'A1/../../works/x'`. The pattern `A[0-9]*` matches any suffix, including `/` and `..`.
  EXPECTED IMPACT: The documented "A<digits>" check is weaker than stated. Unchecked path text then goes into both the request URL (`$API/authors/$a`) and the output path (`$OUT/authors/$a.json`). The impact is low: the script is human-run and needs existing intermediate directories. The key handling itself is sound (`-H @-`; curl does not forward a custom Authorization header to another host on redirect). Fix with `A[0-9][0-9]*` plus a check that rejects any non-digit after the `A`.
  OWNING AGENT: dataset-engineer
  VERIFIED BY: Read fetch-openalex.sh (whole file) and lib/common.sh (whole file).

- ID: B02-7 | ITEM: 1
  SEVERITY: minor
  FILE AND LINE: modules/hadoop/src/main/scala/scholarchain/hadoop/normalize/DblpNormalizer.scala:81-95; modules/core/src/main/scala/scholarchain/core/Validation.scala:290-322 (Work validator, no year check) and 705-706 (other records: only `>= 0`)
  FAILURE INPUT: A DBLP `<year>0</year>` or a typo such as `<year>20201</year>`.
  EXPECTED IMPACT: The value is accepted as the work year with no plausibility bound. Downstream year windows, year gaps (capped in scoring), and collaboration spans then take the bad year instead of rejecting the record with MALFORMED_YEAR.
  OWNING AGENT: hadoop-engineer (normalizer); domain-engineer (if the bound belongs in the core contract)
  VERIFIED BY: Read DblpNormalizer.scala and the Validation.scala ranges above.

- ID: B02-8 | ITEM: 2 (R3; cross-area, overlaps WO 04)
  SEVERITY: minor (WO 04 decides the final severity)
  FILE AND LINE: modules/rag/src/main/resources/scholarchain-rag.conf:252 `aws-region = "us-east-1"` (local-runtime block)
  FAILURE INPUT: The default local runtime configuration.
  EXPECTED IMPACT: A packaged main-resource region default other than us-east-2. I found it during the R3 sweep. Other non-us-east-2 literals outside this area that turned up in the same sweep (storage and services test sources, and modules/storage/src/test/resources/neptune/loader-request-coauthored-with.json:5) are left to WO 03 and WO 04.
  OWNING AGENT: rag-engineer
  VERIFIED BY: Read scholarchain-rag.conf:240-259.

Checked with no finding: the DBLP split-scanner record ownership and comment look-back; the parser's protection against external entities and XXE (SUPPORT_DTD only with an internal subset, external entities off); J04 partitioner, sort, grouping, and combiner consistency, and the streaming split against OversizeBlocks; refusing to overwrite existing output (HadoopPipeline.scala:328, 486); identifier-link collapse being independent of arrival order; DOIs normalized before features compare them; adjudication prompt evidence rendered as JSON with a strict response schema; no hard-coded model IDs in this area's main code; the Bedrock credential chain with no static keys.

Item 3 (ownership): the only current diff against HEAD is docs/agent-runs/version-log.md plus the untracked docs/spec/aws-account-setup.md and docs/agent-runs/phase-11/. None of it is in this area, so there is nothing in this area to audit for ownership. WO 05 covers the diff.

Coverage gaps (not reviewed):
- core: Ids.scala beyond the matched ranges, Json.scala, AnalyticsRecords, ExportIds, ExportEnums, LoadManifest, LoadableAttributes, LogicalTableHash, SchemaVersions, ConfigLoader (Grep only), RuntimeConfig and RuntimeConfigValidation.
- hadoop: OpenAlex, Crossref, and ORCID normalizers, Builders, CandidateFeatures, HadoopPipeline and HadoopPipelineMain beyond the grep hits, RunIdentity, Settings, Rejects, Counters, Model, Support.
- entity-resolution: ResearcherBlocking, BlockingKey, TextFold, Similarity, NameNormalizer (Grep only), ExactIdentifiers, FeatureCatalog, evaluation/*, review/*, and the adjudication runner, cost, overlay, and main classes.
- datasets: dataset-manifest.yaml (Grep only), fetch-dblp.sh, fetch-crossref.sh, fetch-orcid.sh, make-samples.sh, prepare-dblp-slice.sh, validate-manifest.sh, schemas, samples.
- Nearly all module test sources, so item 10 is only partly covered.

TEST EVIDENCE CONSIDERED: None was pasted into the work order. The template cites Phase 10 check-04 (exit 0, 1,480 tests, 0 failed, 1 skipped, 304 s, docs/agent-runs/phase-10/check-04-evidence.txt) and says no source has changed since. I did not read that evidence file, and I could not run any test.

FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: 67 read-only Read, Grep and Glob calls, all listed by the reviewer. The orchestrator's summary: the work order and Phase 11 instruction files, docs/spec/aws-account-setup.md, the files under FILES REVIEWED, and Grep for region, credential, XML, partitioner, overwrite, homonym, threshold and model-ID patterns.

ASSUMPTIONS:
- In Hadoop MR2 the combiner groups by the sort comparator by default. I assumed this from Hadoop behavior; no repository file confirms it.
- The default thresholds in scholarchain-reference.conf (accept 0.93, reject 0.35) are what a real run uses.
- Spark's CanonicalBuilder behaves as its scaladoc says (team = union of member records). I read the scaladoc, not the implementation.

RISKS:
- Neither major finding has a gold-set measurement attached. Both rest on reading the code and working through the arithmetic, and the frequency of each failure in the real DBLP data is not quantified.
- Unbounded pair expansion for very large teams (TeamExpansion.scala:6-15) is by ruling (rulings-01 item 4). I did not report it, but it is a live cost driver for EMR runs.
- Large parts of the area were not reviewed (see "Coverage gaps"). I recommend a follow-up pass.

MANUAL ACTION REQUIRED:
- B02-2, and possibly B02-1 and B02-5, may need a match-policy, threshold, or contract change. Under R9 these escalate to the human before any repair.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: owner repair (entity-resolution-engineer for B02-1 and B02-2; domain-engineer for B02-3 and B02-5; dataset-engineer for B02-4 and B02-6; hadoop-engineer and domain-engineer for B02-7; rag-engineer for B02-8), then re-review in a fresh code-reviewer context

## Orchestrator note
The coverage gaps are reviewed by supplementary work order 02b.
