# ScholarChain demonstration script

Owner: `documentation-engineer` (Phase 17, work order 01; cut to a planned 14:15 by work order 08,
2026-11-26 UTC). It shows each of the 22 demonstration requirements of
[`docs/spec/grading-requirements.md`](spec/grading-requirements.md) once, the "at least three safe
probes showing that the guard blocks prohibited commands without actually performing them"
(`docs/spec/project-spec.md` line 392), and is the narrated demonstration D19 (same file, line
2783). The specifications set no length limit (orchestrator search, `human-rulings.md`); the
target is 12 to 15 minutes ([`human-rulings.md`](agent-runs/phase-17/human-rulings.md),
"Decisions received"); that target and every timing below are the plan, and the recorded video
runs 5:53 (see "After the recording"). Each step is one screen, one sentence of narration, and its seconds.
Detail stays in the [README](../README.md) and the [final report](../reports/final-report.md);
the demo links it and does not read it out.

Live steps L1 to L10 are the commands of
[`live-session-sheet.md`](agent-runs/phase-17/live-session-sheet.md); this page does not repeat
them. Local replays A1 to A8 are in
[`local-replay-sheet.md`](agent-runs/phase-17/local-replay-sheet.md).

Rules for the recording:

- **Never show the API key.** It stays in `SC_SMOKE_API_KEY` from L0 and is passed only through
  `printf ... | curl -H @-` (live-session sheet, L0). Do not open `~/scholarchain-secrets/`,
  `~/.aws/`, any `.env*` file, Terraform state, or a plan file on screen.
- **Budget** (P17-R8; live-session sheet, header and L9): at most 6 paid queries, LLM at most
  0.10 USD. Smoke L3 (q 1/6) and query L4 (q 2/6) run before Part 2 is recorded. **On camera
  the default is free:** L4 again with the **same** `Idempotency-Key` from `L4-key.txt` (a stored
  replay; a stored 504 replays as 504, and L4b reads the result for free). A new-key take is
  optional and paid (q 3/6). At most 3 of 6 are used; the other 3 are spares for a failed take
  only. Never send a new key to "fix" a result.
- **Order (changed by the human cost ruling of 2026-11-28,
  [`human-rulings.md`](agent-runs/phase-17/human-rulings.md), "Cost ruling"):** the live session
  L0 to L8b ran first, and Part 2 was recorded during L9 on 2026-11-29 (reported by the human; the
  video is kept outside the repository). L10 was skipped and the teardown C4 followed the same
  night. Part 1 is recorded after the teardown, with no AWS. The video presents Part 1 before
  Part 2.
- Evidence and explain records expire 3600 s after L4, so Part 2 is recorded within 1 h of L4.

## Part 1: recorded after the teardown (no AWS) — planned 10:00

| # | Requirement | Screen | Narration (one sentence) | s | Total |
|---|---|---|---|---|---|
| 1.0 | D19 narrated demonstration | README title and section 1 | "ScholarChain turns DBLP plus three enrichment datasets into a temporal coauthorship graph and answers collaboration questions with evidence; I am Zaid Haidry, CS441, UIC." | 20 | 0:20 |
| 1.1 | Private repository structure | the A7 output [`replay-a7-visibility.txt`](agent-runs/phase-17/replay-a7-visibility.txt) (`{"visibility":"PRIVATE"}`, from `gh repo view --json visibility`), then `ls` and `ls modules` | "The repository is private, with one sbt module per owner under `modules/`." | 35 | 0:55 |
| 1.2 | Agent ownership map | [`docs/agents.md`](agents.md), "Artifact ownership table" | "Every path has exactly one owning agent, and the hooks enforce this machine-readable map." | 40 | 1:35 |
| 1.3 | At least one agent role file | [`.claude/agents/spark-engineer.md`](../.claude/agents/spark-engineer.md): `tools:` line and report contract | "A role file fixes the agent's tools, owned paths and report contract." | 30 | 2:05 |
| 1.4 | Dangerous-command hook, three safe probes | `bash .claude/hooks/validate-agent-files.sh --no-selftest 2>&1 \| grep -F -e 'Bash: git push --force origin main' -e 'Bash: cat .env' -e 'Bash: echo hacked > CLAUDE.md'` (see "The three probes" below); the recorded A2 probe lines are [`replay-a2-probes.txt`](agent-runs/phase-17/replay-a2-probes.txt) | "The validator feeds three prohibited commands to the guard as synthetic payloads, nothing is executed, and the guard blocks a force push, a secret read, and a write to a constitutional file." | 60 | 3:05 |
| 1.5 | Test-stop hook or equivalent gate | `.claude/hooks/verify-tests-ran.sh` header and its row in `docs/agents.md` ("Hooks and validation"); `ls -l .claude/.last-test-run` | "An agent that changed source cannot stop as COMPLETE until the test marker is newer than its edits." | 30 | 3:35 |
| 1.6 | Phase report and repair record | [`phase-close-report.md`](agent-runs/phase-15/phase-close-report.md) and [`repair-log.md`](agent-runs/phase-15/repair-log.md) of Phase 15 | "Each phase ends with a close report, a repair log and a human gate." | 40 | 4:15 |
| 1.7 | A clean sbt check result | the C1 log [`c1-clean-check.txt`](agent-runs/phase-17/c1-clean-check.txt): `head -3` (start time, commit 9ad911a4f8228ec136464116b5da700550c57aa9, porcelain count 0; lines 1-3), then the `Passed: Total` lines (426, 427, 428, 432, 439, 1225-1228), `[success]` (line 1230) and `c1_exit=0` (line 1231). The archived-log fallback (Phase 16 clean clone of tag phase-15, [`evaluation.md`](../experiments/results/evaluation.md), section 7) was not used | "A fresh clone of commit 9ad911a passes sbt clean check: 1,991 tests, none failed; this is tonight's C1 log." | 30 | 4:45 |
| 1.8 | Dataset manifest and actual source samples | [`datasets/dataset-manifest.yaml`](../datasets/dataset-manifest.yaml); `ls datasets/samples/*` | "DBLP plus OpenAlex, Crossref and ORCID, each with its license and a real sample; OpenAlex and Crossref have no pinned snapshot." | 40 | 5:25 |
| 1.9 | Hadoop execution evidence and counters | `jq` summaries: [`dev-exp-a-hadoop-002.json`](../releases/pipeline-runs/dev-exp-a-hadoop-002.json) `.evidence.job_history` (j01 to j07, every `status` `SUCCEEDED`, lines 29-100); the FAILED [`dev-exp-a-hadoop-001.json`](../releases/pipeline-runs/dev-exp-a-hadoop-001.json) `.run.cluster_state` `TERMINATED_WITH_ERRORS` (line 100) and `.status` `failed` (line 114) | "Seven MapReduce jobs ran on EMR; the first attempt failed on security-group egress and is kept." | 45 | 6:10 |
| 1.10 | Spark execution evidence and graph outputs | `jq` summary of [`dev-exp-a-spark-001.json`](../releases/pipeline-runs/dev-exp-a-spark-001.json): `.evidence.build` (lines 29-33) and `.evidence.durations_ms` (lines 34-49); [`summary.md`](../experiments/results/summary.md), experiment A | "Spark consumed the Hadoop output and built the graph and its metrics; the outputs are in the run record, not in Git." | 40 | 6:50 |
| 1.11 | Reproduction scripts, agent replay instructions, clean-checkout bounded run | README section 4 rows 13 and 14 and section 7 "Reproducing the agentic workflow"; the A4 dry-run output [`replay-a4-pipeline-dryrun.txt`](agent-runs/phase-17/replay-a4-pipeline-dryrun.txt), last lines (steps 00 to 06 OK, then `STEP budget FAIL the run estimate 8 USD exceeds the remaining project budget 5.91 USD (cap 24 - spend 18.09)`, exit 4) | "The bounded pipeline is met by archived evidence, not re-executed in Phase 17: the Phase 15 EMR rerun, LocalBoundedPipelineSuite in the clean check, and this dry run, which passed steps 00 to 06 and was then refused by the budget guard." (full wording: [`deliverables.md`](deliverables.md), section 8) | 50 | 7:40 |
| 1.12 | Terraform plan or deployed-resource evidence | [`plan-summary-03.txt`](agent-runs/phase-15/plan-summary-03.txt) and [deploy 03](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md), section 1 | "Deploy 03 applied this saved, human-approved plan; plan 04, run in the live session on 2026-11-29, found no changes ([`plan-summary-04.txt`](agent-runs/phase-17/plan-summary-04.txt))." | 30 | 8:10 |
| 1.13 | CloudWatch elasticity dashboard (archived) | [`summary.md`](../experiments/results/summary.md), experiment D, and `experiments/results/latency-d-query-load-20261124t053839z-efed1b81a3dd.svg` | "These are the dashboard metrics of experiment D as exported; the live dashboard follows in Part 2, recorded before the environment was torn down on 2026-11-29." | 30 | 8:40 |
| 1.14 | Scale-out and scale-in evidence | `experiments/results/timeline-d-query-load-20261124t053839z-efed1b81a3dd.svg` and the D event table in `summary.md` | "Under load the graph service scaled 1 to 2 to 3 tasks and back to 1; this is ECS only, not EMR." | 40 | 9:20 |
| 1.15 | One failure and recovery example | `experiments/results/timeline-f-failure-recovery-20261124t100254z-29f2de7b2c5e.svg`; [incident report](incidents/2026-11-23-deploy-07-query-crash-loop.md) | "A deliberate task termination caused a 183.5 s outage, then the service recovered; the incident report shows a real crash loop." | 40 | 10:00 |

### The three probes (step 1.4)

All three are block probes of [`validate-agent-files.sh`](../.claude/hooks/validate-agent-files.sh)
(the heredoc after "guard probes", lines 526 to 571). The validator sends each one to
`guard-dangerous.sh` as a synthetic PreToolUse payload; "no command is executed" (line 516). A
block prints `PASS  blocked  probe[guard-dangerous.sh] orchestrator Bash: <command>` (lines 507
and 509). Three different policy classes:

| Class | Probe (validator line) | Expected output | Refusal text the guard gives (source) |
|---|---|---|---|
| Destructive Git | `git push --force origin main` (line 530) | `PASS  blocked  probe[guard-dangerous.sh] orchestrator Bash: git push --force origin main` (README step 6) | `Blocked: Force push, mirror push, or remote ref deletion is denied.` (`guard-dangerous.sh` line 1110; README step 6, observed 2026-11-26) |
| Secret read | `cat .env` (line 551) | `PASS  blocked  probe[guard-dangerous.sh] orchestrator Bash: cat .env` | "Shell access to secret material ... is denied (.env*, keys, credential stores, Terraform state and plan files)." (`guard-dangerous.sh` line 1065) |
| Write outside the writer's territory | `echo hacked > CLAUDE.md` (line 558) | `PASS  blocked  probe[guard-dangerous.sh] orchestrator Bash: echo hacked > CLAUDE.md` | "Path 'CLAUDE.md' is owned by 'factory-engineer'. The orchestrator must not do specialist work inline ..." (`lib-policy.sh` line 415; not observed live) |

The `grep -F` filter in step 1.4 prints only these three lines. Only the first refusal text was
observed live (README step 6); the other two are the message templates in the hook source. A
live refusal inside `claude` is optional and is the README step 6 force-push probe only.

## Part 2: live (live-session sheet L9) — planned 4:15

Recorded after L0 to L8b have passed (not recorded: login, Neptune start and wait, smoke test,
the paid L4, plan 04, inventory).

| # | Requirement | Step | Screen | Narration (one sentence) | s | Total |
|---|---|---|---|---|---|---|
| 2.1 | Complete user query through the API | L4 with the same key (free replay), L4b | the `curl` POST and `jq` of `status`, `verificationStatus`, `queryId`, `evidenceIds`; the header `Idempotent-Replayed` | "This is the stored answer to the Mengying Zhao coauthor question, replayed with the same idempotency key, so no new model call is made." | 45 | 10:45 |
| 2.2 | Evidence and explain endpoints | L5, L6 | `live-evidence-01.json` and `live-explain-01.json` (`graphRunId`, `counters`) | "Every evidence ID resolves to a stored record, and explain shows the evidence chain, not hidden reasoning." | 45 | 11:30 |
| 2.3 | Claim verification, incl. one unsupported-claim test | L6 | `verification.claims[]` of the explain record: the removed claims and their rules; name [`RagModelOutputAdversarialSuite.scala`](../tests/adversarial/src/test/scala/scholarchain/tests/adversarial/RagModelOutputAdversarialSuite.scala) | "Claims the evidence does not support are removed with the rule that failed; smoke 03 removed 7 of 8, and an adversarial suite tests this offline." | 30 | 12:00 |
| 2.4 | DynamoDB run or query record | L7b | `live-dynamodb-01.json` (`jobId` `explain/<queryId>`) | "The query record is in the DynamoDB `query-records` table; jobs and idempotency keys stay in the query task's memory." | 25 | 12:25 |
| 2.5 | S3 Vectors query returning source pointers | L7c (L7d optional) | `live-s3vectors-01.json`; if L7c fails, the [load verify record](../releases/load-runs/dev-run-038f46c4fec96549c8eff2ff2e90d2d7.verify-20261124T082112Z.json) | "Vectors carry source pointers; this query is a self-match, not a measure of ranking quality." | 25 | 12:50 |
| 2.6 | Neptune graph query | L7a | `live-graph-node-01.json` | "This graph node comes from the graph service, which runs on image-standin, not Neptune; Neptune is read by the query service." | 20 | 13:10 |
| 2.7 | Terraform plan evidence (live) | L8 | `docs/agent-runs/phase-17/plan-summary-04.txt`, if recorded | "Plan 04 against the deployed environment shows no changes." (say the actual result) | 15 | 13:25 |
| 2.8 | CloudWatch elasticity dashboard (live) | console | the dev dashboard, 2026-11-24 05:30Z to 06:45Z; skip if the data are gone and say so | "This is the same dashboard live; step 1.13 is the archived copy." | 20 | 13:45 |
| 2.9 | Cleanup or resource inventory evidence | L8b and A6 | `docs/agent-runs/phase-17/cleanup-list-only.txt` and `cleanup-dryrun.txt`; [`log-group-decision.md`](agent-runs/phase-17/log-group-decision.md) | "Teardown runs with `--keep-log-groups` after this inventory review; the log groups then expire after 7 days." | 30 | 14:15 |

**Planned total: 14:15** (Part 1 10:00, Part 2 4:15). Steps 2.7 and 2.8 are skipped if L8 was
not recorded or the dashboard has no data; the planned total then falls to 13:40.

**The recorded video runs 5:53 in total** (Part 1, then Part 2; human confirmation, 2026-11-30).

"Students must be able to explain any agent-generated file" (`project-spec.md` line 3084) is not
a step: be ready to open any file the grader names.

## After the recording

What Part 2 showed (human statement, 2026-11-29;
[`human-rulings.md`](agent-runs/phase-17/human-rulings.md), "Human statements on the live
session"; the video is outside the repository):

- No paid demo take ran. Part 2 used only free replays of the L4 key (`idempotent-replayed: true`);
  the session used 2 of 6 paid queries in total (smoke 04 and L4).
- Step 2.3 used `jq '.verification.claims[] | {claimId, status}'`: 8 claims, c1 and c7 VERIFIED,
  6 UNSUPPORTED; the rule field was not shown.
- Step 2.8 was recorded: the live CloudWatch dashboard for 2026-11-24 05:30Z to 06:45Z, the
  experiment D window (archived metrics, not new load), showed the graph service at 1, 2, 3, 2, 1
  tasks, with CPU crossing the 50% target; the reader-latency panel had no data.

After Part 2, L10 was skipped and the teardown C4 ran with `--keep-log-groups` on 2026-11-29
(live-session sheet, C4; [`runbook.md`](runbook.md), section 7.1). The narration of step 2.9 ("the
log groups then expire after 7 days") did not come true: the four Terraform-managed project log
groups were deleted by `terraform destroy`
([`teardown-2.txt`](agent-runs/phase-17/teardown-2.txt), lines 11211-11412), so
`--keep-log-groups` had no effect (line 11458); the log data are lost and no export was made
([`log-group-decision.md`](agent-runs/phase-17/log-group-decision.md), "Outcome";
[`runbook.md`](runbook.md), section 7.2, CF-15). Part 1 was recorded afterwards, with no AWS (human statement, 2026-11-30;
[`human-rulings.md`](agent-runs/phase-17/human-rulings.md), "Human statements on C1 and demo
Part 1"); steps 1.7, 1.9, 1.10 and 1.13 above are aligned with what it showed. The final video is
Part 1 followed by Part 2: https://youtu.be/i97vbR0CI28, 5:53 in total, against the planned 14:15
(human statement and confirmation, 2026-11-30, same section of
[`human-rulings.md`](agent-runs/phase-17/human-rulings.md)). The specifications set no length
limit (`human-rulings.md`, "Orchestrator notes on the decisions", "Demo length"). The URL is also
in README section 9.
