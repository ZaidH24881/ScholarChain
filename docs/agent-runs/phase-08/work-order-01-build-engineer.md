# Phase 8, work order 01: Bedrock runtime client for the rag module

Owner: `build-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `build.sbt` and `project/**` only.

Read `docs/agent-runs/phase-08/standing-instructions.md` first (narrow sbt only, never the full `sbt check`, one sbt at a time, Write/Edit for edits, no network beyond sbt dependency resolution, stop on refusal without retry, do not commit).

## Why

Phase 8 pins Voyage `voyage-4-lite` as the embedding provider and keeps Amazon Bedrock Titan Text Embeddings V2 (`amazon.titan-embed-text-v2:0`) as a configurable alternative (`docs/agent-runs/phase-08/embedding-provider-facts.md`, T1 to T5). rag-engineer will write both adapters in `modules/rag`. The Voyage adapter uses the JDK's `java.net.http.HttpClient` and needs no library. The Titan adapter needs the AWS SDK v2 `bedrockruntime` synchronous client.

## Required

1. Add `software.amazon.awssdk:bedrockruntime` at the existing ledger value `Versions.awsSdk` (2.57.8; confirm in the report that the artifact resolves at that version) to the `rag` project only, with the same `awsSdkHttpExclusions` the storage SDK artifacts use, so only `url-connection-client` is the HTTP client. Do not add a new ledger entry if the existing `awsSdk` value covers it; if a separate entry is needed, explain why.
2. Do not change any other project's dependencies. `rag` already reaches `core` and `storage`.
3. Keep `verifyLedger` passing (no dynamic versions; the `scala-library` ceiling holds for the `rag` classpath).

## Done criteria

- `sbt -batch rag/update`, `sbt -batch rag/Test/compile`, `sbt -batch verifyLedger`, and `sbt -batch scalafmtSbtCheck` pass after your last change, run one at a time, in the foreground.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`, the exact dependency line added, the resolved `bedrockruntime` version, and any new transitive artifacts of note (for example an HTTP client that the exclusions did not remove). `COMMANDS RUN` lists every tool call.
