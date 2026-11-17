code-reviewer approved work orders 06, 07 and 08 with no critical or major
  findings, so the test-speed work and the JDK guard are now accepted.

  Two minor findings. I haven't sent either one on to its owner:
  1. build-engineer, build.sbt:503-507: the verifyJdkGuard task prints "running
     JDK … accepted" without checking the running JDK. Today that can't print a
     wrong result, because the load-time guard fails first. If that guard were
     ever bypassed, though, the line would claim a check that never happened.
  2. test-engineer, AdversarialLocalConfSuite.scala:22-29: the new test never
     checks that a per-test override wins over the preset poll interval. The code
     does the right thing today, but if someone later reordered it, the test
     wouldn't catch that.

  Classifier caveat. The harness reported that the safety classifier was
  unavailable while this reviewer ran, and asked me to check its actions. The
  reviewer only has read tools, reported no file changes, and every command it
  lists is a read.

  Other confirmations:
  - The poll-interval setting only touches test configuration and only affects the
    client's sleep between status checks.
  - No test was weakened; hadoop went from 106 to 109 tests and adversarial from
    45 to 47.
  - No test depends on the WARN-level logging.
  - The JDK guard's version check is exact, and forked JVMs run on the same
    checked JDK.
  - Each change stayed in its owner's files, and no dependencies were added.

  The record is in docs/agent-runs/phase-05/work-order-09-review-report.md.

  Decisions for you:
  1. Work order 10 refusal: do you accept the ( refusal as a known false positive?
  2. Re-issuing work order 10: may I re-issue it to a fresh domain-engineer with
     the integer-setting list it already found? It would read ConfigLoader.scala
     with the Read tool and run no searches.
  3. DBLP slice: which option for the slice?
     - A (my recommendation): dataset-engineer writes a script that turns the
       slice into well-formed XML, you run it, and hadoop-engineer adds a 
       --dblp-input option.
     - B: you prepare the XML by hand.
     - C: hadoop-engineer makes the reader accept truncated gzip.
  4. The two new minor findings: send them to build-engineer and test-engineer
     now, or defer them?

  No agents and no sbt are running. Nothing has been committed.

  STATUS: BLOCKED-ON (work order 10 and the DBLP slice run are waiting on your
  rulings)
