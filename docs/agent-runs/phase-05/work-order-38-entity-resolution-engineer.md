# Phase 5, work order 38: adjudication overlay in the gold-set evaluation (code only; re-issue of work order 37 step 1)

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-13 item 2 (re-issue after a banned-character refusal); the human's instruction to score the LLM-adjudicated path
- **Territory:** `modules/entity-resolution/src/**` only

## Read first

- `docs/agent-runs/phase-05/work-order-37-entity-resolution-engineer.md`. Step 1 is your task. Steps 2 and 3 come later, in work order 39.
- `docs/agent-runs/phase-05/work-order-37-report.md`. It holds the previous agent's findings and planned design. Build on them.
- `evaluation/*`, `adjudication/Adjudication.scala` (`eligible`, `Reasons`), `LeakageGuardSuite`, and `PredictionsSuite`.

## Search ban (restated)

Search patterns must **never** contain `(`, `)`, `>`, or `==>`.

- Search for bare identifiers, for example `LabeledPair`, never `LabeledPair(`.
- Scope every search to one directory under `modules/entity-resolution/src`, or to a single file.
- To see a definition, use the Read tool on the file.

## Required change

Implement work order 37 step 1, following the design in `work-order-37-report.md`. Key requirements:

1. **Overlay.** Overlay the adjudication decisions on the predictions.
   - Decisions are matched by candidate ID, via `provenance.sourceRecordId`.
   - Only pairs that are LLM-eligible in the frozen queue columns get the overlay: `PROBABILISTIC`, `UNRESOLVED`, `LlmAdjudication`, and `LLM_BAND_PENDING`.
   - Outcome mapping: accept becomes `ACCEPTED` on the `LLM_ADJUDICATED` path; reject becomes `REJECTED` on `LLM_ADJUDICATED`; abstain becomes `UNRESOLVED` on `LLM_ADJUDICATED`.
   - A pair with no decision, or a failed decision, keeps its `UNRESOLVED` prediction unchanged.
   - Report the count of each outcome.
2. **Refusals.** Check the summary before overlaying. Refuse on any of:
   - a scope mismatch, a model mismatch, a policy-version mismatch, or a prompt-version mismatch. The expected scope and model are passed as arguments.
   - a duplicate decision for one candidate;
   - a decision whose pair is not eligible.
3. **Output.**
   - Print the with-adjudication metrics beside the frozen baseline.
   - Print an `LLM_ADJUDICATED` path entry.
   - Print overall per-entity totals, weighted and unweighted, with precision and recall reported separately.
   - Keep every existing line unchanged, so the baseline output stays byte-identical when no overlay flags are given.
4. **Flags.** Add flags for the decisions file, the summary file, the expected model, and the expected scope.
5. **Tests.** Use synthetic fixtures only. Each test must fail without the change. Cover:
   - the outcome mapping;
   - every refusal;
   - abstain staying unresolved;
   - no decision staying unresolved;
   - per-entity totals;
   - baseline output unchanged without the flags.
6. **Leakage boundary.** Evaluation code may import adjudication, but adjudication and matching code must not import evaluation. `LeakageGuardSuite` must pass.

## Standing instructions

- **Reading and searching:** Read, plus single read-only `ls`, `find`, or `rg -F` commands.
  - Do not use `;`, `&&`, pipes, redirects, `cd`, `sed`, or glob characters.
  - Never search all of `modules/`.
  - You may read `target/er-adjudication-v4-run1/` files in bounded ranges, to match their format. Do not modify them.
- **Never** look for, read, or print an API key.
- **sbt:** run only `entityResolution/test`, `testOnly`, and `scalafmtCheckAll`. Run them bare, in the foreground, with timeout 600000.
  - No `sbt fmt`, no `runMain`, no full `sbt check`.
  - If sbt moves to the background, stop and report `BLOCKED-ON`.
- **Refusals:** on any refusal, stop and report `BLOCKED-ON` with the verbatim message. A transient "no verdict" is not a refusal; retry it once, unchanged.
- **No API calls. Do not commit.**

## Done criteria

- `entityResolution/test` and `scalafmtCheckAll` pass.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full check, then work order 39 run)`.
- Include the exact `EvaluateGoldMain` command for the run.
- `COMMANDS RUN` lists every tool call.
