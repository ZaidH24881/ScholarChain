STATUS: FAILED for work order 10. sbt check does not pass: the 8 new test
  files are unformatted, and 5 of the 40 new adversarial tests fail. I've
  stopped here because sending repairs to hadoop-engineer and
  entity-resolution-engineer goes beyond the plan you set, and one failure needs
  a policy decision. Work orders 11 (infra) and 12 (code review) are on hold.
  Nothing is committed.

  What happened
  - test-engineer wrote seven adversarial suites under tests/adversarial and
    stopped correctly when a hook refused its command. The command was a grep
    over a test report, and the > in its pattern was misread as a redirect.
  - The Stop hook ran sbt check, which failed at the format check on all 8 new
    files.
  - I ran sbt adversarialTests/test myself: 40 tests, 35 passed, 5 failed.

  Passing:
  - XML attacks: external entities are never loaded, and the billion-laughs
    entity attack is bounded.
  - Giant team: a 520-author team expands to exactly 134,940 pairs and
    increments OVERSIZE_TEAMS.
  - Common names: blocks over the size limit split into exactly the expected
    sub-block sizes, and TRUNCATE fails the job.
  - Duplicates and determinism: duplicate identifier links collapse correctly
    whatever order they arrive in, and the full pipeline gives the same output
    whatever the file order and split size.
  - Missing fields: all missing-field cases pass.

  Failing:

  ┌────────────────────────────────────────────────────┬────────────────────┐
  │                      Failure                       │       Owner        │
  ├────────────────────────────────────────────────────┼────────────────────┤
  │ A comment inside a DBLP record creates a phantom   │ hadoop-engineer    │
  │ work                                               │                    │
  ├────────────────────────────────────────────────────┼────────────────────┤
  │ A split boundary inside a comment brings a         │ hadoop-engineer    │
  │ commented-out record (Ghost1) back to life         │                    │
  ├────────────────────────────────────────────────────┼────────────────────┤
  │ Crossref copies {A, B, B} produce 4 outcomes for 3 │                    │
  │  input records: the second B is counted as both a  │ hadoop-engineer    │
  │ duplicate and a reject                             │                    │
  ├────────────────────────────────────────────────────┼────────────────────┤
  │ The split-boundary test stops at its own           │                    │
  │ fixture-size check, so record boundaries were      │ test-engineer      │
  │ never actually tested                              │                    │
  ├────────────────────────────────────────────────────┼────────────────────┤
  │ Zero-width and bidirectional formatting characters │ needs your ruling  │
  │  inside a name split the token                     │ (below)            │
  ├────────────────────────────────────────────────────┼────────────────────┤
  │ 8 files fail the format check                      │ test-engineer      │
  └────────────────────────────────────────────────────┴────────────────────┘

  Note that the comment bugs are real correctness bugs in DBLP record
  extraction.

  Decisions for you
  1. Zero-width characters in names. test-engineer assumed they should be
     ignored, so "Mül\u200Bler" folds to "muller". TextFold currently turns them
     into spaces, as its documentation says. Option (a), ignore them, matches
     how the name looks on screen. Option (b), keep splitting, leaves the
     current behaviour. I recommend (a): an invisible character shouldn't change
     a blocking key. Under (a), entity-resolution-engineer changes TextFold and
     bumps the key-set version. Under (b), test-engineer changes its
     expectation.
  2. Repair routing. I propose four fresh work orders, in this order:
     - test-engineer: format its files and fix the fixture.
     - hadoop-engineer: the three bugs above.
     - entity-resolution-engineer: only if you choose (a).
     - test-engineer again: rerun the suite and sbt check.
     
     After that, work orders 11 and 12 continue as you planned.
  3. Infra in parallel. Work order 11 is drafted and only writes the script
     under scripts/, so it is independent of these failures. Should it run now,
     alongside the repairs, rather than wait for sbt check?

  The failure table is in docs/agent-runs/phase-04/work-order-10-report.md.
