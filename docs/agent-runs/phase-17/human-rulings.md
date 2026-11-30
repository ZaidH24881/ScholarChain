# Phase 17 human rulings and open questions

Rulings P17-R0 to P17-R10 are in prompt.md (verbatim). Questions below are batched (P17-R0); work proceeds under the rulings while they are open.

## Open questions (2026-11-26T02:45Z)

**Q1. Deadline (time-critical).** `docs/spec/grading-requirements.md`, "Submission logistics": "Submission deadline: Wednesday, November 25, 2026 at 11PM CST" and "Only the latest commit or submitted tag created before Wednesday, November 25, 2026 at 11PM CST will be graded unless the instructor states otherwise." P17-R0 and the Phase 16 gate give Monday 2026-11-30 20:00 CST. `docs/spec/instructor-approvals.md` records no extension. At the time of writing it is 20:45 CST Wednesday.
- Options: (a) an extension exists. Add the instructor's statement to docs/spec/ (human-owned) so that the record shows it, and continue as planned. (b) It does not. Before 23:00 CST tonight, tag and push the current HEAD (45aabd8, Phase 16 closed) as a timely fallback submission, then continue.
- Recommendation: (a) if you have the instructor's statement. Otherwise (b) as a safety net, since it costs nothing.

**Q2. Teardown timing (cost).** Estimated cumulative spend: carried 2.48, plus Phase 15 about 7.6, plus Phase 16 always-on 0.94, gives about 11.0. Phase 17 always-on runs at 0.146 per hour without Neptune from 2026-11-25T01:10Z, plus 0.093 per hour while Neptune runs. On these estimates the 20 USD project target (P15-R7, Phase 15 gate) is reached at about 2026-11-27T13:00Z (Friday 07:00 CST). The submission does not require a live endpoint ("Link to the deployed application when the deployment is still available").
- Recommendation: hold the live session Thursday 2026-11-26, then tear down the same evening, after the evidence commit and the inventory review (P17-R5). A Friday session would put the estimate at about 20 to 22 USD (still under the 24 USD limit).

**Q3. Release-manifest script and ownership (no action needed now).** `scripts/release-manifest.sh` (infra-engineer) is human-run because no tool call may run a script that is not in the script-authority table. Its output `releases/release-manifest.{json,md}` falls under `releases/**` (deploy-engineer). Carry-forwards for factory-engineer: CF-1 add a row `scripts/release-manifest.sh none no`; CF-2 mark `releases/release-manifest.*` as `generated`. Neither blocks Phase 17. Do you agree to carry both forward and not amend in this phase?

**Q4. Link check of the WO 01 files (refusals.md row 14).** The guard refused documentation-engineer's link-check loop. The agent asked the orchestrator to run the check "by a route that is not refused". The orchestrator declines, because that would retry a refused intent (control rule 12). The final review (WO 05) reports any cited repository path that does not exist as part of its normal claim checks. A full mechanical link check is open: you may run one yourself, or accept the review's coverage. Row 13 (the probe line taken from validator output after a refused rg) is also for your judgement at the gate.

**Q5. "The bounded pipeline can be rerun" (final gate).** No committed file holds a command for a real local pipeline rerun (WO 01 report). The evidence is the dry run (A4) plus the archived EMR runs exp-a-hadoop-002 and exp-a-spark-001. Options: (a) accept that and record the gate item as PARTIAL; (b) if you have the local run command for run-725dd1e5…, give it to me and it becomes A4b (sbt-heavy, about 10 to 20 min, local). A new EMR run is outside the R8 budget. Recommendation: (a), unless you have the command at hand.

**Q6. The Q5 wording and Spark (raised by WO 08).** The ruled sentence says "the Phase 15 EMR rerun (exp-a-hadoop-002 + exp-a-spark-001, proven, 390/390 counters equal to the local run)". 390 of 390 counters is the Hadoop comparison only (summary.md line 105). The Spark stage matched 4 of 46 tables; 42 differ by policy (er-v4 on EMR against the served er-v3), as recorded at the Phase 15 gate. Read as written, the sentence could suggest that Spark matched too. Options: (a) keep it verbatim, as ruled; (b) amend it to "390/390 Hadoop counters equal to the local run; Spark 4 of 46 tables equal, 42 a recorded policy difference". Recommendation: (b), for accuracy. The documents currently use (a), verbatim.

## Decisions received (human, 2026-11-26, verbatim)

> Q1: yes — tag and push the current commit as a safety tag (name it submission-candidate-1), even though the deadline is extended; later tags supersede it.
> Q2: live session Thursday; teardown the same evening.
> ER gold set: confirmed MET — 175 decided pairs (111 same + 64 different) ≥ 170.
> Log groups: --keep-log-groups.
> Q4: I will run a local link check myself (command from my assistant); record its output.
> Q5: record "The bounded pipeline can be rerun" as MET BY ARCHIVED EVIDENCE, NOT RE-EXECUTED IN PHASE 17: the Phase 15 EMR rerun (exp-a-hadoop-002 + exp-a-spark-001, proven, 390/390 counters equal to the local run) plus LocalBoundedPipelineSuite in the clean check plus the Phase 17 dry run. State it exactly that way.
> Demo length: 68 minutes is far too long for a course demo. Check docs/spec/submission-requirements.md for a length limit and cut docs/demo-script.md to fit (target 12-15 minutes unless the spec says otherwise): show each required item once, briefly; move detail to the README/report. Record the non-AWS parts before starting Neptune, as you proposed.
> Row 13: I judge it at the gate.

> Q6 (human, 2026-11-26): use your wording: "390/390 Hadoop counters equal to the local run; Spark 4 of 46 tables equal, 42 a recorded policy difference (er-v4 vs er-v3)". Replace my Q5 sentence everywhere with it.

> Correction (human, 2026-11-26): Correct the README deadline row: the extension was reported on 2026-11-24 (not 2026-11-26). Everything else accepted.

Orchestrator error E-1: the date 2026-11-26 in WO 08 item 2(c) and WO 09 item 2 was the orchestrator's (the date of the safety-tag decision), not the date the extension was reported. It was corrected in README.md:376 and docs/deliverables.md:130 by WO 10. The Phase 16 status records the extension as ruling 11 at 2026-11-25T00:13Z, which is 2026-11-24 CST.

## Cost ruling (human, 2026-11-28, verbatim)

> URGENT cost update: AWS spend-limit email at 2026-11-28 14:11Z: current spend $18.09 of $24.00 (top drivers: NAT gateway hours $5.89, Fargate ARM vCPU $5.64, Fargate ARM GB $3.72). Billing is real spend, not credits. Ruling: the live session (L1-L10) and the teardown happen TONIGHT, starting now; local replays, demo Part 1, docs and the final review happen tomorrow, after teardown. Record the Billing figure 18.09 (as of 14:11Z) in the ledger. Stand by to check my live-session outputs and the teardown inventory as I send them.

Orchestrator notes on the cost ruling:
- It supersedes Q2 (a Thursday session) and the sheet's order "demo Part 1 before L1". Demo Part 2 (4:15, live) needs the running system, so it is recorded tonight in L9. Part 1 (no AWS) is recorded tomorrow.
- Same-evening teardown: skip L10. After the evidence commit and the review of cleanup-list-only.txt, go to C4 (sheet, L10).
- L8: scripts/plan.sh warns and sets source_git_clean=false, because of the untracked Phase 17 docs (scripts/plan.sh:227). It still runs. Under the sheet, an output-only difference in source_git_sha or source_git_clean is acceptable.
- Billing figures lag behind usage, so the real spend at 14:11Z may be higher than 18.09. The 20 USD project target is likely to be exceeded. At the reported figure, the 24 USD limit leaves 5.91 USD of headroom.

## Human statements on the live session (2026-11-29, verbatim)

> No paid demo take ran. Part 2 used only free replays of the L4 key (idempotent-replayed: true); the queries used tonight were smoke 04 (q 1/6) and L4 (q 2/6). Demo step 2.8 made it in: the live CloudWatch dashboard, 2026-11-24 05:30Z to 06:45Z UTC, showed the graph service at 1, 2, 3, 2, 1 tasks with CPU crossing the 50% target; the reader-latency panel had no data. Step 2.3 used `jq '.verification.claims[] | {claimId, status}'` (8 claims: c1 and c7 VERIFIED, 6 UNSUPPORTED); the rule field was not shown. A1 is running now; A6 was already done (cleanup-dryrun.txt). I'll judge refusal rows 13 and 20 at the gate.

Orchestrator notes:
- These are the human's observations of the recording, which is outside the repository. They are cited as "human statement, 2026-11-29", not as repository evidence.
- The dashboard window (2026-11-24 05:30Z to 06:45Z) is the experiment D window. It shows archived metrics retained by CloudWatch, not load generated tonight.
- The claim counts (2 VERIFIED, 6 UNSUPPORTED) match README :204-224 (WO 11, from live-query-01.json).

## Open question Q7 (2026-11-29): the A4 dry run and the ruled Q6 sentence
The Q6 sentence ends "...plus LocalBoundedPipelineSuite in the clean check plus the Phase 17 dry run". The Phase 17 dry run (replay-a4-pipeline-dryrun.txt) passed steps 00 to 06. It was then refused at `STEP budget` with exit 4: the run estimate of 8 USD exceeds the remaining 5.91 USD, after reading the measured 18.09 in the ledger. So the dry run did not complete; the budget guard stopped it as designed.
- Options:
  - (a) Keep the ruled sentence verbatim and add one sentence after it: "The Phase 17 dry run passed steps 00 to 06 and was then refused by the budget guard (STEP budget, exit 4: the run estimate of 8 USD exceeds the remaining 5.91 USD)."
  - (b) Change "plus the Phase 17 dry run" to "plus the Phase 17 dry run (steps 00 to 06 OK, then refused by the budget guard, exit 4)".
  - (c) Drop the dry run from the sentence.
- Not offered: rerunning A4 against a lowered spend figure or a smaller estimate to get exit 0. That would defeat the guard.
- Recommendation: (b). It is accurate, and it keeps your sentence otherwise unchanged.

> Q7 (human, 2026-11-29): (b).

The gate sentence therefore reads: "MET BY ARCHIVED EVIDENCE, NOT RE-EXECUTED IN PHASE 17: the Phase 15 EMR rerun (exp-a-hadoop-002 + exp-a-spark-001, proven; 390/390 Hadoop counters equal to the local run; Spark 4 of 46 tables equal, 42 a recorded policy difference (er-v4 vs er-v3)) plus LocalBoundedPipelineSuite in the clean check plus the Phase 17 dry run (steps 00 to 06 OK, then refused by the budget guard, exit 4)."

> Human report (2026-11-29, verbatim): A5 restored (no status lines). A5b: derive_exit=0, stat lists only missing.csv (+8), runs.csv (+8), tables.md (+16); no emr*.csv changed; "MISSING dev-exp-a-hadoop-001 (no evidence object)" as expected; restored. A7: {"visibility":"PRIVATE"} (gh installed tonight). A8: true. Next: link check and B2/B1.

> Human report (2026-11-29, verbatim, B2): B2 done (post-teardown-inventory.txt). By ID: vpce-0546ed2ed603baaf0 InvalidVpcEndpointId.NotFound (the batch call with vpce-01659d6cea54e43eb and vpce-0bf0df70aa0d13472 failed on that ID, so those two were covered by the full endpoint listing instead); nat-0cc3e767ca8d52acf NatGatewayNotFound; fl-08c84c7af31fda0f5 empty; sg-0b08d32441369967c InvalidGroup.NotFound; EMR j-0357223HXCSFXNR9LF4 TERMINATED_WITH_ERRORS, j-04566492Z5B95SQSMUF2 TERMINATED, j-00669301O8IPXHD4P6OM TERMINATED; ACTIVE task definitions empty. Full inventory 2026-11-29T10:04:30Z: neptune, ecs, nat, endpoints (non-deleted, whole account region), emr, s3, s3vectors, dynamodb, ecr, secrets, eips all empty. FINDING: logs also empty; the 4 log groups expected to be kept are gone (prefix re-check appended). Likely terraform destroy removed the Terraform-managed log groups, since --keep-log-groups covers only the leftovers step. Please correct the gate wording, the log-group-decision record and the runbook, and record it in the repair log. I accept the verify FAIL as stale tagging entries. Link check next, then B1.

Orchestrator check: confirmed from teardown-2.txt (repair-log T-3, error E-3).

## Orchestrator notes on the decisions
- Q1. The human says the deadline is extended. The record of that extension is not in docs/spec/ (human-owned); the human may add it. Agents never tag or push (CLAUDE.md, Git; P17 deliverables line), so the orchestrator gives the human the tag commands. HEAD = 45aabd892b2285e9fbd17de899bf15b8904e6d98 at 2026-11-26.
- Q5. Verified: modules/hadoop/src/test/scala/scholarchain/hadoop/LocalBoundedPipelineSuite.scala exists. The wording goes verbatim into deliverables.md (WO 08).
- Demo length. No length limit in submission-requirements.md, grading-requirements.md or project-spec.md (searched for "minute"; the video is mentioned at project-spec.md:204, 2783, 3016). Additional requirements found in project-spec.md:
  - line 392: "at least three safe probes showing that the guard blocks prohibited commands";
  - line 2783: D19 "Narrated system demonstration with required evidence";
  - line 3084: the student must be able to explain the code, metrics and architecture.

  Target: 12 to 15 min (WO 08).
- Log groups. Recorded in log-group-decision.md (policy 3 of cleanup.sh): keep the log groups with `--keep-log-groups`.
- Q4. The link-check output goes to docs/agent-runs/phase-17/link-check.txt (the human saves it there).

## Human statements on C1 and demo Part 1 (2026-11-30, recorded verbatim in substance)

- C1: "<N> = 1991 (9 "Passed: Total" lines summed, all Failed 0 Errors 0)."
- Part 1 is recorded.
- Step 1.7 showed docs/agent-runs/phase-17/c1-clean-check.txt (head -3, plus the Passed: Total, [success] and c1_exit lines), narrated as "A fresh clone of commit 9ad911a passes sbt clean check: 1,991 tests, none failed; this is tonight's C1 log."
- Step 1.13 narration changed to "...the live dashboard follows in Part 2, recorded before the environment was torn down on 2026-11-29", because Part 2 already shows the live dashboard.
- Steps 1.9 and 1.10 showed jq summaries:
  - hadoop-002: job_history j01-j07, all SUCCEEDED;
  - hadoop-001: cluster_state TERMINATED_WITH_ERRORS, status failed;
  - spark-001: build and durations_ms.
- The human asks that demo-script.md be aligned with these.
- Final video: Part 1, then Part 2. The URL and length the human sent are still the literal placeholders `<URL>` and `<mm:ss>`, so they are NOT RECORDED yet.
- The Billing figure follows Monday morning.
- Video (human, 2026-11-30): "Video URL: https://youtu.be/i97vbR0CI28, length <05:53>." The length arrived inside angle brackets. The orchestrator asked the human to confirm it, because 5:53 is below the 12-15 min target (WO 08; demo-script plan 14:15). No length limit exists in the specs (line 80 above).
  - Human confirmation (2026-11-30): "Confirmed: 5:53 is the real length of the final joined video (Part 1 then Part 2), no brackets."
- Final Billing (human statement, verbatim): "Billing read 2026-11-30 00:26 CST (about 24 h after teardown) via Cost Explorer CLI, November 2026, Estimated=True: gross usage UnblendedCost excluding RECORD_TYPE Credit/Refund = 20.3405216903 USD; net after credits (UnblendedCost and NetUnblendedCost, all record types) = -0.0000001932 USD. So measured gross 20.34 USD: the 20 USD target is missed by 0.34 USD, the 24 USD limit is not exceeded, and credits covered it. Continuing tonight: start WO 17." Orchestrator note: the command output was not saved in the repository, so this is a human statement.
- WO 18 values (human ruling, 2026-11-30, verbatim): "final tag name = phase-17 (git ls-remote --tags origin checked 2026-11-30 00:38 CST: phase-00..phase-16, phase-16-raw, submission-candidate-1 exist; phase-17 is free; submission-candidate-1 is confirmed on the remote). Repository URL for README section 9: https://github.com/ZaidH24881/ScholarChain (private). Use your proposed pointer wording for FINAL-COMMIT-SHA. Keep deliverables.md:84 PARTIAL. Leave the November-only caveat as is. Start WO 18."
- deliverables.md:121 (human ruling): "Keep MET on deliverables.md:121 (live 2.3 shows 6 of 8 claims removed; RagModelOutputAdversarialSuite 0 failed of 21 in C1)."
