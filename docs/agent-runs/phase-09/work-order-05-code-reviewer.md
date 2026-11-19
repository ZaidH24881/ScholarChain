# Phase 9, work order 05: code review of the Phase 9 diff (one round)

Owner: `code-reviewer`
Issued by: orchestrator, 2026-11-18
Read-only. Return APPROVE or REQUEST_CHANGES with verified findings, each with severity (MAJOR / MINOR / NIT), file:line, failure scenario, and owning agent.

## Context (read first)
- `docs/agent-runs/phase-09/prompt.md` and `standing-instructions.md` (phase goal and constraints)
- `rulings-01.md`, `rulings-02.md`, `rulings-03.md`
- Reports: `work-order-01-report.md` (domain), `-02-` and `-03-` (storage), `-04-` (rag)

## Test evidence (you cannot run commands)
`docs/agent-runs/phase-09/check-03-evidence.txt`: full `sbt -batch check` after every Phase 9 source change, exit 0, 07:30:40–07:36:37 (344 s sbt time). Per project: 567, 173 (1 skipped), 301, 72, 57, 118, 4, 47 passed; 0 failed. The rag runtime suites are RuntimeLlmSuite, RuntimeStagesSuite, RuntimeWorkflowSuite, RuntimeBenchmarkSuite.

## Diff under review (uncommitted; base = commit 0c47738)
- core: `Enums.scala`, `SchemaVersions.scala`, `Validation.scala`, wire fixtures `answer-claim.json`, `answer-response.json`, tests `Fixtures`, `SerializationSuite`, `ValidationSuite`.
- storage main: `AnalyticsItems`, `DynamoDbLoader`, `OpenCypher`, `Ports`, `RuntimeTables`, `StorageError`, `aws/AwsAdapters`, `fake/InMemoryGraphVectors`, `fake/InMemoryStores`, `local/LocalStandIn`; new `IdentityEvidence`, `Ranking`, `RuntimeReads`, `local/LocalErDecisions`, `local/LocalGraph`, `local/LocalRuntime`; resource `test/resources/opencypher/bounded-path.cypher`.
- storage tests: `ActiveRunSuite`, `Fixtures`; new `IdentitySuite`, `LocalGraphSuite`, `LocalRuntimeProbeSuite`, `LocalRuntimeSuite`, `RankingSuite`, `RuntimeReadsSuite`.
- rag: `main/resources/scholarchain-rag.conf`, `embedding/Secrets.scala`; new `runtime/*.scala` (15 files) and `runtime/benchmark/*.scala` (5); new tests `Runtime*Suite`, `RuntimeFixture`, `RuntimeTestSupport`.
- prompts (new): `runtime/query-planner-v1.md`, `runtime/answer-synthesis-v1.md`, `schemas/query-plan-output-v1.json`, `schemas/answer-synthesis-output-v1.json`, `schemas/query-audit-v1.json`, `benchmark/collab-benchmark-spec-v1.{json,md}`, `benchmark/collab-benchmark-v1.json`.

## Focus (in priority order)
1. **Grounding and verification.** Can a number, path hop, rank, or identity reach the final answer without matching graph/metric evidence? Can semantic items support graph-fact claims? Are UNSUPPORTED/CONFLICTING claims really removed from the answer text? Does the audit record the plan, IDs, evidence IDs, metric versions, run ID, prompt/model versions, tokens, latency, verification result, and answer hash?
2. **Allowlist and injection.** Can model output or user text select a non-allowlisted operation, inject Cypher, raise bounds above configuration, or escape the untrusted blocks? Is retrieved text ever placed where it acts as instructions?
3. **Identity.** Can an ambiguous name be silently resolved? Does every identity-dependent answer disclose the missing per-researcher ER confidence (rulings-03 item 2)?
4. **Bounds and cost.** Hard call limit, budget check before each call, bounded retries, timeouts, path depth/count, token budget. Can `--execute` exceed `--max-calls` or `--budget-usd`? Is the API key ever logged, written to an audit, or put into a report?
5. **Storage.** Ranking index correctness (sort-key encoding for negative/NaN values, ties, active-run filter, paging bound), ER-output hash check, `queryIndex` in the AWS adapter matching DynamoDB semantics.
6. **Contracts.** v2 claim/response wire formats and validation rules; schema JSON files agree with the code allowlist and records.
7. **Tests that would pass if behaviour broke**, ownership (each file written only by its owner), configuration literals hardcoded in code, module boundaries (rag uses storage only through ports, except LocalRuntime used in the benchmark entry point — say whether that is acceptable).
8. **Benchmark honesty.** Are expected answers derived from run records rather than from the code under test? Are deterministic and semantic scores kept separate? Does gold-plans mode bypass anything it should exercise?

Do not report style-only issues as MAJOR. Only true majors will be repaired this phase.
