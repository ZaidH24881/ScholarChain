# Phase 03 — Work order 06 — dataset-engineer: apply rulings 2–8, run the manifest validator and its test

Authority: human rulings in `docs/agent-runs/phase-03/rulings-03.md`. Your previous report: `docs/agent-runs/phase-03/work-order-01-report.md`. Script authority: work order 04 (factory-engineer) added `datasets/scripts/validate-manifest.sh` and `datasets/scripts/test-validate-manifest.sh` to the script-authority table with you as executor. Your writes must stay under `datasets/**`.

## 1. Update the manifest, scripts, schema notes, and samples (rulings 2–8)

- **Ruling 2, subsets.**
  - Record the accepted smoke subset (pvldb and sigmod) and the functional subset (article and inproceedings, 2015 to 2024) as approved, with the approval date and the rulings file as the reference.
  - Remove any "proposed" or "pending" wording.
  - Counts stay `unknown` with a reason until a full dblp download is measured.
- **Ruling 3, OpenAlex.**
  - Access is the API with a free key. No full snapshot: remove or disable every snapshot or full-download path for OpenAlex in the manifest and in `fetch-openalex.sh`.
  - The key lives in AWS Secrets Manager. The manifest records only a placeholder reference, for example `secret_ref: arn:aws:secretsmanager:<region>:<account>:secret:<name>` (a documented placeholder) or a config key name. It never records a value.
  - Scripts stay human-run. If `fetch-openalex.sh` needs the key, it reads it from an environment variable that the human sets. The script never prints or logs the key, and never writes it to disk. Document the variable name. Do not read any secret yourself.
  - Update the size and integrity fields to reflect API retrieval.
- **Ruling 4, Crossref.**
  - Access is the REST API for subset DOIs. No bulk file: remove the torrent and Requester Pays paths from the manifest and the scripts.
- **Ruling 5, ORCID.**
  - Use the summaries file only. Remove the activities archives from scope.
  - Record that ingestion must drop email and address elements, as human-approved on 2026-11-12. The schema note must list the exact elements to drop, so the hadoop-engineer normalizer can implement it.
- **Ruling 6, abstracts.**
  - OpenAlex: abstracts (`abstract_inverted_index`) are retained in the raw zone.
  - Crossref: abstracts are excluded at ingestion.
  - Repository samples contain no abstracts. Verify that this holds for every sample file.
- **Ruling 7, Semantic Scholar.**
  - Excluded from the project. Remove its manifest entry, `datasets/scripts/fetch-semantic-scholar.sh`, and `datasets/schemas/semantic-scholar.md`.
  - Remove references to it elsewhere under `datasets/**`, except for a short note in the manifest's exclusion record if you add one.
- **Ruling 8, samples.**
  - Public names and ORCID iDs are acceptable under CC0.
  - Verify that no sample contains an email address, postal address, phone number, or other contact detail. Report the command you used and its output.
- Make sure `validate-manifest.sh` and `test-validate-manifest.sh` still match the updated manifest. For example, if the validator expects a Semantic Scholar entry or a minimum number of enrichment datasets, three required enrichment datasets (OpenAlex, ORCID, Crossref) remain. Keep the test's mutation cases meaningful.
- Do not run any `fetch-*.sh` or `make-samples.sh` script. Those stay human-run only (ruling 1).

## 2. Run the validators (ruling 1)

After your last edit, run exactly these, each without a pipe, followed by `echo "EXIT=$?"` (the shell is zsh):

```
bash datasets/scripts/validate-manifest.sh
bash datasets/scripts/test-validate-manifest.sh
```

Paste the real full output, or the tail if it is long. If either fails, fix the manifest or the script under `datasets/**` and run both again. If the guard refuses either command, stop and report the exact guard message. Do not work around it.

Also run `bash -n` on every remaining script under `datasets/scripts/`.

## Report

Use your report contract. Include:
- a ruling-by-ruling summary of the changes, citing file paths;
- the files deleted;
- the real validator and test output with exit codes;
- the result of the contact-detail and abstract scans;
- any remaining unresolved dataset questions.
