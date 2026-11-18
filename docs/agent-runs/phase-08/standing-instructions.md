# Standing instructions for Phase 8 (verbatim from the human, 2026-11-18)

> Same process rules as Phases 6–7 (read-only tools for reading, narrow sbt for agents, the orchestrator runs the full check, one sbt at a time, no process tools, stop on refusal without retry). This Mac has 8 GB RAM: no parallel JVMs.
> First item: the Phase 7 carry-over. Rows and vectors from earlier runs must be distinguishable from current ones at query time (for example by run ID and an active-run pointer) before the RAG phase. storage-engineer owns it.
> Embedding model: Voyage voyage-4-lite (instructor-approved for classmates; the first 200M tokens are free, then $0.02/MTok per https://docs.voyageai.com/docs/pricing). Pin the model ID and output dimension, store both in vector metadata and the cache key, and keep the provider configurable (Bedrock Titan as the alternative). The key reaches the process only through VOYAGE_API_KEY, set in my own shell; no agent reads it. Add a hard call limit and a dry-run cost and token estimate. I run the real embedding generation myself in my terminal, as in Phase 5.
> No AWS account yet: the S3 Vectors ingestion is written and tested against the in-memory fake; the bounded AWS ingestion is deferred to Phases 14–15. Retrieval smoke tests run locally against an in-memory index built from the real embeddings.
> Corpus: the Phase 6 semantic summaries plus paper units. No abstracts exist (OpenAlex not fetched), so paper-abstract-v1 renders title, venue, year, and authors, documented as a limitation. Report the actual unit count; a corpus under 10,000 follows the instructor's guidance in docs/spec/instructor-approvals.md.
> Manifest-driven batches, not SQS.
> Scope: one code-review round; afterwards only true majors get a repair. Do not commit.

## Phase 7 standing rules carried forward (`docs/agent-runs/phase-07/standing-instructions.md`)

- Reading: Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple literal patterns: no backslashes, parentheses, `$`, `>`). No pipes, no redirects.
- Bash for agents: only narrow sbt tasks, run bare in the foreground. Never the full `sbt check` (orchestrator only). One sbt at a time.
- Edits: Write or Edit only, never a shell command.
- No process tools (`ps`, `jstack`, `kill`, and similar).
- A refusal ends that line of work; report it verbatim, never retry it in another form.
- No AWS calls and no network in any test `sbt check` runs; live tests stay behind the `AwsLive` tag.
- Test time: keep new tests small; if the full check passes 480 s, stop and report.
- Do not commit.
