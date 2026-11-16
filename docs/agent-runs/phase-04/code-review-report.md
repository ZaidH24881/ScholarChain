Code review returned REQUEST_CHANGES, with 4 major and 6 minor findings. sbt 
  check passes on the current tree: 552 tests, marker fresh. I've stopped here
  because every repair needs your routing. Nothing is committed.

  Major findings
  1. The link between a work and its topics is lost. WorkRecord has no topic
     field, and Topic doesn't point back to any work. The export merges every
     observation of a topic into one record, which keeps only one source work.
     For example, openalex:T10471 keeps a single work, and nothing counts or
     records the loss.
     - Owners: domain-engineer for the contract, then hadoop-engineer.
  2. The run ID and policy version don't identify the transformation. Work order
     09's run and the run after the TextFold and version changes got the same
     run ID, run-6408463bd95b4c41dd538e1723dafc25, though their outputs differ.
     The run's identity ignores the entity-resolution versions and any code or
     build identity, and every record still says hadoop-v1.
     - Owners: hadoop-engineer; domain-engineer for the policy-version default.
  3. Reducers hold whole blocks in memory. The blocking reducer reads and
     decodes an entire block before splitting it. Pair records also carry both
     full work records. A common name like "Wang W." on full DBLP plus OpenAlex
     would likely run out of memory, which defeats the spec requirement that
     common-name blocks must not overwhelm reducers. hadoop-engineer raised this
     in work order 09, but it was never ruled on.
     - Owner: hadoop-engineer.
  4. The smoke script's execute path can't work as documented. Your filled-in
     bounded-pipeline.dev.conf would be an untracked file, which the dirty-tree
     check refuses. The only ways past are ignoring the file or committing
     account and resource names. The .gitignore item was flagged in work order
     11b, but I never routed it.
     - Owners: build-engineer for .gitignore, infra-engineer for the default
       config path.

  Minor findings
  - hadoop-engineer:
    - S3 input paths are recorded as full bucket URIs.
    - There's no content hash on venues, institutions, topics or identifier
      links.
    - Several sub-records are dropped silently, with no counter.
    - The DBLP venue type is set to the publication type, such as "article".
    - Old version strings are still hard-coded in BlockingAndFeaturesSuite.
  - entity-resolution-engineer: old version strings remain in
    OversizeBlocksSuite and in a BlockingKey doc example.
  - test-engineer: literal invisible bidirectional characters remain in
    UnicodeAdversarialSuite.scala lines 140, 141 and 145. That's a hidden-text
    hazard in source review.

  Your focus areas

  1. Enrichment. These are kept:
     - work and author identifiers;
     - venues;
     - topic entities;
     - OpenAlex abstract references.
     
     These are lost: the work-to-topic link, the profile names from ORCID and
     OpenAlex, and several DBLP fields (url, non-identifier ee, crossref, mdate,
     publtype). Only the Crossref abstract drop and some ORCID drops are
     counted.
  2. Reflection on Hadoop's package-private TaggedInputSplit. It's used only in
     J02, and any mismatch makes the job fail loudly rather than mislabel input.
     EMR risk is low. The safer alternative is a per-source record reader that
     captures the file path directly, with no reflection.
  3. Determinism. Verified across partitioning, sort orders, tie-breaks and
     block splitting, and nothing uses a clock or randomness. What's left is the
     run-ID gap and the dependence on the JDK's Unicode tables.
  4. Provenance. Every sampled record has source, snapshot, record ID, run ID,
     policy version and schema version. The gaps are the content hashes and the
     single-observation merge. 

  Decisions for you
  1. Repair routing. I recommend repairing majors 2, 3 and 4 and all the minors
     now, routed to their owners.
     - For major 1, domain-engineer adds a work-topic contract first, then
       hadoop-engineer maps and exports it.
     - Alternatively, defer major 1 and the profile names to a domain-engineer
       carry-over and record the loss explicitly.
  2. The reducer memory fix is the largest change. Should it be fixed now, or
     accepted as a known limit for the bounded smoke run and carried to the
     full-scale phase? I recommend fixing it now, since the next EMR run is
     meant to validate scale.
  3. Counter change. For {A, B, B}, REJECTED_RECORDS fell from 2 to 1, because
     the repeated B is now only a duplicate. Is that consistent with your
     "existing counters unchanged" ruling?
  4. Unrequested homonym change. Do you accept that NameNormalizer now removes
     formatting characters before detecting a DBLP homonym number? 
  5. Script check. The smoke script has never been syntax-checked. Could you run
     bash -n scripts/run-bounded-pipeline.sh outside Claude Code, and save the
     output under docs/agent-runs/phase-04/?

  The reviewer also flagged three risks for the EMR run:
  - Hadoop's version 2 output committer could leave partial outputs when a job
    fails.
  - Committing output to S3 through S3A works by copy and delete, which is slow
    and not atomic.
  - The script doesn't prove the jar was built from the approved commit.
  
  The full review summary is in
  docs/agent-runs/phase-04/work-order-12-report.md.
