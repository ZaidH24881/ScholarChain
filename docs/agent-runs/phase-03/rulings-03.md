# Phase 03 — Human rulings (relayed to the orchestrator on 2026-11-12)

Transcribed from the human's message in the Phase 3 orchestrator session.

1. **Script authority.** factory-engineer adds `datasets/scripts/validate-manifest.sh` and `datasets/scripts/test-validate-manifest.sh` to the script-authority table, with dataset-engineer as executor. Download and sample-fetch scripts stay human-run only. Use the Edit tool only, then run the validator. dataset-engineer then runs both scripts and reports the output.
2. **Subsets.** Accept the smoke subset (pvldb and sigmod) and the functional subset (articles and conference papers, 2015 to 2024).
3. **OpenAlex.** Use the API with a free key stored in AWS Secrets Manager. No full snapshot.
4. **Crossref.** The regular REST API is enough for subset DOIs. No bulk download.
5. **ORCID.** Summaries only. Approved: ingestion drops email and address elements.
6. **Abstracts.** Keep OpenAlex abstracts in raw data. Exclude Crossref abstracts. No abstracts in repository samples.
7. **Semantic Scholar.** Excluded from the project.
8. **Samples.** Real public names and ORCID iDs in samples are acceptable (CC0). No emails or contact details.
9. dataset-engineer updates the manifest to reflect rulings 2 to 8.
10. test-engineer investigates why `AwsLiveExclusionTripwireSuite` prints "1 failed, 0 total" while the summary says 0 failed, and fixes it if it hides a real failure.
11. Do not commit. Do not start code review yet.
