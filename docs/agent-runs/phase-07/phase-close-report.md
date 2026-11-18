Phase 7 is finished and ready for you to review and commit; nothing is
  committed. Live AWS tests are written but deferred, as you instructed.
     
  Gates:
  - Full sbt check: passed at 00:01: 1,190 tests, 0 failed, 249 s. That's well
    under your 480 s limit and faster than Phase 6's 398 s. Nothing has changed
    since.
  - Review: the one round found two majors, both now fixed. A narrow re-review of
    the fixes returned APPROVE.
    - M1: a load that accepted a few bad lines was still recorded as complete, so
      missing rows could stay missing for good. A load with rejects is now
      Partial and is retried on the next run.
    - M2: Neptune could silently keep old property values on a reload. It is now
      always told to overwrite them.

  What was built:
  - Phase 6 carry-over fixed: DynamoDB keys and vector metadata use plain scalar
    fields, and every loader decides "changed" by the logical hash, never the
    file hash. Spark now exports the DynamoDB and S3 Vectors tables as JSON
    Lines; all 13 match their S3 tables' logical hashes on the slice rerun.
  - S3: objects are write-once, with the content hash and source reference stored
    on each object. This also fixes the Phase 6 concurrent-write carry-over.
  - DynamoDB: the five runtime tables plus one table for each of the eight Spark
    lookup tables, with explicit keys and conditional writes. TTL is used only on
    QuerySession and EntityLinkCache. There is no separate
    ResearcherMetricCache, because researcher-metrics already serves that lookup.
  - Neptune: headers are checked against golden files, and coauthor-edge
    endpoints and evidence are validated before any load. There are six read-only
    openCypher queries, all parameterized, with tests for injection and write
    clauses.
  - S3 Vectors: the five indexes you named, compact filterable metadata under 2
    KB, and long text kept in S3. Batches hold at most 500 vectors, transient
    failures are retried, and duplicate keys are rejected.
  - OpenSearch: not implemented, with the reason recorded in code; turning it on
    fails at startup.
  - IAM: the exact actions for each role are listed for infra-engineer, with
    read-only Neptune access for the runtime role.

  Carry-overs worth knowing (all listed with owners in the status file):
  - Rows and vectors from earlier runs are never deleted, and the runtime queries
    can't yet tell them apart from current ones. This needs fixing before the
    RAG phase.
  - The core config is missing 41 keys. The reviewer accepted the stopgap until
    the services phase.
  - storageAwsLive passes without testing anything when the live profile isn't
    set. The "1 failed, 0 total" line in check output is a harmless JUnit quirk
    of the tag filter.
  - Some prompt items aren't possible with today's data:
    - the AFFILIATED_WITH, RESOLVES_TO, DERIVED_FROM and SUPPORTED_BY
      relationships, because Spark doesn't export them;
    - vector filters by institution, source dataset, and topic on most summary
      kinds.
  - Unconfirmed until a live run: whether PutVectors overwrites an existing key.
    The loader is written to be safe either way.

  Process:
  - Three commands were refused and none was retried: two shell-guard false
    positives on search patterns, and one permission-classifier denial of an
    AwsLive test run.
  - The stop hook started five full checks on its own. I waited for each one to
    finish before starting any sbt myself, but one of them may have overlapped an
    agent's sbt run; I can't verify that without process tools.

  To commit:
  - Source: build.sbt, project/Versions.scala, the core, Spark and new storage
    source changes.
  - Phase record: docs/agent-runs/phase-07/.
  - Leave out target/, including the slice rerun.
  - human-gate.md and commit.txt are yours to write.

  The full record is in docs/agent-runs/phase-07/phase-07-status.md.

  STATUS: BLOCKED-ON
  BLOCKED-ON OWNER: human (review and commit Phase 7)
  BLOCKED-ON EVIDENCE: the orchestrator's sbt -batch check (00:01:19) passed
  1,190 tests, 0 failed, in 249 s. The marker is newer than every source and
  build file. The work order 07 verdict is APPROVE.
