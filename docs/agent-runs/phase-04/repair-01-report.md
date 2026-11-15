The domain-engineer repair of work order 01 is done, and sbt check passes: 275
  tests, 0 failed. I confirmed the test marker (.claude/.last-test-run,
  21:13:24) is newer than every source and build file, so I accepted the result
  under control rule 11.

  The three computed IDs. These were made with the project's own ID functions
  inside sbt tests, and they need your cross-check:

  ┌────────────────┬─────────────────────────────────────┐
  │     Record     │                 ID                  │
  ├────────────────┼─────────────────────────────────────┤
  │ MatchCandidate │ mc:0ed96c449635e841102a9c1823ea4370 │
  ├────────────────┼─────────────────────────────────────┤
  │ IdentifierLink │ il:40685c70f7bbec1462739fa078193852 │
  ├────────────────┼─────────────────────────────────────┤
  │ Reject         │ rj:5c7803fdb5faba58f8272572f7a7f87f │
  └────────────────┴─────────────────────────────────────┘

  The agent also had to compute and freeze two more values for those examples,
  so please check them too:
  - OpenAlex mention ID: am:9cf5ee7a073a6fd039586e4c5d889a42
  - Reject raw-input hash:
    sha256:5b2ef27056ac0e0926e55d285fed3b2b2520ce5551123f71c2b212b5c33640fb

  The inputs to each ID function are recorded in
  docs/agent-runs/phase-04/work-order-04-report.md.

  What changed:
  - Compile errors: in HadoopContractSuite the fixture string Fixtures.DblpKey
    was hiding the DblpKey normalizer. The test now names the normalizer by its
    full path. No assertions were weakened and one was added.
  - Frozen examples: match-candidate.json, identifier-link.json and reject.json
    are now frozen, each with a test that checks its ID against the ID function.
  - Team cap removed (ruling 4):
    - Every team of two or more authors must now be fully expanded into n(n-1)/2
      pairs.
    - The "skipped as oversize" value is gone.
    - The hadoop.teams.max-pair-expansion-team-size key is gone, along with its
      environment variable and default. A config file that still sets it is now
      rejected.
    - oversize-team-threshold (default 100) stays in configuration and is used
      only for counting and reporting large teams.
    - New tests fail if the cap ever comes back.
  - No schema versions changed. No calls were refused, and no inline shell or
    Python computations were run.

  Next gate: a code-reviewer pass on the diff, plus your cross-check of the IDs.
  I've stopped here as you asked.
