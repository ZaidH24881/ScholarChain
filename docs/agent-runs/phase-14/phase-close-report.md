# Phase 14 close report (orchestrator)

Phase 14: apply and deploy through human approval. 2026-11-21 to 2026-11-23.

## Outcome
- The dev environment is deployed in account 653749717498, us-east-2: 168 Terraform resources, including Neptune db.t4g.medium, 16 DynamoDB tables, S3 Vectors (5 indexes), 7 S3 buckets, one NAT, ECS Fargate (one arm64 query task, 512/3072), API Gateway HTTP API with a VPC link and Cloud Map, CloudWatch alarms and a dashboard.
- The release is deploy 10: commit f159038ac0d18570b83b1dd23da1d3289c827b0a, plan 10 (PSHA10 d345c92675da9f2aaa9a0e02a4ff14895d1f50880783c2ca202c5d571c6fed56), task definition :5, image sha256:7f6053df9c0c26dddba87220c4fba128592d5cd52d0679ebf0eb513ff28c3732, credential mode profile:scholarchain-process.
  - Record: releases/deployments/dev-20261123T090555Z-f159038ac0d1.json.
  - Report: releases/deployments/dev-20261123T090555Z-f159038ac0d1.md.
- Serving uses image-standin (ruling E1, Option C). The approved run run-038f46c4fec96549c8eff2ff2e90d2d7 is baked into the image (load_manifest_sha256 c27777841380ee05c58322c636b067430e5bc8011c8eb9249bc8696132ae35ae, data_index_sha256 6af8c59dcb2e0537f9724b2093d01fe0fc166a8e23c91b3bfdb80e30196bcec0), with the human load approval record.
- **Stage D gate (P14-R7) met with a real researcher:** smoke 3, `RESULT smoke=full`. Mengying Zhao (gold q04): status ANSWERED, verification VERIFIED, 7 evidence IDs, all 7 resolved through /v1/evidence (H5). Evidence, idempotency replay and the 401 error path all passed. The answer names Zhenge Jia with 2 joint publications; Zhaoyan Shen ranks first with 3. The gold q04 check is a Phase 16 item.

## Stages
- **A:** readiness plan, rulings D1-D12, E1, G1, pre-rulings and S1. Prep work orders 01-15. Checks 01-03. Review rounds 1-3.
- **B:** commit, D2 v3.1 regeneration ($0 Voyage), cache-only stand-in rebuild, package, local container check, bootstrap plan, release tree, dry runs. Blocker I-1 (record parser) was fixed in work orders 16-17.
- **C:**
  - bootstrap and secrets;
  - C1 (credential profile mode, work orders 20-22);
  - deploy-03, F1 (dashboard, work orders 25-26);
  - plan 04, F2 (Cloud Map, work orders 27-28);
  - plans 05 and 06, void;
  - deploy-07, F3 and F4 (required env and /tmp, work orders 31-35);
  - deploy-08, healthy.
- **D:**
  - smoke 1, F5 (output cap, work orders 39-40); deploy-09;
  - smoke 2, F6 (raw-capture diagnosis, work orders 42-45);
  - F7 (one-fence parser and prompt v4, work orders 46-50; local confirmation passed);
  - plan 10, after the human replaced a faulty approval commit (work orders 51-53);
  - deploy-10, smoke 3 passed.
- **E:**
  - deployment report (work order 54);
  - incident report docs/incidents/2026-11-23-deploy-07-query-crash-loop.md (work order 55);
  - repair-log incident timeline I-1 to I-11;
  - human-rulings completed;
  - cost ledger;
  - carry-forward;
  - this report.

Every AWS-mutating action was run by the human outside Claude Code (P14-R0). There was no rollback and no manual AWS change; every failure was fixed forward through a reviewed commit, an approved plan and the release-tree check (P14-R8).

## Checks
The last full check is check-06-output.txt: 1,912 tests, 1,911 passed, 0 failed, 1 skipped, all gates passed, marker 02:25:18 on 2026-11-23. It covers every source change in the phase. The later Stage E edits are docs and evidence only.

New gates this phase:
- record-parsing (7b);
- credential-modes (7c);
- dashboard-shape (10b);
- query-task-env (10c).

## Cost
cost-ledger.md. The AWS spend is a conservative estimate of about $1.25 through 09:30Z, pending Billing; external API spend is about $0.012-0.016. Both are well under the $24, $25 and $20 limits. Neptune has been stopped since about 09:12Z.

## Alarm check
Smoke 3 reported alarms=PASS (all 6 project alarms OK). H3 recorded no alarms in ALARM after deploy 08. Agents cannot check alarms without credentials.

## Evidence collection
The human first moved `smoke-api-key` to ~/scholarchain-secrets/ (carry-forward 34; the token appears in 0 working-tree files and 0 lines of git history, human-verified). The orchestrator then ran `scripts/collect-evidence.sh --runs-dir ~/scholarchain-runs/phase-14`, exit 0:
- `RESULT evidence=evidence/20261123T092545Z-5302d996b9b0 files=318 bytes=4418490 git_sha=5302d996b9b09d011df4ec7f49dcad360c8ce6e4 dirty=true`
- `RESULT index=.../index.json sha256=f9598b7a9d7c5e3ab24d2da1c29fed9d4b7596a8c38d5661c764cda242fac74c`
- `RESULT SHA256SUMS=.../SHA256SUMS sha256=b3dbd2dd4773cbb32415601f91b4dc985b8d37a8f693f8e5e0a30df0bf54ff35`
- Excluded: raw-capture/repro.conf and synthesis-v2.conf (extension not on the allowlist).
- Orchestrator checks: no file name containing "key" and no `sk-ant-` in the evidence directory.

dirty=true reflects the uncommitted Stage E documents.

## Refusals
Rows 19-58 in refusals.md. None was retried in another form. Designated-tool uses (Read and Edit after a refused shell command) are marked. Agent deviations from work-order command rules (pipes, multi-pattern searches) are disclosed in each report.

## Open decisions for the human
Ruled on 2026-11-23 (human-rulings.md, "Rulings on the open Stage E items"):
- the planner fence was accepted as residual risk;
- LiveTaskCount and running-task capture, plus the alarm, go to Phase 15;
- the cost estimate is kept until Billing;
- the deployment and incident reports were accepted as written.

Remaining at the gate:
1. The state-read control gap (work order 27). A summary is below.
2. Ratify the constitutional diffs.

## State-read control gap (work order 27): summary for the gate ruling
- **What happened:** in work order 27, infra-engineer audited for empty Terraform blocks with a recursive `grep` over `infra/terraform` that did not exclude `terraform.tfstate` and `terraform.tfstate.backup`. About 20 lines of local dev state appeared in its tool output. They were resource dependency lists and `"health_check_custom_config": []` for the Cloud Map service. The agent reports no secret-bearing attribute among them, but the content of state cannot be verified now.
- **Rules broken:** CLAUDE.md, "No agent reads ... Terraform state", and the work order's explicit prohibition. The agent self-reported, and based no decision on those lines.
- **Control that failed:** the PreToolUse guards decide by path names in the command text. `guard-dangerous.sh` refuses a command that names `*.tfstate*`, and `guard-paths.sh` refuses file-tool paths. A recursive search of a directory names neither, so it read state without a refusal (known limitation 3, heuristic shell checks; not listed for secret reads).
- **Proposed change (factory-engineer prepares, human ratifies):**
  - (a) In guard-dangerous.sh, refuse recursive `grep`/`rg`/`find`/`cat` and similar under `infra/terraform` (or any directory that contains a `*.tfstate*` file) unless the command carries an explicit exclusion, such as `--exclude=*.tfstate*` or `-g '!*.tfstate*'`. Add hook tests.
  - (b) Document the remaining gap as known limitation 19.
  - Interim: every work order since then says "restrict searches to named file types; never read terraform.tfstate*".
- **Owner:** factory-engineer, with human ratification.

## Constitutional diffs for ratification (factory-engineer, work order 13, Phase 14)
These were committed in the Stage A prep commit (601c2b0). They take effect only after human ratification and a fresh session. `git diff --stat 00b8ce3 HEAD` over the constitutional paths:
- CLAUDE.md (2 lines): plan files are secret material.
- docs/agents.md (34 lines):
  - generated JSON release records (D9, D10);
  - the load-stores.sh `none` row;
  - load and pipeline approval records;
  - collect-evidence --runs-dir wording;
  - the P13-3-2 and B16-4 text;
  - the changelog.
- .claude/settings.json (10 lines): `*.tfplan` read denies, and load-stores.sh denies in 6 forms.
- .claude/hooks/lib-policy.sh (6), guard-paths.sh (1), guard-dangerous.sh (2): the secret-path rule for `*.tfplan`, plus message text.
- .claude/hooks/validate-agent-files.sh (76): structural checks and probes (928 PASS; hook tests 334/0).
- .claude/agents/deploy-engineer.md (17) and infra-engineer.md (4).
- .claude/commands/deploy.md (22) and run-pipeline.md (16).

No constitutional file changed after Stage A. The known-limitation additions proposed in carry-forward 8-10 are not yet drafted.

## Human messages
The human's verbatim rulings and plan approvals are in human-rulings.md. The Stage D report and the Stage E instructions (2026-11-23) are the two final messages of this session. Their substance is recorded in this report, in cost-ledger.md and in repair-log.md.

STATUS: READY-FOR-HUMAN-GATE
