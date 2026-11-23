# Local container check (Stage B, human-run, no AWS, no paid call)

Specified by service-engineer (read-only follow-up to work order 09), saved by the orchestrator, 2026-11-22. Run outside Claude Code, from the repository root, after `scripts/package.sh` has built the releasable image, before any AWS plan or apply. Record the outputs (not the key files) in `docs/agent-runs/phase-14/human-local-container-check.txt`.

Purpose: the first run of `LocalRuntime.open` on the real baked run, at the Fargate size (0.5 vCPU, 3 GiB, read-only root, /tmp tmpfs), on the Mac instead of in AWS.

## 1. Image
The tag package.sh creates is `scholarchain-dev-services:<sha>` (scripts/package.sh:536; a dirty tree gives `<sha>-dirty`, never releasable).
```
SHA=<packaged git sha>
docker image inspect --format '{{.Architecture}} {{.Os}}' scholarchain-dev-services:$SHA
```
Expected: `arm64 linux`.

## 2. Local key files (mode 600; no value appears in a command)
```
umask 077
printf 'SCHOLARCHAIN_API_KEY=%s\nANTHROPIC_API_KEY=local-check-not-a-key\n' "$(openssl rand -hex 24)" > "$HOME/.sc-local-check.env"
sed -n 's/^SCHOLARCHAIN_API_KEY=/X-Api-Key: /p' "$HOME/.sc-local-check.env" > "$HOME/.sc-local-check.hdr"
chmod 600 "$HOME/.sc-local-check.env" "$HOME/.sc-local-check.hdr"
```
The API key is a throwaway random value, not the real service token. `ANTHROPIC_API_KEY` is a dummy: readiness never calls the model. `VOYAGE_API_KEY` is not needed. Do not set `SCHOLARCHAIN_API_KEY_SECRET_ARN`.

## 3. Run
```
docker run --rm -d --name sc-local-check \
  --platform linux/arm64 \
  --read-only \
  --tmpfs /tmp:rw,nosuid,nodev,size=512m,mode=1777 \
  --memory 3g --memory-swap 3g --cpus 0.5 \
  -p 127.0.0.1:8080:8080 \
  --env-file "$HOME/.sc-local-check.env" \
  -e AWS_EC2_METADATA_DISABLED=true \
  -e SCHOLARCHAIN_ENVIRONMENT=dev \
  -e SCHOLARCHAIN_AWS_REGION=us-east-2 \
  -e SCHOLARCHAIN_AWS_ACCOUNT_ID=000000000000 \
  -e SCHOLARCHAIN_RAW_BUCKET=example-raw \
  -e SCHOLARCHAIN_CURATED_BUCKET=example-curated \
  -e SCHOLARCHAIN_GRAPH_BUCKET=example-graph \
  -e SCHOLARCHAIN_RAG_BUCKET=example-rag \
  -e SCHOLARCHAIN_REPORTS_BUCKET=example-reports \
  -e SCHOLARCHAIN_LOGS_BUCKET=example-logs \
  -e SCHOLARCHAIN_NEPTUNE_ENDPOINT=neptune.example.invalid \
  -e SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX=example- \
  -e SCHOLARCHAIN_VECTOR_BUCKET=example-vectors \
  -e SCHOLARCHAIN_EMBEDDING_MODEL_ID=example-embedding-model \
  -e SCHOLARCHAIN_EMBEDDING_MODEL_VERSION=example-embedding-v1 \
  -e SCHOLARCHAIN_EMBEDDING_PROVIDER=example-provider \
  -e SCHOLARCHAIN_SYNTHESIS_MODEL_ID=claude-haiku-5-5 \
  -e SCHOLARCHAIN_VERIFICATION_MODEL_ID=example-verification-model \
  -e SCHOLARCHAIN_SERVICE_ROLE=all \
  -e SCHOLARCHAIN_HTTP_PORT=8080 \
  -e SCHOLARCHAIN_METRICS_ENABLED=true \
  -e SCHOLARCHAIN_SERVING_BACKEND=image-standin \
  -e SCHOLARCHAIN_PROMPTS_DIR=/opt/scholarchain/prompts \
  scholarchain-dev-services:$SHA
```
The dummy values are the set the services test suite uses (`TestSupport.required`); all are non-secret. No AWS credentials are passed; no Secrets Manager ARN is set; no outbound call happens at startup or on /readyz.
**Never send `POST /v1/query` in this check** (with the dummy key it would make an HTTPS call to Anthropic that fails; no cost, but a network call).

## 4. Checks
1. `docker logs -f sc-local-check` (updated after repair P14-1-1: the listener binds before verification and open):
   - first `"event":"services.listening"` (role, port 8080, keySource environment): from here `/healthz` is 200 and `/readyz` is 503;
   - then, when verification and open finish, one `"event":"services.started"` line with `"ready":true,"runtimeSource":"image-standin","startupMs":<n>`, `"runId"` and `"dataIndexSha256"`. Compare `runId` and `dataIndexSha256` with `run_id` and `data_index_sha256` in `releases/approvals/dev-load-<run-id>.md`.
   - On a refusal: a `"event":"runtime.unavailable"` line (backend, path, reason), then `services.started` with `"ready":false` and no runId; `/readyz` stays 503 for the container's life.
   - "Picked up JAVA_TOOL_OPTIONS ..." is expected.
2. `curl -sS -i http://127.0.0.1:8080/healthz` right after `services.listening`: HTTP 200, `{"status":"ok"}`. (A `/readyz` request before `services.started` is 503 `not_ready`; that is expected.)
3. After `services.started` with `"ready":true`: `curl -sS -i http://127.0.0.1:8080/readyz`: HTTP 200, `{"status":"ready","checks":{"auth":"ok","runtime":"ok","run":"ok","circuits":"ok"}}`, with X-Request-Id.
4. Optional, no LLM call: `curl -sS -H @"$HOME/.sc-local-check.hdr" http://127.0.0.1:8080/metrics` gives 200 and a `counters` object (401 without the header; curl 7.55+).
5. Memory: `docker stats --no-stream sc-local-check` (current), and peak `docker exec sc-local-check cat /sys/fs/cgroup/memory.peak` (bytes; must be well below 3221225472).
6. Clean up: `docker stop sc-local-check` and `rm "$HOME/.sc-local-check.env" "$HOME/.sc-local-check.hdr"`.

## Pass criteria
/healthz 200 right after `services.listening`; `services.started` with `"ready":true` and `startupMs` (time from configuration load to runtime ready) below 840000 (if it is above 240000, the release-gate smoke test in step 13 must pass `--readyz-wait` of at least ceil(startupMs/1000) + 60, at most 900; review findings P14-2-3 and P14-3-1, one rule); its `runId` and `dataIndexSha256` equal the load approval record; /readyz 200 with all four checks ok; peak memory below 3 GiB. Any failure stops the path before AWS: report the `runtime.unavailable` line and route to the owner.

## Risks
First run of `LocalRuntime.open` on the real run (a failure is a real finding); startup and memory unmeasured; the 512m tmpfs assumed enough; `memory.peak` needs a recent kernel (else poll `docker stats` during startup); log fields are cut to 256 characters.
