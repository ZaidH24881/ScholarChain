The scoped re-review returned REQUEST_CHANGES: one major finding, in the
  run-identity fix, plus three minors. Five of the six rulings are fully
  resolved. sbt check passes on the current tree, with all 599 tests green. I've
  stopped here because the remaining major needs your decision. Nothing is
  committed.
  
  Per ruling:
  - Major 1, work-topic links: resolved. The 12 sample links cover all four
    OpenAlex works, the scores match the source exactly, and every exported
    topic is linked.
  - Major 2, run identity: only partly resolved. The build identity, the
    manifest-derived run ID and its change-each-field test all work, and the
    combined policy version appears on every sampled record.
  - Major 3, streaming blocking: resolved, within the scope you set. The
    reviewer confirmed the heap test really bounds memory. That the old code ran
    out of memory is only the agent's claim; there's no pasted output proving
    it.
  - Major 4, smoke config path: resolved.
  - The minors you ordered fixed, and the two accepted changes with new tests:
    resolved.

  The remaining major: the smoke run bypasses the run identity.
  - run-bounded-pipeline.sh generates a random run-<32 hex> and passes it as
    --run-id. The pipeline uses any valid run ID as given, so on EMR the run
    manifest is never built.
  - Nothing in the output records the commit either. The sample
    _run-summary.json has no commit, policy or manifest fields.
  - So an S3 output prefix can't be traced to the code that produced it. Records
    still carry the combined policy version, so they show the code and
    entity-resolution versions, but not the commit.
  - Proposed repair, two small changes:
    - hadoop-engineer always writes the full run manifest, commit and dirty flag
      included, beside the output, whether the run ID was derived or given.
    - infra-engineer has the script pass a label instead of a random ID, or
      record the derived ID.

  Minors:
  1. Three more reducers (J03, J06 and J07) still hold all values for a key in
     memory, for example a popular ISSN or topic. Your ruling scoped them out,
     but they aren't in the carry-over table.
  2. If hadoop.policy-version is set to a value in the code-version family, the
     startup check passes but every task then throws. The run still fails
     loudly. 
  3. The source-hygiene test silently skips files that aren't valid UTF-8, and
     it scans only tests/.

  Decisions for you:
  1. The remaining major. By your one-round rule it's a true major, so it would
     get another round. I recommend repairing it now with the two changes above,
     then one more narrow re-review. The alternative is to accept it as a 
     carry-over to the infrastructure phase, alongside jar provenance.
  2. Minors 1–3: I recommend making all three carry-overs, adding minor 1 to the
     table, rather than another round.
  3. Your manual checks:
     - Rerun bash -n on the current smoke script; lines 363–390 are new.
     - Cross-check the work-topic link ID wt:91b8010570ca529fd60d29422ec844ac.
       It was computed by the code under test, and no cross-check has been
       recorded.

  The full re-review summary is in
  docs/agent-runs/phase-04/work-order-24-report.md.
