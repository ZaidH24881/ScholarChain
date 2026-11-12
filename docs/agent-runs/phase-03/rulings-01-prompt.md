Rulings on Phase 3:

Use the factory-engineer agent to add datasets/scripts/validate-manifest.sh and datasets/scripts/test-validate-manifest.sh to the approved-scripts table (dataset-engineer may run them). Download and sample-fetch scripts remain human-run only. Edit tool only; run the validator. Then have dataset-engineer run both scripts and report the output.
Subsets: accept the smoke subset (pvldb and sigmod) and the functional subset (articles and conference papers 2015–2024).
OpenAlex: use the API with a free key stored in AWS Secrets Manager; no full snapshot.
Crossref: the regular API is sufficient for subset DOIs; no bulk download.
ORCID: summaries only. Approved: ingestion drops email and address elements.
Abstracts: keep OpenAlex abstracts in raw data; exclude Crossref abstracts. No abstracts in repository samples.
Semantic Scholar: excluded from the project.
Real public names and ORCID iDs in samples are acceptable (CC0); no emails or contact details.
Have dataset-engineer update the manifest to reflect rulings 2–8.
Use the test-engineer agent to investigate why AwsLiveExclusionTripwireSuite prints “1 failed, 0 total” while the summary says 0 failed, and fix it if it hides a real failure.
Do not commit. Do not start code review yet.
