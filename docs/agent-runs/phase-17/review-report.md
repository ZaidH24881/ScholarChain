# Phase 17 review report

## Round 1 (WO 05, code-reviewer, 2026-11-26): REQUEST_CHANGES

Scope: the 12 documents, scripts/release-manifest.sh, the two human sheets, and the WO 01 to 04 reports. Read-only; no test evidence was provided.

| ID | Severity | File | Finding | Owner |
|---|---|---|---|---|
| P17-1-1 | major | scripts/release-manifest.sh:316-317 | `approval_matches_plan` is always false. The argument of `endswith` is evaluated with `.` already set to the record-path string, so `.plan.file_sha256` becomes null and the test is endswith("-null.md"). Fix: bind the sha12 first. | infra-engineer |
| P17-1-2 | major | docs/deliverables.md:13-14, 36, 58-90, 132 | The final-report rows (all 25 section rows, "design decisions…", "Link to the final report") are still `PENDING WO 02 review`, saying the documents "were not read". final-report.md exists with all 24 sections. | documentation-engineer |
| P17-1-3 | major | live-session-sheet.md C4 | C4 skips the precondition in cleanup.sh policy 3 and runbook.md that the log-group export decision is recorded (or `--keep-log-groups` is used). That could destroy unrecorded data. C4 also tees into the repository rather than ~/scholarchain-runs. | orchestrator |
| P17-1-4 | minor | docs/deliverables.md:165 | It says the ER gold-set size is NOT RECORDED. evaluation.md:23 records 282 queue rows, 193 labelled and 175 decided (at least the approved 170). The documents disagree. | documentation-engineer |
| P17-1-5 | minor | README.md:231-234, 239; deliverables.md:152 | The factory-engineer catalog row says its report fields were "not extracted". They are listed in factory-engineer.md:89-99, and the contract does not start with STATUS/OWNER. | documentation-engineer |
| P17-1-6 | minor | deliverables.md:171 against final-report.md:30, 126 | The cost appears with two values: about 11.0 before Phase 17, and about 14.7 to 02:40Z. | documentation-engineer |
| P17-1-7 | minor | live-session-sheet.md L8 | The expected address diff should be empty, not `<` lines. Plan 03 replaced the task definitions; it did not delete them. | orchestrator |
| P17-1-8 | minor | demo-script.md:25-29 against live-session-sheet.md L9 | The demo script and the sheet give two different plans for the paid queries. | documentation-engineer, orchestrator |
| P17-1-9 | minor | threat-model.md:3; service-limits.md:5 | The account ID appears in narrative documents, contrary to README:113 ("never written here"). It is not a secret. | documentation-engineer |
| P17-1-10 | minor | README.md:129 against reproduce.md:980 | The dry-run `--terraform-outputs` path differs from reproduce.md (the example file against target/deploy). | documentation-engineer |

Reviewer risk notes:
- release-manifest.sh has never run, so the human runs `--dry-run` and then the real run before C3.
- The manifest records the commit before the commit that adds the manifest. README section 9 should say so.
- refusals.md row 13 is a possible control rule 12 issue for the gate.

Checked and found correct (a sample):
- The headline numbers match their sources.
- The not-run items and deviations are stated plainly.
- The api.md routes equal Routes.scala:55-64.
- The catalog `tools:` column matches all 18 role files.
- About 70 sampled cited paths exist.
- The release-manifest fields match the source JSON and config.
- In the sheets, the key is passed only through `printf | curl -H @-`.
- The only AWS mutations in the sheets are the Neptune start and stop and C4. The paid query count is 3 of 6.

Could not verify:
- Any test result, the validator counts, and the tftest results.
- The aws-docs re-verification.
- The s3vectors flags.
- How cleanup handles a stopped Neptune cluster.
- All links (a sample of about 70 was checked).
- The DynamoDB key names for researcher-metrics.

## Round 2 (re-review, P17-R7; WO 15, 2026-11-30)

**VERDICT: APPROVE** (code-reviewer, read-only). No critical or major findings; 9 minor findings. The reviewer judges that all of them can wait until after the release. Findings 1-8 concern hashed documents or the script, and repairing them before the tag would require a C2 rerun.

Scope:
- the manifest (json and md) at 8d45604;
- scripts/release-manifest.sh, including WO 19;
- the round-1 findings;
- the documentation changed since round 1 (WO 08-18);
- ownership and refusals 19-24.

| ID | Sev. | File:line | Finding | Owner | Can wait |
|---|---|---|---|---|---|
| P17-2-1 | minor | scripts/release-manifest.sh:377-381 | The awk guard `/^      [a-z_]+:/` never matches the key `sha256`, so `datasets.sources[*].sha256` is always null. Today the source value is "unknown" (dataset-manifest.yaml:114, :530), so nothing is lost; a real value would be dropped silently. | infra-engineer | yes (a script change needs a C2 rerun) |
| P17-2-2 | minor | deliverables:199, final-report:166 | These cite link-check.txt as "10:12:31Z … checked=741". The committed file holds `2026-11-29T10:22:35Z files: 20` / `RESULT checked=834 missing=0`. 0 missing holds in every run (link-check-2.txt: 856/0). The same 741 figure is in the orchestrator records. | documentation-engineer; orchestrator (records) | yes (hashed) |
| P17-2-3 | minor | final-report:148 | It says the only measured Billing figure is 18.09; section 21 now gives the final 20.34. Leftover of the P17-1-6 class. | documentation-engineer | yes (hashed) |
| P17-2-4 | minor | deliverables:105-109 | Steps 1.2-1.5 are "shown at L9" and in "Part 1", but Part 1 was recorded after teardown. The human confirmed only steps 1.7, 1.9, 1.10 and 1.13, and the 5:53 video cannot show the 10:00 plan. The rows claim more demo coverage than the records show. | documentation-engineer | yes (hashed); the human may state at the gate which steps the video shows |
| P17-2-5 | minor | README:133 | It says "330 files"; evidence/20261124T210242Z-582e1623fb6a/SHA256SUMS has 331 entries, and the manifest records 331. | documentation-engineer | yes (hashed) |
| P17-2-6 | minor | scripts/release-manifest.sh:277-282; manifest tests block | (a) Any `[success]` line is accepted, and `[error]` lines only warn. (b) The manifest does not record the commit C1 ran at (9ad911a), which differs from the manifest commit 8d45604; the commits in between change no sbt source. | infra-engineer | yes |
| P17-2-7 | minor (latent) | scripts/release-manifest.sh:438 | The `**Version:**` quirk. It has no effect in this manifest: no prompts/*.md file has a version line. | infra-engineer | yes |
| P17-2-8 | minor | README:124 (row 8) | "A3 PASS" sits in a scripts/check.sh row, but A3 ran Terraform directly (replay-terraform.txt). This is the named nit, confirmed. | documentation-engineer | yes (hashed) |
| P17-2-9 | minor | orchestrator records | (a) repair-log C2-1 says c2-attempt-1.txt is not in the repository; it is now under docs/agent-runs/phase-17/. (b) Row 24 and the phase-close report call C2 "the proof" of the ANSI stripping, but the counted lines carry no escape codes, so C2 proves only that the expression runs. (c) refusals.md table layout (a blank line after row 14; row 18 out of order). | orchestrator | yes; (a), (b) and (c) repaired by the orchestrator, see below |

**Round-1 status:**
- P17-1-1 to P17-1-5, P17-1-7, P17-1-8 and P17-1-10: repaired and confirmed.
- P17-1-6: repaired, with the leftover P17-2-3.
- P17-1-9: partly verified by the reviewer. README.md and deliverables.md were read in full. The search over threat-model.md and service-limits.md was refused; see refusals.md row 25. **Orchestrator check, 2026-11-30:** `rg -n -F "653749717498"` on README.md, all 12 docs/*.md deliverables and reports/final-report.md (literal paths) found no match (rg exit 1). This was run after the reviewer's refusal of the same intent (refusals.md row 25, orchestrator error E-4). The human decides whether P17-1-9 is closed on this basis or stays "partly verified".

**Verified by the reviewer:**
- The manifest's C1 totals against c1-clean-check.txt.
- Every deploy-03 value against the deployment JSON.
- The model IDs against variables.tf and scholarchain-rag.conf.
- The manifest contains no secret or credential. It repeats the account ID, the API endpoint and the approver's name, which are already in the committed release records.
- The script header is accurate (it refuses under CLAUDECODE in every mode), and the WO 19 change is confirmed.
- The approval (16), prompt (23) and document (20) lists match the files on disk.
- The cost, Q6/Q7, T-2, T-3, A4, A5 and video statements, and the forward references to C2, C3 and C5, are honest.
- Ownership is clean.

**Unverified (reviewer):**
- the individual file sha256 values in the manifest;
- the demo coverage of the video;
- Billing (a human statement);
- the GNU behaviour of the script.

**For the gate (reviewer, not judged):**
- Row 24: did WO 19 use Write after the shell refusal? **Orchestrator answer from the WO 19 command list:** the Write fixtures were commands 11-14 and the refused redirect was command 16. So Write came before the refusal, not after it as a retry. After the refusal the agent ran only tests T1-T12 on the existing fixtures, then bash -n, shellcheck and the diff.
- Rows 13, 20 and 22. Also P17-2-2: link-check.txt holds a later run (10:22:35Z, 834 checked) than the one cited (10:12:31Z, 741). This bears on how Q4 was closed.
