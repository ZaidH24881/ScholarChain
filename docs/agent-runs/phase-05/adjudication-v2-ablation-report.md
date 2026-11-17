Adjudication v2 works: of 61 pairs it accepted 31, rejected 3 and abstained on
  27, with no LLM errors on the test split. The ablation confirms the leakage you
  suspected: every deterministic accept on the test split depended on the DBLP
  homonym number. I've stopped here for your er-v3 decision; the factory batch is
  still on hold.
  
  v2 scored once, test split, researcher pairs:

  ┌───────────────────────────┬──────────────────────────┬────────────────────┐
  │                           │  Without adjudication    │      With v2       │
  │                           │    (same as with v1)     │                    │
  ├───────────────────────────┼──────────────────────────┼────────────────────┤
  │ Weighted precision /      │ 1.0000 / 0.4297 / 0.6011 │ 1.0000 / 0.6054 /  │
  │ recall / F1 / coverage    │  / 0.7989                │ 0.7542 / 0.8696    │
  ├───────────────────────────┼──────────────────────────┼────────────────────┤
  │ Unweighted                │ 1.0000 / 0.5294 / 0.6923 │ 1.0000 / 0.6667 /  │
  │                           │  / 0.6941                │ 0.8000 / 0.7765    │
  └───────────────────────────┴──────────────────────────┴────────────────────┘

  - LLM path on test: 7 accepts, all correct, with no rejects. That gives
    unweighted recall 0.50 and coverage 0.47. The one different pair in the LLM
    band got an abstain, not an accept.
  - Across both splits: all 20 labeled accepts are same, so there are no false
    accepts anywhere.
  - Calibration split (analysis only): two rejects you labeled same:
    - Sanjay Ranka: the OpenAlex record is titled "Social and Environmental
      Issues", which looks misattributed;
    - Krishnendu Chakrabarty: a 2018 microfluidics paper vs a 2026 LLM paper.
  - Unresolved rate: falls from 0.20 to 0.13 (weighted).

  Prompt-injection review: all 31 accepts and 3 rejects are clean.
  - Each reply cites exactly the pair's own two IDs and contains no free text.
  - No homonym score contributed to any adjudicated pair.
  - Gap: only 2 of the 31 accepts were checked against the raw run-root records.
    The rest were checked against the joined gold file, which has the same
    evidence fields and was checksum-verified. Invisible Unicode couldn't be
    detected with the allowed tools.

  Homonym ablation, test split, no LLM:

  ┌─────────────────────────────┬───────────────────┬─────────────────────────┐
  │          All paths          │       er-v2       │    Without homonym      │
  │                             │                   │     rules/features      │
  ├─────────────────────────────┼───────────────────┼─────────────────────────┤
  │ Weighted precision / recall │ 1.0000 / 0.4297 / │ 1.0000 / 0.3145 /       │
  │  / coverage                 │  0.7989           │ 0.7525                  │
  ├─────────────────────────────┼───────────────────┼─────────────────────────┤
  │ Unweighted                  │ 1.0000 / 0.5294 / │ 1.0000 / 0.4314 /       │
  │                             │  0.6941           │ 0.6353                  │
  └─────────────────────────────┴───────────────────┴─────────────────────────┘

  - Deterministic path: all 7 deterministic accepts (all same) and the one
    deterministic reject depended on the homonym rules. Without them, 2 of the 7
    accepts are still accepted by score and 5 become unresolved. The reject is
    still rejected by score. The deterministic path is left with only the 4
    same-work rejects.
  - Leakage finding: the homonym number accounts for −0.115 weighted recall
    (−0.098 unweighted) and −0.046 coverage. Precision doesn't change and no new
    errors appear.
  - Caveats:                              
    - Your labels partly relied on DBLP disambiguation (one note reads "same dblp
      page"), so even the ablated metrics aren't fully independent.
    - Ablated pairs keep their er-v2 sampling weights.
    - 3 test pairs would become LLM-eligible under the ablation and have no v2
      decision.
  - Blocking: Hadoop's blocking keys don't use the homonym number, so the ablation
    doesn't change which candidate pairs get generated.

  Costs: v1 $0.0188 + v2 $0.0293 = $0.0481 for Phase 5, about $24.95 left under
  the $25 cap.

  Decisions for you:

  1. er-v3: adopt the homonym-free policy before Phase 6 uses resolved identities?
     On this test set it costs about 0.10–0.12 recall and no precision. LLM
     entity-resolution-engineer work order plus a policy-version bump through
     domain-engineer. Under your freeze rule it gets evaluated against the frozen
     labels. Do you want that in Phase 5, or at the start of Phase 6?
  2. The open items from this round:
     - the 2 calibration false negatives;
     - the injection-review evidence gap (2 of 31 checked against raw records);
     - the 3 newly eligible pairs that have no v2 decision.
     
     Accept them as documented findings, or follow up?
  3. Phase-close factory batch, approved earlier:
     - the SubagentStop concurrency fix; 
     - role-file tool lists;
     - the sbt check description;
     - the guard's ( false positive, which has now cost three agent runs.
     
     May I start it once you've ruled on er-v3?

  Records: docs/agent-runs/phase-05/work-order-44-report.md,
  work-order-43-report.md and cost-ledger.md. No agents or sbt are running, and
  nothing has been committed.

  STATUS: BLOCKED-ON (owner: human; the er-v3 decision, then the factory batch)
