# Local container check, Fargate /tmp semantics (ruling F4)

Written by build-engineer (work order 34); saved by the orchestrator. This replaces section 3 and the pass criteria of local-container-check.md. Everything else in that file still applies: the prerequisites, the env file `$HOME/.sc-local-check.env` with the key files, memory recording, cleanup, and never sending POST /v1/query.

Run it at the new commit, after the releasable package, with `SHA` set to the new commit and nothing else running.

```
docker run --rm -d --name sc-local-check \
  --platform linux/arm64 \
  --read-only \
  --user 10001:10001 \
  --mount type=volume,dst=/tmp \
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
  -e SCHOLARCHAIN_EMBEDDING_PROVIDER=voyage \
  -e SCHOLARCHAIN_EMBEDDING_MODEL_ID=voyage-4-lite \
  -e SCHOLARCHAIN_EMBEDDING_MODEL_VERSION=ems1-8904872500bf63ee \
  -e SCHOLARCHAIN_SYNTHESIS_MODEL_ID=claude-haiku-5-5 \
  -e SCHOLARCHAIN_VERIFICATION_MODEL_ID=claude-haiku-5-5 \
  -e SCHOLARCHAIN_SERVICE_ROLE=all \
  -e SCHOLARCHAIN_HTTP_PORT=8080 \
  -e SCHOLARCHAIN_METRICS_ENABLED=true \
  -e SCHOLARCHAIN_SERVING_BACKEND=image-standin \
  -e SCHOLARCHAIN_PROMPTS_DIR=/opt/scholarchain/prompts \
  scholarchain-dev-services:$SHA
```
Do not use `--tmpfs`. The volume must be a fresh anonymous one: a reused named volume is not re-seeded from the image. The orchestrator replaced build-engineer's dummy verification model with the dev value, claude-haiku-5-5.

Checks, run after `services.listening`:
```
docker inspect --format '{{range .Mounts}}{{.Type}} {{.Destination}} {{.RW}}{{"\n"}}{{end}}' sc-local-check
docker exec sc-local-check ls -ld /tmp /tmp/scholarchain /tmp/scholarchain/audit
docker exec sc-local-check id
docker exec sc-local-check sh -c 'touch /opt/x 2>&1; echo rc=$?'
```
Expected:
- the mounts list shows `volume /tmp true`, with no tmpfs;
- `/tmp` is `drwxrwxrwt root root`;
- `/tmp/scholarchain` and `/tmp/scholarchain/audit` are owned by 10001:10001;
- `id` reports uid=10001;
- touch on /opt fails with "Read-only file system" and rc non-zero.

Pass criteria, in addition to those in local-container-check.md:
- /healthz 200 after `services.listening`;
- `services.started` reports `"ready":true`, with runId and dataIndexSha256 equal to the load approval record;
- /readyz 200 with all four checks ok;
- the audit directory is owned by 10001;
- memory.peak is below 3 GiB.

A `runtime.unavailable` line, or /readyz 503, fails the check. Stop before AWS. Record the output in docs/agent-runs/phase-14/human-local-container-check-f4.txt.
