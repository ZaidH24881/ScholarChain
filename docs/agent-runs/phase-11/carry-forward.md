# Phase 11 carry-forward list (ruling 9; orchestrator, 2026-11-20)

These items are not fixed in Phase 11. Each row gives its id, owner, target phase, and the reason. Under ruling 9, no minor gets a second round in Phase 11.

## From explicit rulings
| Id | Owner | Target | Reason |
|---|---|---|---|
| B03-4 (DynamoDB stores for jobs, idempotency and query records) | storage-engineer, then service-engineer | Phase 14, before deploy | Ruling 5. Key schemas are written in Phase 11 (WO 25). Until then the in-memory stores are single-instance and non-durable (WO 27 documents this). |
| R5b residual risk: an unframed single-researcher graph-role statement in a SEMANTIC_DESCRIPTION can verify | rag-engineer, experiment-engineer | Phase 16 | Ruling 11. The lexical check is accepted. Phase 16 measures the false-VERIFIED rate for semantic claims on held-out questions with answer-synthesis-v3 and reports it as a known limitation. |
| B02-2 residual: a surname+initial coauthor collision plus a same-venue match is still ACCEPTED (the WO 02 headline case, logit 4.25) | entity-resolution-engineer; human decision | Phase 16 | WO 28 implemented ruling 2 in one round under er-v4. Ruling 2 names "venue/topic overlap as already defined" as an independent signal, so a bare same-venue match still unlocks the coauthor terms. The no-venue case is fixed (logit 3.75 → 1.55, UNRESOLVED). The human decides whether a bare same-venue match should count as independent. Phase 16 measures it on the gold pairs. |

## Minors carried forward (ruling 9: outside (a), (b) and (c))
| Id | Owner | Target | Reason |
|---|---|---|---|
| B02-5 (region validation accepts any well-formed region; no home-region pin) | domain-engineer | Phase 12 | A pin needs a new home-region configuration key, which ruling 10 did not approve. Phase 12 Terraform and config fix the region at us-east-2, and the account SCP denies other regions. |
| B02-7, B02b-11 (no year plausibility bound in the DBLP, Crossref and OpenAlex normalizers) | hadoop-engineer, domain-engineer if the bound goes in core | Phase 13 | Data correctness. It does not touch security, cost or deploy. |
| B02b-2 (V./Md./II stripped anywhere in a name) | entity-resolution-engineer | Phase 16 | Recall issue. It needs a key-set bump and gold re-evaluation. |
| B02b-4 (documented retry-by-run-id path does not exist) | hadoop-engineer | Phase 14 | Documentation and behaviour of reruns. Revisit with the EMR runbook. |
| B02b-5 (missing --snapshot burns the label) | hadoop-engineer | Phase 14 | Driver argument validation for EMR runs. Revisit with the bounded pipeline. |
| B02b-6 (run manifest records input paths, not content hashes) | hadoop-engineer | Phase 14 | Provenance hardening across output roots. |
| B02b-8 (ISSN choice splits one journal into two venues) | hadoop-engineer | Phase 13 | Venue normalization correctness. |
| B02b-9 (sensitivity report mixes thresholds across entity types) | entity-resolution-engineer | Phase 16 | Evaluation-report clarity. |
| B03-6 / C3 (StorageExtraKeys stopgaps; two config sources for storage limits) | storage-engineer, rag-engineer | Phase 14 | Configuration consolidation belongs with the Phase 14 AWS wiring. |
| B03-7 / C2 (Neptune semantics of bounded-neighbourhood) | storage-engineer | Phase 14/15 | Deferred live test (R1), profile scholarchain. |
| B03-8 (duplicate window bounds give duplicate edge IDs) | spark-engineer | Phase 13 | Run-spec validation. Correctness, not security, cost or deploy. |
| B03-10 (directCoauthors evidence agreement; crossCommunityLinks drops) | storage-engineer | Phase 13 | Grounding robustness. |
| B03b-1 (duplicate configured path pairs block the path tables) | spark-engineer | Phase 13 | Run-spec validation. |
| B03b-4 (resolutionConfidence overstates certainty) | spark-engineer, entity-resolution-engineer | Phase 16 | Not exported to any store today. |
| B03b-5 (per-researcher identity uncertainty unavailable) | spark-engineer, storage-engineer | Phase 14 | Accepted in phase-09 rulings-03. |
| B03b-6 (Neptune keeps old property values on empty cells) | storage-engineer, spark-engineer | Phase 14/15 | Needs live Neptune verification (R1). |
| B03b-7 (OpenSearchGate never called) | storage-engineer, service-engineer | Phase 14 | OpenSearch is optional and off by default. Wire it if Phase 14 enables it. |
| B03b-8 (fakes are stronger than real consistency) | storage-engineer, test-engineer | Phase 14/15 | Needs the live consistency profile. |
| B03b-9 (metricsAcrossWindows truncates silently) | storage-engineer | Phase 13 | No caller today. |
| B04b-1, B04b-2 (benchmark injection and value scoring) | rag-engineer | Phase 16 | Evaluation-harness correctness. |
| B04b-5 (COMMUNITY fact provenance mixes records) | rag-engineer | Phase 13 | Provenance precision. |
| R5 rag carry-overs: caller constraints into the planner; public query-embedding factory; service audit mode; read-limit drift | rag-engineer, service-engineer | Phase 14 | Feature and wiring work. The cost side of "constraints after a paid run" is bounded by the ruling 6 cap. |
| Phase 14 wiring: the image has no prompts or runtime paths; path IDs with `/` | build-engineer, service-engineer | Phase 14 | Deploy wiring, done when the image is built for ECS. |
| B05-9 (rag imports concrete storage classes) | rag-engineer, storage-engineer | Phase 14 | Module-boundary refactor before the AWS adapter swap. |
| B05-10 (CLAUDE.md and the pipeline script reference the missing scripts/check.sh and scripts/package.sh) | infra-engineer (scripts), factory-engineer (CLAUDE.md wording) | Phase 12 | Scripts are authored in Phase 12. The CLAUDE.md wording is a constitutional change outside ruling 7. |
| B05-11 (no test concurrency limit with 2 GB forks on 8 GB) | build-engineer | Phase 12 | Local resource. Full checks have stayed under 400 s. |
| B22-1 to B22-4 (R5b precision gaps that fail closed; header and comment wording) | rag-engineer | Phase 16 | Fail-closed, measured by the ruling 11 evaluation. B22-4 is a stale comment. |
| R4 follow-ups: explicit Undertow header and parameter limits; re-check CVE-2026-3260, CVE-2026-90584, a newer Cask, and smallrye-common 2.6.0 | service-engineer (limits need keys), dependency-updater | Phase 12 | The limits need configuration keys that are not approved. The advisory re-check needs the github MCP. |
| B16a-2 residual paraphrases | rag-engineer | Phase 16 | Accepted under ruling 11. |
| WO29-R1 (`fetch-openalex.sh` work-file naming with `tr '/:' '__'`, DOI not encoded in the URL; `make-samples.sh:98-99` has the same pattern) | dataset-engineer | Phase 12, before any bounded fetch | Found by WO 29 after the review; it was not a reviewed finding. The scripts are human-run, and the fix follows the WO 29 crossref pattern. Ruling 9 allows one round, so it is not added mid-round. |
| B35c-1 (`GET /v1/graph/nodes/{id}` serves the COMPLETE graph run without the cross-store agreed-run check, while `neighbors` uses `servingRun`; trait default `RuntimeReads.servingRun = graphRunId`) | service-engineer; rag-engineer (trait default) | Phase 14 | Found in the final review (WO 35c). It is minor: the node read comes from a COMPLETE graph run, so it never returns partial data. Ruling 9 allows no second round on a minor in Phase 11. Phase 14 rewires the reads for AWS anyway. |
| B03-12 infra part (cleanup inventory for `scripts/cleanup.sh`, which consumes `NeptuneLoadResult.stagedForCleanup` and the spark summary `checkpoints`) | infra-engineer | Phase 12 | Found by WO 35a and 35b: the spark and storage halves were fixed in WO 24 and 25, but the inventory was never routed. `scripts/cleanup.sh` does not exist yet (human-run, `none` executors). |
| B35a-1 (`"aws-api"` still in `.claude/settings.local.json` `enabledMcpjsonServers`) | human | at the Phase 11 gate | The file is human-owned, so no agent may edit it. No effect while `.mcp.json` does not declare the server. |
| B35a-2 / B35a-3 (ruling 7 wording: experiment and incident roles allowed read-only AWS CLI; `CLAUDE.md` "Agents may inspect AWS read-only"; "No AWS MCP server" while `aws-docs` is declared) | factory-engineer, after a human decision | Phase 12 | Constitutional wording. It needs the human to say whether ruling 7 covers aws-docs and which agents may run read-only AWS CLI. Privileges did not widen. |
| B35a-4 (a work pair missing its work record gets no `title.generic` flag and can be probabilistically ACCEPTED) | entity-resolution-engineer | Phase 13 | Production paths supply every record. This is a fail-open edge for callers that do not. |
| B35a-7 (stale er-v3 text in `POLICY-AMENDMENTS.md` and `Predictions.scala` Scaladoc) | entity-resolution-engineer | Phase 13 | Documentation only. |
| B35a-8 (`validate-agent-files.sh:223` prints OK after a FAIL for the aws-api fence) | factory-engineer | Phase 12 | Misleading log only; the overall result still fails correctly. Constitutional file. |
| B35b-5 services comment (`Main.scala:289-293` claims vector search re-checks its index) | service-engineer | Phase 14 | The wiring is fixed in rag (WO 37). Only the comment wording remains. |
| B35b-8 (`PipelineSuite` mtime `>=` check is weak) | spark-engineer | Phase 13 | The RunNotLoadable test covers the rule strongly. |
| WO37-R1 (the trait default `RuntimeReads.searchVectorsInRun` falls back to the unpinned search; the same applies to the `servingRun` default noted in B35c-1) | rag-engineer, test-engineer, service-engineer | Phase 14 | Only the production port, `LocalRuntimeReads`, exists today, and it overrides both defaults. Making the methods abstract needs fake updates in tests/** and the services test support. Phase 14 adds the AWS-backed port. |
| B38-1 (with `neptune.loader.fail-on-error = false`, a LOAD_COMPLETED job with failed rows still lets the graph reach COMPLETE) | storage-engineer; domain-engineer if the key is pinned to true | Phase 14 | Found in WO 38. The packaged default is true. The behaviour is disclosed in the contract doc but not enforced. Ruling 9 allows no further round on a minor. |
| B38-2 (`storage-contract.md:91-92` says `RunMismatch` where the code returns `RunNotComplete` for a load that ends INCOMPLETE during a read) | storage-engineer | Phase 14 | Wording only. The read fails closed either way. |
| WO38-R1 (vector pointer split: after an R2 index advance and an R1 reload, index B serves no run until rollback; readiness lists no indexes and can still report ready) | storage-engineer, service-engineer | Phase 14 | Predates WO 36 and fails closed: search returns 503. Readiness should list the vector indexes once the Phase 14 AWS wiring defines them. |
| WO29-H1 (human-run validation of the WO 29 changes; confirm the Crossref `%2F` URL form on the next bounded run) | human | before Phase 12 fetches | Dataset validation is a human-run gate. |
