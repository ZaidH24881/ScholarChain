
The er-v3 evaluation is done. With adjudication v2, er-v3 reaches precision
  1.000 and recall 0.490 (weighted) on the test split. As you ruled, I've now
  started the factory-engineer batch (work order 48).

  Headline: er-v3 + adjudication v2, test split, researcher pairs
  
  ┌────────────┬───────────┬────────┬────────┬──────────┬────────────┐
  │            │ Precision │ Recall │   F1   │ Coverage │ Unresolved │
  ├────────────┼───────────┼────────┼────────┼──────────┼────────────┤
  │ Weighted   │ 1.0000    │ 0.4902 │ 0.6579 │ 0.8232   │ 0.1768     │
  ├────────────┼───────────┼────────┼────────┼──────────┼────────────┤
  │ Unweighted │ 1.0000    │ 0.5686 │ 0.7250 │ 0.7176   │ 0.2824     │
  └────────────┴───────────┴────────┴────────┴──────────┴────────────┘

  - Unweighted counts: 29 true positives, 0 false positives, 30 true negatives, 2
    false negatives, and 24 unresolved. The two errors are the same as before: the
    Wong ORCID disagreement and Pu Chen vs Pengju Chen.
  - LLM path: 15 rows, with 7 accepts (all correct) and 8 abstains.
  - What adjudication adds under er-v3: +0.176 weighted recall and +0.071
    coverage, with no new errors.
  - Work-pair matching: still effectively unevaluated, because most decided work
    pairs in the test split are labeled unsure.

  Leakage comparison (test split, all paths, weighted precision / recall):

  ┌─────────────────────────────────┬────────────────────┬────────────────────┐
  │                                 │      Without       │ With adjudication  │
  │                                 │    adjudication    │         v2         │
  ├─────────────────────────────────┼────────────────────┼────────────────────┤
  │ er-v2 (uses the DBLP homonym    │ 1.000 / 0.430      │ 1.000 / 0.605      │
  │ number)                         │                    │                    │
  ├─────────────────────────────────┼────────────────────┼────────────────────┤
  │ er-v3 (homonym-free)            │ 1.000 / 0.315      │ 1.000 / 0.490      │
  └─────────────────────────────────┴────────────────────┴────────────────────┘

  Removing the homonym rules costs 0.115 weighted recall (0.098 unweighted) and no
  precision. All 7 test pairs that er-v2 accepted deterministically now go
  through scoring instead: 2 are still accepted and 5 become unresolved. This
  carries your caveat: the labels partly relied on DBLP disambiguation, so neither
  policy's numbers are fully independent of it.

  How the v2 decisions were reused:
  - All 61 were reused, with 0 evidence mismatches and 0 key mismatches. Only the
    policyVersion label in the request differed, which is the interpretation I
    described before.
  - Correction: the "3 newly eligible pairs" from your ruling are the test-split
    part. Across the whole queue, 14 pairs are newly eligible under er-v3 and have
    no v2 decision (10 labeled, 4 unlabeled). All 14 stay unresolved and no API
    call was made. Only the 3 in the test split affect the headline.

  Calibration sensitivity (analysis only): the suggested accept threshold is still
  0.60. The configured 0.93 is more conservative and hasn't changed.

  Work order 48 (factory-engineer, running). This is a constitutional change. It
  prepares diffs and runs the validator, then stops for your ratification and a
  fresh session:
  1. Stop-hook concurrency: the stop hook will never start sbt while another sbt
     is running. It refuses the stop with a clear message instead, and gets hook
     tests.
  2. Tool lists: find out why Grep and Glob were missing for some agents and match
     the role files to what's actually available. If the cause is outside the
     repo, it gets documented.
  3. sbt check description: describe it accurately in CLAUDE.md and
     docs/agents.md, including verifyJdkGuard, and record the one-sbt practice.
  Hook changes take effect live in this session, so the agent was told never to
  leave the guard in a broken state.

  After that: work order 49, a final code-reviewer pass over er-v3 and the batch.
  Then I stop for your ratification.

  The records are docs/agent-runs/phase-05/work-order-47-report.md and
  work-order-48-factory-engineer.md. Nothing has been committed.

  STATUS: BLOCKED-ON (work order 48 is running; then the work order 49 review and
  your ratification)

