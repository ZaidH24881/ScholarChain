Rulings on the review minors:

Fold two items into repair 04 (spark-engineer): (a) remove the recursive delete; the job refuses to write into an existing output directory, including after an incomplete attempt, so a new run needs a new path, consistent with the Hadoop pipeline and the data-destruction escalation rule; (b) the converged flag is true only when the threshold was actually met at a fixed point; windows that stopped at the round cap say converged=false with the rounds used. The work order 07 re-review covers M1 plus these two items only.
The DynamoDB sort-key and S3 Vectors metadata struct issue is the first carry-over item for Phase 7 (storage-engineer and spark-engineer).
All other minors are carry-overs.
Do not commit.
