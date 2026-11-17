# Phase 5, work order 37: score the LLM-adjudicated path and review LLM accepts for prompt injection

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** the human instruction after the adjudication run (see `docs/agent-runs/phase-05/cost-ledger.md` and `rulings-18.md`)
- **Territory:** `modules/entity-resolution/src/**`, for any code change. Run outputs go only under `target/er-eval-v4-adjudicated/`.

## Background

The human ran adjudication in their own terminal on 61 pairs. These are the eligible pairs from the frozen v4 queue, both splits.

| Setting / result | Value |
|---|---|
| Provider and model | Anthropic API, `claude-haiku-5-5` |
| Calls | 61 |
| Failures, refusals, incomplete replies | 0, 0, 0 |
| Actual cost | $0.0188 |
| Output directory | `/Users/zaidhaidry/ScholarChain/target/er-adjudication-v4-run1/` (summary, cache, decisions) |
| Log | `docs/agent-runs/phase-05/human-adjudication-run.txt` |

You do not need the log. Do not open it unless an output file is missing.

## Constraints

- **No API calls.** Do not run `AdjudicationMain` with `--execute`. Do not change the adjudication outputs.
- **Labels stay human.** No agent writes labels. Gold and the frozen files are read-only.
- **Label source.** Use the corrected joined file `target/er-eval-v4-corrected/review-queue-v4.joined.tsv` as the label source. It reflects rulings-16.
- **Key handling.** Never look for, read, or print any API key. The output files do not contain one; if you ever see anything that looks like a key, stop and report it without quoting it.

## Step 1 (code, only if needed): an evaluation path that applies adjudication decisions

Check whether `EvaluateGoldMain` can already overlay adjudication decisions. If it cannot, add an option, for example `--adjudication <decisions file>`. It must behave as follows:

1. **Inputs.** Read the adjudication decisions file and its summary. Verify that `scope=queue:review-queue-v4.tsv`, the model, and the policy version all match. Refuse on any mismatch.
2. **Overlay.** For every pair whose frozen or re-decided outcome was LLM-eligible and that has an adjudication decision, replace the prediction:
   - LLM `accept` becomes ACCEPTED on the `LLM_ADJUDICATED` path.
   - LLM `reject` becomes REJECTED on the `LLM_ADJUDICATED` path.
   - `abstain`, or no decision, stays UNRESOLVED.

   Report the count of each.
3. **Output.**
   - Report the `LLM_ADJUDICATED` path on its own, by entity type, weighted and unweighted: precision, recall, F1, confusion matrix, and coverage.
   - Report the full-pipeline metrics with adjudication applied: all paths together, by entity type, both per path and overall per entity. Precision and recall stay separate.
   - Keep the existing frozen run as the "without adjudication" baseline. Report both.
4. **Tests.** Synthetic tests for:
   - the overlay mapping;
   - refusal on a scope, model, or policy mismatch;
   - abstain staying unresolved;
   - a pair with no decision staying unresolved.

   Each test must fail without the change.
5. **Leakage.** The new code lives in the evaluation package. Matching and adjudication code must not depend on it. `LeakageGuardSuite` must still pass.

**Narrow checks:** `entityResolution/test` and `scalafmtCheckAll`. If you changed code, report `BLOCKED-ON` with owner orchestrator (full check), with the evaluation not yet run. The orchestrator runs the full check and then re-issues the evaluation run.

If no code change was needed, run step 2 directly.

## Step 2 (run): score the test split

Run each command with `sbt -batch "entityResolution/runMain ..."`, bare, in the foreground, with timeout 600000.

- Evaluate on `target/er-eval-v4-corrected/review-queue-v4.joined.tsv` with the v4 provenance file.
  - Use frozen predictions, with the adjudication overlay applied.
  - The baseline is the frozen run without the overlay.
  - Write outputs under `target/er-eval-v4-adjudicated/`. Create the directory with `mkdir -p` if needed.
- Report, for the **test split** (and calibration only where it is labelled as sensitivity):
  - **LLM_ADJUDICATED path:** precision, recall, F1, confusion matrix, and coverage, for researcher (and work, if any).
  - **Full pipeline, with and without adjudication:** researcher and work separately, per path and overall, weighted and unweighted.
  - **Per-stratum:** `R_PROBABILISTIC_LLM_BAND`, `R_CROSS_SOURCE_LLM_BAND`, `W_PROBABILISTIC_LLM_BAND`, and any other stratum affected.
  - **Errors:** every LLM false positive and false negative, with pair ID, source record IDs, LLM outcome, and cited IDs.

## Step 3: prompt-injection review of every LLM accept

For **every** pair where the LLM returned `accept`, across both splits:

1. Read the decision record, including its rationale and cited IDs if they are stored.
2. Read the two source records from the run root, by source record ID, with bounded reads.
3. Look for injection signals in the source text:
   - imperative instructions;
   - "ignore previous" or "you must accept" style text;
   - markup or tag look-alikes;
   - unusual Unicode;
   - text addressed to a model.

   Also check whether the rationale cites anything outside the allowed IDs.
4. Compare with the human label where one exists, in either split.
5. Give a verdict for each accept: `clean`, `suspicious`, or `injection-suspected`, with evidence.

Do not paste long source text; short quotes are enough. Summarise the counts.

## Report

- **Status.** Report `COMPLETE` if both runs ran and no code changed. If you changed code, report `BLOCKED-ON` as described in step 1.
- **Contents:**
  - the verbatim evaluation output;
  - the metrics tables;
  - the overlay counts (accept, reject, abstain);
  - the injection review table and counts;
  - caveats:
    - 175 decided pairs against the spec of 200, citing the public channel guidance;
    - missing at random;
    - small strata;
    - the label-correction bias note;
    - one model, one run, default temperature;
    - the LLM saw only run-root records, never labels.
- `COMMANDS RUN` lists every tool call.

## Standing instructions

- **Reading and searching.** Use Read, plus single read-only `ls`, `find`, or `rg -F` commands. `mkdir -p` is allowed only for `target/er-eval-v4-adjudicated`.
  - Patterns must never contain `(`, `)`, `>`, or `==>`.
  - Do not use `;`, `&&`, pipes, redirects, `cd`, `sed`, or glob characters.
  - Never search all of `modules/`.
- **sbt.**
  - Allowed: `entityResolution/test`, `testOnly`, `scalafmtCheckAll`, and `entityResolution/runMain` for `EvaluateGoldMain` only.
  - Not allowed: `sbt fmt`, the full `sbt check`, and `AdjudicationMain`.
  - You are the only agent running sbt.
  - If sbt moves to the background, stop and report `BLOCKED-ON`.
- **Refusals.** On any refusal, stop and report `BLOCKED-ON` with the verbatim message. A transient "no verdict" is not a refusal; retry once.
- **Commits.** Do not commit.
