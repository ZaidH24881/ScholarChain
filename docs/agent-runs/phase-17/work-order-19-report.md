# Work order 19 report (infra-engineer), saved by the orchestrator

STATUS: BLOCKED-ON (orchestrator). One self-test was refused; see refusals.md row 24. The orchestrator's decision is below.

File modified: scripts/release-manifest.sh. The diff is 24 lines: +16, -10.

## Fix
Every sed and grep pattern is now given with `-e`, and `--` comes only after all options, before the file operand. BSD sed and grep stop option parsing at the first operand, so the old `<pattern> -- <file>` form read `--` as a file name (the C2-1 failure).

Lines fixed (new numbering):
- 259 (sed, the C2-1 failure)
- 261, 262, 277, 278 (check-log grep)
- 438 (prompt version grep and sed)
- 497 (SHA256SUMS line count)
- 524-526 (plan-summary fields)
- a comment at 255-258

Nothing else changed: the same patterns, inputs and outputs.

## Audit (agent)
Not present:
- `grep -P`, `date -d`, `stat -c`, `readlink -f`, `sha256sum`, `xargs -r`, `head -c`, `sort -V`, `base64 -w`
- bash 4-only features

Present and portable:
- `sed -E`, `grep -o`/`-m`, `shasum`, `mktemp`, `date -u +…`
- `--` before operands in `dirname`, `basename`, `cp` and `rm`
- bwk awk

`/usr/bin/env bash` is /bin/bash 3.2.57.

## Validation (agent)
- `bash -n`: rc=0.
- `shellcheck -x`: rc=0, no findings.
- Fixture tests T1-T12, run with /usr/bin/sed and /usr/bin/grep on scratchpad fixtures: each changed command form gives the expected output. The "sed: --" error is gone.
- `$'…'` produces the real ESC byte: `od -c` shows 033.

## Not shown, and the orchestrator's decision
- **ANSI stripping on a fixture with real ESC bytes.** A shell redirect to create that fixture was refused (row 24, CF-10 class). The Write tool drops ESC bytes.
- **Decision: the line is not pursued further** (control rule 12): no other route to that fixture, and no factory-engineer request in Phase 17. The human's C2 attempt 2 is the proof.
- **Why the risk is low:** the lines the script counts are sbt lines, written with color off. In c1-clean-check.txt the `[info] Passed: Total` and `[success]` lines (:426-439, :1225-1230) carry no escape codes, as the orchestrator's own search output on 2026-11-30 showed. Only the munit suite lines are coloured, and the script does not count them.
- **Acceptance condition for C2 attempt 2:** the manifest's check-log totals equal 1991 total, 0 failed, 0 errors, 1990 passed, 1 skipped.

## Residual risks (agent)
1. Not run with GNU tools. The form used is POSIX.
2. **Existing behaviour, unchanged:** Markdown prompt version fields such as `**Version:** x` keep a leading `** ` (fixture T8 gave `** emb-spec-1.2`). This is for the round-2 review if the manifest shows it.
3. The script after line 259 (jq, git, shasum, the awk parsers) has never run on this Mac. Only the human's run can prove it.

## Scratch files (agent)
Fixtures and an original copy of the script, in the session scratchpad. None is in the repository.
