# Phase 5, work order 10: config contract minor repairs and strict integers for every key

- Owner: `domain-engineer` (fresh context)
- Issued by: orchestrator, 2026-11-16
- Territory: `modules/core/**` only

## Standing instructions (rulings-01 item 4, rulings-02 item 1)

- **Reading and searching.** Use the Read tool, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple patterns). No pipes and no redirects. Do not search for patterns that contain `>` or `==>`.
- **sbt: narrow tasks only.** Run sbt bare, in the foreground, with timeout 600000. Never pipe it, redirect it, or run it in the background.
  - Allowed: `sbt -batch core/test`, `sbt -batch "core/testOnly scholarchain.core.config.*"`, and `sbt -batch scalafmtCheckAll`.
  - Run `sbt -batch fmt` only if it touches nothing outside `modules/core`; otherwise fix formatting by hand.
  - **Do not run the full `sbt check`.**
- **If sbt goes to the background.** Do not poll its output. Stop at once and report `STATUS: BLOCKED-ON` with the task ID. If an agent ends its turn while sbt is still running, the stop hook starts a second sbt.
- **Refusals.** On any refusal, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal. Do not retry.
- Do not commit. Do not read credentials.

## Context

Read these first:

- `docs/agent-runs/phase-05/work-order-05-review-report.md`
- `docs/agent-runs/phase-05/rulings-04.md` (item 3)
- the work order 02 and 03 report records: `docs/agent-runs/phase-05/work-order-02-report.md` and `docs/agent-runs/phase-05/work-order-03-report.md`

The code-reviewer approved work orders 02 and 03 with three minor findings, listed below.

## Required changes

1. **Dead code.** `ConfigLoader.scala:525-526`: remove the unused local `unit(...)` in `ConfigValidation.errors`. Keep a single definition of the [0, 1] rule, shared by both loaders.
2. **Misleading messages.**
   - (a) An integer value that is whole but does not fit in an Int, such as `99999999999` from the environment or a file, must report a range error, not "must be a whole number".
   - (b) `adjudication-model-id = "CHANGE_ME"` or a blank value while `llm-max-calls = 0` must give an accurate message. Treat it as "absent" or report it as an invalid placeholder; do not call it "missing required". Choose one behavior, document it, and test it.
3. **Weak model-ID guard (pre-existing).** `ConfigLoaderSuite.scala:96-99`: the "no hardcoded model ID in packaged defaults" guard checks `startsWith("model-id")`. As a result it misses keys inside blocks, such as `adjudication-model-id`, `embedding-model-id`, and similar.
   - Make the guard detect any active (uncommented) key ending in `model-id` anywhere in `scholarchain-reference.conf`. For example, parse the file with Typesafe Config and walk the entries; do not match text.
   - Add a negative test that would catch such a key.
4. **Strict integers for every key (human ruling).**
   - Every integer setting read by either loader must use the strict reader (`Reader.wholeInt`, or an equivalent shared helper). Examples: `config-version`, the operations and retrieval integers, hadoop reducer counts, block-size and team-size limits. Find every `getInt`, `getLong`, and similar truncating read in `modules/core` with `rg -F`, and list each one in your report.
   - `config-version = 1.5` must be rejected, not loaded as 1. Each key keeps its existing range rules. Where a value is a Long, add a strict Long counterpart.
   - Tests:
     - at least one rejection test per key family for `1.5` and for `1.0` in a file;
     - a test that `config-version = 1.5` is rejected;
     - a test that whole values still load.
   - If a key is consumed outside `core` (for example in `modules/hadoop`), keep the public types source compatible. If they cannot stay compatible, stop and report.
5. Change nothing else. Do not weaken any test.

## Done criteria

- `sbt -batch core/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- Include in the report:
  - every truncating read you found and how each was converted;
  - the test counts;
  - the files changed.
- `COMMANDS RUN` lists every tool call.
