# Phase 5, work order 23: queue v4, the "same work" definition, and the pre-freeze repair bundle

- Owner: `entity-resolution-engineer` (fresh context)
- Issued by: orchestrator, 2026-11-16
- Authority: rulings-10, items 1 to 3
- Territory: `modules/entity-resolution/**` only

## Read first

1. `docs/agent-runs/phase-05/rulings-10.md`, then `rulings-09.md` and `rulings-08.md`.
2. `docs/agent-runs/phase-05/work-order-22-review-report.md`. It lists every finding with file and line references.
3. `docs/agent-runs/phase-05/work-order-21-report.md`, and the current code and gold files:
   - `review/*`
   - `evaluation/*`
   - `adjudication/Adjudication.scala`
   - `policy/MatchPolicy.scala`
   - `LeakageGuardSuite.scala`
   - `gold/review-queue-v3.*`
   - `gold/LABELING-GUIDE.md`

## Required changes

### 1. Queue v4 (rulings-10 item 1)

Add two strata:

- **Cross-source researcher stratum.** Covers AUTHOR_MENTION pairs where at least one side is OpenAlex or Crossref, in every outcome and band that has data. It should include the pairs newly accepted after the work order 21 fix. The slice has about 193 such candidates; select a documented quota of them, for example 20.
- **`SAME_WORK_DISTINCT_POSITIONS` stratum.** Covers pairs whose decision fired that rule.

Keep these unchanged:

- the seed and the sample domain;
- the existing pair IDs: every v3 row stays, unless a stratum boundary forces a move, which you must report;
- the `er-split-v1` rule.

Make each row's stratum assignment unambiguous. Define how a pair that qualifies for several strata is placed. Rows already in v3 keep their current strata unless that is impossible.

Output and records:

- Write `review-queue-v4.tsv` and its provenance, with `supersedes` set to v3 and the lineage `[v1, v2, v3]`. Leave v1 to v3 untouched.
- In the report, give:
  - per-stratum selected/available counts, old against new;
  - the rows added;
  - any row moved;
  - the pair IDs shared with v3;
  - the calibration/test counts;
  - the researcher/work counts.
- Labels stay empty.

### 2. Definition of "same work" (rulings-10 item 2)

The definition is:

- a preprint and its published version are the **same** work;
- a conference paper and its extended journal version are **different** works.

Record this definition in two places:

1. `LABELING-GUIDE.md`, stated neutrally. Do not say how the pipeline is expected to decide.
2. The policy docs: scaladoc in `MatchPolicy` and `FeatureCatalog` where work identity is described.

Do not change matching behavior to fit the definition in this work order. If the current work rules contradict it, list each contradiction under RISKS. Example: a preprint arXiv ID that differs from the published DOI gives DOI_DISAGREEMENT or ARXIV_DISAGREEMENT and therefore REJECT.

### 3. Repair bundle (rulings-10 item 3)

1. **Sampling-weighted evaluation.**
   - Each gold row's weight is available/selected for its stratum, read from the queue provenance.
   - Report weighted precision, recall, F1, the confusion matrix, and coverage, by entity type and by match path.
   - Also report per-stratum unweighted figures.
   - Weighted threshold sensitivity and weighted tuning use calibration rows only.
   - Label unweighted totals clearly as "not population estimates".
   - Add tests with synthetic fixtures where the weighted and unweighted results differ.
2. **Neutral guide wording.**
   - Remove every sentence that states a policy premise or leans toward a predicted answer, for example "Two different ORCIDs are strong evidence of `different`".
   - Replace each with neutral checking instructions.
3. **Labelling copy.**
   - The generator also writes `review-queue-v4.labeling.tsv`. It contains only `pair_id`, the split, the evidence columns (names, coauthors, venues, years, identifiers, affiliations, titles, source dataset and source record IDs for both sides), `label`, and `notes`.
   - It contains **no** columns for provisional outcome, score, score band, match path, rules fired, reason codes, features, or stratum.
   - Row order in the labelling copy must not reveal the stratum. Order it deterministically by `pair_id`.
   - Add a join tool, and a test, that merges the labelled copy back into the full queue by `pair_id`. The tool refuses unknown, missing, or duplicate pair IDs, and any change to an evidence cell.
   - The guide tells the human to label the labelling copy.
4. **Leakage guard.** Add `SplitRule`, `Split`, `Evaluation`, `GoldSet`, and the qualified forms `review.` and `evaluation.` to the forbidden list. Add a planted-reference test for each new form.
5. **Split and prediction by pair ID.**
   - The gold loader recomputes `SplitRule.assign(pair_id)` and refuses any row whose `split` cell disagrees.
   - Add an evaluation path that re-decides each pair by `pair_id` from the run root under a given policy. This lets a later policy be evaluated against frozen labels (rulings-09 item 4).
   - Keep the existing frozen-prediction path as well, clearly named.
   - Add tests for both paths.
6. **LLM eligibility.** `Adjudication.eligible` also requires `LLM_BAND_PENDING`, so a pair that is unresolved because of absent evidence is never eligible. Add a test.
7. **Document empty strata and the backfill.** Record in the provenance and in the guide:
   - each empty stratum and why it is empty;
   - the backfill rule and how many backfill rows were added.

   Correct the "about 50/50 in every stratum" claim: `er-split-v1` is hash-based, not stratified.

## Standing instructions

- **Reading and searching:** use the Read tool, plus single read-only `ls`, `find`, or `rg -F` commands.
  - Patterns must never contain `(`, `)`, `>`, or `==>`.
  - One command per call: no `;`, `&&`, pipes, redirects, or `cd`.
  - Avoid shell glob characters such as `!` or `*` in `rg` arguments; zsh rejects unmatched globs.
- **sbt:** narrow tasks only, run bare, in the foreground, with timeout 600000. Allowed:
  - `entityResolution/test`
  - `entityResolution/testOnly ...`
  - `scalafmtCheckAll`
  - `entityResolution/runMain ...` for the generator

  Not allowed: `sbt fmt`, and the full `sbt check`. If sbt moves to the background, do not poll it; stop and report `BLOCKED-ON` with the task ID.
- **Refusals:** on any refusal, stop and report `BLOCKED-ON` with the verbatim refusal. A transient "classifier gave no verdict" is not a refusal; retry once, unchanged.
- **Labels:** no agent writes gold labels.
- **Read-only and history:** `target/` is read-only. Do not commit.

## Done criteria

- `entityResolution/test` and `scalafmtCheckAll` pass after your last change.
- Queue v4 and the labelling copy are generated and verified with Read:
  - row counts match between the two files;
  - the labelling copy contains none of the forbidden columns;
  - all label cells are empty.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check and final pre-freeze review pending)`.
- `COMMANDS RUN` lists every tool call.
