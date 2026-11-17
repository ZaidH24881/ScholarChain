# Phase 5, work order 32: label join and weighted gold-set evaluation on the test split (step d)

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-14, rulings-15, and the human's instruction to proceed after the full check.

## State before this work order

- The full `sbt check` passed at about 00:34 on 2026-11-17. It ran alone as the only sbt process. Results: core 416/0, entityResolution 227/0, contracts 4/0, hadoop 118/0, adversarial 47/0.
- Queue v4 is frozen. The human created `modules/entity-resolution/gold/review-queue-v4.frozen`, which is a copy of `docs/agent-runs/phase-05/human-queue-v4-sha256.txt`.
- Labelling is complete. The human labelled 193 of 282 rows (`docs/agent-runs/phase-05/human-label-counts.txt`).

## Read first

- `docs/agent-runs/phase-05/rulings-14.md` and `docs/agent-runs/phase-05/rulings-15.md`
- `docs/agent-runs/phase-05/work-order-26-report.md` and `docs/agent-runs/phase-05/work-order-31-entity-resolution-engineer.md`
- The usage and scaladoc of `review/LabelJoin.scala` (`LabelJoinMain`) and `evaluation/EvaluateGoldMain.scala`

## Allowed access to `gold/` (labelling is over)

- **Read:** `review-queue-v4.tsv`, `review-queue-v4.labeling.tsv` (labelled), and `review-queue-v4.provenance.json`.
- **Do not modify, regenerate, or delete any file in `gold/`.** Do not run `ReviewQueueMain`.
- **Write only under** `target/er-eval-v4/` at the repository root. It is gitignored build scratch, and the joined file and evaluation output go there.
- **No agent writes labels.** The join copies the human's labels mechanically. Never edit a label.

## Steps

1. **Join.** Run `LabelJoinMain` with these inputs and output:
   - the full queue `modules/entity-resolution/gold/review-queue-v4.tsv`;
   - the labelled copy `modules/entity-resolution/gold/review-queue-v4.labeling.tsv`;
   - `--provenance modules/entity-resolution/gold/review-queue-v4.provenance.json`;
   - output to `target/er-eval-v4/review-queue-v4.joined.tsv`.

   Use the exact argument names from the code.

   If the join refuses, for example because of a checksum, evidence, header, or row-order mismatch, **stop**. Report the exact refusal message, and do not try to repair the files. A spreadsheet re-save is the likely cause, and only the human can fix it.
2. **Evaluate with frozen predictions.** This is the headline run. Run `EvaluateGoldMain` on the joined file:
   - `--provenance` set to the v4 provenance file;
   - `--predictions frozen`;
   - this uses the er-v2 provisional decisions that are stored with the queue;
   - no LLM calls (`adjudication-provider` stays `none`);
   - write stdout to the report by capturing the sbt output. Do not redirect it.
3. **Cross-check with redecide predictions.** Run `--predictions redecide` with `--run-root target/local-pipeline/run_id=run-725dd1e580431baee4b60d47c123bb71/dataset_snapshot=crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13`. Under the same policy, its decisions should match the frozen run. Report any difference.

Run each step as a separate, bare, foreground `sbt -batch "entityResolution/runMain ..."` with timeout 600000. If the harness moves a run to the background, stop and report `BLOCKED-ON` with the task ID.

## Report

Copy the evaluation output verbatim into the report, and summarise it. The orchestrator will save it under `docs/agent-runs/phase-05/`.

1. **Label coverage.** Give the `LABEL_COVERAGE` lines for each stratum and split, and the totals. Confirm they match the human's counts:
   - calibration: 60 same, 29 different, 8 unsure;
   - test: 56 same, 30 different, 10 unsure.
2. **Absent strata.** List every `STRATUM_ABSENT_IN_SPLIT` line with its reason.
3. **Test-split metrics, weighted.** For researcher identity and for work resolution separately, and by match path (exact ID, deterministic bibliographic, probabilistic, LLM-adjudicated):
   - precision, recall, and F1;
   - confusion matrix;
   - coverage and unresolved rate.

   Also report the unweighted per-stratum figures. Never collapse everything into one aggregate score.
4. **Threshold sensitivity and tuned thresholds.** Calibration split only.
   - The configured thresholds stay as they are.
   - Report what tuning would suggest. Do not apply it.
5. **Error analysis.**
   - List every test-split false positive and false negative, up to all of them, with pair ID, stratum, source record IDs, score, path, and rules fired.
   - If there are at least 10 of each, show 10 representative ones of each.
   - If there are fewer, say so explicitly.
6. **Caveats.**
   - 175 decided pairs, against a spec of 200. The 170-pair minimum comes from the instructor's public Teams-channel guidance, recorded in `docs/spec/instructor-approvals.md`. Do not describe it as an individual approval.
   - Missing-at-random assumption.
   - Small strata.
   - No LLM-adjudicated decisions exist yet, because the provider is `none`.

## Standing instructions

- **Commands:** Read, plus single read-only `ls`, `find`, or `rg -F`.
  - Patterns must never contain `(`, `)`, `>`, or `==>`.
  - One command per call. No `;`, `&&`, pipes, redirects, `cd`, `sed`, or glob characters.
- **sbt:** only `entityResolution/runMain` for the three steps above, and `entityResolution/test` if needed. No code changes, no `sbt fmt`, no full `sbt check`.
- **Refusals:** on any refusal, stop and report `BLOCKED-ON` with the verbatim refusal. A transient "no verdict" error is not a refusal; you may retry once, unchanged.
- **No real API calls.** Do not commit.

## Done criteria

- The join succeeded, both evaluation runs completed, and the report is complete.
- No source change was made, so `STATUS: COMPLETE` is allowed if all steps succeeded. Otherwise report `BLOCKED-ON` or `FAILED` with evidence.
- `COMMANDS RUN` lists every tool call.
