# Phase 03 — Work order 08 — dataset-engineer: ORCID rulings 2 and 3, carry-overs

Authority: `docs/agent-runs/phase-03/rulings-04.md`. Your previous report: `docs/agent-runs/phase-03/work-order-06-report.md`. Your writes must stay under `datasets/**`.

## Changes
1. **Ruling 2.** Institution city, region, and country (`common:organization/common:address`) are kept as affiliation evidence. Ruling 5's "address" means personal address elements only (`address:addresses`, `address:address` under `person:person`).
   - State this explicitly in `datasets/schemas/orcid.md` and in the manifest's ORCID entry.
   - Remove unresolved question 1 from `unresolved_questions`.
2. **Ruling 3.** Add `history:verified-email` and `history:verified-primary-email` to the ORCID ingestion drop list, in both the manifest's `ingestion_drops` and the orcid.md "Ingestion drops" section, with element names and namespace URIs.
   - Remove unresolved question 2.
   - Do not modify the committed sample files. They are byte-exact raw extracts with recorded SHA-256 values; the drop applies at ingestion, as it does for the empty email elements.
3. **Carry-overs.** Replace unresolved questions 3 and 4 with deferred items:
   - The full dblp download and subset counts are deferred to the Hadoop phase.
   - The OpenAlex key creation and budget measurement are deferred to the first data-fetch phase.
   - Cite `rulings-04.md` as the reference.
4. If the validator or its test checks `ingestion_drops` or `unresolved_questions`, update them so they stay meaningful. If you change a check, add a mutation case for it.

## Verify
- Run `bash -n` on every changed script.
- Try `bash datasets/scripts/validate-manifest.sh` and `bash datasets/scripts/test-validate-manifest.sh` once each. The guard will probably still refuse them, because the human has not yet approved the guard change. If it does, quote the refusal and run your visible inline replicas as before. No other workaround.
- Use your report contract.
