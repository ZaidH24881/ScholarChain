# Work order 33: storage-engineer, S3 Vectors empty-list fix (P15-R18)

Authority: P15-R18 and the human's decisions (human-rulings.md). Basis: work-order-32-report.md. Read common-rules.md first. Time-box 60 minutes of editing. modules/storage only. NO SBT until the orchestrator grants the slot; end your report with STATUS: BLOCKED-ON (owner orchestrator, sbt slot), never COMPLETE, so that no stop hook starts sbt. Read for files, single plain searches; a refusal ends that line.

1. S3Vectors.scala: omit researcherIds, topicIds, institutionIds when empty; `fromMap` reads the absent keys as empty; subjectIds stays required; metadata version unchanged (baked vectors with `[]` stay readable). Check every consumer of those keys and every filter for absent-vs-empty differences.
2. StoreCommands.scala: one LOAD_DETAIL line per failed or partial index with the reject count per reason and the first reject's bounded detail. Keep the LOAD and LOAD_RESULT formats that load-stores.sh parses (read sc_parse_load_log).
3. fake/InMemoryGraphVectors.scala: putVectors refuses an empty list value; `restore` unchanged.
4. GraphVectorAwsLiveSuite: the two S3 Vectors tests fail with the AWS error message; they write exactly three `aws-live-<uuid>` vectors and delete exactly those, also on failure. Say which two test names. Nothing else in the suite changes.
5. Tests: no toMap value is an empty list for any of the five kinds; a full load of all five kinds through the stricter fake (must fail on the old code); fromMap with absent and with `[]`; LOAD_DETAIL lines. Update the two tests that assert the old rule, with the reason.
6. The stale 7200 s comment in scholarchain-store-load.conf (P15-1-6 / P15-2-5) may be corrected. Do not raise max-rejects.
Report: files, signatures changed, the exact sbt commands you need (narrow), the human's probe command (only the two live tests, env variable names, credentials from the exported chain), and what remains inferred.
