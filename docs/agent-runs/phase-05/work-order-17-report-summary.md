The entity-resolution subsystem is built and the 260-pair review queue exists,
  but work order 17 isn't done. 27 new files aren't formatted, one test suite has
  never run, and the guard refused one of the agent's commands. Please don't start
  labeling yet.

  What's open:
  - The refusal: the agent's own mistake. It searched for "Provenance(", and the
    work order bans ( in search patterns. It's the same false-positive pattern
    you've already accepted twice. The agent stopped, as it should.
  - Formatting: scalafmtCheckAll fails on all 27 new files (17 main, 10 test). The
    format-on-edit hook does nothing because scalafmt isn't installed. Matching
    scalafmt 3.11.5 by hand across 27 files isn't realistic, so the practical fix
    is you running sbt fmt again.
  - Untested suite: FeatureCatalogSuite (3 tests) was written after the last
    passing run, which was entityResolution/test at 157 of 157.
  - Minor deviations:
    - it ran a format check with a print-diff override (read-only);
    - it chained 19 rg -c commands with ;;
    - it put cd … && in front of its sbt calls.

  The queue (modules/entity-resolution/gold/review-queue-v1.tsv, with a provenance
  file and LABELING-GUIDE.md):
  - 260 rows: 232 researcher pairs and 28 work pairs.
  - Split 130 calibration / 130 test by a pair-ID hash rule, er-split-v1, assigned
    before any labels.
  - All label cells are empty, and the generator refuses to overwrite a queue that
    already has labels.
  - It's built from the slice run and records the run ID and manifest hash.
  - Every researcher stratum is filled, including 15 conflicts and 25 pairs from
    the biggest name-collision blocks, such as wang|y.
  - The work side is thin. Five work strata are empty, mostly reject cases. That's
    because OpenAlex is pending and works that share a DOI share an ID.

  The policy (er-v1):
  - Thresholds come from configuration through scoreBand. The feature weights are
    hand-set starting values.
  - Rule order: exact-ID conflict, then shared ID means accept, then DBLP
    deterministic rules, then missing evidence means unresolved, then the score
    band.
  - Prompt er-adj-prompt-v1 with its hash pinned; cache key covers input, prompt,
    model and policy.
  - Your three carry-over rulings each have a test.
  - Provisional result over the slice: 20.4% of researcher pairs and 0.04% of work
    pairs come out unresolved.

  Two policy questions to settle before the queue is frozen:
  1. Conflict vs reject: "Li Jiang 0002" vs "Lijuan Jiang" has two different
     ORCIDs and a score of 0.70, and it's flagged CONFLICT. Different ORCIDs
     suggest two different people, so this may belong under reject.
  2. Missing path field: the core MatchDecision record has no field for the match
     path, so the path is stored as the first reason code. A proper field would be
     domain-engineer work.

  Decisions for you, in order:
  1. Formatting: accept the ( refusal as the known false positive, and run sbt fmt
     yourself?
  2. Tests after formatting: may I run entityResolution/test (including
     FeatureCatalogSuite) and scalafmtCheckAll, then the full check?
  3. Review before labeling: I recommend sending work order 17 to code-reviewer
     first. It would cover leakage, determinism, the conflict rule and the
     stratification. The split is frozen once you label, so a problem caught later
     means relabeling. Should I hold your labeling until the review approves?
  4. Work order 16 review: may I also send it to code-reviewer now, in parallel?
  
  The record is docs/agent-runs/phase-05/work-order-17-report.md. No agents and no
  sbt are running, and nothing has been committed.

  STATUS: BLOCKED-ON (work order 17 is waiting for your formatting decision;
  labeling waits for review)
