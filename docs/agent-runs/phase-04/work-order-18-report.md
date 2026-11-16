# Phase 4 work order 18: infra-engineer report (summary recorded by orchestrator)

STATUS: COMPLETE. No Bash, no refusals, script never executed. Not source or build files for control rule 11.

## Changes
- `scripts/run-bounded-pipeline.sh`: default `--config` is now `${XDG_CONFIG_HOME:-$HOME/.config}/scholarchain/bounded-pipeline.<env>.conf` (exit 4 if HOME is also unset). Step 02, before any config value is read: config must exist as a file; the physical directory (`cd "$(dirname ...)" && pwd -P`, compared lowercased) inside the repository root makes `--execute` exit 4 (dry run warns); a symbolic-link config makes `--execute` exit 4 (dry run warns). Inputs config default unchanged (`scripts/config/bounded-pipeline.inputs.conf`).
- `scripts/config/bounded-pipeline.dev.example.conf`: copy instructions (comments only).

## Changed line ranges (for the human's `bash -n` re-run)
- `run-bounded-pipeline.sh`: 37-40 (header), 158-160 (usage, inside the quoted heredoc), 359-390 (step 02; replaces old line 354). Old 357 onward moved down 34 lines.
- `bounded-pipeline.dev.example.conf`: 4-12 (comments).
- New construct: `[[ -L ]]`; all others already used.

## Risks
- `bash -n` not run on this version (human's earlier run covers the previous version).
- Lowercase comparison may wrongly refuse on a case-sensitive filesystem (errs toward refusal); hard links not detected; relative XDG_CONFIG_HOME resolves from the repository root and is refused; time-of-check versus time-of-use.
- No test harness for scripts; behavior to be confirmed by a dry run by an authorized executor or the human.
- Any workflow using `scripts/config/bounded-pipeline.dev.conf` must move the file.
