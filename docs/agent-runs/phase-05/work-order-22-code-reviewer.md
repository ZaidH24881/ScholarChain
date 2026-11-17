# Phase 5, work order 22: combined review of the entity-resolution subsystem and the final review queue (v3)

- **Owner:** `code-reviewer` (read-only; no writes, no Bash)
- **Issued by:** orchestrator, 2026-11-16
- **Authority:** rulings-08 item 5, rulings-09 items 3 and 4. If this review returns APPROVE, the queue is frozen and the human labels it.

## Scope

All of `modules/entity-resolution/**` that is new or changed in work orders 17, 18, and 21:

- `src/main/scala/scholarchain/entityresolution/`
  - `Normalization.scala`
  - `policy/*`
  - `adjudication/*`
  - `review/*`
  - `evaluation/*`
- `src/main/resources/scholarchain/entityresolution/adjudication/*` (prompt and schema)
- `src/test/scala/scholarchain/entityresolution/`
  - `NormalizationSuite`
  - `LeakageGuardSuite`
  - `policy/*` (including `OrcidDisagreementSuite` and `SameWorkPositionsSuite`)
  - `adjudication/*`
  - `evaluation/*`
  - `review/*`
- `gold/`
  - `review-queue-v3.tsv` and `review-queue-v3.provenance.json`: these are the files to be frozen.
  - `LABELING-GUIDE.md`.
  - v1 and v2, for lineage only.

Also in scope: work order 20's core change, which sets `entity-resolution.policy-version` to `er-v2`. It touches `scholarchain-reference.conf`, `scholarchain-no-hadoop.conf`, and `EntityResolutionConfigSuite:239`.

## Context

All files below are under `docs/agent-runs/phase-05/`.

Work orders:

- `work-order-01-entity-resolution-engineer.md` (the original requirements)
- `work-order-17-entity-resolution-engineer.md`
- `work-order-18-entity-resolution-engineer.md`
- `work-order-20-domain-engineer.md`
- `work-order-21-entity-resolution-engineer.md`

Reports:

- `work-order-17-report.md`
- `work-order-18-report.md`
- `work-order-20-report.md`
- `work-order-21-report.md`

Rulings:

- `rulings-01.md`
- `rulings-05.md` through `rulings-09.md`

Data:

- `work-order-16-report-and-slice-run.md` (the input run)

The input run root is `target/local-pipeline/run_id=run-725dd1e580431baee4b60d47c123bb71/...`. It is read-only. You may read bounded ranges of it.

## Test evidence (orchestrator-run, pasted per known limitation 9)

```
sbt -batch check (orchestrator, sole sbt, after work order 21's last edit):
  core 391/0, entityResolution 176/0, hadoop 118/0, contractTests 4/0, adversarialTests 47/0
  markTestRun: updated .claude/.last-test-run
```

Agent-reported (work order 21): `entityResolution/test` passed 176/176 at 04:10:05, and `scalafmtCheckAll` succeeded at 04:09:56.

The queue generator was run once by the agent on the real slice. Determinism on real data rests on `ReviewQueueSuite`'s twice-generate test, which uses a synthetic root.

## Review focus (human-required: leakage, determinism, conflict rule, stratification)

1. **Leakage.**
   - Matching, feature, and scoring code never reads gold or queue files, and never depends on the evaluation package.
   - The `LeakageGuardSuite` would catch a violation, so it is not vacuous.
   - Thresholds can be tuned only on the calibration split, and metrics come only from the test split.
   - Nothing in the queue or guide nudges labels: check whether the provisional decision columns could bias the labeller, and whether the guide handles that.
2. **Determinism.**
   - The sampling seed, sample keys, pair IDs, `er-split-v1`, and the TSV and provenance bytes are all deterministic.
   - The constant `ProvisionalDecidedAt` is used.
   - No wall-clock time, randomness, or hash-map iteration order affects the output.
   - The `decisionRunId` derivation is deterministic.
   - The split is roughly 50/50 and stratified (v3: 130/130).
3. **Conflict and reject rules** (rulings-08 item 3, rulings-09 item 1).
   - Different validated ORCIDs result in REJECT with `ORCID_DISAGREEMENT`. Such a pair is never accepted, adjudicated, or merged.
   - CONFLICT is used only for authoritative contradictions about the same entity.
   - Exact-ID conflicts never merge.
   - Verify the full rule order in `MatchPolicy`.
   - `SAME_WORK_DISTINCT_POSITIONS` fires only for the same dataset and different known positions. Absent evidence means it does not fire.
   - The OpenAlex–Crossref same-person test is real.
   - **Investigate the agent's risks 1 to 3 and give a concrete verdict on each** (`work-order-21-report.md`, "Risks raised by the agent"):
     - (1) Do the Hadoop normalizers ever write ORCIDs or OpenAlex IDs in more than one spelling, so that the raw-string comparison can falsely reject? Check the Hadoop normalizers and the slice's exported identifier links with bounded reads.
     - (2) Can a non-allowlisted namespace (for example `s2:`) produce an exact-ID accept through `id.shared_researcher_id_count`?
     - (3) How risky is `WORK_TITLE_YEAR_AUTHORS_EQUAL` for generic titles?
4. **Stratification.**
   - Strata cover all paths and bands that have data, and empty strata are documented.
   - The backfill is deterministic and documented.
   - At least 250 rows.
   - Name-collision cases are included.
   - Every row carries the evidence a human needs, plus traceable source record IDs for both sides.
   - Label and notes cells are empty.
   - The labelling guide is clear and does not lead the labeller.
5. **Other work order 01 requirements.**
   - Exact-ID rules: Semantic Scholar is excluded.
   - Normalization.
   - The feature catalogue: definitions, ranges, missing-value handling.
   - Versioned policy (`er-v2` end to end).
   - Thresholds come from configuration, through `scoreBand`.
   - LLM adjudication:
     - it is bounded to the band;
     - the schema is strict;
     - an invalid response is treated as abstain;
     - it never alters source records or creates identifiers;
     - the cache key is input/prompt/model/policy;
     - there is a deterministic stub;
     - Bedrock is reached only through pure request and response code, with no credentials and no network.
   - The evaluation harness reports precision, recall, F1, the confusion matrix, and coverage, both by entity type and by match path. It also covers sensitivity and error analysis.
6. **Provenance, ownership, and invariants.**
   - Every decision carries provenance and the policy version.
   - Only `modules/entity-resolution/**` is touched, plus work order 20's core files.
   - No secrets, no hardcoded thresholds or model IDs, no network.
   - `target/` is not written.

Return `APPROVE` or `REQUEST_CHANGES` with verified findings. Give each finding a severity, a file:line reference, the triggering input, and the owning agent. State explicitly whether queue v3 is fit to freeze. Use your role's report contract.
