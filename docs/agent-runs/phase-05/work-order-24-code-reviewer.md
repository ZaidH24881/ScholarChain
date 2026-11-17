# Phase 5, work order 24: final pre-freeze review of queue v4 and the repair bundle

- Owner: `code-reviewer` (fresh context; read-only, no writes, no Bash)
- Issued by: orchestrator, 2026-11-16
- Authority: rulings-10 item 6

## This is the last review before the freeze

Only a **major finding that would force relabelling** blocks the freeze. Classify each finding as one of:

- **FREEZE-BLOCKING:** labels collected on v4 would have to be redone.
- **CARRY-OVER:** everything else.

Return `APPROVE` if there are no freeze-blocking findings.

## Scope

**Queue files, the subject of the freeze:**

- `modules/entity-resolution/gold/review-queue-v4.tsv`
- `modules/entity-resolution/gold/review-queue-v4.labeling.tsv`
- `modules/entity-resolution/gold/review-queue-v4.provenance.json`
- `modules/entity-resolution/gold/LABELING-GUIDE.md`

**Code changed in work order 23:**

- `review/ReviewQueue.scala`, `ReviewQueueMain.scala`, `LabelJoin.scala`, and `SplitRule.scala`
- `evaluation/Evaluation.scala`, `GoldSet.scala`, `SamplingDesign.scala`, `Predictions.scala`, and `EvaluateGoldMain.scala`
- `adjudication/Adjudication.scala`
- `policy/MatchPolicy.scala` and `FeatureCatalog.scala` (scaladoc only)
- Tests:
  - `LeakageGuardSuite`
  - `review/ReviewQueueSuite`, `LabelJoinSuite`, and `RunRootFixture`
  - `evaluation/EvaluationSuite` and `PredictionsSuite`
  - `adjudication/AdjudicationSuite`

All paths are under `modules/entity-resolution/src/{main,test}/scala/scholarchain/entityresolution/`.

**Context**, under `docs/agent-runs/phase-05/`:

- `rulings-08.md`, `rulings-09.md`, and `rulings-10.md`
- `work-order-22-review-report.md`: the previous findings, which should now be resolved
- `work-order-23-entity-resolution-engineer.md`
- `work-order-23-report.md`
- `work-order-21-report.md`

The input run is `target/local-pipeline/run_id=run-725dd1e580431baee4b60d47c123bb71/...`. It is read-only; read it in bounded ranges.

## Test evidence (orchestrator-run)

```
sbt -batch check (orchestrator, sole sbt, after work order 23's last edit):
  core 391/0, entityResolution 193/0, contractTests 4/0, adversarialTests 47/0, hadoop 118/0
  markTestRun: updated .claude/.last-test-run
```

- **Agent-reported runs:**
  - `entityResolution/test` passed, 193/193 at 22:28:42.
  - `scalafmtCheckAll` succeeded at 22:28:03.
  - Two generator runs produced identical bytes.
- **Agent-reported checksums:**
  - queue: `sha256:e73d670a111bfd05b7d63f948bc773e69e119e89c2e15a1481f0c9b4f36a7813`
  - labelling copy: `sha256:fa96ea7ec4508d6fcab463a411455c6e7478c43eeb239d6bae503501972ce53c`
- **Freeze checksums:** the human runs `shasum` at freeze time.

## Review focus: what would force relabelling

1. **Labelling copy, which is what the human labels.**
   - It must not contain anything that reveals the provisional decision, score, band, path, rules, reasons, features, or stratum. Row order is by `pair_id`.
   - Every row must carry the evidence the human needs, and the source record IDs for both sides.
   - Decide whether the three extra columns (`entity_type`, `a_position`, `b_position`) are acceptable evidence or a hint.
   - Every label and notes cell must be empty.
   - The labelling copy and the queue must have the same pair IDs, and the same evidence cells for each pair.
2. **`LabelJoin`.** Labels on the copy must join back losslessly and safely. If the join could silently mis-assign labels, that is freeze-blocking.
3. **Pair IDs and split.** Pair IDs and `er-split-v1` assignments must be stable and derived only from the pair. If any later change could reassign a split or pair ID, labels would be orphaned.
4. **Labelling guide.**
   - The "same work" definition is stated correctly: a preprint and its published version are the SAME work; a conference paper and its extended journal version are DIFFERENT works.
   - The wording must be neutral: no sentence leans toward a predicted answer or states a policy premise.
   - The label vocabulary (`same`, `different`, `unsure`) must be unambiguous.
   - Ambiguity or bias in the guide is freeze-blocking, because labels would follow it.
5. **Strata and weights.**
   - Every row has exactly one stratum.
   - Weights computable from provenance must match the rows.
   - New strata are recorded with their available counts.
   - If an error here can be fixed later in evaluation code without relabelling, it is a carry-over.
6. **Previous review findings.** Confirm that each finding in `work-order-22-review-report.md` is resolved or recorded as a carry-over.
7. **The agent's "same work" contradiction list.** These are matching-rule issues (`work-order-23-report.md`, open item 2). Confirm they affect only predictions, which can be re-decided against frozen labels, and not the labels themselves. If so, they are carry-overs.

Return `APPROVE` or `REQUEST_CHANGES`. Tag every finding FREEZE-BLOCKING or CARRY-OVER, and give its severity, file:line, triggering input, and owning agent. State explicitly whether queue v4 is fit to freeze. Use your role's report contract.
