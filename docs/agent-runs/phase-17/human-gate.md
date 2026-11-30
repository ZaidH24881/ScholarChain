# Phase 17 human gate: documentation, final review, release

Date: 2026-11-30
Decision: ACCEPTED

## Release
- Reviewed commit: 8d45604bf98a54a244a7448f186d3aa63d4d4a18 (WO 19 fix, pushed). Release manifest written by C2 at that commit: releases/release-manifest.json sha256 0a4015cea10d32929d1ab7a7889b735ef875a6fc7e14330c963686ca015c5d22; releases/release-manifest.md sha256 628feacec6f8f273eea4cfd82e60e553d347fca88132ad15ac0f4a56e5a3e220.
- Final tag phase-17 on the manifest commit; git log 8d45604..phase-17 shows exactly one commit. Repository: https://github.com/ZaidH24881/ScholarChain (private, A7).

## Gate checklist
- Clean checkout passes sbt check (C1): MET. Fresh clone from origin at 9ad911a, porcelain 0, 1991 tests: 1990 passed, 0 failed, 1 skipped; c1_exit=0 (c1-clean-check.txt). Test-engineer verdict PASS (WO 14).
- Release manifest (C2): MET on attempt 2 at 8d45604: every step OK, check-log totals match C1, evidence directories 3 with not_verified 0, c2_exit=0. Attempt 1 at f457492 failed at check-log (BSD sed, script line 255); fixed by WO 19. Both logs kept (c2-attempt-1.txt, c2-attempt-2.txt).
- Final review (C3): APPROVE in round 2, 9 minor findings; P17-2-9 fixed, the others carried forward as CF-16 and CF-17.
- Local replays: A1 PASS; A2 PASS; A3 PASS; A4 PARTIAL (steps 00 to 06 OK, then refused by the budget guard, exit 4); A5 PARTIAL (NOT IDENTICAL without the EMR inputs; A5b reproduces the four EMR tables; the p16 rows are explained); A6 exit 0; A7 PRIVATE; A8 true.
- Link check: link-check-2.txt, 2026-11-30T06:42Z, 856 relative links checked, 0 missing (README.md, docs/*.md excluding docs/agent-runs/, reports/*.md). Earlier counts cited in the docs are CF-16.
- Demo video: https://youtu.be/i97vbR0CI28, 5:53. Part 1 (no AWS, recorded after the teardown) then Part 2 (live, recorded 2026-11-29 before the teardown). It shows steps 1.0 to 1.15 and 2.1 to 2.9, including the live CloudWatch dashboard (2.8).

## Live session and teardown
- Live session 2026-11-29: smoke 04 full; L4 ANSWERED, PARTIALLY_SUPPORTED, 2 of 8 claims verified; plan 04 add 0, change 0, destroy 0. Evidence commit 78ed82c. Paid queries 2 of 6; no paid demo take.
- Teardown: run 1 failed at delete-images (ImageReferencedByManifestList); run 2 destroyed 206 of 206 Terraform resources and the EMR endpoint. The verify FAIL (47 Tagging API entries) is accepted as stale entries: the B2 by-ID checks and the post-teardown inventory (2026-11-29T10:04:30Z) found no billable resource.
- Log groups: the keep decision was not carried out. terraform destroy deleted the four log groups and their data are lost (T-3, E-3, CF-15).

## Cost
- Gross usage, November 2026: 20.34 USD (Cost Explorer, UnblendedCost excluding Credit and Refund record types, read 2026-11-30 00:26 CST, still marked Estimated). Credits covered it; net about 0. This replaces my earlier "real spend, not credits", which rested on the 18.09 USD spend-limit email.
- 20 USD target: missed by 0.34 USD. 24 USD limit: not exceeded.

## Judgements
- Refusal rows 13, 20, 22 and 24: accepted as borderline routes or false positives; in each the agent stopped and did not work around the refusal.
- Row 25 and E-4: the orchestrator re-ran a refused search against its own row 14 precedent. Recorded violation; noted, no further action. P17-1-9 is closed by my own check, not by that re-run: grep -l 653749717498 README.md docs/*.md reports/final-report.md printed no file (exit 1) on 2026-11-30.
- Orchestrator errors E-2 (A5 command), E-3 (log groups) and E-4: noted; corrected in the records.
- Q3: CF-1 to CF-17 accepted as carry-forwards, with no amendment in Phase 17.
- Deferred status lines accepted as stated: 10k/50k sizes NOT MET; B, C and D-100 not run; OpenSearch not deployed; claim support 48 of 94; the bounded pipeline MET BY ARCHIVED EVIDENCE (Q7 wording); cost analysis PARTIAL.

## Disclosures
- An AI assistant (Claude, separate chat, no repository access, only the output I pasted) gave me commands, the demo recording script and a draft of this gate. The decisions are mine.
- I executed every AWS, paid and script step outside Claude Code.
- The Experiment A inputs exist only on this machine (A5); I keep them until grading is done.

## Sign-off
Signed: Zaid Haidry, project owner (CS441), 2026-11-30
