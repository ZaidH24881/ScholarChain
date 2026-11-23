# Phase 14 human rulings

Recorded verbatim by the orchestrator, 2026-11-21. Rulings on docs/agent-runs/phase-14/readiness-plan.md section 5 (D1 to D12).

## Rulings on the readiness plan (verbatim)

Human rulings on the Phase 14 readiness plan (record verbatim in human-rulings.md):

D1, AWS runtime: TWO-TRACK.
 Track 1 (Phase 14, required for the gate): "S3-hosted stand-in" serving mode. The query service uses the existing, tested stand-in read path, but at task startup downloads the approved run's v3.1 export (and the prompts directory, G1) from the artifacts bucket into task-local storage, verifies it against the load manifest's checksums, then serves. /readyz is 200 only when the downloaded run passes the COMPLETE/manifest checks; otherwise 503. Selected by config key (serving backend = s3-standin | aws), default s3-standin for dev. Scope: startup fetch, checksum verification, config, image includes prompts, tests. If you estimate this above ~8 agent-hours, stop and escalate before building.
 Track 2 (Phase 15, time-boxed): the AWS-backed read path for exactly what the smoke query and /readyz read, behind serving backend = aws. It is proven with the storageAwsLive tests against the loaded stores, then switched by config only if it passes the smoke test by Monday 2026-11-23 12:00 Central. Otherwise Track 1 remains, and the README and evaluation disclose that the cloud stores are loaded and live-tested but the serving path reads the S3-hosted export.
 Record Track 2 as the first Phase 15 work item.

D2: approved. Regenerate the DBLP-slice run as v3.1 locally with expectedCounts (spark-engineer prepares the command; I run it). Reuse the embedding cache. Expected Voyage spend $0; if anything would call Voyage, stop and tell me first. Confirm whether the run ID matches run-038f..., and record either way.

D3: approved. A loader subcommand on Main.

D4: approved. One human-only scripts/load-stores.sh (CLAUDECODE refusal, settings denies in all forms, --dry-run, STEP markers, timeouts, exit codes in docs/reproduce.md). It (1) uploads the approved export run to the artifacts bucket (needed by Track 1), and (2) runs the loaders as one-off run-task on the existing query task definition with command and task-role overrides (Track 2 data). Make (1) and (2) separately invocable (--upload-only, --load-only), so Track 1 does not wait on the loaders.

D5/D7: approved. In-memory request-state stores, query max=1 (T3), with the brief deploy overlap disclosed.

D6: approved. Drop the tag condition on the EMR auto-termination permission (scoped to this account and region's clusters), with an IAM-review note in iam-review.md. Skip the other optional Terraform changes.

T1, T2, T3: approved.

D8: confirmed. Bootstrap plan approved in Stage B; full plan and approval in Stage C after the bootstrap commit.

D9: approved. *.json release records generated; the *.md deployment report owned by deploy-engineer.

D10: approved. releases/approvals/dev-load-<run-id>.md (human-owned) and releases/load-runs/dev-<run-id>.json (generated).

D11: approved. Wire the Terraform synthesis model ID into the service's model setting (default claude-haiku-5-5).

D12: approved. No full apply until the prep is reviewed and committed. The bootstrap may run once T1 is committed.

Smoke researcher: Mengying Zhao (gold q04; expected top coauthor Zhenge Jia, 2 joint publications). The smoke must cite evidence IDs that the evidence endpoint returns.

Proceed with Stage A prep under P14-R3. Print the effort estimate for D1 Track 1 before building it.

## Orchestrator notes

- Phase 15 carry-forward, first work item: D1 Track 2 (AWS-backed read path behind serving backend = aws; storageAwsLive tests; switch by config only if the smoke test passes by Monday 2026-11-23 12:00 Central; otherwise Track 1 remains with the disclosure above). Recorded also in phase-close-report.md and the Phase 14 carry-forward list at close.
- D1 Track 1 effort estimate: requested from the owners (work order 04, read-only). Result: storage-engineer about 14-18 h total, service-engineer about 13.5 h (11.5-16) total, both above the about-8-hour cap. Escalated to the human before any build (2026-11-21); see the escalation below.

## Escalation E1: D1 Track 1 estimate above the cap (orchestrator, 2026-11-21)

Sources: work-order-04-report-storage.md, work-order-04-report-services.md. Options presented: (A) lean Track 1 about 11-12 h (recommended), (B) complete Track 1 about 15-17 h, (C) data baked into the image about 4-6 h. Nothing was built before the ruling.

## Ruling on escalation E1 (verbatim, 2026-11-21)

Ruling on escalation E1 (record verbatim in human-rulings.md). This revises my D1 Track 1 ruling.

1. Option C: the approved run is baked into the image. Conditions:
 (a) package.sh takes --data-run <run-id> and the path to the approved v3.1 run output. It copies exactly that run's export files plus prompts into the image, and records in the package manifest: the run ID, the load-manifest sha256, a per-file index (path, size, sha256) and its sha256, and the image digest. The package stays releasable only when the git tree is clean AND the data index matches the approved run.
 (b) The approval record releases/approvals/dev-load-<run-id>.md (mine) pins the run ID, the load-manifest sha256 and the data-index sha256. deploy.sh refuses if the package manifest's data entries differ from the approval record.
 (c) At startup the service verifies the baked files against the baked index, then runs the stand-in's existing count, hash and COMPLETE checks; /readyz is 200 only if all pass, else 503.
 (d) Config: serving backend = image-standin (dev default) | aws (Track 2). Rename accordingly; there is no S3 fetch code.
 (e) docs/reproduce.md explains that the data is a pipeline output identified by run ID and hashes, not a git artifact, and gives the exact commands that regenerate it.
 Track 2 (the AWS read path, Phase 15, deadline Monday 2026-11-23 12:00 Central) is unchanged. load-stores.sh is still needed for Track 2 (upload plus loaders) but is not on the Phase 14 critical path. Build it after Track 1 if time allows, else first thing in Phase 15.

2. ER decisions: INCLUDE them in the image (no streaming code is needed under C). Task memory sized accordingly.

3. Task size: approved, 512 CPU / 3072 MiB, with a 300 s health-check grace. Include it in the tfvars change with T1-T3, then a fresh plan. Record the ~$0.015/h increase in cost-estimate.md and the ledger projection.

4. The vector stand-in rebuild: run IngestionMain --execute with VOYAGE_API_KEY set to an invalid placeholder (for example invalid-cache-only), never the real key. If every embedding comes from the cache it succeeds at $0. Any cache miss fails with an auth error and spends nothing; if that happens, stop and report the miss count. Give me the exact command (I run it), right after the v3.1 regeneration (D2). It must also emit the load-state items /readyz needs.

5. Audit records in /tmp lost on task stop: accepted and disclosed in the deployment report and README limitations.

Proceed with Stage A prep: Option C, T1-T3 plus the task size, D3, D9-D11, and the constitutional items. Then checks, review, and STATUS: READY-FOR-PREP-COMMIT, with the commands for D2 and the rebuild (point 4) listed in the order I run them.

## Ruling G1: health-check grace (question dialog, 2026-11-22; answer verbatim)

Question (orchestrator): the query ECS service has no load balancer and no container health check, so AWS documents the grace period as unused and the provider docs say it is only valid with a load balancer; if ECS rejects it, the first full apply fails creating the query service. What should Terraform set? Options: "Grace 0 / omitted (Recommended)", "Keep 300 s", "Add a /healthz container check + 300 s".
Answer: "Grace 0 / omitted (Recommended)". This revises the 300 s part of E1 ruling 3; the 512 CPU / 3072 MiB task size stands.

## Pre-rulings for READY-FOR-PREP-COMMIT (verbatim, 2026-11-22)

Pre-rulings for READY-FOR-PREP-COMMIT (record in human-rulings.md):
1. The bootstrap package carries the approved data: accepted. That fixes my morning order: D2 v3.1 regeneration, then the cache-only vector stand-in rebuild, then package.sh --data-run (releasable, clean tree), then bootstrap. List the commands in exactly that order.
2. The *.tfplan deny covering shell commands: accepted. Agents work only from plan-summary and plan-output text files; .tfplan binaries are handled only by me through plan.sh and deploy.sh outside Claude Code. Commands printed for me in reports may name .tfplan paths; agents must not execute them.
Continue: check-01, then review and repairs, then READY-FOR-PREP-COMMIT. Escalate only for anything outside the rulings.

Orchestrator note: under I3 and the release-tree rule, "package.sh --data-run (releasable, clean tree)" runs as `package.sh ... --data-index-only` (values to pin), then the human commits `releases/approvals/dev-load-<run-id>.md`, then the releasable `package.sh` at that commit; the local container check follows before the bootstrap. The listed order keeps these sub-steps inside the package step.

## Ruling S1: secret-put form (verbatim, 2026-11-22)

Secret-put ruling: use the --secret-string file:///dev/stdin form only; remove the command-line form from stage-b-commands.md and the Stage C commands. Record it in human-rulings.md.

Orchestrator note: applied in stage-b-commands.md (Stage C secret puts) and readiness-plan.md section 6 (marked superseded); docs/reproduce.md:2194-2201 is routed to documentation-engineer. The value is passed as `printf '%s' "$SC_SECRET_VALUE" | aws secretsmanager put-secret-value ... --secret-string file:///dev/stdin` (printf is a shell builtin, so the value never appears in any process's argv; `'%s'` adds no trailing newline).

## Ruling C1: credential_process profile mode (verbatim, 2026-11-23)

Stage C blocker before the full apply. The aws login credentials exported for the scripts last only ~15 minutes (export at 01:47:02Z expired 02:01:56Z), but the full apply creates Neptune (15-25 min), so the apply would fail mid-way with expired credentials and could leave Neptune tainted. sts:AssumeRole on AccountFullAccessRole (role chaining for a 1-hour session) is denied (AccessDenied).
Human ruling C1: support a credential_process profile. I created profile scholarchain-process in my ~/.aws/config (credential_process = aws configure export-credentials --profile scholarchain --format process, region us-east-2); aws sts get-caller-identity --profile scholarchain-process works. The CLI and the Terraform AWS provider re-invoke credential_process automatically on expiry.
Route to infra-engineer (scripts/lib/common.sh and every human-run AWS script: plan.sh, deploy.sh, rollback.sh, smoke-test.sh, cleanup.sh, run-bounded-pipeline.sh, run-experiment.sh, archive-evidence.sh, load-stores.sh if present):
- Accept a new mode, SC_AWS_PROFILE=<name>: the scripts export AWS_PROFILE=<name> for aws and terraform, and do not require or export static env credentials. Keep the existing env-credential mode working.
- Keep every safety check: account = --expect-account via sts get-caller-identity; region us-east-2 only; temporary credentials only (verify via aws configure export-credentials --profile <name> --format env that a session token is present; refuse AKIA long-term keys); credential values never printed; no agent reads ~/.aws.
- Print the credential mode in the logs and the deployment record (profile name only).
- Tests for both modes; bash -n, shellcheck, the script test harness; a quick code-reviewer pass on this diff only.
- Update stage-b-commands.md, docs/reproduce.md (the 15-minute lifetime, why profile mode is required for long applies), and the Stage C commands: from here on I run with SC_AWS_PROFILE=scholarchain-process.
Then give me the commit command. After it: a new full plan (NN 03), package at that commit, the approval record, the release-tree check, a normal-mode deploy dry run, then the deploy. Nothing is committed or approved for plan-02.

Orchestrator notes:
- Owners: infra-engineer for the scripts (work order 20), documentation-engineer for docs/reproduce.md (work order 21), the orchestrator for stage-b-commands.md, and code-reviewer for the review (work order 22).
- Plan 02 is void: no approval record, nothing committed. The bootstrap state is recorded with the bootstrap evidence.

## Ruling F1: fix forward after the deploy-03 apply failure (verbatim, 2026-11-23)

Stage C deploy-03 FAILED at apply (exit 1), per P14-R8: no rerun or manual fix. Log copied to docs/agent-runs/phase-14/deploy-03.txt. State backup: /Users/zaidhaidry/scholarchain-tfstate-backups/dev-20261123T025101Z-0aef78df98a4-deploy.tfstate sha256=97df098cafacc22d07bcfdc964c7857938ccf4016d7cf97a4cf18134db0548b7. The image was pushed (ECR digest sha256:2f64528b...8830, match). Neptune cluster and instance were created (instance "Creation complete after 10m52s"). The outputs file was renamed .stale-20261123T025101Z.
Error: module.observability.aws_cloudwatch_dashboard.this (modules/observability/main.tf line 395): PutDashboard InvalidParameterInput, "The dashboard body is invalid, there are 24 validation errors", first: dataPath /widgets/2/properties/metrics/0 "Should be array" / "metrics has to be an array of array of strings, with an optional metricRenderer object as last element".
Fix-forward ruling F1:
1. infra-engineer fixes the dashboard body so every metrics entry is an array of arrays (namespace, metric name, dimension name/value pairs, optional trailing options object), for every widget. Add an offline validation test (check.sh) asserting that shape for the rendered dashboard JSON, since agents cannot call PutDashboard. Keep the dashboard content the elasticity evidence needs (ECS CPU, memory, running task count, API latency and errors, Neptune CPU, NAT); Phase 15 will extend it.
2. From the deploy-03 log, list exactly which planned resources were NOT created (skipped after the error), and predict the plan-04 counts (expected: only creates, 0 destroy, 0 stateful changes; an in-place update of the task definition or service only if the image tag changes).
3. bash -n, shellcheck, terraform fmt and validate, the check.sh gates, a quick code-reviewer pass on this diff only.
Then give me the commit command and the Stage C sequence for plan-04 (package at the new commit, approval, release-tree check, dry run, deploy). Note Neptune and NAT are billing now; keep this tight.

## Ruling F2: stop the Cloud Map service replacement (verbatim, 2026-11-23)

Plan-04 NOT approved. Replacements found:
  module.runtime.aws_ecs_task_definition.query must be replaced (line 615, container definitions: image tag Y->Z; expected and OK)
  module.runtime.aws_service_discovery_service.query must be replaced (line 647: health_check_custom_config {} # forces replacement)
  plus in-place updates of aws_apigatewayv2_integration.query and aws_ecs_service.query.
Ruling F2: the Cloud Map replacement is not acceptable. It is a perpetual diff (the deployed service has no matching health_check_custom_config in state), destroy-before-create would try to delete a Cloud Map service with a registered task (likely ResourceInUse, failing the apply), it would break API routing during the window, and it would recur on every later apply. infra-engineer: make aws_service_discovery_service.query stable, either with lifecycle ignore_changes = [health_check_custom_config] or by matching what AWS stores. Pick the one that keeps ECS custom health reporting working, and explain it. Confirm with terraform validate and the offline tests that no other resource has the same pattern (check all aws_service_discovery_service and similar empty blocks). Predict the plan-05 counts (expected: add=2 change=1 destroy=1, i.e. dashboard plus task-definition replace plus ECS service in-place, and no integration change). Quick code-reviewer pass on this diff only, then give me the commit command. Package and plan-05 at the new commit follow; plan-04 is void (move its three text files out like plan-02).

## Ruling F3: required startup configuration in the task definition (verbatim, 2026-11-23)

Deploy-07: apply OK (image pushed, digest sha256:cbad2954...232e match; outputs 44; state backup /Users/zaidhaidry/scholarchain-tfstate-backups/dev-20261123T034743Z-d2018e63ecc6-deploy.tfstate sha256=37d83caf...1a82), but verify FAIL. Root cause from CloudWatch /scholarchain/dev/ecs/query: every task (task definitions :1 and :2) exits 1 about 3 s after start with
  "services refused to start: models.embedding-model-version: Missing required configuration 'models.embedding-model-version' (blank or CHANGE_ME): set environment variable SCHOLARCHAIN_EMBEDDING_MODEL_VERSION ..."
ECS rolled back to :1, which crash-loops too (stopCode EssentialContainerExited, exit 1); running 0. So the service has never started since deploy-03. Log copied at docs/agent-runs/phase-14/deploy-07.txt.
Ruling F3 (fix-forward; no rollback, no manual change):
1. infra-engineer: the query task definition must set every configuration key the service requires at startup in image-standin mode. Derive the list from ConfigLoader/RuntimeConfig/ServingConfig (the keys that refuse blank or CHANGE_ME), not from memory. Values must be the real ones for dev: the embedding provider, model ID and version must match the baked run's vector data (the rebuild reported provider=voyage model=voyage-4-lite version=ems1-8904872500bf63ee; confirm against the data and config, and explain); the synthesis model is claude-haiku-5-5; the buckets, table prefix, Neptune endpoint and vector bucket come from Terraform resources. Secrets stay as Secrets Manager ARNs.
2. Add an offline gate in check.sh: a test that renders the query task definition's environment (terraform test, or a parse of the module) and asserts it covers every required key from the code's own list, with no blank or CHANGE_ME values. Our local container check passed only because docker run supplied these by hand; this gate makes that drift impossible.
3. service-engineer: confirm the required-key list, and that no other startup check (prompts dir, data dir, model IDs) will refuse in Fargate.
4. terraform fmt and validate, check.sh --skip-sbt (or full if code changed), a quick code-reviewer pass on this diff only.
Predict the plan-08 counts (expected: task definition replace plus ECS service in-place: add=1 change=1 destroy=1; no Cloud Map or integration change, dashboard already created). Then give me the commit command and the sequence (package, plan 08, approval, release tree, dry run, deploy).

## Ruling F4: the /tmp audit-root fix goes into the Dockerfile (question dialog, 2026-11-23; answer verbatim)

Question (orchestrator): the F3 fix is approved and the gates pass. But Fargate creates the /tmp task volume root-owned 0755, so UID 10001, with a read-only root filesystem, likely cannot create /tmp/scholarchain/audit, leaving the task at healthz 200 and readyz 503. The local check used a 1777 tmpfs. The proposed fix is in the Dockerfile (build-engineer): create /tmp/scholarchain/audit owned by 10001, set /tmp to 1777, and add VOLUME ["/tmp"]. Options: "Add Dockerfile fix now (Recommended)", "Commit F3 alone first", "Disable read-only rootfs".
Answer: "Add Dockerfile fix now (Recommended)". build-engineer adds the Dockerfile change; the human reruns the local container check with a Docker volume at /tmp instead of a tmpfs; code-reviewer checks it; it goes into one commit with F3.

## Ruling F5: synthesis output cap after the Stage D abstention (verbatim, 2026-11-23)

Stage D smoke (H4) FAILED at the query step only: status 200, ABSTAINED, abstention.code OUTPUT_LIMIT_REACHED ("stop reason max_tokens"); 7 evidence items retrieved; latency 8522 ms; idempotency replay 200 (3 ms); error path 401 UNAUTHORIZED as expected; readyz=200; alarms PASS; neptune instance available. Service log: query.finished abstention=OUTPUT_LIMIT_REACHED evidence=7 auditErrors=0. Log: the stage-d-smoke file in ~/scholarchain-runs/phase-14/ (I will copy it into docs/agent-runs/phase-14/stage-d-smoke-1.txt).
Ruling F5 (fix-forward, overnight; no rerun until fixed): the synthesis output cap (1500) is too low for real answers. This is the Phase 9 finding (run 4 needed synthesis-max-tokens 4096) and the "4096 default" carry-forward.
1. rag-engineer: make the dev synthesis output cap 4096, by the minimal correct route (reference.conf default or task-definition env; justify). Check the planner cap (600) for the same risk. Thinking stays disabled for synthesis.
2. Timeout budget: confirm that LLM timeout plus retrieval fits the server and workflow bounds (ruling 10), AND that a sync query exceeding API Gateway's 30 s HTTP-integration limit degrades to the documented 504 DEADLINE_EXCEEDED plus job-result polling, which smoke-test.sh already handles. If the budget needs a change, propose it with numbers. Do not exceed the per-query spend cap; recompute the cap check with 4096.
3. Tests: a unit test pinning the dev cap, a test that a max_tokens stop still abstains (unchanged safety), check.sh, a code-reviewer pass on this diff.
4. Prepare the full morning sequence: commit, package, plan NN 09 (predict the counts), approval, release tree, dry run, deploy, readiness checks, smoke (H4), and the evidence check (H5). Mark which steps need Neptune running.
Also record: D08 verified (task definition :3, startup 118493 ms on Fargate, keySource secrets-manager, ready=true, /tmp fix proven), and the smoke LLM cost (one call, about $0.001; I will confirm from the Anthropic console).

## Ruling F6: MALFORMED_MODEL_OUTPUT on Stage D smoke 2 (verbatim, 2026-11-23)

Stage D smoke 2 FAILED at query: 4096 cap worked (no OUTPUT_LIMIT); sync POST 504 after 15002 ms as designed, job-result polling worked (409 JOB_NOT_COMPLETE then 200); query.finished abstention=MALFORMED_MODEL_OUTPUT evidence=7 auditErrors=0 (06:42:17Z, queryId q:66fa81230a283d3303a9677bd67c6ae0). Deploy 09 itself is fine (ready=true startupMs 152783, readyz 200, alarms PASS). Smoke log: the stage-d-smoke-2 file in ~/scholarchain-runs/phase-14/ (I will copy it to docs/agent-runs/phase-14/stage-d-smoke-2.txt).
Ruling F6 (overnight diagnosis; no rerun of H4 until fixed):
1. Leading hypothesis: answer-synthesis-v3 (Phase 11 ruling 11) was never tested against the live model (Phase 11 R2); Phase 9's live successes used v2. With the 4096 cap, this is the first complete v3 output to reach the parser. Also consider parser strictness (code fences, trailing text, schema fields, escaping), the planner output, and JSON-repair behaviour.
2. rag-engineer: analyse the parser against the v3 prompt's instructed format, and list the most likely mismatches. Prepare a LOCAL reproduction for me to run in the morning: the same question ("Who are the five most frequent direct coauthors of Mengying Zhao...") against the same baked run and the stand-in, image-standin config, the real Anthropic key read via read -s into one process only, bounded to at most 3 LLM calls and $0.05, writing the RAW model output and the parser error to a local file under ~/scholarchain-runs/phase-14/ (never into the repo with secrets; the output is public data). Give exact commands.
3. After I run it: fix (prompt or parser or both) with the captured raw output as a test fixture, plus a test that malformed output still abstains; check.sh; review; then the deploy cycle (plan 10) and smoke 3.
4. Note for the record: the Phase 14 gate requires one evidence-backed answer. If the morning fix fails twice, prepare a fallback proposal (for example pinning v2 for synthesis if v2 passes the local reproduction), with its trade-off (ruling 11's semantic-claim mitigation) stated.

Orchestrator record: D09 verified (ready=true, startupMs 152783, readyz 200, alarms PASS). The F5 cap is proven live: no OUTPUT_LIMIT_REACHED, a sync 504 at 15002 ms, then job polling 409 JOB_NOT_COMPLETE and 200.

## Ruling F7: accept exactly one surrounding fence; unfence the v3 prompt (verbatim, 2026-11-23)

F6 capture done (summary in docs/agent-runs/phase-14/f6-capture-summary.txt; capture at ~/scholarchain-runs/phase-14/raw-capture/capture.json; spent $0.0039853; sk-ant count 0). Note: RawCapture needs sbt -J-Xmx3g (default 1 GB OOMs in LocalErDecisions); fix the runbook.
Findings: planner ACCEPTED (125 tokens). v3 synthesis: end_turn, 2044 output tokens, strict verdict "the reply is not one JSON object", containsFence=true, ifExtracted=ACCEPTED, so the content is valid and only the markdown fence breaks strict parsing. v2 fallback: 523 tokens, SCHEMA errors ($.claims[0].uncertainty longer than 300; $.claims[1].kind not in enum), so v2 is NOT a viable fallback.
Ruling F7 (fix-forward):
1. rag-engineer: the synthesis (and planner) parser accepts exactly one surrounding markdown fence (```json or ```, optional surrounding whitespace) and nothing else outside it; anything more (text before or after, two fences, nested) still abstains MALFORMED_MODEL_OUTPUT. All schema and claim-verification checks are unchanged.
2. The v3 prompt states explicitly: output only the raw JSON object, no markdown or code fences. Remove any fenced example that invites fencing. If the prompt text changes, bump the prompt version (answer-synthesis-v3.1 or v4) and record it in provenance.
3. Tests: the captured synthesis raw text as a fixture (public data) is ACCEPTED after the fix; negative tests (text plus fence, two fences, an unclosed fence) still abstain; the existing malformed-output tests unchanged. check.sh full, code-reviewer pass.
4. Then the commit command and the morning sequence: package, plan 10 (expect add=1 change=1 destroy=1), approval, release tree, dry run, deploy, H1-H3, start Neptune before H4, smoke 3 (H4), H5. Optional: a second local RawCapture run on the fixed code to confirm ACCEPTED before deploying (one more call, about $0.004). I approve that run.
Record the v2 schema failures as a Phase 16 note (v2 is not a fallback).

Orchestrator notes:
- Phase 16 note: answer-synthesis-v2 is not a viable fallback. On the F6 capture it failed the schema: $.claims[0].uncertainty was longer than 300, and $.claims[1].kind was not in the enum. F6 item 4's v2 fallback is withdrawn.
- Runbook fix: f6-repro-commands.md steps 1-2 use `sbt -J-Xmx3g -batch` (applied).
- Cost: F6 capture $0.0039853 (recorded in cost-ledger.md).

## Fix-A instruction and Stage D/E instructions (verbatim, 2026-11-23)

"Fix A done: replaced the unpushed bad commit. New HEAD=<paste>; approval record releases/approvals/dev-d345c92675da.md with full plan_sha256 d345c926...6fed56 and source_git_sha f159038a...827b0a. Rerun the release-tree check, then give me the dry-run and deploy commands for plan 10."

"F5 committed ... Neptune is running (never stopped)." Later: "F7 committed ... Neptune is starting." The Stage D report and the Stage E instruction ("Stage D PASSED ... Proceed with Stage E ...") and the Stage E additions ("Also in Stage E: 1. human-rulings.md must contain every human ruling ...") are recorded in phase-close-report.md, section "Human messages".

## Plan approvals and apply decisions (verbatim human messages, 2026-11-23)

Every plan approval record under releases/approvals/ was written and committed by the human. The orchestrator recorded the human's messages:

- **Bootstrap plan (NN 01).** "Stage B step 7 done. X=9db297c21f67016ca607793905fc491c5515d699, NN=01, PSHA=15ebb395dee9de6f70906719d032ef29d9766e5943c9698574a673fefe0ae45a. Bootstrap plan: add=5 change=0 destroy=0 (1 aws_ecr_repository, 1 aws_ecr_lifecycle_policy, 3 aws_secretsmanager_secret), source_git_clean true. Approval record releases/approvals/dev-15ebb395dee9.md committed. Local container check passed (startupMs 175782, peak 2081497088 bytes, readyz 200; docs/agent-runs/phase-14/human-local-container-check.txt). Prices recorded in cost-ledger.md. Run step 8 ..."
- **Plan 02.** Void. Ruling C1: "Nothing is committed or approved for plan-02."
- **Plan 03.** "Stage C step 4 done. Y=0aef78df98a47db4023bcf6f85a7f19ab6f19e4b. Package at Y: releasable=true ... Plan NN=03: PSHA3=348afc237ffd4508e9ac02ac23639111d4c985308a4c0affebeae65f3a68abbd, add=168 change=0 destroy=0, stateful 0, credential mode: profile (scholarchain-process), normalized digest 2c49d200... (identical to void plan-02). Approval record releases/approvals/dev-348afc237ffd.md committed."
- **Plan 04.** Not approved (ruling F2: "Plan-04 NOT approved.").
- **Plans 05 and 06.** Void: "Plans 04, 05 and 06 are void, with their text files moved to ~/scholarchain-runs/phase-14/void-plan-0N/. Plan-05: transient S3 refresh read of the raw bucket (the bucket exists, no DeleteBucket in CloudTrail, state intact and matching the deploy-03 backup). Plan-06: my interrupted run left empty files."
- **Plan 07.** "Plan 07 at Z=d2018e63ecc6dcbfd64734ec2e8ea3ecb6de832f: PSHA7=3ae45c822e89d29bd14d22623a8eb1c5a7b6363a09e9fda3ac909b660f59f880, add=2 change=1 destroy=1 (dashboard create, task definition replace, ECS service in-place), stateful 0, credential mode profile. Package at Z releasable (manifest target/package/d2018e63ecc6/package-manifest.json sha256 24101d37...). Approval record releases/approvals/dev-3ae45c822e89.md committed."
- **Plan 08.** "F3/F4 committed. Z=633efd9d4b1ebd0bec7223a785a6082e40d07392. Package at Z releasable (manifest target/package/633efd9d4b1e/package-manifest.json sha256 1f3473a0...). F4 local check PASSED with Fargate /tmp semantics (volume /tmp, audit dir owned by 10001, uid 10001, read-only root, ready=true startupMs 200615, readyz 200, peak 2359660544): docs/agent-runs/phase-14/human-local-container-check-f4.txt. Plan 08: PSHA8=cdf8704e5615fc60a0322df790904ffa451408531fe7ec2a3cb4c00591e12988, add=1 change=1 destroy=1 (task definition replace, ECS service in-place), stateful 0, profile mode. Approval record releases/approvals/dev-cdf8704e5615.md committed. Secrets were verified earlier (anthropic 106, voyage 46, api-auth-token 64 chars, all AWSCURRENT)."
- **Plan 09.** "F5 committed. Z=76ed36e785f94f276a5e0e201f035d1d429b90bc. Package at Z releasable (manifest target/package/76ed36e785f9/package-manifest.json sha256 1684f2fe...). Plan 09: PSHA9=c23dc8164cbd782aa4d3880571537bea278b17a49b773839e697ec256abb5121, add=1 change=1 destroy=1 (task definition replace, ECS service in-place), stateful 0. Approval record releases/approvals/dev-c23dc8164cbd.md committed. Neptune is running (never stopped)."
- **Plan 10.** "F7 committed. Confirmation run PASSED ... Z=f159038ac0d18570b83b1dd23da1d3289c827b0a; package releasable (manifest target/package/f159038ac0d1/package-manifest.json sha256 66a4b0c5...). Plan 10: PSHA10=d345c92675da9f2aaa9a0e02a4ff14895d1f50880783c2ca202c5d571c6fed56, add=1 change=1 destroy=1, stateful 0. Approval record releases/approvals/dev-d345c92675da.md committed." The first record was faulty (dev-.md); it was replaced by the human (fix A, HEAD 40d85d9a).
- **Apply go-aheads.** For each deploy the human wrote "Declare READY-FOR-HUMAN-APPLY if deploy-engineer agrees" (dry runs 03, 07, 08 and 10; dry run 09 by the equivalent message). The human then ran deploy.sh personally.

## Rulings on the open Stage E items (verbatim, 2026-11-23)

Key moved to ~/scholarchain-secrets/smoke-api-key (mode 700 dir); "ls ~/scholarchain-runs/phase-14 | grep -c key" printed 0. Verified the token value appears in 0 working-tree files and 0 lines of git history. Future smoke commands use the new path. Run collect-evidence.sh --runs-dir ~/scholarchain-runs/phase-14 now.
Rulings on the open items:
1. Planner fenced example: ACCEPTED as residual risk. The parser tolerates exactly one surrounding fence for the planner too; the captures showed the planner unfenced and ACCEPTED. No query-planner-v2; note it for Phase 16.
2. LiveTaskCount: carry to Phase 15 elasticity work. The running task count must be captured for the scale-out/in evidence (Container Insights during the experiment window, or ECS service events plus Application Auto Scaling activity, with justification). Add the incident report's suggested alarm on running task count below desired.
3. State-read control gap (WO 27): I have never seen the finding text. Put a one-paragraph summary in your next message (what was read, by which agent, which control failed, the proposed control change and its owner) and I will rule at the gate.
4. Billing: keep the conservative CUMULATIVE_AWS_SPEND_USD=1.25 for now. I will replace it with the Billing console's month-to-date figure at the gate or early in Phase 15 (Cost Explorer lags about 24 h).
5. The deployment report and the incident report: accepted as written; I will review them at the gate.
Then declare READY-FOR-HUMAN-GATE.

## Ruling on the state-read control gap (verbatim, 2026-11-23)

State-read ruling (WO 27): recorded as incident I-12, severity low. Terraform state holds no secret values (secret containers only, values put out-of-band; Neptune uses IAM auth, no master password); the agent self-reported and no decision rested on it. Approve factory-engineer's proposed control (guard-dangerous.sh refuses recursive search or listing under infra/terraform, or any directory holding *.tfstate*, unless state is explicitly excluded; hook tests; known limitation 19 for the remainder) as the FIRST work order of Phase 15, ratified at the Phase 15 gate. The interim rule (named file types only, never terraform.tfstate*) stays in force. Record this in human-rulings.md and carry-forward.md. No further Phase 14 changes; I am closing the gate now.

## Rulings not given in this session (all superseded by the rulings above)

- **Planner prompt fence residual risk.** query-planner-v1.md:50-62 still shows a fenced schema example (code-reviewer work orders 48 and 50; rag-engineer work order 46). The orchestrator asked the human to accept it as a residual risk or order a query-planner-v2. No ruling was given in this session. Open.
- **Dashboard metrics.** The only human ruling is F1 point 1: keep the dashboard content the elasticity evidence needs (ECS CPU, memory, running task count, API latency and errors, Neptune CPU, NAT), with Phase 15 to extend it. No separate ruling was given on LiveTaskCount standing in for RunningTaskCount (Container Insights is off; code-reviewer could not confirm that LiveTaskCount is published without it). Open.
- **The work order 27 state-read control gap.** Asked; no ruling given. Open.

## Orchestrator interpretation notes on the E1 ruling (2026-11-21; corrections welcome at any stop)

- I1. "The load-manifest sha256" is one value over the three manifests (neptune, dynamodb, s3-vectors); the exact recipe is fixed in prep-interfaces.md. Each manifest's own sha256 is also in the data index.
- I2. "Exactly that run's export files" also covers the rebuilt vector stand-in and the ER decisions (ruling point 2), because the stand-in read path needs all of them. Everything baked is in the one data index.
- I3. Ordering: the load approval record must be committed before the releasable package. The release-tree rule allows only the plan approval record in descendant commits, so `package.sh` reports a not-releasable package with the values to pin when the record is absent; the human commits the record and packages again.
- I4. D3 (the loader subcommand) serves only load-stores.sh (Track 2). It is scheduled in wave 2 with load-stores.sh, after wave 1 (Track 1 and the deploy prep) passes the full check; if time runs short, both move to Phase 15 first thing, as the ruling allows for load-stores.sh.
- I5. The G8 script carry-forwards (the digest-versus-package check, the expected-unready smoke mode, the alarm-state step, P13-3-2 to P13-3-4, collect-evidence runs-dir and *.md, the pipeline approval-ref binding, the WARN wrap) are included in wave 1 because the gate needs the digest and alarm checks and the Phase 13 gate assigned them to Phase 14. D6 (the tag condition) is included as approved earlier.
- I6. G6 (`dynamodb.index-prefix`) is needed only by the aws backend and moves to Phase 15 with Track 2.
- I7. The README does not exist until Phase 17; the audit-record limitation (point 5) is carried there and disclosed in the deployment report now.
