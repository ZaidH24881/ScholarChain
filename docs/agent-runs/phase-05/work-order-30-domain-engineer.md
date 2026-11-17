# Phase 5, work order 30: adjudication-provider configuration contract (re-issue of work order 27)

- **Owner:** `domain-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-16
- **Authority:** rulings-13 items 1 and 3
- **Territory:** `modules/core/**` only

## Read first

1. `docs/agent-runs/phase-05/work-order-27-domain-engineer.md`. Its "Required changes" items 1 to 8 apply in full.
2. `docs/agent-runs/phase-05/work-order-27-report.md`. It holds the previous agent's survey: constructor shape, callers, the suggested design, and tests that need updating. Build on it.
3. `docs/agent-runs/phase-05/rulings-11.md` (item 3), `rulings-12.md`, and `rulings-13.md`.

## Ruled design (rulings-13 item 3)

- **New field.** Add the new settings as a trailing nested field on `EntityResolutionConfig`: `adjudication: AdjudicationConfig = AdjudicationConfig.Disabled`.
- **Why it has a default.** It is a documented exception to the "no field has a Scala default" rule. Record the exception and the ruling in the scaladoc.
- **Disabled state.** `AdjudicationConfig.Disabled` means provider `none`. In that state no cost or provider keys are required.
- **Existing callers.** They stay source-compatible.

## Search ban (stated again)

Search patterns must never contain `(`, `)`, `>`, or `==>`.

For example, search for `EntityResolutionConfig` without a trailing parenthesis. Search one path at a time.

## Standing instructions

- **Reading and searching**
  - Use the Read tool, plus single read-only `ls`, `find`, or `rg -F` commands.
  - One command per call. No `;`, `&&`, pipes, redirects, `cd`, or `sed`.
  - Do not read `modules/entity-resolution/gold/`. The human is labelling.
- **Secrets**
  - Never read, validate, log, or echo the value of any API-key environment variable.
  - No `.env*` files and no credentials.
- **sbt**
  - Run only these tasks, bare, in the foreground, with timeout 600000:
    - `sbt -batch core/test`
    - `sbt -batch hadoop/test`
    - `sbt -batch entityResolution/test` (compatibility check)
    - `sbt -batch scalafmtCheckAll`
  - No `sbt fmt`. No full `sbt check`.
  - If sbt moves to the background, stop and report `BLOCKED-ON`.
- **Refusals**
  - On any refusal, stop and report `BLOCKED-ON` with the verbatim refusal. Do not retry.
  - A transient "classifier gave no verdict" error is not a refusal. You may retry the same call once, unchanged.
- Do not commit.

## Done criteria

As in work order 27:

- `core/test` and `scalafmtCheckAll` pass.
- `hadoop/test` and `entityResolution/test` pass if they are affected.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (work orders 28 and 29, then full sbt check)`.
- List each key with its default, its environment binding, and its validation rules.
- `COMMANDS RUN` lists every tool call.
