# Phase 5, work order 19: review report record (orchestrator)

- **Agent:** `code-reviewer`
- **Status:** `COMPLETE`
- **Verdict:** **APPROVE** for work order 16. No critical or major findings.
- **Outcome:** work order 16 is accepted. It passed the test gate (full check at 02:20:37 and again at 02:54:22) and this review.

## Orchestrator correction

Review focus item 4 in work order 19 stated the configuration order as "`--config-file` > `SCHOLARCHAIN_CONFIG_FILE` > env bindings > packaged defaults". That was the orchestrator's error.

The actual order is:

1. env bindings
2. the configuration file (which `--config-file` sets in place of `SCHOLARCHAIN_CONFIG_FILE`)
3. the packaged defaults

That order comes from `ConfigLoader.scala:226-230`. The agent's report stated it correctly.

## Minor findings (owner: `hadoop-engineer`; not routed, awaiting human)

1. **Env bindings beat `--config-file` without warning.**
   - Location: `LocalBoundedPipeline.scala:40`. The scaladoc says only "the flag wins".
   - Example: a stray `SCHOLARCHAIN_HADOOP_MAX_BLOCK_SIZE` overrides the file.
   - Provenance stays correct, but no test covers this.
   - `record-types` has no env binding, so the evaluation override cannot be shadowed.
2. **Untested path cases.** There is no test for a symlink into the repository or for a case-variant repository path.
   - Location: suite lines 114-124.
   - The code uses `toRealPath()` and should refuse both, but this is unverified.
3. **I/O errors throw instead of returning `Left`.**
   - Locations: `toRealPath`, `Files.size`, `newInputStream`, and `headBytes`, at lines 104, 114, 117, and 133.
   - Example: an unreadable input file causes a stack trace instead of exit 2.
4. **External-input snapshot label is not checked.**
   - The DBLP snapshot label comes from the committed manifest and is not checked against the external file (`LocalBoundedPipeline.scala:198`, `LocalRepo.scala:64-95`).
   - A slice from another release would be mislabelled 2026-11-01.
   - The actual slice is correct.
5. **The "default unchanged" test re-implements the formula.**
   - Location: suite lines 141-153.
   - It recomputes the formula instead of pinning fixed expected paths or a run ID.

## Reviewer risks

- Test temporary directories, including one full pipeline output, are never deleted.
- There is a time-of-check/time-of-use gap between hashing the external file and Hadoop reading it. This applies to local runs only.
- The `recordedPath` carry-over (`Settings.scala:147-152`) must land before any S3 or EMR run.
