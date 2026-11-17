Queue v3 isn't ready to freeze. code-reviewer returned REQUEST_CHANGES on work
  order 22, with three major findings and seven minor ones. The queue files
  themselves are sound: deterministic, 260 rows split 130/130, every label cell
  empty, and source record IDs on both sides of every row.

  Major findings:
  1. No cross-source pairs: all 260 rows are DBLP–DBLP pairs. Strata are built
     only from path, outcome and band, with no source dimension.
     - About 193 slice candidates involve OpenAlex or Crossref, including the 35
       pairs the same-work fix newly accepted, and none were sampled.
     - No row covers the fixed SAME_WORK_DISTINCT_POSITIONS rule either.
     - Once you label and freeze, the gold set can never measure cross-source
       linking, which is the reason the extra datasets are joined. Now is the last
       cheap moment to fix this.
  2. Evaluation ignores how rows were sampled: each stratum's rows are drawn at a
     different rate, from 0.42% in the LLM band down to 0.035% in the reject band,
     but the evaluation code counts every row equally.
     - Precision, recall, F1 and the tuned thresholds would therefore be biased,
       recall most of all.
     - The fix is code only: weight each row by available/selected for its
       stratum, or report per stratum. Queue bytes don't change.
  3. "Same work" is undefined: the guide doesn't say whether a conference paper
     and its journal extension, or a preprint and its published version (different
     DOIs), count as the same work. All 17 work-disagreement rows are this kind
     of DOI-differing pair, and the guide's wording leans toward the predicted
     answer. Only you can define this, and it has to be settled before you label.

  Minor findings (all entity-resolution-engineer):

  - Guide wording and label copy: the guide says "two different ORCIDs are strong
    evidence of different", which states the very rule under test. The labeling
    wording, plus a labeling copy with the provisional, score, path, rule, reason
    and feature columns removed, joined back by pair_id.
  - Leakage guard: it misses some names, such as SplitRule, Evaluation and the
    qualified review. and evaluation. forms. Nothing breaks the rule today.
  - Gold-set loader:
    - It trusts the split cell instead of recomputing it from pair_id.
    - It takes predictions from the frozen provisional column, so it can't
      evaluate a later policy against your frozen labels.
  - Generic-title work rule: WORK_TITLE_YEAR_AUTHORS_EQUAL has no venue or
    generic-title guard and also fires within one source. It fires 0 times today
    and needs a ruling before running at scale.
  - LLM eligibility: a pair that's unresolved because evidence is missing, but
    scores in the band, could go to the LLM. That can't happen on the slice.
  - Namespaces: the sc:r: namespace is counted for exact-ID matching even though
    the docstring says only certain namespaces count.
  - Split documentation: the "about 50/50 in every stratum" claim is overstated,
    because the split is hash-based. Empty strata and the filler (backfill) rule
    aren't documented.

  The three flaws the agent raised:
  - ID spelling: ruled out. Every normalizer writes canonical IDs, and all 20,410
    exported mentions on the slice are canonical.
  - s2: accept: can't happen through core validation.
  - Generic titles: real but currently dormant. That's the work-rule item above.
  
  The reviewer also noted that nobody has independently confirmed the v3 file's
  sha256 matches the value in its provenance. I can't compute it under the current
  command rules.

  Decisions for you:

  1. Cross-source pairs: I recommend adding a cross-source researcher stratum and
     a SAME_WORK_DISTINCT_POSITIONS stratum as queue v4, keeping the seed, pair
     IDs and split rule. With only about 193 candidates, it would be around 15–20
  2. "Same work": are conference and journal versions, or preprint and published
     versions, the same work or different works?
  3. Repairs before the freeze: I recommend sending to entity-resolution-engineer
     in one work order:
     - the evaluation weighting fix (major 2);
     - the neutral guide wording and the labeling copy without provisional
       columns;
     - the leakage-guard additions;
     - recomputing the split from pair_id, plus re-deciding by pair_id;
     - the LLM-eligibility fix;
     - documenting empty strata and the backfill.
     
     That would be followed by the full check and a fresh review.
  4. Generic-title work rule: fix it now (add a venue match and a generic-title
     stoplist), or carry it over until before scale-up? It has no gold rows either
     way.
  5. Hash check: can you run shasum -a 256 on the final queue before the freeze?
     Or should I add it to the next review?

  The record is docs/agent-runs/phase-05/work-order-22-review-report.md. No agents
  or sbt are running, and nothing has been committed.

  STATUS: BLOCKED-ON (work order 22 returned REQUEST_CHANGES; the queue freeze is
  waiting on your rulings 1–5)
