# Phase 9, work order 04 report (rag-engineer), transcribed by the orchestrator

STATUS: BLOCKED-ON
BLOCKED-ON OWNER: orchestrator (full sbt check pending)

## Summary
All ten stages, the LLM client, versioned prompts and schemas, and the benchmark are written. `sbt -batch rag/test` passed (72 of 72, 4 s) and `sbt -batch scalafmtCheckAll` passed, both after the last source change. The one allowed `--dry-run` and the one allowed `--gold-plans` ran before the agent's final refactor (Risk 1). `--execute` was never run.

## Files
- Created, `modules/rag/src/main/scala/scholarchain/rag/runtime/`: RuntimeConfig, Reads, NameFold, Llm, Prompts, Model, Planner, Resolver, GraphStages, SemanticStage, EvidenceBuilder, Synthesis, Verification, Workflow, Pipeline.
- Created, `runtime/benchmark/`: Benchmark, Generator, QuestionTemplates, Scoring, BenchmarkMain.
- Created tests, `modules/rag/src/test/scala/scholarchain/rag/`: RuntimeFixture, RuntimeTestSupport, RuntimeLlmSuite (8), RuntimeStagesSuite (12), RuntimeWorkflowSuite (6), RuntimeBenchmarkSuite (4). About 1.3 s together.
- Created prompts: `runtime/query-planner-v1.md`, `runtime/answer-synthesis-v1.md`; schemas `query-plan-output-v1.json`, `answer-synthesis-output-v1.json`, `query-audit-v1.json`; `benchmark/collab-benchmark-spec-v1.json` and `.md`; frozen set `benchmark/collab-benchmark-v1.json`.
- Modified: `scholarchain-rag.conf` (new `runtime { ... }` section); `embedding/Secrets.scala` (`private[rag] def headerValue` for the `x-api-key` header).

## Versions
- Prompts query-planner-v1, answer-synthesis-v1 (version = file name = first heading; content hash in every audit).
- Schemas query-plan-output-v1, answer-synthesis-output-v1, scholarchain/query-audit-v1, semantic-context-block-v1 (Phase 8).
- Workflow collab-workflow-v1. Model claude-haiku-5-5, Anthropic Messages API 2023-06-01; Bedrock configured (bedrock-2023-05-31), not run. Prices from configuration: $0.10 / $0.50 per million tokens.
- Benchmark spec collab-benchmark-spec-v1; question set sha256:6b1230050f441a2239cbf579469bb35ee9be2034c8078a77b4042ce051deb1cd.

## Plan operations and bounds
- Planner chooses only a core `QueryOperation`; schema enum equals the code allowlist (tested). Model fills slots only: researcherNames (max 2), windowName from configured list, compareWindowName, rankingMetric, topics, venues, institutions, limit, pathDepth. Model limits are capped by configuration.
- Bounds: rank-limit 10, coauthor-limit 10, path-limit 3, path-depth 4, neighbour-limit 5, vector-top-k 5, works-limit 20, graph-limit 100, max-graph-facts 60, max-semantic-items 10, token-budget 24000, max-claims 20.
- Templates per stage: Resolver researcher-by-id, researchers-by-name; Metrics DynamoDB metric/bridge/membership/rank indexes and compareWindows; coauthor stages coauthors-in-window, coauthor-edge-of-pair, works-of-researcher; PathFinder bounded-path; CommunityAnalyst membership, community, component, neighbour communities; SemanticContext VectorSearch on the 5 Phase 8 indexes with content-hash check. No user text becomes Cypher; no free AWS call.

## Verification rules (deterministic, in order)
| Rule | Condition | Result |
|---|---|---|
| R1 | MISSING_EVIDENCE claim with a value or number / with neither | UNSUPPORTED / PARTIALLY_SUPPORTED |
| R2 | No cited evidence ID | UNSUPPORTED |
| R3 | Cited ID not in bundle | UNSUPPORTED |
| R4 | Graph-fact claim citing only semantic items | UNSUPPORTED |
| R5 | SEMANTIC_DESCRIPTION asserting a number | UNSUPPORTED |
| R6 | Value differs from cited evidence | CONFLICTING |
| R7 | Number in text not among claim values | UNSUPPORTED |
| R8 | Value not found in cited evidence | PARTIALLY_SUPPORTED if another matched, else UNSUPPORTED |
| R9 | Graph-fact claim with no value | PARTIALLY_SUPPORTED |
| R10 | Otherwise | VERIFIED |

Doubles match at max(claimed decimals, 2), half-up. UNSUPPORTED and CONFLICTING claims are removed ("N claim(s) failed verification; removed."); PARTIALLY_SUPPORTED stay flagged. Answer: all VERIFIED → VERIFIED; no kept claim → abstain ALL_CLAIMS_FAILED; else PARTIALLY_SUPPORTED.

## Identity and abstention
- A name resolves only on exactly one candidate (normalized name plus DBLP homonym probes "name 0001".."name 0020"; no score margin). Otherwise AMBIGUOUS_IDENTITY with every candidate (ID, namespace, source IDs, top coauthors) or UNRESOLVED_IDENTITY.
- Typed abstentions: OUTSIDE_ALLOWLIST, MALFORMED_MODEL_OUTPUT (after 2 attempts), MODEL_UNAVAILABLE, QUESTION_REJECTED, AMBIGUOUS_IDENTITY, UNRESOLVED_IDENTITY, FILTER_NOT_APPLICABLE, MISSING_EVIDENCE, RETRIEVAL_FAILED, ALL_CLAIMS_FAILED.
- Question and retrieved text sit in marked untrusted blocks; look-alike markers neutralized; injection tests in both.

## Benchmark (pre-refactor code)
- 23 questions. Subject Mengying Zhao (sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c), coauthor Zhenge Jia, path target Ahmed Abbasi; ambiguous Kanak Agarwal (2 candidates), Frank Liu (4); topic Numerical Methods and Algorithms.
- dry-run: `BENCHMARK mode=dry-run questions=23 question_set=sha256:6b12...1cd planned_calls=46 worst_case_calls=80 call_limit=80 worst_case_input_tokens=2820102 worst_case_output_tokens=120000 worst_case_usd=0.3420102 budget_usd=0.5 model=claude-haiku-5-5 provider_calls=0 actual_usd=0`
- gold-plans: `passed=true plan=1.0 resolution=1.0 values=1.0 semantic_topk=0.9166666666666666 abstention=1.0 injection=1.0 verified_claims=0.9767441860465116 claims={"CONFLICTING":1,"UNSUPPORTED":1,"VERIFIED":84} provider_calls=0`. The CONFLICTING and UNSUPPORTED claims are the deliberate injected ones (removed). The semantic miss is q05 (neighbours): profile unit not in the bundle, agent's unverified guess is the evidence budget.

## Proposed core keys (domain-engineer)
models.synthesis-model-id, models.runtime-llm-provider, models.runtime-llm.{anthropic,bedrock}.*, models.runtime-llm.{input,output}-usd-per-mtok, retrieval.llm.*-max-tokens, retrieval.llm.max-transport-attempts, operations.max-workflow-retries, retrieval.benchmark.{max-calls,budget-usd}-per-run, graph.windows, graph.default-window, retrieval.stage.*, retrieval.resolver.*, retrieval.context-token-budget, retrieval.evidence.max-*, retrieval.verification.min-double-decimals.

## Risks
1. Both real runs predate the final refactor (claim wording, removed-claims note, neighbour-limit check, latency keys, BenchmarkMain/Scoring restructure). Question-set hash unchanged.
2. Failure modes: token budget can drop semantic context (q05); a name without a DBLP homonym number resolves only if unique; institution and venue filters always abstain; Bedrock not run; persistent malformed output abstains after 2 attempts; numbers in claim text matched heuristically.
3. Refusals (not retried; files read with Read instead): `Blocked: Executing 'modules/storage/src/main/scala/scholarchain/storage/s3vectors.scala' is denied: it is not an approved script location.` and the same for `s3objects.scala`.
4. scalafmt not on PATH; formatted by hand until `scalafmtCheckAll` passed.

## Commands run
Pre-compaction calls are in the agent transcript `subagents/agent-afc7b808d8cb091ae.jsonl`; 92 post-compaction calls listed in the agent's report.
