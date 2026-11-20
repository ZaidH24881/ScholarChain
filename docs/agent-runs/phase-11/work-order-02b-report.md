# Phase 11, work order 02b report (code-reviewer, supplementary review of the WO 02 gaps). Archived by the orchestrator on 2026-11-20. The findings are verbatim; FILES REVIEWED, the checks with no finding, and COMMANDS RUN are summarized.

STATUS: COMPLETE
OWNER: code-reviewer
VERDICT: APPROVE, for the 02b gap files only. There are 11 minor findings and no critical or major one. B02-1 and B02-2 remain open, so the WO 02 area as a whole stays at REQUEST_CHANGES.

FILES REVIEWED (summary): core Ids, Json, LogicalTableHash, LoadManifest, RuntimeConfigValidation. hadoop OpenAlex, Crossref and ORCID normalizers, Builders, RunIdentity, HadoopPipeline, HadoopPipelineMain, Settings, Rejects, Support, CandidateFeatures. entity-resolution ResearcherBlocking, BlockingKey, TextFold, Similarity, NameNormalizer, ExactIdentifiers, Evaluation, AdjudicationOverlay, SplitRule, CostModel, AdjudicateMain, Adjudication.scala 195-389. datasets manifest, fetch-crossref, fetch-orcid, fetch-dblp, prepare-dblp-slice, make-samples, lib/common.sh. Also SourceNormalizerSuite 280-348, and several targeted Grep checks.

FINDINGS:

- B02b-1 | ITEM 4 (privacy; also 10) | minor
  FILE AND LINE: modules/hadoop/.../normalize/Builders.scala:248-253; Rejects.scala:95-96, 117; jobs/NormalizeJobs.scala:273; OrcidNormalizer.scala:154-163; test SourceNormalizerSuite.scala:336
  FAILURE INPUT: An ORCID summary that is rejected, or two conflicting copies of one iD, with `hadoop.rejects.max-excerpt-chars` raised toward its allowed maximum of 65536 (the default is 512).
  EXPECTED IMPACT: The email, address and verified-email drops apply only inside OrcidSummaryReader. Reject and origin excerpts copy the raw XML unfiltered into rejects/reject-v1, so emails and addresses persist. A Crossref abstract would be copied the same way. At 512 characters the protection rests on the excerpt length, not on the drop rule. The ORCID drop test checks `payload`, which blanks the origin, so the test would pass even with the leak.
  OWNER: hadoop-engineer

- B02b-2 | ITEM 6 (also 10) | minor
  FILE AND LINE: modules/entity-resolution/.../NameNormalizer.scala:93 (Suffixes includes v, ii, iv, md) and 129-130 (removed in any position)
  FAILURE INPUT: "V. Kumar", "Kumar, V.", "Md. Rahman", "Md Abdur Rahman".
  EXPECTED IMPACT: The given initial is deleted ("V. Kumar" becomes the key `kumar|`). Recall drops, because these names miss the sfi, aff and coa blocks and first_initial_match. The coauthor identity used in B02-2 gets weaker. Only trailing suffixes are tested. A fix changes rbk-v2 and needs a key-set version bump.
  OWNER: entity-resolution-engineer

- B02b-3 | ITEM 1 (also 4) | minor
  FILE AND LINE: datasets/scripts/fetch-crossref.sh:37, 56, 62-67, 69
  FAILURE INPUT: `--doi 10.1000/a_b --doi 10.1000/a/b`, or a DOI containing `#`, `?`, `[`, `{` or `*`.
  EXPECTED IMPACT: The file name mapping `tr '/:' '__'` is not injective, so the second DOI is skipped and the file holds the wrong record. The DOI list is expanded unquoted with globbing on, and the URL is not encoded and has no `--globoff`, so the wrong record is fetched or the run aborts. Low impact (human-run, at most 50 records).
  OWNER: dataset-engineer

- B02b-4 | ITEM 11 (also 9) | minor
  FILE AND LINE: modules/hadoop/.../HadoopPipeline.scala:229-231 (doc) and 265-267 (behavior)
  FAILURE INPUT: Rerunning a failed run with the same `--run-id` and output root.
  EXPECTED IMPACT: The documentation promises a retry of an earlier run. The manifest and index are written before J01, so every retry is refused and the documented retry path does not exist.
  OWNER: hadoop-engineer

- B02b-5 | ITEM 9 (also 7) | minor
  FILE AND LINE: HadoopPipelineMain.scala:60-66, 90-111; Settings.scala:132-138
  FAILURE INPUT: `--dblp x.xml` without `--snapshot DBLP=...`, or with no `--snapshot` at all.
  EXPECTED IMPACT: The manifest and the write-once label are written, then every J01/J02 task throws. The label is used up and partial output is left. With no snapshot at all, the run root is `dataset_snapshot=` (empty).
  OWNER: hadoop-engineer

- B02b-6 | ITEM 7 | minor
  FILE AND LINE: HadoopPipelineMain.scala:99; HadoopPipeline.scala:222, 232-234; core Ids.scala:362-374
  FAILURE INPUT: The same label, input paths and snapshot labels, but different file contents, under a different `--output-root`.
  EXPECTED IMPACT: The run manifest records paths, not content hashes. Two runs over different data get the same run ID and the same provenance, and run-scoped stores can confuse them.
  OWNER: hadoop-engineer

- B02b-7 | ITEM 12 (also 9) | minor
  FILE AND LINE: modules/entity-resolution/.../adjudication/AdjudicateMain.scala:175-192
  FAILURE INPUT: `--execute --out-dir` pointing at an existing file or an unwritable path, or an exception from the transport during the run.
  EXPECTED IMPACT: Outputs are written only after every paid call and the write is not caught. Paid replies and cache entries are lost, and a rerun pays again (bounded by cost.max-run-usd each time). Nothing is persisted as the run goes.
  OWNER: entity-resolution-engineer

- B02b-8 | ITEM 1 (also 6) | minor
  FILE AND LINE: modules/hadoop/.../normalize/CrossrefNormalizer.scala:75-77
  FAILURE INPUT: One journal, deposited once with ISSNs [0028-0836, 1476-4687] and once with only 1476-4687.
  EXPECTED IMPACT: The venue ID is the smallest valid ISSN, so the same journal gets two venue IDs and `venue.same` misses same-journal pairs.
  OWNER: hadoop-engineer

- B02b-9 | ITEM 10 | minor
  FILE AND LINE: modules/entity-resolution/.../evaluation/Evaluation.scala:461 with 214-228
  FAILURE INPUT: Accept thresholds tuned per entity type (researcher 0.93, work 0.80).
  EXPECTED IMPACT: The sensitivity report evaluates every tuned threshold against every type without marking which threshold belongs to which type, so it shows points the policy never uses.
  OWNER: entity-resolution-engineer

- B02b-10 | ITEM 12 | minor
  FILE AND LINE: modules/core/.../config/RuntimeConfigValidation.scala:67, 74-75, 82-89
  FAILURE INPUT: Very large values for storage.aws.api-call-timeout-ms, connection-timeout-ms, socket-timeout-ms, storage.retry.max-delay-ms or total-deadline-ms.
  EXPECTED IMPACT: These keys have lower bounds only, so storage calls can be configured to hang for days, against the bounded-runtime invariant.
  OWNER: domain-engineer

- B02b-11 | ITEM 1 (extends B02-7) | minor
  FILE AND LINE: CrossrefNormalizer.scala:25-32; OpenAlexNormalizer.scala:201
  FAILURE INPUT: Crossref date-parts [[0]] or [[20201]]; OpenAlex publication_year 0.
  EXPECTED IMPACT: The same missing year bound as B02-7, for the other two work sources. It feeds year gaps, windows and the canonical earliest year.
  OWNER: hadoop-engineer (domain-engineer if the bound goes into core)

Checked with no finding (summary): ID check digits and injective hashing; pair ordering; PolicyVersion ordering; ExactIdentifiers; Jaro-Winkler; BlockingKey escaping; deterministic context keys; TextFold idempotence; OpenAlex topic collapse; CandidateFeatures; LogicalTableHash; LoadManifest path checks; the dataset scripts' gates and refusals; CostModel; AdjudicationOverlay; SplitRule; DBLP use of resolver DOIs only. R3: no new region hits. Item 3: no ownership issue.

Coverage gaps (not reviewed in 02b): core ConfigLoader beyond the budget grep, RuntimeConfig, AnalyticsRecords, ExportEnums, LoadableAttributes, SchemaVersions (ExportIds by grep only); hadoop Counters and Model (grep only); entity-resolution FeatureCatalog, the review queue classes, GoldSet, SamplingDesign, Predictions, AdjudicationReuse, EvaluateGoldMain, Adjudicator, AdjudicatorSelection, AdjudicationRequest, Adjudication.scala 1-194; datasets validate-manifest.sh, schemas, samples; most module test suites (item 10 only partly covered).

TEST EVIDENCE CONSIDERED: none pasted; the template cites Phase 10 check-04. No test was run.
FILES CREATED: none. FILES MODIFIED: none.
COMMANDS RUN: 62 read-only Read, Grep and Glob calls, listed by the reviewer.
ASSUMPTIONS: real ORCID root start tags are longer than 512 characters (not counted); CanonicalBuilder clusters works by work ID as its scaladoc says.
RISKS: B02b-1 becomes a real privacy leak if the excerpt limit is raised, and the test would not catch it. The gaps above remain unreviewed.
MANUAL ACTION REQUIRED: none for 02b. B02b-2 needs a key-set version bump and a fresh gold-set evaluation. The R9 escalation for B02-1 and B02-2 still applies.
NEXT GATE: owner repair (hadoop-engineer: B02b-1, 4, 5, 6, 8, 11; entity-resolution-engineer: B02b-2, 7, 9; dataset-engineer: B02b-3; domain-engineer: B02b-10), then re-review.
