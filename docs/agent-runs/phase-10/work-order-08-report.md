# Phase 10, work order 08 report (service-engineer), recorded by the orchestrator

STATUS: BLOCKED-ON. BLOCKED-ON OWNER: orchestrator. No files created or changed; no sbt run.

## Refusal (verbatim)
Command: `rg -n "given ReadWriter\[(AnswerResponse|Provenance|QueryPlan)\]|object (EvidenceType|AnswerStatus|SourceType)\b|enum (EvidenceType|AnswerStatus)" /Users/zaidhaidry/ScholarChain/modules/core/src/main/scala`

Refusal: `PreToolUse:Bash hook error: ["$CLAUDE_PROJECT_DIR"/.claude/hooks/guard-dangerous.sh]: ScholarChain policy BLOCKED this action. Blocked: Executing 'modules/core/src/main/scala' is denied: it is not an approved script location.`

Cause: a regex search with parentheses, against the work order's `rg -F -n` rule (known limitation 1). The agent stopped and did not retry. Refused intent: to find out whether core defines uPickle readers for `AnswerResponse`, `Provenance`, `QueryPlan` and related enums.

## Findings carried forward
- `modules/services` has no uPickle `ReadWriter`s. Response bodies are built by hand as `ujson` values in:
  - `QueryViews` (Views.scala);
  - `JobViews` (QueryService.scala);
  - `GraphService.node` and `GraphService.neighbors`;
  - the ops handlers (Routes.scala);
  - `ApiError.response` (Api.scala).
- Production parsers and renderers that the tests can use:
  - `QueryRequestParser.parse`;
  - `Cursor.decode`;
  - `JobViews.json`;
  - `ApiError(...).response(ctx)` and `ErrorCode`.
- Embedded core values (`answer`, `provenance`, `plan`) are written with `scholarchain.core.Json.encode`.
- Planned normalized paths:
  - `jobId`, and the jobId inside links;
  - `error.requestId` and `error.traceId`;
  - `createdAt`, `startedAt` and `finishedAt`;
  - `stages[*].latencyMs`;
  - `page.nextCursor`;
  - `auditRef`.
- Planned harness: a fixed `TestClock`, `CountingIds`, and the stub LLM workflow on the same clock.
