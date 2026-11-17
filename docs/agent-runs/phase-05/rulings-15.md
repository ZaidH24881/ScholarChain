# Phase 5 rulings 15 (human, after work order 29; recorded by orchestrator)

1. **Plan approved.** The human approved the plan, including work order 31:
   - weights = available ÷ decided-in-split;
   - unlabelled and `unsure` rows are excluded, and their counts are reported per stratum;
   - absent strata are flagged.
2. **Instructor approvals file.**
   - The human created `docs/spec/instructor-approvals.md`.
   - It records the instructor's public Teams-channel guidance. Under the instructor's course communication policy, that guidance applies class-wide. It includes a 170-pair minimum for the gold set.
   - No individual request was sent.
   - **How to report it:** the gold set is reported as 175 decided pairs against a spec of 200. Cite `docs/spec/instructor-approvals.md` accurately as public channel guidance.
3. **Freeze marker.**
   - The human will create `review-queue-v4.frozen` before the join. The orchestrator gave its expected name, location, and contents (below).
   - **Do not commit.**

## Freeze marker (orchestrator-verified from source, 2026-11-17)

- **Name:** `review-queue-v4.frozen`. This is `ReviewQueueMain.FrozenFile`, at `ReviewQueueMain.scala:112`.
- **Location:** `modules/entity-resolution/gold/review-queue-v4.frozen`, in the same output directory as the queue files.
- **Contents:**
  - The code checks only that the file exists (`Files.exists(outDir.resolve(FrozenFile))`, `ReviewQueueMain.scala:643`). It never reads the contents.
  - The scaladoc (line 100) suggests putting the freeze-time `shasum` output in the file.
  - Recommended: a copy of `docs/agent-runs/phase-05/human-queue-v4-sha256.txt`, which holds the three sha256 lines.
- **Effect:**
  - The generator refuses to write v4, even when `--allow-overwrite-unlabelled` is set.
  - `LabelJoin` does not need the marker. It verifies `queueSha256` and `labelingSha256` from the provenance file on its own.
