# Work order 16: infra-engineer, Stage B blocker at step 4c (unbound variable in the approval-record parsing)

Phase 14, Stage B. Authority: the human's blocker message (2026-11-23), which routes this fix to infra-engineer as the owner of `scripts/lib/common.sh`. P14-R8 applies: fix only the defect named below. Do not rework anything else.

## Facts (human-recorded)
- X = 2df2eef82af11d8dc55aab068f1aa678aed70b3c ("Phase 14: load approval record for run-038f46c4fec96549c8eff2ff2e90d2d7"). The tree was clean.
- The command was the step 4c `scripts/package.sh --env dev --data-run run-038f46c4fec96549c8eff2ff2e90d2d7 ... --data-index-only`. It failed in STEP data-approval:
  `/Users/zaidhaidry/ScholarChain/scripts/lib/common.sh: line 1025: v: unbound variable`, exit=1.
- Full log: `~/scholarchain-runs/phase-14/20261123T002657Z-package-data-index-only-X.txt`. It is a text log, readable with `Read`.
- The committed record `releases/approvals/dev-load-run-038f46c4fec96549c8eff2ff2e90d2d7.md` reads exactly as follows. It is human-owned: read it, never write it.
  ```
  run_id: run-038f46c4fec96549c8eff2ff2e90d2d7
  load_manifest_sha256: c27777841380ee05c58322c636b067430e5bc8011c8eb9249bc8696132ae35ae
  data_index_sha256: 6af8c59dcb2e0537f9724b2093d01fe0fc166a8e23c91b3bfdb80e30196bcec0
  env: dev
  approved_by: Zaid Haidry
  approved_utc: 2026-11-23T00:25:11Z
  ```
- Shell: the shebang is `#!/usr/bin/env bash`. It resolves to `/bin/bash`, GNU bash 3.2.57(1)-release (arm64-apple-darwin25). It is the only bash on PATH.
- Orchestrator observation, not a diagnosis: `sc_check_load_approval` declares `local ... v` without a value and then calls `_sc_record_value v "$content" <key>`. That function apparently sets the variable by name (`printf -v`). Under `set -u` in bash 3.2, a `local v` that was never assigned can be unbound when it is read. The plan-record reader above it uses `|| v=""`. Confirm the actual cause yourself.

## Tasks
1. **Diagnose and fix** the unbound-variable defect in `sc_check_load_approval` (`scripts/lib/common.sh`) so it works on /bin/bash 3.2 under the scripts' `set -euo pipefail` (or whatever strict mode they set).
2. **Audit** every function that parses approval records, plus `_sc_record_value` itself, for the same pattern under bash 3.2. That covers the load record, the plan approval record (the reader used by `sc_verify_release_tree`, deploy.sh, rollback.sh and plan.sh), and the pipeline record (run-bounded-pipeline.sh `--approval-ref`). Check the other bash-3.2 traps that apply here: `local` without a value under `set -u`, `printf -v` into a name, empty arrays under `set -u`, `${var:-}` and `[[ =~ ]]` quoting. Fix every instance you confirm, and list each instance you checked and found safe.
3. **Regression test:** run the real parsing path (the actual functions in `scripts/lib/common.sh`, not a copy) against a record committed in a throwaway git repository built in the system temporary directory. Its content must be byte-identical to the record above. Cover:
   - load: the match case, plus a mismatch, a missing key, a duplicate key and an uncommitted record;
   - plan: the match case;
   - pipeline: the match case;
   - all of it under `/bin/bash` explicitly.

   Put the test where the existing script test harness lives (find it from `scripts/check.sh` and the work order 12 report). If none fits, propose a location you own under `scripts/**`. It must make no AWS or network call and must not write to the repository.
4. **Checks:** `bash -n` and `shellcheck` on every changed script, then the script test harness under /bin/bash. Paste the exact output.
5. Do not run package.sh or any human-only script, and do not commit. Report:
   - STATUS;
   - the changed files;
   - the diff summary;
   - the commands run with their output;
   - whether any behavior other than the defect changed. The expected answer is none.

Note: the stop hook does not cover shell scripts. The orchestrator routes your diff to code-reviewer next.
