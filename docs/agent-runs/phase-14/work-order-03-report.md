# Work order 03 report: service-engineer (verbatim final report, saved by the orchestrator)

STATUS: BLOCKED-ON
OWNER: service-engineer
WORK ORDER: docs/agent-runs/phase-14/work-order-03-service-engineer.md (Phase 14 Stage A readiness investigation, read-only)
FILES CREATED: none
FILES MODIFIED: none

COMMANDS RUN: 50 read-only commands (Read, find, rg); item 50 refused by the PreToolUse hook (see refusals.md, row 1), not retried. No sbt, no AWS, no terraform, no script.

TEST RESULTS: none run (read-only). VALIDATION RESULTS: none run.

BLOCKED-ON OWNER: factory-engineer and human (hook policy), for the refusal; human rulings on the gaps below.
BLOCKED-ON EVIDENCE (verbatim refusal): "PreToolUse:Bash hook error: ["$CLAUDE_PROJECT_DIR"/.claude/hooks/guard-dangerous.sh]: ScholarChain policy BLOCKED this action. Blocked: Executing 'modules/services/src/test/scala' is denied: it is not an approved script location. Command: rg -n "test\(\".*(ready|COMPLETE|NOT_READY)" /Users/zaidhaidry/ScholarChain/modules/services/src/test/scala ..." The cause was the agent's own pattern (backslash and parentheses, forbidden by common-rules.md:22-25; known limitation 1).

## HEADLINE FINDING G1 (blocks Stage D)
There is no AWS-backed runtime. The deployed service can never become ready or answer a query, whatever data is loaded.
- Main builds its read ports only from the local stand-in `LocalRuntime.open(runRoot, store, audit, ...)`, and only when `--run-root --store --audit` are given (Main.scala:77-95, 243-255). Code comments: "AWS-backed reads arrive with Phase 14" and "Query embeddings are not wired ... QueryVectorSource.Disabled" (Main.scala:189-192, 277).
- `LocalRuntime` is an in-memory Neptune and DynamoDB rebuilt from local Spark export files, "NOT AN AWS ADAPTER" (LocalRuntime.scala:10-27). `LocalRuntimeReads` takes that concrete class (Reads.scala:130), whose constructor is `private[local]` (LocalRuntime.scala:72).
- The ECS query container has no `command` (runtime/main.tf:158-175); the image ENTRYPOINT is `java -jar app.jar` (Dockerfile:38). The task starts with no runtime paths and falls back to `RagRuntime.unready` (Main.scala:171-175, 196-201): /readyz stays 503 permanently; /v1/query, /v1/graph/*, /v1/jobs/{id}/result answer 503 NOT_READY (Routes.scala:186, 233, 256, 271).
- The image has no prompts directory. `PromptSet.load` reads prompts from the filesystem (Prompts.scala:52-60), default relative path `prompts` (Main.scala:92); the Dockerfile copies only app.jar (Dockerfile:22).
- Storage has AWS port adapters (`DynamoDbKeyValueStore` AwsAdapters.scala:272, `NeptuneOpenCypherPort` GraphVectorAdapters.scala:194, `S3VectorsStore` :51, `S3ObjectStore` AwsAdapters.scala:178). `ActiveRunPointers` works over any `KeyValueStore` (ActiveRun.scala:236-246). No composition joins them into a runtime equivalent to `LocalRuntime`.
- Minimal fix: storage-engineer `AwsRuntime` from the AWS adapters plus pointers over the DynamoDB artifact-registry table, 10-20 h, risk high (first live use of adapters); rag-engineer generalize `LocalRuntimeReads`/`LocalRuntimeAudit` to a port-typed runtime and load prompts from the classpath (or build-engineer copies `prompts/` into the image), 4-8 h; service-engineer config-selected runtime in Main (local vs aws), snapshot from the S3 manifest or pointer (Main.scala:203-208), plus API tests, 4-6 h; infra-engineer env or command change, about 1 h.
- Alternative (not recommended; does not meet the spec that data is served from Neptune, DynamoDB, S3 Vectors): run the local stand-in in the task from a run root copied to /tmp (needs new S3 download code; /tmp is the only writable mount, runtime/main.tf:162, 166).
- Human ruling needed: implement G1 now (Stage A prep), or redefine the Stage D gate.

## Q1 Runtime stores (P14-R2 c)
- Today in-memory only: `InMemoryJobStore`, `InMemoryQueryRecords`, `InMemoryEvidence`, `InMemoryIdempotency`, bounded by `services.query.max-records` (100; evidence 100x10) (Composition.scala:56-75; Ports.scala:192-244; reference.conf:319). Hard-coded (Main.scala:114 `Stores.inMemory(rc, clk)`); no config key, no DynamoDB implementation in services.
- Documented limitation: single-instance, non-durable, "Deploy the services as one task until the DynamoDB stores replace them in Phase 14" (Ports.scala:20-31; phase-11/human-rulings.md:11).
- Table contract ready for `service-jobs`, `idempotency-keys`, `query-records` (PK, TTL `expiresAt`, revision CAS, S3 overflow); evidence-by-ID lookup still an open design (storage-contract.md:122-214, esp. 211-214). IAM: query task role has PutItem/UpdateItem on the request-state tables (identity/main.tf:285-289).
- Effort for DynamoDB stores: storage 12-20 h (4 adapters, CAS, TTL-as-absent, overflow, evidence index); services 3-5 h (selector, idempotency TTL >= workflow bound startup check, tests). Risk high. Depends on G1.
- More than one task breaks: jobs, results, explain records, evidence visible only on the task that ran them (404s); Idempotency-Key replays only on the same task, so a retry can run the paid workflow twice; LLM process cap ($2.00) is per task (Ports.scala:21-26; QueryService.scala:186-195, 393-425; Routes.scala:246-268; scholarchain-rag.conf:222).
- Current tfvars: desired=1, max=2, CPU target tracking 70% (dev.tfvars:42-43; runtime/main.tf:358-382).
- desired=1, max=1 is sufficient within one task's lifetime. Residual gaps: (a) rolling deployment min 100 / max 200 percent overlaps old and new tasks behind Cloud Map MULTIVALUE; (b) any restart loses jobs, replay protection, evidence. Mitigation: no smoke test during a deployment; optionally min 0 / max 100 percent (runtime/main.tf:277-294, 327-328).
- Minimal option: keep in-memory; `query_max_count = 1` (and desired 1) in dev.tfvars (infra-engineer, 0.25 h, fresh plan); disclose as a limitation.

## Q2 Readiness
- /readyz runs four checks within `operations.downstream-timeout-ms` (5000): `auth` (API key digest present), `runtime` (workflow and read ports exist), `run` (`activeRun()` Right: one COMPLETE run agreed by Neptune, DynamoDB and vector-manifest pointers), `circuits` (no breaker open); 200 `ready` or 503 `not_ready`, check names only (Composition.scala:182-193; Routes.scala:98-157, 217-223; Main.scala:289-293; ActiveRun.scala:386-387; reference.conf:274).
- Logic gives 503 before COMPLETE and 200 after (ActiveRun.scala:226-231, 370-372), but in the deployed image `runtime` and `run` always fail because of G1 (Main.scala:171-175, 196-201). Test evidence not inspected (search refused).
- No config key points at the manifest; readiness uses CLI `--run-root` (snapshot from `export/manifests/dynamodb.json`) and LocalRuntime pointers (Main.scala:41-42, 203-208, 252-253).
- No direct Neptune or S3 Vectors ping; only pointers and load states; vector indexes re-checked per search (Main.scala:289-293; ActiveRun.scala:200).
- Secrets: only the API auth token is checked (Auth.scala:195; reference.conf:306).
- /healthz: constant `{"status":"ok"}`, unauthenticated (Routes.scala:55, 215), but served only after startup has read the API auth secret (Main.scala:112).
- Stage C "/healthz 200, /readyz 503" holds; Stage D "/readyz 200" is unreachable until G1.

## Q3 Entry points in the image
- One main class `scholarchain.services.Main`, `ENTRYPOINT ["java","-jar",...]` (build.sbt:484-486; Dockerfile:37-38).
- Role selector `services.role` / `SCHOLARCHAIN_SERVICE_ROLE`: query, jobs, evidence, graph, explain, all (reference.conf:284; Routes.scala:54-70, 306-307).
- Terraform deploys one ECS service (`query`), ROLE=`all`, no command; worker disabled; API Gateway routes `ANY /v1/{proxy+}`, `GET /healthz`, `GET /readyz`; /metrics not routed (main.tf:239; runtime/main.tf:300-356, 388-442, 568; dev.tfvars:38-39).
- Other mains on the classpath: rag `IngestionMain`, `SmokeTestMain`, `BenchmarkMain` (local and human tools).
- No storage loader mains exist anywhere; library classes DynamoDbLoader.scala, VectorLoader.scala, NeptuneLoad.scala have no `def main`.
- `run-task` command override only appends args to `java -jar app.jar`; Main accepts six options and exits 1 otherwise (Main.scala:41-42, 67-75). ECS overrides cannot change `entryPoint` (to be confirmed by infra-engineer). Options: (a) loader subcommand dispatched by Main (service, about 2 h) plus a loader main in storage; (b) separate task definition with `java -cp /opt/scholarchain/app.jar <LoaderMain>` (infra, Terraform change). Recommended (a).

## Q4 Smoke test fit (P14-R7)
- Request: `POST /v1/query` `{"question":"Who are the five most frequent direct coauthors of <researcher>, and how many joint publications does each share with them?","mode":"sync"}`, X-Api-Key from a mode-600 header file, `Idempotency-Key: smoke-<utc>-<rand>`; bounded poll on 504; GET /v1/evidence/{first id}; replay; unauthenticated 401 path (smoke-test.sh:259-265, 493-560, 566-584; QueryService.scala:41-122).
- Evidence ids in top-level `evidenceIds` and `links.evidence` (Views.scala:91-107, 228, 188; smoke-test.sh:511).
- /v1/evidence serves only the same task's in-memory evidence store for that query, kept 3600 s; with one task and no redeploy, yes (QueryService.scala:186-195; Views.scala:263-282; Routes.scala:260-263; reference.conf:314).
- Currently fails at http-readyz and query (503) until G1 (smoke-test.sh:308-318; Routes.scala:233).
- Human inputs: `--researcher <id or name>`, `SC_SMOKE_API_KEY`, `--env dev`, `--terraform-outputs` or `--api-endpoint`, optional `--expect-sha`, `--require-query`; the script generates the Idempotency-Key (smoke-test.sh:82, 98-110, 141-169, 261-262).
- Paid calls per query: planner plus synthesis, nominally 2 Anthropic calls (`claude-haiku-5-5`), output bounds 600 + 1500 tokens, up to 2 output attempts per stage, 3 transport attempts; hard limits 80 calls/run, $0.50/run, $2.00/process. No Voyage call (query embedding disabled). Replay makes no paid call. Rough worst case under $0.01 per query (not measured) (scholarchain-rag.conf:185-187, 203-226; Composition.scala:271-304; Main.scala:277; QueryService.scala:402-405).
- Config drift: Terraform sets `SCHOLARCHAIN_SYNTHESIS_MODEL_ID`, but the runtime LLM uses rag's `runtime.llm.model-id` (not bound), so the Terraform value does not select the model (main.tf:237-238; RuntimeConfig.scala:139-140).

## Q5 Secrets at runtime (P14-R5)
- `<prefix>/api-auth-token` (`SCHOLARCHAIN_API_KEY_SECRET_ARN` -> `services.auth.api-key-secret-arn`): read by the JVM at startup (GetSecretValue, query task role), refreshed every 300000 ms; plain string; blank or placeholder refused. Missing: startup fails with `sys.exit(1)`, ECS crash loop, deployment circuit breaker may fail the deployment, no /healthz (Main.scala:53-58, 112, 152-161; Auth.scala:56-153; main.tf:241; identity/main.tf:345-349; runtime/main.tf:346-349).
- `<prefix>/anthropic-api-key` -> env `ANTHROPIC_API_KEY`: injected by the ECS agent at task start (execution role, `secrets` valueFrom). If the secret has no version, the task does not start (standard ECS behavior, unverified). If blank or placeholder, the JVM goes unready (503) (main.tf:250-253; runtime/main.tf:156, 165; identity/main.tf:246-253; Main.scala:171-175, 221-225).
- `<prefix>/voyage-api-key` -> env `VOYAGE_API_KEY`: injected the same way; unused at runtime (embeddings disabled), yet blocks task start if it has no version (main.tf:252; Main.scala:277).
- Secret containers are created with no version (identity/main.tf:3-5, 178-191).
- Decision: the human must put all three values after the bootstrap apply and before the full apply creates the ECS service (matches Stage C). Optional: drop `VOYAGE_API_KEY` from `model_secret_arns` while embeddings are disabled (infra, 0.25 h, fresh plan).

## Timeouts (reference.conf:272-338)
Sync deadline 15000 ms; workflow bound 45000 ms; downstream and readiness 5000 ms; graph 5000 ms; HTTP read 10000 ms; 3 retries, 100-2000 ms backoff; breakers open after 5 failures for 30 s; LLM request 30000 ms; API Gateway integration timeout 29000 ms (runtime/main.tf:564); smoke client 90 s, 12 polls x 5 s.

## Assumptions
`evidenceIds` are a subset of the stored bundle items (not traced through verification). ECS facts (no entryPoint override; versionless secret fails the task) are unverified. standing-instructions.md and phase-11 were read only in part.

## Risks
G1 is the critical path for the smoke gate (storage, rag, services, build or infra; new reviewed commit and plan). max=2 breaks idempotency and evidence. A missing API token crash-loops the task. Model-id config drift.

## Manual action required (human rulings)
1. G1 as Stage A prep, or redefine the Stage D gate.
2. Keep in-memory stores and pin max=1 (recommended), or fund DynamoDB stores.
3. Loader entry: Main subcommand (recommended, no Terraform) or a separate task definition.
4. Optionally drop VOYAGE_API_KEY injection while embeddings are disabled.
5. Hook refusal: own non-compliant pattern.

NEXT GATE: human rulings on the readiness plan; then API tests, sbt check (orchestrator), and code review for any approved services change.
