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

## Round 2 (re-review, P17-R7): pending
To cover the repairs (repair-log.md), the generated releases/release-manifest.json and .md, and the live-session outputs.
