# Phase 14 repair log

| Id | Severity | Owner | Decision | Round | Files | Rerun evidence | State |
|---|---|---|---|---|---|---|---|
| P14-1-1 | major | service-engineer (bind first); documentation-engineer (docs, local-check criterion) | Option (a): bind the listener before verification and open; `/readyz` 503 until the runtime is ready. Under Option C the data is baked, so `/readyz` turns 200 after startup without a load step; `--expect-unready` accepts 200. | 1 | services: Main.scala (`prepare`, `startWith`, bind then background `runtime-open` thread; `services.listening` at bind; `services.started` at the runtime decision), ServingRuntime.scala (`LateRuntime`: one `AtomicReference` leaving Pending at most once by CAS, justification comment; `StartupDeps.verifyConfigured`), Routes.scala (`RequestHandler`), Server.scala, ServingStartupSuite.scala (+4 tests); orchestrator: local-container-check.md checks and pass criteria; infra: smoke-test `--readyz-wait` (follow-on, open); documentation: reproduce.md (open) | services: services/scalafmtCheckAll ok; services/test 107/107 | services done; infra follow-on and docs open |
| P14-1-2 | minor | infra-engineer (post-build re-hash); service-engineer (log runId, dataIndexSha256) | fix | 1 | infra: package.sh (after `docker build`: re-hash data-index.json vs DATA_DIS, staged file list vs selection, image data labels; exit 1 `STEP image FAIL`); common.sh (`sc_verify_image_data_labels` optional exit-code arg, default 4) | infra: bash -n, shellcheck -x ok; services: `services.started` carries `runId` and `dataIndexSha256` (tested against the golden values) | done (pending full check and review) |
| P14-1-3 | minor | infra-engineer | fix | 1 | variables.tf `query_prompts_dir` `^(/[A-Za-z0-9_-][A-Za-z0-9._-]*)+$` plus no `.`/`..` segment (stricter than core) | terraform fmt -check, validate ok | done (pending full check and review) |
| P14-1-4 | minor | infra-engineer (deploy.sh text); factory-engineer (/deploy text, constitutional) | fix | 1 | infra: deploy.sh bootstrap next line names the four data flags and the load record | bash -n, shellcheck ok; factory: deploy.md gate 8, gate 9 (I3 order with `--data-index-only`), bootstrap steps 2 and 6; docs/agents.md approval-records bullet and changelog item 10; validator 928 PASS, 0 FAIL, hook tests 334/0 | done (pending full check and review) |
| P14-1-5 | minor | infra-engineer | fix | 1 | infra/terraform/docs/cost-estimate.md orphan header removed | n/a | done |
| P14-1-6 | minor | infra-engineer; documentation-engineer (reproduce.md) | bump to /2 and update consumers and docs | 1 | deploy.sh and rollback.sh `scholarchain.deployment-record/2`; rollback record `data: null`; scripts/README.md; no script parses schema_version | bash -n, shellcheck ok; trivy (run without --tf-vars) 13 known findings, none new | scripts done; reproduce.md text open |
| P14-1-7 | minor | domain-engineer (keys); service-engineer (wiring) | fix | 1 | domain: ServingConfig.scala (`ImageStandinConfig(dataRoot, auditRoot, maxFiles: Int, maxTotalBytes: Long)`, `MaxFilesPath`, `MaxTotalBytesPath`, >= 1 rules), ConfigLoader.scala (env `SCHOLARCHAIN_DATA_MAX_FILES`, `SCHOLARCHAIN_DATA_MAX_TOTAL_BYTES`), reference.conf (200000, 4294967296), ServingConfigSuite.scala (+5 tests) | domain: core/scalafmtCheckAll ok; core/test 643/643; services: verifier built from `ImageStandinConfig.maxFiles/maxTotalBytes` (tests: max-files 1 and max-total-bytes 100 refused, OUT_OF_BOUNDS) | done (pending full check and review) |

## Stage B to D incident timeline (2026-11-23, UTC)

Each entry gives the symptom, the evidence, the human-run diagnostics with the outputs reported, the cause, the fix, and the verification. "Reported" means the human's message in this session, recorded verbatim in human-rulings.md. Diagnostic commands that the human ran but did not paste into the session are marked "command not recorded". The human may add them to this file.

### I-1. Approval-record parser crash (step 4c, Stage B)
- **Symptom:** `package.sh --data-index-only` exited 1, STEP data-approval: `scripts/lib/common.sh: line 1025: v: unbound variable`.
- **Evidence:** ~/scholarchain-runs/phase-14/20261123T002657Z-package-data-index-only-X.txt; work-order-16-report.md.
- **Human diagnostics:** `head -1 scripts/package.sh; bash --version | head -1; which -a bash`, which printed `#!/usr/bin/env bash`, `GNU bash, version 3.2.57(1)-release`, `/bin/bash`.
- **Cause:** `_sc_record_value`'s local `v` shadowed the callers' out-parameter `v` (dynamic scoping). That broke every approval-record reader.
- **Fix:** work order 16 renamed the locals and added a regression gate (check.sh 7b, 11 cases under /bin/bash 3.2).
- **Verification:** the step 4c rerun passed at X 9db297c2.

### I-2. 15-minute credential lifetime (ruling C1)
- **Symptom (reported):** "the aws login credentials exported for the scripts last only ~15 minutes (export at 01:47:02Z expired 02:01:56Z)", while the full apply creates Neptune (15-25 min). "sts:AssumeRole on AccountFullAccessRole ... is denied (AccessDenied)."
- **Human diagnostics (reported):** the human created profile scholarchain-process with `credential_process = aws configure export-credentials --profile scholarchain --format process`; `aws sts get-caller-identity --profile scholarchain-process` works. The AssumeRole command is not recorded.
- **Fix:** work orders 20-22 added the SC_AWS_PROFILE profile mode, keeping every safety check, plus 37 stub tests. docs/reproduce.md section 3.1 (work order 21).
- **Verification:** every later plan and deploy log shows `credential mode: profile (scholarchain-process)` and `credentials: temporary` (for example ~/scholarchain-runs/phase-14/20261123T032729Z-plan-full-05.txt lines 9-12).

### I-3. Deploy-03: CloudWatch dashboard body invalid (ruling F1)
- **Symptom (reported):** apply exit 1 at `module.observability.aws_cloudwatch_dashboard.this`: PutDashboard InvalidParameterInput, "there are 24 validation errors", first `/widgets/2/properties/metrics/0` "Should be array".
- **Evidence:** docs/agent-runs/phase-14/deploy-03.txt (and ~/scholarchain-runs/phase-14/20261123T023802Z-deploy-03.txt). State backup dev-20261123T025101Z-0aef78df98a4-deploy.tfstate, sha256 97df098cafacc22d07bcfdc964c7857938ccf4016d7cf97a4cf18134db0548b7. The outputs file was renamed .stale-20261123T025101Z.
- **Analysis (work order 25):** 167 of 168 planned creates succeeded, including Neptune ("Creation complete after 10m52s") and the NAT. The dashboard failed, and 0 creates were skipped.
- **Cause:** `flatten([...])` in widget 2 merged the per-metric arrays (12 strings × 2 messages = 24 errors).
- **Fix:** work orders 25 and 26: `concat` of per-metric arrays, LiveTaskCount and NAT widgets, and the offline gate `dashboard-shape` (terraform test with a mock provider; 0/2 before the fix, 2/2 after).
- **Verification:** the dashboard was created in deploy-07 (plan 07 action list) and is no-op in plans 08-10.

### I-4. Plan 04: Cloud Map perpetual replacement (ruling F2)
- **Symptom (reported):** `module.runtime.aws_service_discovery_service.query must be replaced (line 647: health_check_custom_config {} # forces replacement)`, plus in-place updates of the integration and the ECS service. Plan 04 was not approved.
- **Evidence:** ~/scholarchain-runs/phase-14/void-plan-04/ (plan-output-04.txt line 647); work-order-27-report.md.
- **Cause:** the empty `health_check_custom_config {}` read back as absent after create. The block is ForceNew and create-only (UpdateService cannot change it).
- **Fix:** work orders 27 and 28: `failure_threshold = 1` plus `lifecycle { ignore_changes = [health_check_custom_config] }`.
- **Verification:** the Cloud Map service is no-op in plans 07, 08, 09 and 10. Side note: the work order 27 audit grep showed Terraform state lines; this was self-reported, and the control-gap decision is open (carry-forward).

### I-5. Plan 05: transient S3 refresh read of the raw bucket
- **Symptom:** plan 05 at d2018e63 proposed `module.data_lake.aws_s3_bucket.this["raw"] will be created` and replacing its lifecycle, logging, ownership, public-access-block, SSE and versioning configurations (~/scholarchain-runs/phase-14/20261123T032729Z-plan-full-05.txt lines 599-965), while the refresh line for the bucket appears at line 112.
- **Human diagnostics (reported):** "the bucket exists, no DeleteBucket in CloudTrail, state intact and matching the deploy-03 backup". The CloudTrail lookup and the state list comparison commands are not recorded.
- **Cause:** a transient refresh read of the raw bucket during plan; the bucket and the state were unchanged.
- **Disposition:** plan 05 was voided and its text files moved to ~/scholarchain-runs/phase-14/void-plan-05/. No apply.
- **Verification:** plan 07 at the same commit showed the bucket as no-op (add=2 change=1 destroy=1).

### I-6. Plan 06: interrupted run
- **Evidence:** ~/scholarchain-runs/phase-14/20261123T033214Z-plan-full-06.txt ends at the terraform plan CMD line with `exit=130` (interrupted). The retry, 20261123T033225Z-plan-full-06.txt, refused: `STEP files FAIL plan number 06 is taken ... choose another --plan-number`, `exit=4`.
- **Disposition:** the empty plan-06 files were moved to void-plan-06/. Plan 07 was used. No apply.

### I-7. Deploy-07: query task crash loop (ruling F3)
- **Symptom (reported):** apply OK (image pushed, digest match, 44 outputs; state backup dev-20261123T034743Z-d2018e63ecc6-deploy.tfstate, sha256 37d83caf...1a82), but verify FAIL.
- **Human diagnostics (reported):** CloudWatch /scholarchain/dev/ecs/query shows every task (task definitions :1 and :2) exiting 1 about 3 s after start with `services refused to start: models.embedding-model-version: Missing required configuration 'models.embedding-model-version' (blank or CHANGE_ME): set environment variable SCHOLARCHAIN_EMBEDDING_MODEL_VERSION ...`. ECS rolled back to :1, which also crash-loops (stopCode EssentialContainerExited, exit 1); running 0. The logs and describe-tasks commands are not recorded.
- **Evidence:** docs/agent-runs/phase-14/deploy-07.txt; work-order-31-report.md and work-order-32-report.md; the incident report docs/incidents/2026-11-23-deploy-07-query-crash-loop.md.
- **Cause:** `var.embedding_model_version` defaulted to CHANGE_ME and dev.tfvars did not set it. The local container check had supplied the values by hand.
- **Fix:** dev.tfvars `embedding_model_version = "ems1-8904872500bf63ee"`, matching all 6039 baked vectors. New offline gate `query-task-env`, which extracts the required keys from ConfigLoader at check time (it failed before the fix and passes after).
- **Verification:** deploy-08 healthy (D08: task definition :3, startup 118493 ms, keySource secrets-manager, ready=true).

### I-8. Fargate /tmp ownership (ruling F4; latent, found during I-7 diagnosis)
- **Symptom (predicted):** under readonlyRootFilesystem with an empty task volume at /tmp, the volume is root-owned 0755. That is the AWS bind-mount doc text, read by the orchestrator through aws-docs. UID 10001 could not create /tmp/scholarchain/audit, so the task would stay at readyz 503.
- **Fix:** work orders 34 and 35: Dockerfile `RUN mkdir -p /tmp/scholarchain/audit && chmod 1777 /tmp && chown -R 10001:10001 /tmp/scholarchain` and `VOLUME ["/tmp"]`.
- **Verification:** the human local check under Fargate semantics (human-local-container-check-f4.txt: volume /tmp, audit dir owned by 10001, read-only root, readyz 200), then D08 ready=true on Fargate.

### I-9. Smoke 1: OUTPUT_LIMIT_REACHED (ruling F5)
- **Symptom (reported):** HTTP 200 ABSTAINED, abstention.code OUTPUT_LIMIT_REACHED ("stop reason max_tokens"); 7 evidence items; latency 8522 ms; service log `query.finished abstention=OUTPUT_LIMIT_REACHED evidence=7 auditErrors=0`.
- **Evidence:** docs/agent-runs/phase-14/stage-d-smoke-1.txt.
- **Cause:** synthesis-max-tokens was 1500. Phase 9 run 4 needed 4096.
- **Fix:** work orders 39 and 40: the packaged default set to 4096, with tests; timeout and spend recomputed.
- **Verification:** smoke 2 had no OUTPUT_LIMIT_REACHED: sync 504 at 15002 ms, then job polling 409, then 200.

### I-10. Smoke 2: MALFORMED_MODEL_OUTPUT (rulings F6, F7)
- **Symptom (reported):** `query.finished abstention=MALFORMED_MODEL_OUTPUT evidence=7 auditErrors=0` at 06:42:17Z, queryId q:66fa81230a283d3303a9677bd67c6ae0.
- **Evidence:** docs/agent-runs/phase-14/stage-d-smoke-2.txt; f6-capture-summary.txt; capture.json outside the repository; work orders 42-50.
- **Human diagnostics:** the local RawCapture (f6-repro-commands.md), 3 calls, $0.0039853, `sk-ant` count 0.
  - planner ACCEPTED;
  - v3 synthesis: end_turn, 2044 tokens, strict verdict "the reply is not one JSON object", containsFence=true, ifExtracted=ACCEPTED;
  - v2 fallback: schema errors.

  The first run needed `sbt -J-Xmx3g`: the default 1 GB heap ran out of memory in LocalErDecisions.
- **Cause:** the model wrapped valid JSON in a markdown fence, and the strict parser refused it.
- **Fix (F7):** the parser accepts exactly one surrounding fence; prompt answer-synthesis-v4 asks for raw JSON with no fences (work orders 46-50, adversarial test 13 repaired). The confirmation run had 2 calls, both ACCEPTED, no fence, $0.0027531.
- **Verification:** smoke 3 `RESULT smoke=full`, status ANSWERED, verification VERIFIED, 7 evidence IDs, all of which resolve (H5).

### I-11. Bad plan-10 approval commit
- **Symptom:** verify-release-tree.sh exit 4: `approval record releases/approvals/dev-d345c92675da.md is missing ...` (work-order-51-report.md).
- **Diagnostics (orchestrator, read-only git):** commit 354be49 added `releases/approvals/dev-.md` with an empty `plan_sha256:`; the branch was 19 ahead of origin.
- **Cause:** the plan sha variable was empty in the human's shell when printf ran.
- **Fix:** fix A, run by the human. The unpushed commit was replaced with 40d85d9a, using literal values.
- **Verification:** verify-release-tree.sh exit 0 (work orders 52 and 53).

### Secrets check (reported, 2026-11-23)
Secrets were verified by length and stage only: anthropic 106 chars, voyage 46, api-auth-token 64, all AWSCURRENT. No value was recorded. The command is not recorded.

Note on trivy counts: WO 11 ran `trivy config` with `--tf-vars environments/dev.tfvars` (14 findings); the round 1 repair ran it without `--tf-vars` (13 findings, matching security-scan.md line 5). Both are the accepted baselines for their command forms.
