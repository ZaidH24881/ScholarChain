# Phase 8 rulings 01 (human, 2026-11-18)

Asked by the orchestrator as an ambiguous-ownership gate (`docs/agents.md`, escalation table): Phase 6 renders vector texts in Spark (`modules/spark/.../SemanticSummaries.scala`, templates `researcher-profile-v1`, `community-summary-v1`, `collaboration-path-v1`, `work-summary-v1`, `topic-summary-v1`), while the Phase 8 prompt asks rag-engineer to define rendering templates.

## Item 1: Spark stays the single renderer

Human answer: "Spark renders (Recommended)".

- spark-engineer keeps the rendering templates and reruns the slice with a `workLimit` that covers every canonical work, so paper units come from `work-summary-v1` (title, venue, year, authors; no abstracts).
- rag-engineer owns: the template version registry and its written specification under `prompts/` (which template version feeds which index, what each renders, and the no-free-numbers rule), the chunking policy, embedding model versioning, the embedder adapters (Voyage `voyage-4-lite`, Bedrock Titan alternative), retrieval smoke tests, and the compact semantic-context format.
- No duplicate renderer exists in `modules/rag`.

Orchestrator note: with the Phase 6 limits (500 profiles, 100 communities, 8 found paths, 12 topics) plus all 5,421 canonical works, the expected corpus is about 6,041 units, under 10,000; the instructor guidance in `docs/spec/instructor-approvals.md` (Replies 1 and 4: fewer vectors when the bounded subset produces fewer meaningful units, report the actual count) applies.
