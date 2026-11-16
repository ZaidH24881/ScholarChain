# Phase 4 work order 18: infra-engineer (smoke config path outside the repository)

Owner: infra-engineer. Territory: `scripts/**`. Follow `work-order-17-route.md` for every tool call. You need no Bash at all.

## Ruling (rulings-10 item 4)
Default the smoke config path to a location outside the repository and document it. (build-engineer separately adds a gitignore entry for local `*.dev.conf` files.)

## Context
- Review finding: `work-order-12-report.md` major 4. `scripts/run-bounded-pipeline.sh:354` defaults `--config` to `scripts/config/bounded-pipeline.<env>.conf`; the dirty-tree check (:499-504) refuses untracked files; the example conf says to copy into the repository.
- Choose a default outside the repository (for example under `${XDG_CONFIG_HOME:-$HOME/.config}/scholarchain/`), refuse a `--config` path inside the repository in `--execute` mode (so account and resource names never sit in the tree), keep `scripts/config/bounded-pipeline.inputs.conf` and `*.example.conf` in the repository, and update the example conf's instructions and the script's usage text.
- Keep every other behavior unchanged. The human ran `bash -n` on the previous version (`human-bash-n-smoke-script.txt`, empty output). Use only constructs already present in the script so the human's syntax check stays meaningful; list every changed line range so the human can re-run `bash -n`.

## Report
Your report contract, plus the new default path, the in-repository refusal rule, and changed line ranges.
