# Phase 17 gate draft (orchestrator; input for the human's human-gate.md)

The orchestrator does not write human-gate.md, which is human-owned. This file collects the facts and the open decisions. Copy, cut or overrule as you see fit. Status as of 2026-11-29.

## 1. Live session (2026-11-29, evidence commit 78ed82c)
| Item | Result | Source |
|---|---|---|
| Smoke 04 | readyz 200 ×3; alarms PASS (10 alarms); query ANSWERED, verification PARTIALLY_SUPPORTED, 8 evidence IDs; WARN emr_network_leftovers=1 (vpce-0546ed2ed603baaf0); `RESULT smoke=full`, exit=0 | smoke-04.txt:27-179 |
| Query example (L4) | ANSWERED, PARTIALLY_SUPPORTED, queryId q:fe4206de2b5891727c4c9e9772cc5fef, 8 evidence IDs | live-query-01.json |
| Explain (L6) | graphRunId run-038f46c4fec96549c8eff2ff2e90d2d7; questionHash equal to the smoke-03 value (sha256:289874f0…) | live-explain-01.json |
| DynamoDB record (L7b) | Item found, jobId explain/q:fe4206de… | live-dynamodb-01.json |
| Graph node (L7a) | from the image-standin graph service, **not a Neptune read** | live-graph-node-01.json |
| S3 Vectors (L7c) | list-vectors output recorded | live-s3vectors-01.json |
| Plan 04 | add=0 change=0 destroy=0, 0 stateful deletes, 0 IAM changes; git sha 45aabd8, source_git_clean=false (untracked Phase 17 docs; acceptable under the sheet) | plan-summary-04.txt |
| Inventory | cleanup --list-only recorded | cleanup-list-only.txt |
| Demo Part 2 | recorded (the human reports it; the video is kept outside the repository) | human, 2026-11-29 |
| Paid queries | smoke 1 + L4 1 = 2 of 6. No paid demo take ran; Part 2 used free replays of the L4 key (idempotent-replayed: true) | human statement 2026-11-29 |
| Demo step 2.8 | Live CloudWatch dashboard, 2026-11-24 05:30Z to 06:45Z (the experiment D window): graph service at 1, 2, 3, 2, 1 tasks; CPU crossed the 50% target; reader-latency panel had no data | human statement 2026-11-29 |
| Demo step 2.3 | `jq '.verification.claims[] \| {claimId, status}'`: 8 claims, c1 and c7 VERIFIED, 6 UNSUPPORTED (the rule field was not shown) | human statement; live-query-01.json |

## 2. Teardown (C4, `--keep-log-groups`)
- **Run 1 FAILED** at delete-images. `ImageReferencedByManifestList` on 8 child images of multi-arch manifest lists. `STEP delete-images FAIL`, exit=1, after empty-buckets OK (teardown.txt:11084-11089). Nothing was destroyed by Terraform in run 1. Repair-log T-1, CF-11.
- **Run 2**: delete-images OK (the 8 remaining images deleted). terminate-emr OK. remove-emr-network deleted vpce-0546ed2ed603baaf0. terraform-destroy `Resources: 0 added, 0 changed, 206 destroyed` (destroy plan 206). remove-leftovers OK, log groups kept. **Then `STEP verify FAIL 47 billable resource(s) remain`, exit=1** (teardown-2.txt:11540).
- All 47 come from the Resource Groups Tagging API query alone. Every service-specific verify query printed no REMAINING. The 47 are: 18 SG rules, 14 task definitions, 3 ECS tasks, 3 ECS services, 3 EMR clusters, 2 VPC endpoints, 1 SG, 1 NAT gateway, 1 flow log, 1 ECS cluster. Your read-only checks found no Neptune cluster, NAT gateway, ECS cluster, instance, Elastic IP or EBS volume. Orchestrator reading: stale tagging-index entries, not billable resources. **Not yet confirmed:** the two endpoint IDs and the NAT ID by ID, and the sheet's post-teardown inventory (post-teardown-inventory.txt was not saved). See step B2. Repair-log T-2, CF-12.
- **B2 done (post-teardown-inventory.txt, 2026-11-29T10:04:30Z).** The by-ID checks find nothing live, and the full inventory is empty for every service. You accept the verify FAIL as stale tagging entries (repair-log T-2).
- **Log groups deleted, against the decision (repair-log T-3, orchestrator error E-3).** All 4 project log groups were Terraform-managed. They were in the destroy plan and were destroyed by terraform-destroy (teardown-2.txt:11211-11412). `--keep-log-groups` therefore had nothing left to keep (:11458). The log data are lost, and no export was made. CF-15.
- Proposed gate wording: "Teardown completed in two runs. Run 1 failed at delete-images (multi-arch ECR images). Run 2 destroyed 206 Terraform resources and the EMR leftover endpoint. verify reported FAIL with 47 Tagging-API entries; the service-level checks and the by-ID checks of 2026-11-29 show they are stale entries, not live resources, and I accept them as such. The decision to keep the log groups was not carried out: the four project log groups were Terraform-managed and were deleted by terraform destroy, so `--keep-log-groups` had no effect and their log data are lost. The post-teardown inventory of 2026-11-29T10:04:30Z is empty for every service."
- The local Terraform state backups are outside the repository (~/scholarchain-tfstate-backups/). They are never committed.

## 3. Cost
- Measured: 18.09 USD (Billing, 2026-11-28T14:11Z).
- Estimate at teardown: about 20.6 USD (cost-ledger.md).
- **The 20 USD project target is probably NOT MET.** The 24 USD limit has not been exceeded on these figures. Please record the final Billing figure at the gate. The ledger line CUMULATIVE_AWS_SPEND_USD is yours to replace.
- LLM: 2 paid queries, within the 0.10 USD cap. A per-query cost is not recorded.

## 3b. Local replays (B3, 2026-11-29)
| Step | Result | File |
|---|---|---|
| A1 | PASS. fmt_exit=0, no source change. check_exit=0: 1991 tests, 1990 passed, 0 failed, 1 skipped (the archived check-06 had 1,990 passed, 1 skipped) | replay-a1-fmt.txt, replay-a1-check.txt |
| A2 | PASS. 545 passed, 0 failed, 0 shell-level failures; the three probes blocked | replay-a2-validate.txt, replay-a2-probes.txt |
| A3 | PASS. fmt, init, validate and the 3 tftests exit 0; aws v6.70.0 | replay-terraform.txt |
| A4 | Steps 00 to 06 OK. Then `STEP budget FAIL`: run estimate 8 USD exceeds the remaining budget 5.91 USD (cap 24 - spend 18.09); a4_exit=4. The budget guard refused as designed, after reading the ledger's measured figure | replay-a4-pipeline-dryrun.txt |
| A5 | **PARTIAL (NOT IDENTICAL).** derive_exit=0, but 7 result files changed (+47/-590), for two explained causes. (1) The Experiment A EMR inputs are outside Git and were not passed: the sheet used the bare command (orchestrator error E-2). (2) derive.py reads the 8 Phase 16 tool directories as runner runs. No measured data changed. The committed results are restored from HEAD (no status lines). **A5b**, with the documented EMR arguments (summary.md:450): derive_exit=0; only missing.csv (+8), runs.csv (+8) and tables.md (+16) differ, all from the p16 rows; **no emr\*.csv changed**, so the Experiment A tables reproduce on this machine; restored. CF-13, CF-14 | replay-a5-derive.txt, replay-a5-diff.txt, replay-a5b-derive.txt, work-order-12-report.md |
| A6 | Done before the live session. exit=0 | cleanup-dryrun.txt |
| A7 | {"visibility":"PRIVATE"} | replay-a7-visibility.txt |
| A8 | `true`: the P17-1-1 fix is runtime-verified | replay-a8-jq.txt |
| Link check | `RESULT checked=741 missing=0` (2026-11-29T10:12:31Z). The scope was 20 files (README.md, docs/*.md except docs/agent-runs/, reports/*.md), relative links only. http, mailto, anchors and fenced code were skipped. The first run at 10:05:54Z gave the same result (human statement) | link-check.txt |

Q7 (2026-11-29): option (b). The bounded-rerun sentence ends "plus the Phase 17 dry run (steps 00 to 06 OK, then refused by the budget guard, exit 4)" (human-rulings.md).

## 4. Decisions for you at the gate
1. Refusal rows 13, 20 and 22 (borderline routes to a refused intent: the probe line from validator output; WO 11's inline link check; WO 13's plain searches after a refused loop): your judgement at the gate.
2. Teardown verify FAIL: **accepted by you on 2026-11-29** as stale tagging entries. The log-group loss (T-3) is for the gate record.
3. Carry-forwards CF-1 to CF-12 (refusals.md, plan.md) go forward to factory-engineer (CF-1 to CF-10) and infra-engineer (CF-11, CF-12), with no amendment in Phase 17. Q3 asked you to agree; it is still unanswered.
4. The final submission tag name, its commit, and the push (agents do not tag or push).
5. The deferred status lines: the 10k/50k sizes NOT MET; B, C and D-100 not run; OpenSearch not deployed; claim support 48 of 94; "The bounded pipeline can be rerun" MET BY ARCHIVED EVIDENCE (Q6 wording).

## 5. Remaining plan (deadline Mon 2026-11-30 20:00 CST = 2026-12-01T02:00Z)
Sunday 2026-11-29:
- **B1** (you): commit teardown.txt, teardown-2.txt and, after B2, post-teardown-inventory.txt.
- **B2** (you, read-only, about 5 min). Run `aws login --profile scholarchain` first, then:
  ```
  cd /Users/zaidhaidry/ScholarChain && bash -c 'P="--profile scholarchain-process --region us-east-2"; aws ec2 describe-vpc-endpoints $P --vpc-endpoint-ids vpce-01659d6cea54e43eb vpce-0bf0df70aa0d13472 vpce-0546ed2ed603baaf0 --query "VpcEndpoints[].[VpcEndpointId,State]" --output text; aws ec2 describe-nat-gateways $P --nat-gateway-ids nat-0cc3e767ca8d52acf --query "NatGateways[].[NatGatewayId,State]" --output text; aws ec2 describe-flow-logs $P --flow-log-ids fl-08c84c7af31fda0f5 --query "FlowLogs[].[FlowLogId,FlowLogStatus]" --output text; aws ec2 describe-security-groups $P --group-ids sg-0b08d32441369967c --query "SecurityGroups[].GroupId" --output text; for c in j-0357223HXCSFXNR9LF4 j-04566492Z5B95SQSMUF2 j-00669301O8IPXHD4P6OM; do echo "$c $(aws emr describe-cluster $P --cluster-id $c --query Cluster.Status.State --output text)"; done; aws ecs list-task-definitions $P --family-prefix scholarchain-dev --status ACTIVE --output text' 2>&1 | tee -a docs/agent-runs/phase-17/post-teardown-inventory.txt
  ```
  Expected:
  - The endpoints print `deleted` or `InvalidVpcEndpointId.NotFound`.
  - The NAT gateway prints `deleted`.
  - The flow log prints nothing or not found.
  - The SG prints `InvalidGroup.NotFound`.
  - The EMR clusters print `TERMINATED` or `TERMINATED_WITH_ERRORS`.
  - Task definitions: ACTIVE ones may remain. They are free, but they are a finding.

  Then run the post-teardown inventory block of live-session-sheet.md (C4), which appends to the same file. Anything else is a finding: send it to me before you commit.
- **B3** (you, about 60 min): local-replay-sheet.md A1 to A5, A7 and A8 (A6 is already recorded: cleanup-dryrun.txt, exit=0). Then your link check into docs/agent-runs/phase-17/link-check.txt. Send me the exit lines.
- **B4** (orchestrator, starts now, in parallel): WO 11, documentation-engineer. It adds the live, teardown and cost results above to the README, deliverables, final report, runbook and demo script. The demo narration is adjusted because Part 1 is now recorded after teardown.
- **B5** (orchestrator, after B3): WO 12, documentation-engineer. It adds the A1 to A8 and link-check results and fixes broken links.
- **B6** (you): record demo Part 1 (10:00, docs/demo-script.md). It needs A7 (step 1.1), A2 (1.4) and A4 (1.11). For step 1.7 it uses the archived clean check unless C1 is done.
- **B7** (you): the documentation commit (README, docs/**, reports/**, scripts/release-manifest.sh, docs/agent-runs/phase-17/**).

Monday 2026-11-30:
- **B8** (you): C1, `sbt clean check` in a fresh clone of the B7 commit; save the log under docs/agent-runs/phase-17/. Then the orchestrator runs WO 13 (test-engineer reads the log).
- **B9** (you): C2, `scripts/release-manifest.sh`: the dry run, then the real run; commit releases/release-manifest.{json,md}.
- **B10** (orchestrator): WO 14, code-reviewer round 2 (the only re-review, P17-R7), covering the manifest and the updated docs. A REQUEST_CHANGES on round 2 goes to the gate as an open item, with no third round.
- **B11** (orchestrator): phase-close-report.md and the final status. Then you: human-gate.md and commit.txt, the final commit, the tag (the manifest commit precedes the tag, README section 9), `git push origin <tag>`, a check that the tag is on the remote, and the submission.
- Target: tag pushed by 18:00 CST Monday, which leaves 2 h of buffer. Cut order if you are late: B10 first (state "re-review not run"), then B5 (state the replay results in the gate only). Never cut B8 or B9.
