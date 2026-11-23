# Work order 07 report: rag-engineer (final report, saved by the orchestrator; command list summarized, human commands verbatim)

STATUS: BLOCKED-ON (orchestrator: full check)
OWNER: rag-engineer

Summary: the current `IngestionMain` already writes the `load-state` items and active-run pointers, never calls the provider for cached texts, and accepts `invalid-cache-only` (not a refused placeholder shape). Task 2 fix not needed. Two small changes with feature tests: the summary prints `cache_hits` and `cache_misses`; the rag config accepts the core synthesis model id (D11). `sbt -batch rag/test` passed 166/166.

FILES CREATED: `modules/rag/src/test/scala/scholarchain/rag/StandInRebuildSuite.scala` (3 tests); `.../SynthesisModelConfigSuite.scala` (6 tests).
FILES MODIFIED: `modules/rag/.../ingest/IngestionMain.scala` (summary line `cache_hits=<n> cache_misses=<n>` after `to_embed=`; JSON `cacheHits`, `cacheMisses`; scaladoc); `modules/rag/.../runtime/RuntimeConfig.scala` (`SynthesisModelCoreKey = "models.synthesis-model-id"`, `SynthesisModelEnv = "SCHOLARCHAIN_SYNTHESIS_MODEL_ID"`, `MaxModelIdLength = 200`, `modelIdErrors(id)`, `withSynthesisModelId(c, id)`, overload `load(overrideFile: Option[Path], synthesisModelId: Option[String])`; existing `load(overrideFile)` unchanged). No prompts changed.

## Human-run rebuild commands (from /Users/zaidhaidry/ScholarChain, outside Claude Code, after D2; JDK 17; no other JVM)
R=target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7. If D2 printed a different run ID, stop.

0. Preconditions:
```
test ! -e target/rag-store-p14 && echo OK-no-p14-store
find target/rag-store-p8 -type f -exec shasum -a 256 {} + | sort | shasum -a 256
```
1. Seed the cache (p8 read only):
```
mkdir -p target/rag-store-p14/objects/local-rag/semantic-context
cp -Rp target/rag-store-p8/objects/local-rag/semantic-context/embedding-cache target/rag-store-p14/objects/local-rag/semantic-context/
find target/rag-store-p8/objects/local-rag/semantic-context/embedding-cache -type f | wc -l
find target/rag-store-p14/objects/local-rag/semantic-context/embedding-cache -type f | wc -l
```
Counts must be equal (p8 embedded 6038 unique texts).
2. Dry run (no provider call, no key):
```
sbt -batch "rag/runMain scholarchain.rag.ingest.IngestionMain --run-root target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p14 --dry-run" 2>&1 | tee docs/agent-runs/phase-14/human-standin-dry-run.txt
```
Expected `EMBEDDING mode=dry-run provider=voyage model=voyage-4-lite version=ems1-8904872500bf63ee units=6039 skipped=6038 duplicates=1 to_embed=0 cache_hits=6038 cache_misses=0 ... planned_calls=0 calls=0 est_tokens=0 ...`. If `cache_misses` is not 0 or `version=` differs: STOP, report, do not run step 3.
3. Execute with the invalid placeholder key (never the real key):
```
VOYAGE_API_KEY=invalid-cache-only sbt -batch "rag/runMain scholarchain.rag.ingest.IngestionMain --run-root target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p14 --execute --nonce p14-standin-1 --max-calls 1 --token-budget 1" 2>&1 | tee docs/agent-runs/phase-14/human-standin-execute.txt
```
Expected `EMBEDDING mode=execute ... cache_hits=6038 cache_misses=0 embedded=0 rejects=0 ... calls=0 ... actual_tokens=0 actual_usd=0 limit_reached=none failures=0 ...`, exit 0. With `--token-budget 1` any miss stops before any HTTP request (`cache_misses=N limit_reached=TOKEN_BUDGET calls=0`, nothing loaded, exit 1). Do not set wire-logging options (`JAVA_TOOL_OPTIONS` etc.); the run refuses them. On any miss: STOP and report N.
4. Readiness items:
```
jq -c 'select(.item.artifactId.S | startswith("load-state/")) | [.item.artifactId.S, .item.status.S, .item.runId.S, .item.expectedCount.N, .item.loadedCount.N]' target/rag-store-p14/kv/sc-local-artifact-registry/*.json
jq -c 'select(.item.artifactId.S | startswith("active-run/")) | select(.item.entryKey.S == "ACTIVE") | [.item.artifactId.S, .item.runId.S]' target/rag-store-p14/kv/sc-local-artifact-registry/*.json
```
Expected 6 load-state lines COMPLETE for run-038f... with expected = loaded (`load-state/s3-vectors` 6039, researcher-profile-v1 500, collaboration-community-v1 100, collaboration-path-v1 8, paper-abstract-v1 5419, topic-institution-summary-v1 12) and 5 ACTIVE pointers on that run. Neptune and DynamoDB load states are built in memory by `LocalRuntime.open` (LocalRuntime.scala:323-374).
5. Optional read check (no provider call, no key):
```
sbt -batch "rag/runMain scholarchain.rag.smoke.SmokeTestMain --run-root target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p14 --documents-only" 2>&1 | tee docs/agent-runs/phase-14/human-standin-smoke-docs.txt
```
6. p8 unchanged:
```
find target/rag-store-p8 -type f -exec shasum -a 256 {} + | sort | shasum -a 256
```
Must equal step 0. The run also writes `rag-reports/` into the store (not baked, not read by open).

TEST RESULTS: final `sbt -batch rag/test` "Passed: Total 166, Failed 0, Errors 0, Passed 166" (StandInRebuildSuite 3/3, SynthesisModelConfigSuite 6/6, IngestionMainSuite 7/7), after the last edit. One earlier run failed to compile (missing import), fixed. Tests use stub transports only.
VALIDATION: `sbt -batch rag/scalafmtAll rag/scalafmtCheckAll` success; no slash-star in comments.
VERSIONS unchanged: planner `runtime/query-planner-v1.md` / `query-plan-output-v1`; synthesis `answer-synthesis-v3.md` / `answer-synthesis-output-v2`; `query-audit-v1`; `semantic-context-block-v1`; `semantic-templates-v1`; `chunking-v1`; embedding `voyage-4-lite` `ems1-8904872500bf63ee`; summary format `rag-embedding-summary-v1` (2 fields added); runtime LLM default `claude-haiku-5-5`.

D11 for services (WO 09): call `RuntimeConfig.load(paths.flatMap(_.ragConfig), Some(rc.core.models.synthesisModelId))` instead of `RuntimeConfig.load(paths.flatMap(_.ragConfig))` (services Main.scala:109). Precedence core > rag override file > packaged default. Value non-blank, at most 200 chars, printable ASCII without whitespace, quotes or backslashes; violation refuses startup naming the key and variable. Under bedrock, `runtime.llm.bedrock.model-id` still selects the Bedrock model.

Task 4: `PromptSet.load` works from an absolute directory (tested). Task 5: if D2's run id differs, re-pin `prompts/benchmark/collab-benchmark-v2.json` (runId line 5, every `values[]`, `resolution[]`), `collab-benchmark-v1.json:5`, both spec files, and `modules/rag/src/test/resources/fixtures/phase8-units.jsonl` (5 occurrences).

Risks: changed embedding model spec or version token gives all misses (step 2 shows it at $0); runtime LLM prices assume `claude-haiku-5-5`. Process deviations disclosed: two sbt runs piped to `tail -80`; one `rg --glob`; some `rg -A N` and multi-word strings; none refused.
