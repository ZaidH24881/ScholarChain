# Work order 38: deploy-engineer, verify deploy 08 and prepare the Stage D smoke command

Authority: the human's report (2026-11-23), and P14-R0, R4, R5, R6, R7 and R9 (docs/agent-runs/phase-14/standing-instructions.md). /deploy verification work order.

## Human-recorded facts
- deploy-08 exit=0. `RESULT deployed revision verified`: image tag 633efd9d4b1e..., digest sha256:99ea83569dfc...5bc2, 1 running task, /healthz 200.
- Deployment record: releases/deployments/dev-20261123T051341Z-633efd9d4b1e.json (sha256 ef992a41...e99c). It is script-written: read it, never edit it.
- State backup: dev-20261123T051147Z-633efd9d4b1e-deploy.tfstate, sha256 30981780...f71b. Record the path and hash only; never read the file.
- Outputs: target/deploy/dev-terraform-outputs.json (44 outputs). API: https://gsaqqyw5g0.execute-api.us-east-2.amazonaws.com.
- Log: docs/agent-runs/phase-14/deploy-08.txt.
- About 1 min after the deploy, /readyz was not_ready ("runtime/run failing"). This is expected during the ~200 s data verification (the local startupMs was 200615).

## Tasks
1. Read deploy-08.txt and the deployment JSON. Confirm and quote:
   - exit 0;
   - schema `scholarchain.deployment-record/3`;
   - `credential_mode` profile:scholarchain-process;
   - git sha Z 633efd9d4b1ebd0bec7223a785a6082e40d07392;
   - plan sha256 PSHA8;
   - the image digest equals the packaged image;
   - the data run ID and hashes;
   - the task-definition revision.

   Flag any WARN.
2. Run the agent smoke test once, read-only, with no paid query and no API key:
   `scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json --readyz-wait 600`
   - Check the flag names against the script's usage text first. Use the largest wait the script allows up to 900 if 600 is not accepted. The ruling minimum is ceil(200615/1000)+60 = 261; 600 allows for slower Fargate CPU.
   - If the script supports `--expect-digest`, pass sha256:99ea83569dfc15ffcbf3cfbd72043e300f1260cc585bd9fc032196a8692b5bc2.
   - Report its full output verbatim. Expected: /healthz 200 and /readyz 200 with all checks ok.
   - Steps that need AWS credentials (for example the alarm state) will be skipped or refused under an agent, because no agent holds AWS credentials (P14-R0). Report that as-is.
   - If /readyz is still 503 at the end, stop. Do not rerun it in another form. Report the readyz body verbatim.
3. Prepare the human-run read-only commands to collect what the agent cannot see. They run in profile mode, and each one is teed to `~/scholarchain-runs/phase-14/`.
   - The CloudWatch log lines for `services.listening`, `services.started` (expect ready=true, startupMs, runId run-038f46c4fec96549c8eff2ff2e90d2d7, dataIndexSha256 6af8c59d...bcec0) and any `runtime.unavailable`, from the log group /scholarchain/dev/ecs/query.
   - `aws ecs describe-services` for the running and desired counts and the task-definition revision.
   - `aws cloudwatch describe-alarms --state-value ALARM` for the project alarms.

   `services.started ready=true` also proves the F4 fix on Fargate, because the runtime prepares the audit directory /tmp/scholarchain/audit at open.
4. Prepare the exact **Stage D smoke command** (human-run, paid, profile mode):
   - Use `scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json --require-query` and whatever flags its usage text defines for the query, the researcher and the evidence checks.
   - The researcher is **Mengying Zhao** (gold q04; expected top coauthor Zhenge Jia, 2 joint publications; D1 smoke ruling).
   - P14-R7: the answer must cite evidence IDs that GET /v1/evidence returns. Check whether the script asserts this; if not, say so and give the additional read-only curl commands that fetch each cited evidence ID. The key is read from the file, never echoed.
   - P14-R5: the API key comes from `~/scholarchain-runs/phase-14/smoke-api-key` (mode 600). Pass it as `SC_SMOKE_API_KEY="$(cat ~/scholarchain-runs/phase-14/smoke-api-key)"` on the command line, and unset it after. The value must never be echoed, logged or teed: check that the script never prints it. Do not read that file yourself.
   - State the expected outputs and pass criteria: the answer names Zhenge Jia with 2 joint publications; every cited evidence ID resolves; the idempotency step, if any, passes.
   - State the expected LLM spend: one synthesis call on claude-haiku-5-5, plus verification if enabled, taking the max token budget from config. Voyage spend must be $0, because query embeddings are disabled.
5. Add the P14-R6 follow-ups as human commands:
   - stop the Neptune cluster after the smoke test unless Phase 15 starts within 2 h (`aws neptune stop-db-cluster`, using the identifier from the outputs file);
   - record the stop time.
6. Do not write the deployment report yet; it comes after Stage D. Do not run deploy.sh or any human-only script, do not run any AWS command, and do not read .tfplan, state or the smoke-api-key file. Use Read and single-pattern `rg -F`. If a command is refused, do not retry it.
