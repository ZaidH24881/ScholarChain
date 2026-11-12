# Phase 03 — Work order 11b — dataset-engineer report (done; awaiting the human-run validators)

STATUS: COMPLETE (`bash -n` only). No refusals; no page re-fetch; no validator, fetch, or sample run.

Orchestrator verification:
- All 8 sample SHA-256 values are unchanged.
- The unsourced sentence "whether read through the API or the snapshot" no longer appears in the manifest or in openalex.md (0 matches).
- The OpenAlex `terms_url` and `verification_url` point to https://help.openalex.org/access/overview/.
- `verified_by` records the orchestrator's WebFetch as accepted by the human.
- `manifest_version` is 2.2.0.
- `git status` shows no new writes outside `datasets/**`; the other modified files come from earlier accepted work orders.

## M1
- The OpenAlex licence now cites:
  - the overview page: "However you get it, all the data is free and open under CC0.";
  - the pricing page: "Every record is released under a CC0 public-domain license" and "All OpenAlex data is free".
- `text_url` stays as LICENSE.txt, the CC0 legal code. The notes say it is not the scope citation.
- `schemas/openalex.md` is now at 2.0.1 with both citations.
- The validator's HTTPS check now also covers `additional_terms_urls`.

## Minor 7
- New `sc_full_preflight` in `common.sh`. `fetch-dblp.sh` and `fetch-orcid.sh` call it right after argument parsing, so a `--full` request without approval exits 3 before any directory is created or any network call is made.
- `fetch-openalex.sh` and `fetch-crossref.sh` were confirmed to already refuse `--full` during parsing.
- `sc_full_gate` is kept as defence in depth. `SC_FULL_APPROVED` is reset when `common.sh` is sourced, so the environment cannot set it.

## Minor 8
- New `SC_BOUNDED_MAX_TIME=60`. An environment `SC_CURL_MAX_TIME` must be an integer from 1 to 60; any other value (empty, non-integer, five or more digits, 0, or above 60) exits 2.
- The full-mode limits are now named constants:
  - `DBLP_FULL_MAX_TIME=7200`
  - `ORCID_FULL_MAX_TIME=86400`
- These limits are used only through `sc_curl_get_full`, which requires the full-mode gate's approval in the same process.

## New test cases (12, offline, stub curl on PATH in mktemp)
1. A non-HTTPS `additional_terms_urls` entry is detected.
2. A control case proves the stub intercepts curl (`--max-time 60`).
3. For each of the four fetch scripts, `--full` without approval exits 3 with an empty curl log and no output directory (four cases).
4. `SC_CURL_MAX_TIME` values 61, 7200, abc, and 0 each exit 2 before any call (four cases).
5. A value of 30 is accepted and used.
6. No inline numeric `SC_CURL_MAX_TIME=` override exists in the dataset scripts.

## Expected human-run results
- validate-manifest.sh: "OK: 4 datasets, 8 samples, 199067 bytes of samples, 10 sample links"
- test-validate-manifest.sh: "45 passed, 0 failed"

## Risks
- The manifest has not been parsed since this edit; the human run will check it.
- The stub depends on `env -u` and `chmod +x` working in mktemp.
- `make-samples.sh` now also refuses an out-of-range `SC_CURL_MAX_TIME`, which is intended.
