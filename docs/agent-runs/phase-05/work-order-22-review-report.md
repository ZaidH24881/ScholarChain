# Phase 5, work order 22: combined review report record (orchestrator)

- **Agent:** `code-reviewer`
- **Status:** `COMPLETE`
- **Verdict:** **REQUEST_CHANGES**. Queue v3 is **not fit to freeze yet**.

## What is sound

The v3 TSV and provenance:

- are deterministic by design;
- have 260 rows, 130 calibration and 130 test;
- have every label and notes cell empty;
- have source record IDs on both sides of every row;
- include 25 name-collision rows.

## Major findings

1. **No cross-source pairs in the gold set.**
   - **What:** all 260 queue rows are DBLP–DBLP pairs. Strata are defined by path, outcome, and band only, with no source-pair dimension (`ReviewQueue.scala:17-38`, backfill at `147-156`). About 193 slice candidates have an OpenAlex or Crossref side, including the 35 pairs newly accepted after rulings-09. Not one landed in the queue.
   - **Related gap:** all 15 `R_DETERMINISTIC_REJECT` rows are `DBLP_HOMONYM_DISTINCT`, so `SAME_WORK_DISTINCT_POSITIONS` has no gold row either.
   - **Impact:** once frozen, the gold set can never measure cross-source linkage or the rulings-09 fix.
   - **Fix options:**
     - (a) add a cross-source researcher stratum, and optionally a per-rule stratum, as queue v4, keeping the seed, pair IDs, and `er-split-v1`;
     - (b) the human accepts the gap in writing.
   - **Owner:** `entity-resolution-engineer`, after the human ruling.
2. **Unweighted evaluation over a design with unequal inclusion rates.**
   - **What:** the evaluation weights every row equally (`Evaluation.scala:97-131, 138-152, 160-190`; `GoldSet` never reads `stratum`). Inclusion rates within one evaluation group differ widely: the LLM band is 0.42%, reject is 0.035%, name-collision is 0.19%.
   - **Impact:** precision, recall, F1, coverage, sensitivity, and tuned thresholds are all biased estimates. Recall is the worst affected.
   - **Fix:** weight each row by available/selected for its stratum, or report per stratum and label unweighted figures as non-population. This does not change the queue bytes.
   - **Owner:** `entity-resolution-engineer`.
3. **Ambiguous definition of "same work".**
   - **What:** `LABELING-GUIDE.md:113-115` does not say whether a conference paper and its journal extension, or a preprint and its published version, with different DOIs, count as the same publication. All 17 work disagreement rows are DOI-differing DBLP pairs (example: TSV line 241). The guide also leans toward the predicted outcome.
   - **Fix:** the human defines "same work" and the guide is edited before labelling starts.
   - **Owner:** `entity-resolution-engineer` makes the guide edit; the human gives the definition.

## Minor findings

All minor findings are owned by `entity-resolution-engineer` unless noted.

1. **Guide restates the policy premise.** The guide says "Two different ORCIDs are strong evidence of `different`", which restates the premise under test, and the labelling copy shows the provisional outcome and score columns. Recommendations: use neutral wording, and produce a labelling copy without the provisional, score, path, rules, reason, and feature columns, joined back by `pair_id`.
2. **Leakage guard has gaps** (`LeakageGuardSuite:15-28`). The forbidden list misses `SplitRule`, `Split`, `Evaluation`, and the qualified `review.` and `evaluation.` forms. There is no current violation. A stronger option is a compile-time split into a separate sbt project, which would be `build-engineer` work.
3. **`GoldSet` trusts data it should derive** (`GoldSet.scala:78, 81`).
   - It trusts the `split` cell rather than re-deriving it from `pair_id`.
   - It takes `predicted` from the frozen provisional column, so it cannot evaluate a later policy against frozen labels (rulings-09 item 4).
4. **`WORK_TITLE_YEAR_AUTHORS_EQUAL` lacks guards** (`MatchPolicy.scala:174-178`, agent risk 3). It has no source, venue, or generic-title guard, and it also fires within a single source. It fires 0 times today and has 0 gold rows. A ruling is needed before scale-up.
5. **LLM eligibility gap** (`Adjudication.scala:50-52` against `MatchPolicy.scala:236-242`). An unresolved pair caused by absent evidence, with a score in [0.65, 0.93), is LLM-eligible. Fix: require `LLM_BAND_PENDING`. This is unreachable on the slice.
6. **Namespace counting in exact-ID matching** (`ExactIdentifiers.scala:17-19, 203`; `ResearcherFeatures.scala:200`; agent risk 2). `sc:r:` is admissible and counted. `s2:` is unreachable through core validation. This is latent: fix the docstring, or restrict to `orcid` and `openalex` in `rft-v3`.
7. **Split and stratum documentation is inaccurate.** The claim "about 50/50 in every stratum" is overstated, because `er-split-v1` is hash-based, not stratified. That split was kept by human ruling. Empty strata and the backfill rule are not documented in the provenance or the guide.

## Verdicts on the agent's risks

1. **Raw ORCID and OpenAlex comparison: refuted for pipeline data.**
   - Every normalizer writes canonical forms, and core validation rejects non-normalized ORCIDs.
   - On the slice, all 20,410 exported mentions are canonical and none carries two ORCIDs.
   - No action is needed before the freeze.
2. **`s2:` exact-ID accept: unreachable.** A latent docstring issue remains (minor 6).
3. **Generic-title work accept: real but latent, and broader than reported** (minor 4).

## Confirmed correct

- **MatchPolicy rule order.** Different ORCIDs are never accepted, adjudicated, or merged.
- **`SAME_WORK_DISTINCT_POSITIONS` fix.** The OpenAlex–Crossref test is real.
- **Adjudication.** The schema is strict and the cache key is complete. Abstain is used on invalid output. The stub exists. Bedrock is pure code only.
- **Thresholds.** They come only from `scoreBand`, and `er-v2` is used end to end.
- **Determinism.** The determinism mechanisms are in place.
- **Hadoop isolation.** Hadoop main does not import the ER policy, review, evaluation, or adjudication packages.

## Reviewer risks

- **OpenAlex author-ID disagreement treated as REJECT.** OpenAlex splits people, so this rule matters at scale.
- **Weights are not tuned.** `tune` adjusts thresholds only.
- **Hash not checked.** No one has independently checked that the v3 sha256 matches `queueSha256`.
