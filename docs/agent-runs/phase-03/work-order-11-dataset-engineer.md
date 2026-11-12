# Phase 03 — Work order 11 — dataset-engineer: OpenAlex API licence citation (M1), full-download refusal (minor 7), time-limit override (minor 8)

Authority: `docs/agent-runs/phase-03/rulings-07.md` item 1. Review: `docs/agent-runs/phase-03/review-01-report.md`. Your writes must stay under `datasets/**`.

**Control rule 12 applies.** If a hook or permission refuses a command, stop and report it verbatim. Do not retry in another form. You must not run `validate-manifest.sh`, `test-validate-manifest.sh`, any `fetch-*.sh`, or `make-samples.sh`. Dataset validation is human-run, and the human will rerun both scripts after you finish.

## 1. M1: cite the OpenAlex API data licence (option a)

The orchestrator fetched candidate pages with WebFetch on 2026-11-12:

- **https://help.openalex.org/access/pricing/** (last updated 2026-11-03). It says: "Every record is released under a CC0 public-domain license" and "All OpenAlex data is free". The same page lists the API as a free access route: "through the API ($1 of usage a day, free)". It also says paid plans sell services, not data. This is the citation to use for API data.
- **https://openalex.org/about.** It says: "Our data is CC0, our code is open source, and our governance is transparent." It does not name a channel. Use it as a supporting citation.
- These pages have no licence statement: https://help.openalex.org/access/, https://help.openalex.org/, https://help.openalex.org/access/snapshot/, and https://help.openalex.org/api/authentication/.

Change the manifest's OpenAlex `license` block:
- Set `terms_url` (and `verification_url`) to the pricing page.
- Keep `text_url` as the CC0 legal code. Either keep the LICENSE.txt link, labelled as the snapshot-bucket copy of the legal text, or use the canonical creativecommons.org legalcode URL. Say which you chose.
- Rewrite `notes` so that each claim cites its page.
  - Quote the pricing-page sentence. Do not add any claim beyond what the pages say.
  - Record that the pricing page does not name the API in the same sentence as the licence. The licence statement covers "every record"; the API is listed on the same page as a free access route.
- Update `datasets/schemas/openalex.md` line 5 to match, with the citation.
- Re-fetch the pricing page yourself with a bounded, read-only `curl` to confirm the quoted sentence before you cite it.
  - If the sentence is not there, or the page has changed, do not cite it. Apply option (b): mark the API licence scope `unknown` with a `_reason`, and report the discrepancy.
  - If the guard refuses the curl, stop and report (rule 12). Do not cite unverified text.

## 2. Minor 7: refuse a full download before any network call

- `datasets/scripts/fetch-dblp.sh` must check `--full` and the approval flag, and refuse (exit 3), **before any network call**. Today it makes three small requests first: the MD5 file, the DTD, and a HEAD request. Check the other fetch scripts and `lib/common.sh` for the same ordering problem, and fix them the same way.
- Add test cases to `datasets/scripts/test-validate-manifest.sh` that run each fetch script with `--full`, and without `--i-have-human-approval` where that flag applies, and assert two things:
  - exit status 3;
  - **no network call**. For example, put a stub `curl` first on `PATH` inside the test's own temporary directory; the stub records any call and fails. Or use another method that proves no network access happened.
- The test must not touch the network and must not write into the repository.
- Cover dblp and ORCID, which have gated full downloads, and OpenAlex and Crossref, which have no full mode and must refuse `--full`.
- You cannot run the test. Check it with `bash -n` and by reading it. The human runs it.

## 3. Minor 8: make the time-limit override match the comment

`datasets/scripts/lib/common.sh:19-20`: the comment says raising the time ceiling "needs a manifest change", but `SC_CURL_MAX_TIME` from the environment can raise it. Make the code and the comment agree. Preferred: the environment may lower the limit but never raise it above a ceiling recorded in the manifest or the script. Add a test case that an over-ceiling value is clamped or refused, offline.

## Verify and report
- Run `bash -n` on every changed script.
- Make no sample changes. Sample SHA-256 values must be unchanged.
- In your report:
  - give the exact manifest and schema diff for M1, with each quoted page sentence and its URL;
  - list the new test cases and what each asserts;
  - give the expected human-run results: the validator line and the new test count.
- Use your report contract.
