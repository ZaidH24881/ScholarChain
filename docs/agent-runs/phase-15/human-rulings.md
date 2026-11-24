# Phase 15 human rulings

The rulings P15-R0 to P15-R8 are in prompt.md (verbatim). Later rulings are appended here verbatim with their UTC date.

## Rulings P15-R9 to P15-R14 (Zaid Haidry, verbatim, received 2026-11-24 about 02:40Z)

Prep commit X = 1bcef4f798140df4b015bc344a7740c4dc831030. Plan 01: sha256 c47ecbfe7f5bc084775b4bfcafd8162c11d1b085525441f93a6d3a12c92f1db7, add=25 change=3 destroy=1, stateful 0, only replace = module.runtime.aws_ecs_task_definition.query, IAM none. Approval record releases/approvals/dev-c47ecbfe7f5b.md is committed as the latest commit on main (see git log -1). Package 4a/4b/4c passed; local checks 5a-5d passed (graph healthcheck_exit=0, peak 2.39 GB, startup 185 s; all-role startup 408 s, peak 2.26 GB). Neptune started 2026-11-24T02:16:51Z, now available. Billing: Cost Explorer shows -0.00 for November (credits or lag); ledger set to the conservative 2.48.

P15-R9. Accepted with disclosure: Neptune SG egress 443 to the S3 prefix list, the query task role and SG shared by the readers, trivy AWS-0104. Record each in human-rulings.md and the README/report deviations, with the hardening that would fix it.
P15-R10. EMR A: idle auto-termination 10 min, step timeout plus maximum cluster lifetime 60 min, SC_COST_CAP_USD=2.00 per run. Show the recomputed worst case for A in cost-ledger.md before section 8; stop if it exceeds the remaining allowance.
P15-R11 (.gz / C9). D's per-request log may be committed gzipped if 25 MB or less, listed in SHA256SUMS, raw copy kept in ~/scholarchain-runs/phase-15/. If larger, exclude it from git and record its path, size and sha256.
P15-R12 (C10/C11). The experiment engineer drafts experiments/results/summary-draft.md; I review and copy it to summary.md (give me the cp command). Approval records for D, E and F as in the sheet; A relies on its pipeline approval records, and its manifest references them by path and sha256.
P15-R13 (C1). Keep job-ttl-seconds=3600; use workaround (a): a fresh smoke immediately before D and before F (11 of 20 LLM calls). Record it as a known limitation.
P15-R14. The rule-12 violations (read-only, self-reported) are noted; no action this phase. I will record them in human-gate.md.

### P15-R10 restated (human, 2026-11-24, verbatim, after the orchestrator reported the stop)
"Experiment A allowance is ruled in P15-R10 (previous message): $2.00 cap per run, 10 min idle termination, 60 min max lifetime; record it in human-rulings.md."

Orchestrator note: recorded as given. P15-R10 also says "stop if it exceeds the remaining allowance", and the recomputed worst case (2.92 for two runs) exceeds the 0.97 left under the $6 of P15-R7. The restatement sets per-run bounds but does not say that the stop is waived or that the $6 is raised. Section 8 therefore stays unreleased until the human confirms that one point; sections 6 and 7 are unaffected.

### Section 8 confirmation (human, 2026-11-24, verbatim)
"Confirmed for section 8, Experiment A: P15-R10 stands — SC_COST_CAP_USD=2.00 per run (Hadoop and Spark each), idle auto-termination 10 min, max lifetime 60 min; skip the emr-7 fallback if the remaining Phase 15 allowance is below the fallback's bound. Record in human-rulings.md."

Orchestrator reading: given after the orchestrator reported 2.92 (two runs) against 0.97 remaining, this releases section 8 for the Hadoop and Spark runs at no more than 2.00 each (4.00 in total), so the stop in P15-R10 no longer holds A. The $6 figure itself was not changed; the summary and ledger report any overrun as it is. The fallback (bound 1.46) is SKIPPED unless the ledger at that moment shows at least that much remaining; a skipped fallback is recorded with its reason. This also means that a failed Hadoop run on emr-spark-8.0.0 may end Experiment A without a Spark run. "Max lifetime 60 min" is applied as runtime 3000 s + idle 600 s, step timeout 2340 s.

### P15-R9 disclosures and hardening (orchestrator; to be copied to the README and the report)
| Accepted item | Why it exists | Hardening that would fix it |
|---|---|---|
| Neptune SG egress TCP 443 to the S3 prefix list | The bulk loader reads load files from S3; the group had no egress. The need is inferred, not documented | Confirm the need from a load attempt and VPC flow logs, then remove the rule after the load or restrict S3 access with a bucket-scoped gateway-endpoint policy |
| graph and evidence share the query task role and security group | Deadline; the readers keep the query role's write actions | One role per service: graph read-only (Neptune, S3 Vectors, semantic context); evidence GetItem on query-records only; query keeps the writes. One SG per service; no Neptune egress for evidence |
| trivy AWS-0104 (unrestricted egress) on the shared SG | HTTPS to AWS APIs and the model APIs through NAT | Readers need no model APIs: restrict their egress to interface and gateway endpoints or prefix lists |
| Evidence and explain records expire after 3600 s (P15-R13) | job-ttl-seconds kept | A separate, longer evidence TTL |

## Orchestrator interpretation notes (corrections welcome at any stop)
- N1. F-b: the Neptune half of the P1-a live evidence is an in-VPC `verify-stores` task, because the Mac cannot reach Neptune. DynamoDB and S3 Vectors use `sbt storageAwsLive` from the Mac.
- N2. F-f: the ER step of Experiment A runs locally between the two EMR runs with the recorded adjudications; no LLM call.
- N3. F-g: vector retrieval uses stored document vectors as the query vector (Voyage $0).
- N4. Container Insights stays off; the four free sources in plan.md are the task-count evidence (P0-b allows this with the justification stated).
- N5. `aws` backend is hybrid per P15-R1 P1-a ("everything else may stay on the baked data").
- N7. Experiment A uses the current er-v4 policy; run-038f... (the loaded and served run) used er-v3, which current code cannot reproduce. P15-R1 P0-d asks for comparison "where the inputs match": the Hadoop stage is compared on record counts and counters, the Spark stage is reported as a different-policy run, with the difference explained. Serving and the loaded stores stay on run-038f....
- N8. Finding C1 (WO 13): evidence and explain records expire after 3600 s. Orchestrator choice within the rulings: no TTL change; a fresh smoke query right before D and before F supplies live IDs (about 11 of the 20 allowed queries in total).
- N6. Evidence, explain and query records go to DynamoDB (existing table) so that the evidence service can be stateless (P0-b).
