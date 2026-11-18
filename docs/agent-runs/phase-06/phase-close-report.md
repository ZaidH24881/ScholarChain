 Phase 6 is finished and ready for your review and commit. Nothing is committed,
  and the bounded EMR run is deferred as you instructed.

  Gates:
  - Tests: the last full sbt check passed with 1,074 tests and 0 failures. No
    source or build file has changed since.
  - Review: the first round found one major issue: the Parquet hashes didn't
    reproduce across processes. After the repairs, the re-review returned
    APPROVE; the hash fix, the delete fix and the convergence flag are all
    resolved, with no regressions.
  - Reproducibility: two slice runs in separate processes, from the same run
    manifest, give matching logical hashes for all 35 exported tables.

  Headline numbers on the slice:
  - Researchers: 15,510 canonical researchers from 20,410 mentions.
    - 4,235 unresolved mentions kept separate.
    - Another 4,240 have an unresolved decision but merged through accepted
      links.
    - 514 mentions isolated because their cluster contained a rejected pair.
  - Graph: 40,396 coauthor edges over all years. The largest component holds
    22.9% of researchers.
  - Communities: 3,751 over all years, modularity 0.892.
    - Five of the seven windows reached a fixed point.
    - All-years and 2015-2026 stopped below the threshold, with 10 and 5 vertices
      still unstable, so they report converged=false.
  - Exports: four load manifests (Neptune, DynamoDB, S3 Vectors, S3), all valid.
    820 semantic summaries.

  Decisions for you:
  - Spark test time. The Spark tests take 119 s, against the roughly 110 s you
    accepted. The extra time comes from computing one hash per exported table.
    The full check grew from 197 s to 398 s over the phase.
  - Unresolved pairs. 18,637 researcher pairs in the LLM band stay unresolved
    because they have no saved adjudication decision. Covering them would mean
    new, paid model calls.

  Carry-overs.
  - First item for Phase 7: the DynamoDB sort key and S3 Vectors metadata use a
    struct field that can't be loaded as is.
  - Phase 7 loaders must use the logical hash, never the file hash, to decide
    whether a table changed.
  - Other review minors: the rest are listed in the status file with their
    owners. Two worth knowing: two concurrent attempts writing to S3 could still
    collide, and nothing yet records when an unresolved pair ends up merged.

  Process deviations. Several agents went outside their instructions:
  - a shell edit to source;
  - process tools used on a hung JVM;
  - a sed -i attempt;
  - sbt output piped through tail.

  There were also about ten hook refusals, mostly known false positives, and none
  was retried. I stopped one hung test run myself. All of this is recorded in
  the phase files.

  To commit:
  - Source: the Spark module, the new core contracts and logical hash, and the
    entity-resolution decision export.
  - Phase record: docs/agent-runs/phase-06/.
  - Leave out: target/.
  - Yours to write: human-gate.md and commit.txt.

  The full record, with every work order, ruling and carry-over owner, is in
  docs/agent-runs/phase-06/phase-06-status.md.

  STATUS: BLOCKED-ON
  BLOCKED-ON OWNER: human (review and commit Phase 6; rule on the 119 s Spark
  test time)
  BLOCKED-ON EVIDENCE: full sbt check at 9:23:56 PM: 1,074 passed, 0 failed,
  marker newer than every source and build file. Work order 07 verdict APPROVE.


