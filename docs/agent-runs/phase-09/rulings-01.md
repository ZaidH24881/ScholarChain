# Phase 9 rulings 01 (orchestrator, 2026-11-18)

Routing and scope decisions for the runtime collaboration-analysis workflow. These are routing decisions inside existing ownership; none changes the ownership map.

1. **Split into three work orders, run one at a time.** The phase prompt names rag-engineer. Two prerequisites belong to other owners, so they go first (routing policy: one owner per work order):
   - WO 01 `domain-engineer`: `VerificationStatus` in core is `VERIFIED, UNCERTAIN, UNSUPPORTED, REMOVED`. The spec (`docs/spec/project-spec.md` line 1546) and the phase prompt require `VERIFIED, PARTIALLY_SUPPORTED, UNSUPPORTED, CONFLICTING`. Only core uses the enum today.
   - WO 02 `storage-engineer`: a public, read-only local runtime stand-in. The in-memory Neptune graph that executes the parameterized templates exists only in `scholarchain.storage.fake` and reads from the fake object store. Phase 8 minor m2 says rag must not use the fake classes. Storage also checks that its reads cover what the stages need, and fills any gaps.
   - WO 03 `rag-engineer`: the ten stages, the controls, the benchmark, and the human-run main.
2. **The LLM client.** The existing Anthropic/Bedrock client is in `modules/entity-resolution` (`adjudication/`). `rag` may depend only on `core` and `storage`, so it cannot import that client. rag-engineer writes its own client in `modules/rag`. It follows the same design: the Anthropic Messages API over `java.net.http.HttpClient`, Bedrock over the `bedrockruntime` dependency `rag` already has, the model ID and prices from configuration, a hard call limit, a cost budget, and a dry-run estimate. The ER code is the reference; no code moves between modules.
3. **Spark run.** The vectors in `target/rag-store-p8` are scoped to the Phase 8 slice run `run-038f46c4fec96549c8eff2ff2e90d2d7`. That run is the Phase 6 pipeline rerun with every work as a paper unit. Its Spark exports are the graph and metric source for Phase 9, so the graph, DynamoDB, and vector stand-ins share one run ID.
4. **Topic and institution filters are plan fields, not operations.** `QueryPlan` already carries `topics`, `institutions`, and `venues`. The prompt's operations map to the existing `QueryOperation` allowlist:
   - researcher ranking → `RANK_RESEARCHERS`;
   - maximum team size → `TEAM_SIZE_ANALYSIS`;
   - direct coauthors → `DIRECT_COLLABORATION` and `NEIGHBORS`;
   - shortest path → `SHORTEST_PATH`;
   - component lookup → `COMPONENT_LOOKUP`;
   - community comparison → `COMMUNITY_ANALYSIS`;
   - bridge ranking → `BRIDGE_ANALYSIS`;
   - temporal comparison → `TEMPORAL_TREND`;
   - semantic explanation → `SEMANTIC_CONTEXT`.
   No institution data exists (Phase 8 limitation), so an institution filter must produce an answer that states the missing evidence and abstains. It must never ignore the filter silently. If rag-engineer finds a prompt operation the enum cannot express, it reports `BLOCKED-ON` with owner `domain-engineer`; it does not invent an operation.
5. **Audit records stay in rag.** The audit stage writes the plan and answer through storage `QuerySessions`, the bundle through `EvidenceBundles`, and a rag-versioned audit record (`query-audit-v1`, schema under `prompts/schemas/`) through the storage `ObjectStore` port, written once. No new core record is needed.
6. **Benchmark execution.** Only the human runs anything that needs `ANTHROPIC_API_KEY` or `VOYAGE_API_KEY`, in their own terminal (standing instructions). Agents may run only no-key modes: a dry run and a gold-plan offline mode.
