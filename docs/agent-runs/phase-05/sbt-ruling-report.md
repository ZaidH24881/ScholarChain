I've recorded your ruling and written both follow-up work orders. Nothing has
  started yet, and no sbt will run until you tell me your timed full sbt check
  has finished.

  - Ruling: written to docs/agent-runs/phase-05/rulings-02.md.
  - Work order 03, domain-engineer repair:
    docs/agent-runs/phase-05/work-order-03-domain-engineer.md.
    - Both loaders must reject every non-integer llm-max-calls, from the config
      file and from the environment variable. That includes 1.0, 1.5 and 1e3,
      and nothing may be truncated.
    - The agent must find and state the root cause, keep the failing test as it
      is, and add a 1.0-in-a-config-file case for each loader.
    - It may run only narrow sbt tasks (core/test, core/testOnly, fmt, format
      checks), never the full check. It reports BLOCKED-ON while the full check
      is pending.
    - I also told it not to search for patterns containing > or ==>, so it
      doesn't hit the known guard false positive again.
  - Work order 04, build-engineer timing proposal:
    docs/agent-runs/phase-05/work-order-04-build-engineer.md.
    - It's read-only: no edits and no sbt at all.
    - It times each test suite from the existing JUnit reports, your file
      human-sbt-check-wo02.txt, and my killed run.
    - It works out where the time goes. Hadoop's local job runner and the DEBUG
      log output are already suspects.
    - It proposes ranked changes, each with an estimated saving, an owner and
      its risks. No test may be removed, skipped, excluded from check or
      weakened. Changes to fixtures or test logging go to the module owner.
      Anything that touches the definition of done goes to factory-engineer and
      you.

  Order once you say your run is done: I'll start the domain-engineer repair
  first. Then I'll run the full sbt check myself, as the only sbt process, and
  accept the repair only if it shows [success] and the marker is newer than
  every changed file. Build-engineer runs no sbt, so it can go at the same time
  as the repair. It then stops for your ruling. Nothing has been committed.

  STATUS: FAILED (work order 02 is still unaccepted: EntityResolutionConfigSuite
  fails, and the test marker is stale)
