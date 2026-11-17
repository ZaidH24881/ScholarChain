# Phase 5 rulings 06 (human, after work orders 11 and 12; recorded by orchestrator)

1. **Formatting and checks for work order 11.**
   - The human ran `sbt -batch fmt` personally. The output is in `docs/agent-runs/phase-05/human-sbt-fmt.txt`.
   - The orchestrator then checks formatting, runs `core/test`, and runs the full `sbt check` for work order 11.
2. **Code review of the slice script.**
   - `datasets/scripts/prepare-dblp-slice.sh` goes to `code-reviewer` now, in parallel with other work. The review runs no sbt.
   - The human runs the script only after an APPROVE.
3. **Manifest entry.**
   - The manifest `local_slices` entry is a carry-over.
   - Until then, the `.provenance` file saved under `docs/agent-runs/phase-05/` is the evidence.
4. One sbt at a time. Do not commit.
