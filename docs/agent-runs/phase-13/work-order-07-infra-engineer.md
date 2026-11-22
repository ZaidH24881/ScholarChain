# Work order 07: infra-engineer (executable bits on the new scripts)

Owner: infra-engineer. Phase 13. Orchestrator, 2026-11-21. Common rules: `docs/agent-runs/phase-13/common-rules.md`.

## Defect

The orchestrator ran `scripts/collect-evidence.sh --phase 13`, which failed with `(eval):1: permission denied: scripts/collect-evidence.sh` (exit 126). `ls -l scripts/*.sh` shows mode `-rw-r--r--` on four scripts:

- `archive-evidence.sh`
- `collect-evidence.sh`
- `run-experiment.sh`
- `verify-release-tree.sh`

Every other script is `-rwxr-xr-x`. The documented command lines (`scripts/<name>.sh ...`) cannot work from a clean checkout without the bit.

`check.sh` did not catch this.

## Tasks

1. Run `chmod 755` on each of the four files. Use four separate literal commands, or one command with four literal paths. Then verify with `ls -l scripts/*.sh`.
2. Add a check to `scripts/check.sh` that fails when any `scripts/*.sh` is not executable. The executable bit is what git records. Put it in the `shell-syntax` step or in a new step right after it, and update the header's step list and `scripts/README.md` if the step order changes.
3. `bash -n` and `shellcheck -x` on `check.sh`. Then run `scripts/check.sh --skip-sbt` once, and report its STEP lines and exit code.

Do not run `collect-evidence.sh`; the orchestrator runs it. Report `STATUS: COMPLETE` with every command and its exit code.
