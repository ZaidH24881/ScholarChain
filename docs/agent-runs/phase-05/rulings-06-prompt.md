Rulings on work order 15:

The refusal is the known false positive. Re-issue work order 15 to a fresh hadoop-engineer: Read tool for Builders.scala, no search patterns containing ( or >, and only the allowed read-only commands (the earlier shasum use is recorded as a minor deviation).
The absolute home path in rejected records is accepted for local runs only (output under gitignored target/). The recordedPath fix is a carry-over that must land before any S3 or EMR run.
If the slice yields fewer than 250 researcher pairs: rerun the local pipeline for the evaluation only, with a local configuration override setting hadoop.dblp.record-types to article, inproceedings, and incollection. The override file lives outside the repository, the default configuration and the Phase 4 ruling stay unchanged, and the run manifest records the override. Then proceed to work order 01 if the count reaches 250; otherwise report and stop.
The overflow-message wording from the work order 11 review is a carry-over.
One sbt at a time. Do not commit.
