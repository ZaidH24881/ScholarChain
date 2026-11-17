# Phase 5 rulings 07 (human, after work orders 14 and 15; recorded by orchestrator)

1. **Refusal and re-issue of work order 15.**
   - The work order 15 refusal is the known false positive.
   - Work order 15 is re-issued, as work order 16, to a fresh `hadoop-engineer` with these limits:
     - use the Read tool for `Builders.scala`;
     - no search patterns containing `(` or `>`;
     - only the allowed read-only commands.
   - The earlier `shasum` and `ls -R` use is recorded as a minor deviation.
2. **Absolute home path in rejected records.**
   - Accepted for local runs only, because the output goes under the gitignored `target/`.
   - The `recordedPath` fix (`Settings.scala:147-152`, production) is a carry-over. It must land before any S3 or EMR run.
3. **Fewer than 250 researcher pairs from the slice.** If the slice yields fewer than 250 researcher pairs:
   - Rerun the local pipeline for the evaluation only, with a local configuration override that sets `hadoop.dblp.record-types` to article, inproceedings, and incollection.
   - The override file lives outside the repository.
   - The default configuration and the Phase 4 ruling stay unchanged.
   - The run manifest records the override.
   - If the count then reaches 250, proceed to work order 01. Otherwise, report and stop.
4. **Overflow-message wording.** The overflow-message wording from the work order 11 review (work order 14 minor finding) is a carry-over.
5. **Process.** One sbt at a time. Do not commit.
