# Phase 15 review report (code-reviewer; condensed by the orchestrator)

## Round 1, part 1 (WO 11: hooks, Terraform, scripts, experiments): REQUEST_CHANGES
Limits stated by the reviewer: no git diff, ran nothing; deploy.sh, rollback.sh, smoke-test.sh, collect-evidence.sh, guard-dangerous.sh, run-bounded-pipeline.sh and parts of common.sh not read in full; self-tests not read.

| ID | Severity | Finding | Owner | Disposition |
|---|---|---|---|---|
| P15-1-1 | major, BLOCKS COMMIT | run-bounded-pipeline.sh has no exit hook: a failed paid EMR run can leave no run record (1697 and others) | infra-engineer | WO 18 |
| P15-1-2 | major, BLOCKS COMMIT | Manifest errors: A says er-v3 and caps below the script bound; D says route metrics are off; Ctrl-C reported as partial; E says runner v1 | experiment-engineer | WO 19 |
| P15-1-3 | major, before runs | collect-evidence.sh collects only run-record.json from experiments/*/raw | infra-engineer | WO 18 |
| P15-1-4 | major, before derive | derive.py ignores releases/pipeline-runs records (durations, shuffle, failed attempts); no policy column | experiment-engineer | WO 19 |
| P15-1-5 | minor | load-stores.sh may record task_may_still_be_running false after a run-task timeout | infra-engineer | WO 18 |
| P15-1-6 | minor | store bounds sum 10,500 s > 7200 s wait | infra-engineer | WO 18 |
| P15-1-7 | minor | verify marker can accept a partial check list | infra-engineer | WO 18 |
| P15-1-8 | minor | loader role lacks PutObject on logs (replacement log) | infra-engineer | CARRIED (IAM widening; first load unaffected) |
| P15-1-9 | minor | 200 RRU ceiling not in D notes | experiment-engineer | WO 19 |
| P15-1-10 | minor | schema vs runner drift | both | WO 19 / 18 |
| P15-1-11 | minor | aborted http-load skips AWS collection | infra-engineer | WO 18 if small |
| P15-1-12 | minor, security | reader tasks get model keys and the query role | service-engineer, infra-engineer | part 2 / human review |

## Round 2 and part 2 (WO 21): REQUEST_CHANGES, no code defect that must precede the prep commit
Gates before the commit: G1 a complete full check at the final tree (check-01 was still running when read); G2 derive.py, loadgen.py self-tests, py_compile and jq loop.
Round 1 repairs: 1-1 to 1-7 and 1-9 repaired by reading (1-4 except P15-2-2; D's route-metrics note text not seen); 1-10 NOT VERIFIED; 1-12 secrets part repaired (shared role open).

| ID | Severity | Finding | Owner | Disposition |
|---|---|---|---|---|
| P15-2-1 | major, before derivation | derive.py cannot parse Experiment E output (.txt, prefixed lines) | experiment-engineer | WO 22 |
| P15-2-2 | minor | derive.py ignores cluster_may_be_running, cluster_state, record_incomplete | experiment-engineer | WO 22 |
| P15-2-3 | minor | shared evidence facts: the last query's view (queryId) replaces the earlier one | service-engineer | CARRIED, disclose |
| P15-2-4 | minor | .gz vs "never binaries" | human ruling | open |
| P15-2-5 | minor | stale 7200 s comment | storage-engineer | CARRIED |
| P15-2-6 | minor | S3 scan failure reported REFUSED (4) not FAILED (1) | storage-engineer | CARRIED |
| P15-2-7 | minor | non-null assertion on hybrid collaboration; execute and ports success path untested | service-engineer | fix before the aws switch |

Not read in either round: run-bounded-pipeline.sh 1-334 and 410-1549 (grep only), deploy.sh outside 325-674, rollback.sh, smoke-test.sh 1-99, load-stores.sh in part, common.sh 795-1160 and most from 1761, the zsh scan, several modules files, most test bodies, the experiment schema, loadgen.py. "No finding" does not cover these.

## Round 3 (narrow: derive.py, schema): APPROVE by reading (Python never run)
P15-2-1, P15-2-2, P15-1-10 REPAIRED; `"phases": true` loosens nothing. Gates G1 and G2 still apply. Carried minors, owner experiment-engineer, to fix before the final derivation: P15-3-1 aborted phases not exported; P15-3-2 plots bridge gaps (visual interpolation; CSVs unaffected); P15-3-3 counters keyed by run ID lose an attempt; P15-3-4 E failed runs leave no file (procedure: create the run directory, console as .log, provenance as .md); P15-3-5 run_id_from; P15-3-6 status reasons; P15-3-7 late scaling activities dropped without a count; P15-3-8 run mismatch unreported. Not read: loadgen.py, run-bounded-pipeline.sh, run-experiment.sh, the rest of common.sh, self-tests, manifests.

## Round 4 (narrow: derive.py, A manifest, README after WO 26): APPROVE by reading (not run)
Repaired: P15-3-3, 3-5, 3-6, 3-7, 3-8. PARTLY: 3-1 (scheduled_end not exported: P15-4-1), 3-2 (null latency still 0 ms in the plot, and 443 can raise: P15-4-2; not reachable with the current loadgen). P15-4-3: the self-test does not cover these; P15-4-4: README spacing. Carried to the final derivation (raw data is unaffected); owner experiment-engineer. No diff against HEAD was available.

## Round 5 (WO 33, 28, 29 by reading): APPROVE; no code finding blocks the commit
Gates: G1 sbt runs and full check; G2 derive.py self-test (human); G3 live probe before the package; G4 mutation runs for P15-2-7. Minors: P15-5-1 fromMap accepts a profile or path vector without researcherIds and a topic vector without topicIds (fix before G1, WO 34); P15-5-2 scan rejects over the bound print no reason; P15-5-3 '=' replacement covers only rejectText; P15-5-4 the probe cannot prove the cause (wording). P15-4-1 to 4-4 REPAIRED by reading. LOAD_DETAIL parser compatible; filter selects only the two S3 Vectors tests by reading (unexecuted). No git diff; several files unread (listed in the session). Refusal 40 by the reviewer (root Grep with a docs glob; not read another way; docs/storage-contract.md agreement unverified).

## Round 6 (WO 38, reports 35, 35b, 37, 40, by reading): APPROVE; no finding blocks the commit
Gates: G1 full check at the final tree; G2 human `derive.py --self-test`; G3 read-only EMR security-group rule check before the cycle 2 plan. The reviewer's own plan count is 12/3/3. It traced D's polls by hand: desired_before 1, 2, 3, 2 and effect_s 38.7, 38.7, 0.9, 0.9 (a hand trace, not a derivation).

| ID | Severity | Finding | Owner | Disposition |
|---|---|---|---|---|
| P15-6-1 | minor | tftest: endpoint swap, an extra rule resource on the groups, and a duplicate map key would pass; the header overclaims | infra-engineer | WO 41 |
| P15-6-2 | minor | the new test is not a gate in check.sh | infra-engineer | WO 41 |
| P15-6-3 | minor, operational | rollback.sh accepts only ECS changes; a partly applied SG change needs another cycle | infra-engineer, deploy-engineer | WO 41 text; WO 39 sheet |
| P15-6-4 | minor | leftover endpoint's group is inferred; check it before 002 | deploy-engineer | WO 39 sheet (describe-vpc-endpoints) |
| P15-6-5 | minor | module header contradicts the no-NAT text | infra-engineer | WO 41 |
| P15-6-6 | minor | self-test cases fail on old code partly by KeyError; two cases test only the note | experiment-engineer | no change required |

Not read: the git diff, parts of scripts, AWS docs, live AWS, requests file, modules source. The reviewer asked whether EMR idle termination works without NAT; the orchestrator read the AWS page (emr-auto-termination-policy.html): the metrics collector must reach a public API Gateway endpoint. Human decision (P15-R10).

## Round 7 (narrow: WO 41 and morning-sheet.md): REQUEST_CHANGES for the sheet text only; WO 41 code APPROVED by reading
P15-6-1, -2, -3, -5 REPAIRED. P15-7-1 (major, sheet cost rule could not stop a paid run), P15-7-2 (gate: check must be complete and contain emr-security-groups), P15-7-3 to 7-7 (minor, sheet text): repaired by the orchestrator in morning-sheet.md; re-read: APPROVE, no blocker; P15-8-1 to 8-6 (minor, text) then repaired without another read. Not read: git diff; parts of scripts; storage loader skip code; AWS pages; live AWS.

## Round 8 (WO 44, Track 2 switch, by reading): REQUEST_CHANGES for morning-sheet 8a only; the code, Terraform, IAM and network acceptable by reading; full check still required
P15-9-1 major (8a omitted infra-design.md; repaired in the sheet). Minors, carried: P15-9-2 one slow first DynamoDB call leaves the query task unready for life; P15-9-3 a denied or mismatched document read appears only in the audit record, so semanticItems 0 is silent; P15-9-4 the expected semantic item is the self-match (1 item), no ranking claim; P15-9-5 about 106 GetItems and 23 Neptune queries per smoke, 504 plausible; P15-9-6 several Neptune read templates never run on real Neptune; P15-9-7 no test pins the switch values. Reviewer disclosed one Glob of infra/terraform names and one Grep over infra/terraform/tests (not refused). Not read: git diff, live AWS, several bodies listed in the session.

## Round 9 (WO 48, results draft against evidence): REQUEST_CHANGES, text only (2 major, 10 minor); no wrong measured number found in the sample
P15-10-1 (required D measurements not stated as missing), P15-10-2 (raw data gate row overclaims) major; minors 10-3 to 10-12. Owner text returned by experiment-engineer (WO 46 follow-up) and edited in by the orchestrator; own parts fixed (close report, E-7). Not checked: medians, counter equality with run-725dd1e5, deployment JSON, git commit hashes, sha256, derive.py beyond arguments. No run needs repeating. Re-read: the draft text is acceptable to copy; P15-11-1 (the sheet copied the old WO 37 draft) and P15-11-2, 11-3 (wording) repaired afterwards by the orchestrator.

## Round 10 (WO 50, E section, derived numbers and gate template): REQUEST_CHANGES, text only (2 major, 5 minor)
No table number was wrong: all 30 E rows, the D and F phase tables, scaling effects, counters, hashes and cost arithmetic agreed. P15-12-1 (why client percentiles are higher: contradicted at c50) and P15-12-2 (detection_s described as alarm evaluation) major; P15-12-3 to 12-7 minor. The orchestrator applied the reviewer's NEW text, except the status line, worded "final once the human has reviewed it"; not re-read by the reviewer, who judged the edits checkable by comparison. Not checked: D raw polls and scaling JSON (derived tables used), the one-running claim for F's other services, the empty source diff (orchestrator's).

Round 1 notes:
Dependency: WO 09 role groups must be in the same prep commit (Routes.scala still exact-match).
No finding: guard (parts read), Terraform (own count also add 25, change 3, destroy 1), loader IAM for the first load, external slice, LLM bounds (8 of 20), percentiles. Neptune egress: narrow, plausible, undocumented; reviewer recommends accepting; human decides.
Reviewer refusal: one Grep over infra/terraform, then named files as the message directs (self-reported; for the human's judgement).
