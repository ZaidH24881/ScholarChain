Queue v4 is ready to freeze: the final review approved it, and none of its
  findings would force you to relabel. I've stopped here so you can freeze and
  label it.

  What the review checked:
  - Labeling copy: no score, outcome, path, rule, feature or stratum columns. Rows
    are sorted by pair_id, every row has both source record IDs, and every label
    cell is empty. The extra entity_type and position columns count as evidence,
    not hints.
  - LabelJoin: refuses unknown, missing or duplicate IDs, edited evidence
    (including split) and invalid labels. Spreadsheet damage makes it refuse the
    file rather than produce a wrong join. It found no way for a label to land on
    the wrong pair.
  - Pair IDs and splits: derived only from the pair, and identical across v1–v4.
    No pair was moved or dropped.
  - Guide: your "same work" definition is stated correctly, the wording is
    neutral, and the labels are clear.
  - Weights: available/selected, cross-checked against the decision totals.

  Main carry-over (major, but labels aren't affected). The weighted metrics apply
  each stratum's weight, computed over both splits, to the test rows and the
  calibration rows separately. They should use available ÷ selected-in-that-split.
  Some strata end up wrong by up to about 1.9×. For example, the LLM band uses
  239.7 where it should use 569.4. Strata with no test rows also drop out
  silently. This has to be fixed before any evaluation numbers are reported.

  Minor carry-overs:
  - Checksums at join time: LabelJoin doesn't check the queue checksums, and the
    generator could still overwrite the v4 files after the freeze. Your shasum at
    freeze time covers this until it's fixed.
  - Pair-ID test: the pair-ID test asserts x == x, so it can't fail.
  - Thin cross-source coverage: all 12 cross-source rows come from just 2 works,
    and the 20 DBLP–OpenAlex exact-ID rejects weren't sampled.
  - Rules that contradict your "same work" definition: these only change
    predictions, and those can be re-decided against your labels later.
  - Earlier ones: the namespace-counting issue and a stronger, compile-time
    leakage boundary.

  To freeze:
  1. Run shasum -a 256 on:
     - modules/entity-resolution/gold/review-queue-v4.tsv (expected
       e73d670a111bfd05b7d63f948bc773e69e119e89c2e15a1481f0c9b4f36a7813)
     - modules/entity-resolution/gold/review-queue-v4.labeling.tsv (expected
       fa96ea7ec4508d6fcab463a411455c6e7478c43eeb239d6bae503501972ce53c)
     - modules/entity-resolution/gold/review-queue-v4.provenance.json
  2. Label only review-queue-v4.labeling.tsv, following LABELING-GUIDE.md.
  
  Optional before you label. The guide only defines the two cases you ruled on. A
  few work rows fall outside them:
  - same-title panel statements by different authors (labeling line 253);
  - same-title papers with different author lists (line 208);
  - a late-breaking short paper versus its later full paper.
  
  unsure plus a note handles these. If you'd like a one-line ruling added to the
  guide first, tell me before you start labeling.

  After you label:
  1. entity-resolution-engineer fixes the per-split weighting, adds the checksum
     check in LabelJoin, a refusal to regenerate a frozen queue, and fixed
     expected pair IDs in the test.
  2. I run the full check.
  3. You join your labels and run the gold-set evaluation on the test split.
  4. The phase-close factory-engineer batch.
  
  The record is docs/agent-runs/phase-05/work-order-24-review-report.md. No agents
  or sbt are running, and nothing has been committed.

  STATUS: BLOCKED-ON (owner: human; freeze queue v4 and label it)
