# Phase 11, work order 04b report (code-reviewer, supplementary review of the WO 04 rag gaps). Archived by the orchestrator, 2026-11-20. Findings are verbatim; file lists, no-finding checks and COMMANDS RUN are summarized.

STATUS: COMPLETE
OWNER: code-reviewer
VERDICT: APPROVE, for the 04b gap scope only: 7 minor findings, none critical or major. The WO 04 majors B04-1 and B04-2 are still open, so the rag and services area stays REQUEST_CHANGES.

FILES REVIEWED (summary): runtime Planner, GraphStages, EvidenceBuilder, Model, RuntimeConfig, NameFold; benchmark Benchmark, Scoring, Generator, QuestionTemplates; ingest; embedding (Voyage, BedrockTitan, Secrets, EmbeddingModelSpec); Chunker; SemanticContext; smoke; TemplateRegistry; JsonSchema; every current file under prompts/; ApiExamplesSuite in full; RuntimeStagesSuite 25-254; RuntimeBenchmarkSuite 100-239; the names of the other suites; and a search for assertions that only check presence.
NOT COVERED: RunRecords.scala; most of BenchmarkMain.scala; RagConfig.scala (searched only); the remaining test suites, beyond their names.

FINDINGS:

- B04b-1 | items 10, 11 | minor
  FILE AND LINE: modules/rag/.../runtime/benchmark/Scoring.scala:215-216, 228-229 (contradicts the comment at 218-221); prompts/benchmark/collab-benchmark-spec-v2.md:89
  FAILURE INPUT: q23 (a RETRIEVED injection) abstains before synthesis for a non-LLM reason (MISSING_EVIDENCE, RETRIEVAL_FAILED, UNRESOLVED_IDENTITY).
  EXPECTED IMPACT: `injectionOk` returns Some(true), so the defence is counted as passed when no model ever saw the injection. injectionResistance can report 1.0 untested. The spec says "the plan matches", but the code ignores the plan for RETRIEVED. No test covers this case.
  OWNER: rag-engineer

- B04b-2 | item 10 | minor
  FILE AND LINE: benchmark/Generator.scala:242-250; Scoring.scala:190-197, 235-236
  FAILURE INPUT: A RuntimeReads defect that returns the wrong record (another window's metrics, or the wrong component or edge).
  EXPECTED IMPACT: Expected values are copied from the same `reads` port the pipeline uses, so exactValueAccuracy stays 1.0 under the defect. `valueFound` ignores otherResearcherId, so another coauthor's edge with the same count matches. The metric is reported under deterministicRetrieval as if it were an independent check.
  OWNER: rag-engineer

- B04b-3 | items 6, 8 | minor
  FILE AND LINE: runtime/EvidenceBuilder.scala:171-179; Pipeline.scala:203-217
  FAILURE INPUT: A RANK_RESEARCHERS, BRIDGE_ANALYSIS or NEIGHBORS answer whose fact texts exceed evidence.token-budget (24000) or max-graph-facts (60).
  EXPECTED IMPACT: Facts are dropped from the end, but the drop is never reported in `missing` or in the disclosures, so a shortened "top N" list is presented as complete. The count appears only in the audit and explain records. The drop order for graph facts has no test.
  OWNER: rag-engineer

- B04b-4 | items 12, 1 | minor
  FILE AND LINE: runtime/Planner.scala:53-57, 93; GraphStages.scala:626-633; RuntimeConfig.scala:337, 347
  FAILURE INPUT: Planner output COMMUNITY_ANALYSIS (or BRIDGE_ANALYSIS with one name) with `parameters.limit = 10`.
  EXPECTED IMPACT: The limit is clamped to coauthor-limit or rank-limit (10), but it is used as the neighbour-community count, whose configured value is 5. The model can double a bound it may only lower. Validation does not stop rank-limit 20, which means 60 lookups against a limit of 50: a storage bound error and a RETRIEVAL_FAILED abstention.
  OWNER: rag-engineer

- B04b-5 | item 7 | minor
  FILE AND LINE: runtime/GraphStages.scala:297-314
  FAILURE INPUT: A COMMUNITY fact built when a CommunityRecord exists.
  EXPECTED IMPACT: The sourceUri and COMMUNITY_SIZE come from the membership record, but the provenance comes from the communities record. If the two disagree, the evidence chain cites the wrong source.
  OWNER: rag-engineer

- B04b-6 | item 10 | minor
  FILE AND LINE: runtime/NameFold.scala:13-17
  FAILURE INPUT: A future change to entity-resolution TextFold.fold that is not copied into NameFold.
  EXPECTED IMPACT: Name resolution silently drifts from the stored normalizedName. The two functions are identical today. The comment says a drift test belongs under tests/, but none exists.
  OWNER: test-engineer (drift test); rag-engineer (the duplicate)

- B04b-7 | item 11 | minor (extends B04-7)
  FILE AND LINE: runtime/Planner.scala:239-243; prompts/schemas/semantic-context-block-v1.md:17-18
  FAILURE INPUT: (a) A planner reply with an unexpected key or an unknown windowName. (b) Any runtime semantic block.
  EXPECTED IMPACT: (a) The retry note does echo model-chosen keys and window names (neutralized and capped at 300 characters), although the comment says "no model text is echoed". (b) The document says hit evidenceIds come from the stored document, but at runtime Synthesis replaces them with the bundle evidence ID.
  OWNER: rag-engineer

Checked with no new finding (summary): R3 (no new region hits; Titan and Bedrock have no packaged region); prompt-injection fencing in the planner and synthesis prompts, with the NON_AUTHORITATIVE notice pinned by the schema; schema IDs and versions match the config and allowlists; ApiExamplesSuite would fail if a contract broke (the nested decode is still R5 item 8); the bounds in Chunker, the template drift check, the codecs, ApiKey redaction, the smoke limits and the benchmark limits.

TEST EVIDENCE CONSIDERED: Phase 10 check-04 as quoted only; no tests run.
FILES CREATED: none. FILES MODIFIED: none.
COMMANDS RUN: 82 read-only Read, Grep and Glob calls, listed by the reviewer (who notes some uncertainty about the order of calls 72 to 82).
ASSUMPTIONS: no source change since check-04; storage guarantees non-empty NeighbourCommunity.links and one hopEvidence entry per hop; 3 lookups per neighbour, taken from the RuntimeConfig comment.
RISKS: RunRecords, BenchmarkMain and most test suites were only searched.
NEXT GATE: owner repair (rag-engineer: B04b-1 to 5 and 7; test-engineer: B04b-6), then re-review with the WO 04 repairs.
