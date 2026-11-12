# Phase 03 — Work order 04 — factory-engineer: script authority for the dataset manifest validator

Authority: human ruling 1 in `docs/agent-runs/phase-03/rulings-03.md`. Background: `docs/agent-runs/phase-03/work-order-01-report.md`. The guard refused `bash datasets/scripts/validate-manifest.sh` with "Executing 'datasets/scripts/validate-manifest.sh' is denied: it is not an approved script location."

## Change

1. In `docs/agents.md`, add two rows to the machine-readable `script-authority` block:
   - `datasets/scripts/validate-manifest.sh`: executor `dataset-engineer`, env-required `no`.
   - `datasets/scripts/test-validate-manifest.sh`: executor `dataset-engineer`, env-required `no`.
2. Update the surrounding prose so it is still true. Today it says `infra-engineer` authors every script under `scripts/`. These two scripts are authored and owned by `dataset-engineer` under `datasets/**`; the ownership map is unchanged. State that the download and sample-fetch scripts under `datasets/scripts/` (`fetch-*.sh`, `make-samples.sh`, `lib/common.sh`) stay human-run only and are not in the table.
3. If the hooks (`lib-policy.sh` `sc_script_authority`, `guard-dangerous.sh`, `validate-agent-files.sh`) assume every table entry starts with `scripts/`, make the smallest change that lets these two exact paths be authorized. Keep these properties:
   - Every other file under `datasets/**` stays non-executable.
   - `test-validate-manifest.sh` invokes `validate-manifest.sh` internally. Confirm whether the guard sees that nested call (limitation 10 says programs started by scripts are not seen), and document the result.
   - `lib/common.sh` is `source`d by the scripts. Do not authorize it for direct execution.
4. Add probes or hook tests covering both directions:
   - Allowed: `bash datasets/scripts/validate-manifest.sh` as dataset-engineer.
   - Refused: the same command as another roster agent and as the orchestrator, and `bash datasets/scripts/fetch-dblp.sh` as dataset-engineer.

## Rules

- **Edit tool only** for every file change (human ruling). No shell writes.
- This is a constitutional change. Prepare it, but do not self-ratify. The human ratifies it.
  - Hooks load live (known limitation 8), so the change takes effect in this session for the dataset-engineer run that follows.
  - Ratification and a fresh session are still required for it to count.
- Run `bash .claude/hooks/validate-agent-files.sh` after your last edit. Paste the real summary tail and the exit code.

## Report

Use your report contract. Include:
- the exact diff of the script-authority block;
- every hook change, with a rationale for each;
- the probe and test results;
- the validator tail and exit code.
