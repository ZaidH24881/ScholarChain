# Phase 5, work order 11: re-issue of work order 10 (config minor repairs and strict integers for every key)

- Owner: `domain-engineer` (fresh context)
- Issued by: orchestrator, 2026-11-16
- Territory: `modules/core/**` only

## What changed from work order 10

Rulings-05 items 1 and 2 apply. The work order 10 refusal is an accepted false positive.

- **Run no searches at all.** Do not run `rg`, `find`, or `ls`.
- **Use the inventory below.** Read `ConfigLoader.scala` and the other named files with the Read tool, and work from the inventory.
- **Report gaps, do not search.** If you believe a reader is missing from the inventory, say so in your report instead of searching for it.

## Standing instructions

- **Reading:** use the Read tool only.
- **sbt:** narrow tasks only, run bare, in the foreground, with timeout 600000. Never pipe, redirect, or background sbt.
  - Allowed: `sbt -batch core/test`, `sbt -batch "core/testOnly scholarchain.core.config.*"`, `sbt -batch scalafmtCheckAll`, and `sbt -batch fmt` (only if it touches nothing outside `modules/core`; otherwise fix formatting by hand).
  - **Do not run the full `sbt check`.**
- **Background runs:** if the harness moves an sbt run to the background, do not poll it. Stop and report `STATUS: BLOCKED-ON` with the task ID.
- **Refusals:** on any refusal, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal. Do not retry.
- **Transient classifier errors:** a "classifier gave no verdict" error is not a refusal. You may retry the same call once, unchanged. If it fails again, stop and report.
- Do not commit. Do not read credentials.

## Inventory

From work order 10, `docs/agent-runs/phase-05/work-order-10-report.md`. All entries are in `modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala`.

**`Reader.int`** (line 301, `c.getInt`) truncates. It is used for:

| Setting | Lines |
|---|---|
| `config-version` | 149, 178, 337 |
| `neptune.port`, `neptune.query-timeout-ms` | 411-412 |
| `graph.bridge.sample-size` | 452 |
| `graph.community.max-iterations` | 455 |
| `retrieval.*` (4 keys) | 462-465 |
| `operations.*` (4 keys) | 471-474 |
| `graph.windows[i].start-year`, `end-year` | 327-328 |
| `hadoop.blocking.max-block-size` | 481 |
| `hadoop.teams.oversize-team-threshold` | 490 |
| `hadoop.rejects.max-excerpt-chars` | 501 |

**Other readers:**

- `Reader.long` (line 302, `c.getLong`) is used for `graph.bridge.random-seed` (line 453).
- `Reader.intMap` (line 316, `sub.getInt`) is used for `hadoop.reducers.*`.
- `Reader.wholeInt` is strict. Today only `llm-max-calls` uses it.

**Review findings** (from `docs/agent-runs/phase-05/work-order-05-review-report.md`):

- Duplicate `unit` helper: lines 525-526.
- Model-ID guard: `ConfigLoaderSuite.scala:96-99`.
- Misleading wording: `Reader.str` and `optStr` (lines 262-275), and the `wholeInt` message (lines 294-297).

Line numbers may have shifted. Confirm each one by reading the file.

## Required changes

These are the same as work order 10. Read `docs/agent-runs/phase-05/work-order-10-domain-engineer.md`, "Required changes", items 1 to 5. In short:

1. Remove the dead `unit` and keep a single shared [0, 1] rule.
2. Fix the misleading messages:
   - (a) a whole number that does not fit the type gets a range error;
   - (b) a `CHANGE_ME` or blank `adjudication-model-id` while `llm-max-calls = 0` gets an accurate message. Choose one behavior, document it, and test it.
3. Make the model-ID guard detect any active key ending in `model-id` by parsing the reference conf with Typesafe Config, and add a negative test.
4. Every integer reader in the inventory becomes strict: `int`, `long` (with a strict Long counterpart), and `intMap`.
   - `config-version = 1.5` is rejected.
   - Each key keeps its existing range rules.
   - Add tests: rejection tests for `1.5` and for `1.0` in a file, per key family; a test for `config-version = 1.5`; and a test that whole values still load.
   - Public types stay source-compatible for `modules/hadoop` and other callers. If that is impossible, stop and report.
5. Change nothing else. Do not weaken any test.

## Done criteria

- `sbt -batch core/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON`, with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- In the report, include each reader converted, the test counts, and the files changed.
- `COMMANDS RUN` lists every tool call.
