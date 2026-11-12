# Phase 03 — Work order 11b — dataset-engineer: rerun of work order 11 (OpenAlex licence citation, minors 7 and 8)

Authority:
- Human decision on 2026-11-12, recorded here: "Decision for work order 11: (b). Accept the orchestrator's WebFetch result. Have dataset-engineer cite both https://help.openalex.org/access/pricing/ and https://help.openalex.org/access/overview/ ... Then complete the licence citation and the fetch-script fixes (minors 7 and 8). Stop after that ..."
- `rulings-07.md` item 1.

Background: your first attempt is recorded in `work-order-11-report.md`, including your fix plan. Your writes must stay under `datasets/**`.

**Control rule 12 applies.**
- If a hook or permission refuses anything, stop and report it verbatim. Do not retry in another form.
- Do NOT re-fetch the OpenAlex pages. Under option (b) the human accepted the orchestrator's WebFetch as the verification.
- Do not run or replicate `validate-manifest.sh`, `test-validate-manifest.sh`, any `fetch-*.sh`, or `make-samples.sh`. The human reruns the validators after you stop.

## 1. M1: cite the OpenAlex licence for API data

The orchestrator verified these pages with WebFetch on 2026-11-12, and the human accepted that as the verification:

| URL | Last updated | Verified sentence (quote exactly) |
|---|---|---|
| https://help.openalex.org/access/overview/ | 2026-11-03 | "However you get it, all the data is free and open under CC0." The page's description lists the access ways as "website, API, CLI, agents, snapshot, sync, fulltext, Unpaywall". |
| https://help.openalex.org/access/pricing/ | 2026-11-03 | "Every record is released under a CC0 public-domain license" and "All OpenAlex data is free". The page also lists the API as a free access route. |

In `datasets/dataset-manifest.yaml`, OpenAlex `license` block:
- `terms_url`: the overview page, which is the statement that covers every access path.
- Add the pricing page as a second citation, for example `additional_terms_urls`, or inside the notes.
- `verification_url`: the overview page. Record `verified_by: "orchestrator WebFetch, accepted by human ruling (work order 11b)"` and `verified_on: "2026-11-12"`.
- `text_url`: the CC0 legal code. State which URL you use.
- Rewrite `notes` so that every claim cites its page, quoting the sentences above exactly. Remove or replace the unsourced sentence "OpenAlex data is CC0 whether read through the API or the snapshot" with the cited overview quote.
- If the validator checks licence fields, make sure the new structure still satisfies it, or update the validator and its test consistently.

Update `datasets/schemas/openalex.md` (line 5) to match, with both citations.

## 2. Minor 7: refuse a full download before any network call

Carry out the plan from your first report:
- Add an offline early gate in `lib/common.sh`, called right after argument parsing and before `sc_prepare_out_dir` and any network call.
- Fix both `fetch-dblp.sh` (lines 72–85 run the MD5 fetch, the DTD fetch, and a HEAD request before the gate) and `fetch-orcid.sh` (line 66 fetches figshare before the gate at line 88).
- `fetch-openalex.sh` and `fetch-crossref.sh` already refuse `--full` during parsing. Confirm that.
- Add test cases to `test-validate-manifest.sh`. For each of the four fetch scripts, run it with `--full` (and without `--i-have-human-approval` where that flag applies) and assert:
  - exit status 3;
  - no network call. Use a stub `curl` placed first on `PATH` inside the test's own `mktemp` directory; the stub records any call and fails.
- The tests must not touch the network or write into the repository.

## 3. Minor 8: make the time-limit override match the comment

- Replace the full-mode `SC_CURL_MAX_TIME` overrides (7200 in fetch-dblp, 86400 in fetch-orcid) with named script constants.
- An environment `SC_CURL_MAX_TIME` above the bounded ceiling (60 s), or a non-integer value, is refused. Lowering it is allowed.
- Make the `common.sh` comment match.
- Add offline test cases: an over-ceiling value is refused, a non-integer is refused, and a lower value is accepted.

## Stop and report
- Run `bash -n` on every changed script. Make no sample changes: sample SHA-256 values must be unchanged.
- Then stop. Do not start anything else.
- Report under your contract, including:
  - the exact manifest and schema diff for M1;
  - the list of new test cases and what each asserts;
  - the expected human-run results: the validator OK line and the new total test count.
