# Phase 5, work order 35: require prices above 0 when adjudication calls are enabled

- **Owner:** `domain-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-17, item 1
- **Territory:** `modules/core/**` only

## Background

Read these first:

- `docs/agent-runs/phase-05/work-order-34-review-report.md`, minor finding 2
- `docs/agent-runs/phase-05/work-order-30-report.md`

Today `cost.input-usd-per-mtok` and `cost.output-usd-per-mtok` accept values in [0, 1000]. With both prices at 0, every worst-case cost is 0, so the budget never limits anything.

## Required change

1. **Validation.** When `entity-resolution.llm-max-calls > 0`:
   - both prices must be **strictly greater than 0**;
   - the error names the key and does not echo any secret value.

   When `llm-max-calls = 0`, a complete set of cost keys with a 0 price is still accepted. Keep the existing "complete set or none" rule.
2. **Both loaders.** `load` and `loadEntityResolution` both apply the rule, through `ConfigValidation`.
3. **Tests.** Each test must fail without the change.
   - Rejected: input price 0, output price 0, and both prices 0, when calls > 0.
   - Accepted: positive prices when calls > 0.
   - Accepted: a price of 0 when calls = 0.
4. **Docs.** Update `scholarchain-reference.conf` comments and the scaladoc.
5. **Scope.** Change nothing else.

## Standing instructions

- **Reading and searching.** Use the Read tool, plus single read-only `ls`, `find`, or `rg -F` commands, scoped to `modules/core` or `docs/agent-runs/phase-05`.
  - Patterns must never contain `(`, `)`, `>`, or `==>`.
  - Do not use `;`, `&&`, pipes, redirects, `cd`, `sed`, or glob characters.
- **sbt.** Run only `core/test`, `entityResolution/test`, and `scalafmtCheckAll`, bare and in the foreground, with timeout 600000.
  - Do not run `sbt fmt` or the full `sbt check`.
  - If sbt moves to the background, stop and report `BLOCKED-ON`.
- **Refusals.** On any refusal, stop and report `BLOCKED-ON` with the verbatim message. A transient "no verdict" is not a refusal; you may retry once, unchanged.
- **Secrets.** Do not read secrets or `.env` files.
- **Commits.** Do not commit.

## Done criteria

- `core/test`, `entityResolution/test`, and `scalafmtCheckAll` pass.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (work order 36, then full check)`.
- `COMMANDS RUN` lists every tool call.
