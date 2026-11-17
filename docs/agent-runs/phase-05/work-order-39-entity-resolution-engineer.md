# Phase 5, work order 39: adjudication overlay in the gold-set evaluation (code only; second re-issue of work order 37 step 1)

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-13 item 2
- **Territory:** `modules/entity-resolution/src/**` only

## Command rules for this work order

These rules are stricter than in the earlier work orders. Two runs in a row ended on a guard false positive caused by `(` in an `rg` pattern.

- **Do not run `rg`, `grep`, or any other search command.** To see a file's contents, use the **Read** tool. Use offset and limit for long files.
- **Listing:** only plain `find <dir> -type f` or `ls <dir>` is allowed, with a single directory and no patterns.
- **No other shell reading tools:** no `head`, `tail`, `cat`, `sed`, or `awk`.
- **Allowed shell commands:**
  - the listing commands above;
  - sbt: `entityResolution/test`, `entityResolution/testOnly`, and `scalafmtCheckAll`, run bare and in the foreground with timeout 600000.
- **Do not chain commands.** No `;`, `&&`, pipes, redirects, `cd`, or glob characters.

## Read first

- `docs/agent-runs/phase-05/work-order-37-entity-resolution-engineer.md`. Your task is its step 1.
- `docs/agent-runs/phase-05/work-order-37-report.md`
- `docs/agent-runs/phase-05/work-order-38-report.md`, especially "Findings carried forward" and "Planned design". Implement that design.
- These source files, with the Read tool:
  - `evaluation/EvaluateGoldMain.scala`
  - `evaluation/GoldSet.scala`
  - `evaluation/Predictions.scala`
  - `evaluation/Evaluation.scala`
  - `evaluation/SamplingDesign.scala`
  - `adjudication/Adjudication.scala`
  - `adjudication/AdjudicationPrompt.scala`
  - `review/ReviewQueue.scala`
  - `policy/MatchPath.scala`
  - `policy/MatchPolicy.scala`
  - core `Records.scala` and `Json.scala`
- These test files:
  - `LeakageGuardSuite.scala`
  - `evaluation/EvaluationSuite.scala`
  - `evaluation/PredictionsSuite.scala`
- Optionally, the adjudication output files under `target/er-adjudication-v4-run1/`, with Read only and bounded limits. Do not modify them.

## Required change

Implement work order 37 step 1, following the work order 38 design.

1. **Overlay and eligibility.**
   - Read `score_band` and `reason_codes` as optional columns in the gold file.
   - Eligibility covers every queue row, labelled or not. A row is eligible when:
     - path is `PROBABILISTIC`,
     - outcome is `UNRESOLVED`,
     - band is `LlmAdjudication`,
     - and the reason codes contain `LLM_BAND_PENDING`.
2. **Mapping from decision to outcome.**

   | Decision | Outcome | Path | Counted as |
   |---|---|---|---|
   | accept | ACCEPTED | LLM_ADJUDICATED | accept |
   | reject | REJECTED | LLM_ADJUDICATED | reject |
   | abstain or invalid response | UNRESOLVED | LLM_ADJUDICATED | abstain |
   | failed, refused, incomplete, or limit hit (no adjudicated path) | unchanged | unchanged | failed |
   | no decision | unchanged | unchanged | no decision |

   Also count decisions that belong to unlabelled rows.
3. **Refusals.** Refuse to run when any of these holds:
   - the summary's scope, model, policy, or prompt does not match the expected values;
   - a single decision's version does not match;
   - the same candidate appears twice;
   - a candidate is not in the queue;
   - a candidate is not eligible.
4. **Output.**
   - Keep the baseline output byte-identical when no overlay flags are given.
   - With the flags, print after the baseline:
     - the with-adjudication metrics;
     - the `LLM_ADJUDICATED` path;
     - per-entity overall totals, weighted and unweighted, with precision and recall reported separately.
5. **Flags:** `--adjudication`, `--adjudication-summary`, `--adjudication-model`, and `--adjudication-scope`. The names may differ; report the exact ones you use.
6. **Tests.** Write a new `AdjudicationOverlaySuite` using synthetic fixtures. Each test must fail without the change. Cover:
   - every mapping row above;
   - every refusal;
   - decisions for unlabelled rows;
   - per-entity totals;
   - baseline output unchanged when no flags are given.
7. **Leakage.** Evaluation may import adjudication. The reverse is not allowed. `LeakageGuardSuite` must pass.

## Other standing instructions

- Never look for, read, or print an API key.
- No `sbt fmt`, no `runMain`, and no full `sbt check`.
- If sbt moves to the background, stop and report `BLOCKED-ON`.
- On any refusal, stop and report `BLOCKED-ON` with the verbatim message. A transient "no verdict" is not a refusal; retry it once, unchanged.
- No API calls. Do not commit.

## Done criteria

- `entityResolution/test` and `scalafmtCheckAll` pass.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full check, then the evaluation run and injection review)`.
- Include the exact `EvaluateGoldMain` command for the run.
- `COMMANDS RUN` lists every tool call.
