# Phase 11: execution plan for the human R9 rulings (orchestrator, 2026-11-20)

Authority: `human-rulings.md`. The plan routes each ruling to the agents that own the affected paths in `docs/agents.md`. Where a ruling names one owner but touches paths owned by others, it is split by path owner. That is routing within the ruling, not a change of scope.

## Ruling 8: verified (read-only)
`docs/spec/project-spec.md:2636` reads `region: "us-east-2"`. The file shows as modified in `git status` (the human's edit). Recorded 2026-11-20.

## Routing
| WO | Owner | Rulings / findings | Depends on |
|---|---|---|---|
| 23 | domain-engineer | R3 load-manifest contract, minor version bump (run id, expected per-store counts) and contract docs; R10a storage-timeout upper bounds (B02b-10); R10b `services.query.max-records` (default 100, max 1000); R10c server read/idle timeout key; fail-fast validation, including storage timeouts fitting inside the request timeout (the LLM timeout part is enforced by services, see WO 27); R9c B16a-5 Scaladoc; R9a core test regions (B02-3, B05-4) | none |
| 24 | spark-engineer | R3 manifests carry expected per-store counts and run id (B03-1); no loadable manifest when invariants fail, summary before manifests (B03-1, B03b-2); R9b B03-12 checkpoint cleanup (cost); R9b B03b-3 single-partition window (EMR cost) | 23 |
| 25 | storage-engineer | R3 COMPLETE only when every store's loaded count matches the manifest; serve only the active COMPLETE run; cross-store run-id agreement read (B03-2); R4 reads against a non-COMPLETE run fail closed with a typed error, never partial data (B03-3), with a partial-load test; R5 key schemas for jobs, idempotency and query records (PK/SK, TTL, conditional writes) in the storage contract doc; R9a storage test regions and the Neptune fixture (B03-5, B05-4); R9b B05-7 (AwsLive credentials under `aws login`), B03-12 staging cleanup (cost) | 23, 24 |
| 26 | rag-engineer | R6 process-wide LLM cap key `scholarchain-rag.runtime.llm.max-total-usd-per-process` (default 2.00), enforced atomically before each call, query-embedding cost counted if metered, structured abstain with error code, log line with no secrets, concurrency test; R9a `scholarchain-rag.conf` region (B05-3, B04-3); R9b B04b-4 (planner limit can raise the neighbour bound) | 23 |
| 27 | service-engineer | R3 readiness checks run-id agreement across graph, DynamoDB and the vector manifest (503 on mismatch) and serves only COMPLETE; R4 not-COMPLETE becomes a 503 typed code; R6 one shared process cap wired, the over-cap response as a typed abstain or 503; R10b max-records; R10c read/idle timeout wired into Undertow (C02-3, B16a-4); R10 check that storage timeouts + LLM timeout fit inside the request timeout at startup; R5 document the in-memory stores as single-instance and non-durable; R9a services test regions (B04-4, B05-4); R9b WireLogGuard on the Secrets Manager client (logging redaction), B16b-1 (vacuous transport test); R9c B16a-3 (readiness pool) | 23, 25, 26 |
| 28 | entity-resolution-engineer | R1 generic-title rule plus policy amendment and tests; R2 weak surname+initial coauthor evidence, one round, before/after merge counts on the Phase 6/7 local slice; R9b B02b-7 (paid adjudication output lost on write failure: cost) | 23 (order only) |
| 29 | dataset-engineer | R9a `test-validate-manifest.sh` region (B02-4); R9b B02-6 and B02b-3 (fetch script input validation: security). `bash -n` only (human-run validation) | none (no JVM) |
| 30 | infra-engineer | R9a/b B05-6 (pipeline region: config-required with us-east-2 default, refuse others); R9b B05-8 (cost cap below the $24 account limit, idle auto-termination). Syntax checks only; no AWS calls | none (no JVM) |
| 31 | factory-engineer | R7 remove the aws-api MCP server (`.mcp.json`, `docs/agents.md` MCP table and env vars, agent `tools:` lines, settings), replacement control text verbatim, changelog note; this also removes B05-2's us-east-1 default. Constitutional: human-approved in R7; takes effect after a fresh session | none (no JVM) |
| 32 | test-engineer | R9a ConfigOmission us-east-1 test value (B16b-2, ruling 9a wording); rerun the relevant adversarial suites after the repairs (repair-loop step 4); add adversarial cases for R3/R4 (partial load, run-id mismatch), R6 (concurrent cap) and R10c (unterminated chunked upload) | 25, 26, 27 |
| — | orchestrator | full `sbt check` with zero failures; then WO 33 final code-reviewer re-read of the complete diff | all |

sbt work runs one agent at a time, in the order 23 → 24 → 25 → 26 → 27 → 28 → 32. WO 29, 30 and 31 start no JVM and run in parallel with the chain.

## Ruling 9 classification of open minors
Fixed in this round: the region items (a), the (b) items listed in the routing table, and (c) B16a-3 and B16a-5. Everything else goes to `carry-forward.md`.
