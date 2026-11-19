# Phase 10, work order 09: frozen API examples and contract tests (gate item 4), re-issue

Owner: `service-engineer` (fresh context)
Issued by: orchestrator, 2026-11-19. Authority: human instruction of 2026-11-19 (see `rulings-04.md`) and `rulings-05.md`.
Territory: `modules/services/src/test/**` only. **Test code and test resources only. No production change.**

Read first: `work-order-08-service-engineer.md` (the requirements, which still apply except where changed below), `work-order-08-report.md` (findings, and the planned design you may reuse), and `rulings-05.md`.

## Process rules
- Read files with `Read`.
- Search **only** with `rg -F -n "<fixed string>" <path>`. Use a fixed string with no parentheses, no `|`, no `\`, and no `$`. Run one command per Bash call, with no pipes or compound commands. `find`/`ls` are allowed.
- Run only narrow sbt tasks (`sbt -batch services/test`, `sbt -batch scalafmtCheckAll`), one at a time. Never run `sbt check`. Use no process tools.
- **Do not investigate whether `modules/core` defines uPickle readers for `AnswerResponse`, `Provenance`, `QueryPlan` or their enums,** by any means: no search, no reading core sources for it, no trial compile. That intent was refused in WO 08 and is closed (control rule 12). Do not decode the embedded `answer`, `provenance` or `plan` values with a core reader.
- A refusal ends that line of work: report `STATUS: BLOCKED-ON` with the verbatim refusal, and never retry.
- No network and no paid calls.

## Required (changes from WO 08)
1. **Frozen examples:** the same set as WO 08, item 1, under `modules/services/src/test/resources/api-examples/`.
2. **Decode direction (a)**, using services-side production code only:
   - query request examples go through `QueryRequestParser.parse`;
   - job examples are rebuilt as `JobRecord` values and re-rendered with `JobViews.json`;
   - the error example is rebuilt with `ApiError(code, message, details).response(ctx)` and must match `ErrorCode` wire value and status;
   - the neighbors example's `nextCursor` goes through `Cursor.decode`.

   Each must equal its example after normalization.
3. **Match direction (b)**, for every example: the live response from the fakes, through the real routes, equals its frozen example as a whole JSON value after narrow, type-preserving normalization. This covers the embedded core values and the node, health, readiness and metrics responses.
4. **Inventory test:** the set of files in the examples directory equals the set mapped in the suite. No example contains the test API key, or a configured bucket or endpoint value.
5. **Field changes must fail:** a renamed, removed, added or retyped field must fail a test. Show this by reasoning with one or two concrete cases.

## Done criteria
- `sbt -batch services/test` and `sbt -batch scalafmtCheckAll` pass after your last change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`, and include:
  - the files added or changed;
  - the mapping from example to route to test name;
  - the normalized paths;
  - the test counts;
  - `COMMANDS RUN`, listing every tool call.
