# Work order 38 report (deploy-engineer): deploy 08 verification and the Stage D commands, recorded by the orchestrator

The agent's status was BLOCKED-ON (owner: human).

## Deploy 08 (from deploy-08.txt and the JSON record)
- exit=0. `RESULT deploy complete: env=dev sha=633efd9d4b1ebd0bec7223a785a6082e40d07392 plan_sha256=cdf8704e...2988 image_digest=sha256:99ea83569dfc15ffcbf3cfbd72043e300f1260cc585bd9fc032196a8692b5bc2 api=https://gsaqqyw5g0.execute-api.us-east-2.amazonaws.com`.
- **Record:** releases/deployments/dev-20261123T051341Z-633efd9d4b1e.json, sha256 ef992a413ef72fa9b31fc10800e80519c7a4a5882a12932a4640267ddf46e99c. Schema deployment-record/3; credential_mode profile:scholarchain-process.
- **Image:** pushed digest = running digest = packaged image (rule "a").
- **Data:** run-038f46c4fec96549c8eff2ff2e90d2d7, c2777784...35ae, 6af8c59d...bec0. Consistent across the labels, the load record and the JSON.
- **ECS:** task definition scholarchain-dev-query:3, running 1. /healthz 200 (`{"status":"ok"}`).
- **Files:** state backup sha256 30981780eebee159a0cfe108e175e56ac68d482df4ca82ff2aa0583580f4f71b (path and hash only); outputs file 44 outputs, sha256 8e885666...e007.
- **Warnings:** no WARN. The EMR service-linked role answered "has been taken", and the script then confirmed it read-only.

## Agent smoke test: not run
The command was refused (row 47) and not retried. The source also shows smoke-test.sh runs `sc_guard_credentials` before the HTTP steps; agents have no AWS credentials, and profile mode is refused under CLAUDECODE. So an agent run exits 4 before /healthz or /readyz.

Readiness is therefore proven by the human run: H1 (`services.started ready=true`) and H4 (`RESULT readyz=200`). Phase 15 item: an agent-runnable HTTP-only smoke mode.

## P14-R7 coverage
The script checks only `.evidenceIds[0]`. H5 checks every cited ID through read-only GETs, and checks for Zhenge Jia in the answer.

## Spend bounds (orchestrator, from modules/rag/src/main/resources/scholarchain-rag.conf)
- Context token-budget 6000 (line 145).
- planner-max-tokens 600 and synthesis-max-tokens 1500 (lines 204-205), on claude-haiku-5-5.
- The idempotency replay is free, and the evidence GETs make no LLM call.
- Voyage spend $0: query embeddings are disabled.

## Prepared human commands
These are in the agent's report as given to the human:
- H1: log lines for services.listening, services.started and runtime.unavailable;
- H2: ECS describe-services;
- H3: alarms in ALARM;
- H4: the Stage D paid smoke test, with `--require-query --researcher "Mengying Zhao" --expect-sha Z --expect-digest ... --readyz-wait 600`; the key goes into that process's env only, from the file;
- H5: every evidence ID resolves;
- N1 and N2: stop Neptune and record the times.

Refusals: rows 47-48.
