# Phase 6, rulings 03 (human, 2026-11-17): review minors

## Ruling (verbatim)

> Rulings on the review minors:
>
> Fold two items into repair 04 (spark-engineer): (a) remove the recursive delete; the job refuses to write into an existing output directory, including after an incomplete attempt, so a new run needs a new path, consistent with the Hadoop pipeline and the data-destruction escalation rule; (b) the converged flag is true only when the threshold was actually met at a fixed point; windows that stopped at the round cap say converged=false with the rounds used. The work order 07 re-review covers M1 plus these two items only.
> The DynamoDB sort-key and S3 Vectors metadata struct issue is the first carry-over item for Phase 7 (storage-engineer and spark-engineer).
> All other minors are carry-overs.
> Do not commit.

## Items

1. **Repair 04 (`spark-engineer`).** Repair 04 also covers:
   - **review m6:** no recursive delete; the job refuses any existing output directory, including one left by an incomplete attempt;
   - **review m1:** the per-window `converged` flag and the rounds used.
2. **Work order 07 scope.** The re-review covers M1, m6, and m1 only.
3. **Review m4 (DynamoDB sort key and S3 Vectors metadata struct).** This is the first carry-over for Phase 7. Owners: `storage-engineer` and `spark-engineer`.
4. **Other minors.** m2, m3, m5, m7, m8, m9, and m10 are carry-overs.
5. Do not commit.

## Orchestrator reading of item (b), stated so the human can correct it

The ruling says `converged` is true "only when the threshold was actually met at a fixed point". The orchestrator therefore reads `converged = true` as meaning that window reached a fixed point, with 0 unstable vertices.

This applies to more windows than those that hit the cap. On the slice, all-years and 2015-2026 did not hit the 100-round cap. They stopped through the `minChangeFraction` rule, with 10 and 5 unstable vertices (`repair-02-report.md`). Under this reading they become `converged=false`.

Each window's record carries:
- the rounds used;
- the stop reason (`FIXED_POINT`, `CHANGE_THRESHOLD`, or `ROUND_CAP`);
- the final count and fraction of unstable vertices.

These go in `algorithmParameters`, which is the existing `Map[String, String]` field, so no core change is needed.
