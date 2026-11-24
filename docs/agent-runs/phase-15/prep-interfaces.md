# Phase 15 prep interfaces (orchestrator, binding for WO 02 to 10)

If one of these cannot work, stop and report BLOCKED-ON orchestrator; do not rename. Design background: plan.md findings F-a to F-h.

## 1. Core configuration (WO 06 creates; others consume)
| Key | Env | Default | Notes |
|---|---|---|---|
| `services.runtime.request-records` (`memory` \| `dynamodb`) | `SCHOLARCHAIN_REQUEST_RECORDS` | `memory` | where finished query records, evidence and explain live |
| `services.runtime.semantic-query-vectors` (`disabled` \| `stored-document`) | `SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS` | `disabled` | F-g |
| `services.runtime.serving-backend` | existing | `image-standin` | `aws` = hybrid (section 4) |
| `dynamodb.index-prefix` | `SCHOLARCHAIN_DYNAMODB_INDEX_PREFIX` | `""` | G6 |
WO 06 also confirms that the loader's keys (`neptune.loader.*`, `s3-vectors.*`, `SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN`) exist in core with env bindings, and adds only those missing. Roles keep their six wire names; no config change for roles.

## 2. Roles (WO 09, no core change)
`RouteTable.serves`: role `query` serves query and jobs routes; `evidence` serves evidence and explain routes; `graph` serves graph routes; `all`, `jobs`, `explain` as today. /healthz, /readyz, /metrics in every role.
Services deployed: query (`SCHOLARCHAIN_SERVICE_ROLE=query`, max 1), graph (`graph`), evidence (`evidence`); same image; all 512 CPU / 3072 MiB; min 1, max 3 for graph and evidence.

## 3. Request records in DynamoDB (WO 07 storage, WO 09 wiring)
Table logical name `query-records` (hash `jobId`, TTL `expiresAt` epoch seconds; GSI by-query exists). When `request-records = dynamodb`, the query service writes each finished query as items that readers fetch with strongly consistent GetItem:
- hash `evidence/<evidenceId>`: the evidence view; hash `explain/<queryId>`: the latest explain record plus the evidence IDs (last writer wins by finishedAt, conditional); the existing per-job record stays in memory on the query task.
- Every item: `recordJson`, `recordHash` (sha256), `expiresAt`, `schemaVersion`; TTL-expired items read as absent; items above 350 KB are refused with a typed error and logged (the answer is still returned). Physical table via `dynamodb.table-prefix`.
- A write failure must not fail the answer: log, metric, and the query-local memory copy still serves. The evidence service on a miss returns the existing typed 404; on a DynamoDB error the existing typed 503.
- Jobs and idempotency stay in memory on the query service (max 1, as ruled).

## 4. Backend `aws` (hybrid; P1-a)
Base: the image-standin open (data-index verified) exactly as today. Override only: graph reads (GraphReader over the Neptune openCypher port), vector search (S3 Vectors reader), and semantic-context document reads from S3; pointers and load state from DynamoDB `artifact-registry` for targets neptune and s3-vectors (COMPLETE and the same run ID as the baked run, fail closed). Analytics, identity and audit stay baked. Report the hybrid explicitly in /metrics or the startup log line `services.started` as `backend=aws-hybrid graph=neptune vectors=s3-vectors analytics=image`.
Storage exposes `scholarchain.storage.aws.AwsReads.open(...)`; rag's runtime reads take the port types, not the LocalRuntime class.

## 5. Loader (WO 07 library, WO 09 dispatch, WO 02 script)
Container command (ENTRYPOINT is `java -jar app.jar`): `load-stores --run-id <id> --export-prefix <s3 prefix> --stores neptune,dynamodb,s3-vectors` and `verify-stores --run-id <id>`. Main dispatches on args(0) before the server path; exit 0 ok, 1 failure, 2 usage, 4 refused.
- Input layout in S3 (uploaded by `load-stores.sh --upload-only` with conditional puts, sha256 recorded): `s3://<graph bucket>/<graph prefix>load/<run-id>/export/{manifests/*.json,neptune/**,load/**}` and the embedding cache at its existing key layout under the rag bucket's semantic-context prefix. The local sources are `target/spark-graph-p14/run_id=<run-id>/export` and `target/rag-store-p14`.
- Vectors: cache hits only; a cache miss is a refusal, never a Voyage call.
- Output lines (greppable, one per store): `LOAD store=<s> run=<id> expected=<n> loaded=<n> rejected=<n> status=COMPLETE|FAILED durationMs=<n>`; final `LOAD_RESULT status=... `. `verify-stores` prints `VERIFY store=<s> check=<name> expected=<v> actual=<v> ok=<true|false>` for: Neptune vertex and edge counts via the allowlisted templates or a fixed read-only count template, a coauthors query for Mengying Zhao (`sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c`), DynamoDB load states and one sampled item per table, and an S3 Vectors query (stored vector of that researcher, topK 5) returning source pointers.
- The COMPLETE gate and load-state rules are unchanged (no destructive repair).
- `load-stores.sh` verifies the approval record `releases/approvals/dev-load-<run-id>.md` (committed, unmodified, 3 values), runs `ecs run-task` on the QUERY task definition family (current revision) with container command override, `taskRoleArn` override = loader task role, network = app subnets + loader security group, polls bounded, reads the log lines, and writes `releases/load-runs/<env>-<run-id>.json` once. Flags `--upload-only`, `--load-only`, `--verify-only`, `--dry-run`.
- Env for the loader task: container overrides add `SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN` (Terraform output `neptune_loader_role_arn`).

## 6. API Gateway (WO 03)
Existing `ANY /v1/{proxy+}`, `/healthz`, `/readyz` stay on query. New: `GET /v1/graph/{proxy+}` -> graph; `GET /v1/evidence/{proxy+}` and `GET /v1/explain/{proxy+}` -> evidence; `GET /svc/graph/readyz` and `GET /svc/evidence/readyz` (path overwritten to `/readyz` by an integration parameter). Per-route throttling: graph and evidence routes rate 300 / burst 300 (variables); everything else 10 / 20. Cloud Map SRV services `graph`, `evidence` with a real custom health check.

## 7. run-experiment.sh `http-load` (WO 05) and load generator (WO 10)
Runner calls (Python 3, stdlib only):
`python3 load-tests/loadgen.py --manifest <manifest copy> --base-url <api_endpoint> --out-dir <raw run dir> --api-key-env SC_EXPERIMENT_API_KEY [--max-seconds N]`
- loadgen writes `requests.jsonl` (one line per request: `ts_start` and `ts_end` UTC ISO-8601 with ms, phase, concurrency, route, target, status, latency_ms, bytes, error) and `phases.json` (phase start/end UTC). Exit 0 unless it could not run.
- Manifest `kind: http-load`, `parameters`: `phases: [{name, concurrency, duration_seconds, mix}]` where mix entries are `{route: "graph-node|graph-neighbors|evidence|explain|query", weight, ids: [...]}`; a phase with `concurrency: 0` is a cooldown (no requests). `max_requests`, `max_llm_calls` bounds are enforced by both runner and loadgen; the query route counts as LLM.
- The runner, in parallel, polls every 15 s: `ecs describe-services` (desired, running, pending per service) to `ecs-services.jsonl`, and at the end writes `scaling-activities.json` (application-autoscaling describe-scaling-activities), `ecs-service-events.json`, and `metrics/*.json` (cloudwatch get-metric-data for the manifest's metric list, 60 s periods, window = run plus 5 min). Every line has a UTC timestamp.
- Optional manifest `actions` for F: the runner only PRINTS the exact `aws ecs stop-task` command at the stated offset and records the human's confirmation time; the human runs it. No mutation by the runner.
Kinds implemented: pipeline, query-load, http-load. `retrieval-modes` (E) is a local or VPC tool run; see WO 10/08.

## 8. Evidence rules
Raw run directories are append-only; all timestamps UTC ISO-8601; derivation scripts read only raw data and write `experiments/results/`. SVG plots (text), no binaries.
