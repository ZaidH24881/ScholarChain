# Phase 03 — Review 02 — code-reviewer: scoped re-review of M1 and the review 01 minor fixes

Authority: `docs/agent-runs/phase-03/rulings-07.md` item 6. Your previous review is `review-01-report.md`. You are read-only and have no shell, so the evidence is pasted below.

Use fresh context: verify against the files, not against the agents' reports.

## Scope (only these)

| Finding | Fix work order | Report | Files |
|---|---|---|---|
| **M1**: OpenAlex API licence uncited | 11b | `work-order-11b-report.md` | `datasets/dataset-manifest.yaml` (OpenAlex `license` block, `documentation_urls`, header, version 2.2.0); `datasets/schemas/openalex.md` lines 4–11; `datasets/scripts/validate-manifest.sh` (HTTPS check for `additional_terms_urls`) |
| **Minor 1**: strict researcher-ID version | 12 | `work-order-12-report.md` | `modules/core/src/main/scala/scholarchain/core/Ids.scala`, `Validation.scala`; tests in `StableIdSuite.scala`, `ValidationSuite.scala` |
| **Minor 2**: unknown JSON keys rejected | 12 | same | `Records.scala` (`@allowUnknownKeys(false)`), `Json.scala`; `StrictDecodingSuite.scala`, `WireContractSuite.scala` |
| **Minor 3**: WorkRecord content-hash preimage | 12 | same | `StableHash.scala` (`WorkContentHash`), `Validation.scala`; `Fixtures.scala`, `wire/work-record.json` |
| **Minor 4**: AnswerResponse summary hash | 12 | same | `Validation.scala`; `Fixtures.scala`, `wire/answer-response.json` |
| **Minor 9**: frozen examples for 7 more records | 12 | same | `src/test/resources/wire/` (8 new files), `WireContractSuite.scala` |
| **Minor 6**: dataset-engineer role file | 13 | `work-order-13-report.md` | `.claude/agents/dataset-engineer.md` step 4 |
| **Minor 7**: full-download refusal before any network call, plus a test | 11b | `work-order-11b-report.md` | `datasets/scripts/lib/common.sh`, `fetch-dblp.sh`, `fetch-orcid.sh`, `test-validate-manifest.sh` |
| **Minor 8**: time-limit override consistent with its comment | 11b | same | `datasets/scripts/lib/common.sh`, `fetch-dblp.sh`, `fetch-orcid.sh`, `test-validate-manifest.sh` |

**Out of scope:** minor 5 is deferred to the entity-resolution phase (rulings-07 item 4). Do not repeat other review 01 items unless a fix made them worse.

## Questions to answer for each finding
1. Is it fixed as the ruling required? Yes, no, or partly, with the file and line.
2. Do the tests fail if the fix is removed? Flag tests that would pass anyway.
3. Did the fix introduce a regression or a new defect?

Specific checks:
- **M1:**
  - Every licence claim in the OpenAlex block and in openalex.md cites a URL.
  - The quoted sentences exactly match the verified quotes in `license-verification.md` and in the orchestrator's verification for work order 11b (table in `work-order-11b-dataset-engineer.md` §1).
  - No unsourced scope claim remains.
- **Minor 2:** strictness covers every nested record type and helper. Free-form string maps still accept any key.
- **Minor 3:** check that the formula is unambiguous: length-prefixed, with explicit Option markers. Also say whether leaving out normalizedTitle and venueId is a gap for provenance.
- **Minor 7:** the four `--full` tests prove that no network call happened. Check whether the stub-curl control case makes that proof sound, and whether any path reaches curl through something other than `PATH`, such as an absolute `/usr/bin/curl`.
- **Minor 8:** check that `SC_FULL_APPROVED` cannot be set from the environment, and that `sc_curl_get_full` is the only place the long full-download time limits are used.
- **Rulings:** schema versions stay v1 (rulings-05 item 3). No sample file changed.
- **Ownership:** each file was written only by its owner.

## Evidence (pasted by the orchestrator)
- **`sbt -batch check`**, run by the orchestrator at 03:49–03:50:07 on 2026-11-12, after the last core change: EXIT=0.
  - core "Passed: Total 201, Failed 0, Errors 0, Passed 201": StableIdSuite 21, ValidationSuite 22, StrictDecodingSuite 6, WireContractSuite 103, SerializationSuite 33, ConfigLoaderSuite 16.
  - contracts "Passed: Total 4, Failed 0".
  - markTestRun updated the marker.
  - Afterwards, `find modules tests project build.sbt .scalafmt.conf -type f -newer .claude/.last-test-run -not -path '*/target/*'` returned nothing, so no source changed after that run.
- **Independent hash recomputation** (Python hashlib by the orchestrator), matching the frozen files:
  - work-content/v1 preimage: `12#28:scholarchain/work-content/v14:DBLP24:conf/example/Example202433:Example Distributed Systems Paper1:14:20241:120:10.1234/example.20241:01:211:Ada Example9:Bo Sample`
  - its hash: `sha256:69095ca41335b3f72ca15509c98c9a2adf01cd833dd9e314e4fc30b65b48b8da`
  - summary hash: `sha256:9d0534e7ef5ab50eee1cd16a1ace706019f8f780f190d39fe09969fe1ce08c61`
- **Dataset validation, run by the human after work order 11b:**
  - `human-validate-manifest-2.txt`: "OK: 4 datasets, 8 samples, 199067 bytes of samples, 10 sample links"
  - `human-test-validate-manifest-2.txt`: 45 PASS lines, "45 passed, 0 failed"
- **OpenAlex page verification** (orchestrator WebFetch, 2026-11-12, accepted by the human as option (b)):
  - https://help.openalex.org/access/overview/ (updated 2026-11-03): "However you get it, all the data is free and open under CC0."
  - https://help.openalex.org/access/pricing/ (updated 2026-11-03): "Every record is released under a CC0 public-domain license" and "All OpenAlex data is free".
- **Agent-system validator** after work order 13: exit 0. Hooktest "57 passed, 0 failed"; "335 shell-level passes, 0 shell-level failures".
- **Sample SHA-256 values:** all 8 are unchanged since work order 01.

## Report
- Verdict: APPROVE or REQUEST_CHANGES.
- A table of each scoped finding with its status: Fixed, Partly fixed, or Not fixed.
- Blocking (major) findings first, then minor ones, each with the file and line, the evidence, and the owning agent.
- Name anything you could not verify without a shell.
