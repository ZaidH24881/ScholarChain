# Work order 20: infra-engineer, credential_process profile mode (ruling C1)

Authority: docs/agent-runs/phase-14/human-rulings.md, "Ruling C1". Read it in full; it is binding. P14-R0 and P14-R8 apply.

## Problem
The env credentials that `aws configure export-credentials` exports from the aws login profile `scholarchain` last about 15 minutes (exported 01:47:02Z, expired 02:01:56Z). The full apply creates Neptune, which takes 15-25 minutes, so a static env export would expire mid-apply. Role chaining (sts:AssumeRole) is denied. The human created a profile, `scholarchain-process`, whose credential_process re-runs export-credentials. The CLI and the Terraform AWS provider refresh it automatically.

## Scope
`scripts/lib/common.sh` and every human-run AWS script: plan.sh, deploy.sh, rollback.sh, smoke-test.sh, cleanup.sh, run-bounded-pipeline.sh, run-experiment.sh and archive-evidence.sh. load-stores.sh is not authored yet; note that it must use the shared helper when it is written. Also scripts/check.sh and scripts/lib/test-*.sh for the tests.

## Requirements
1. **Profile mode.** When `SC_AWS_PROFILE=<name>` is set:
   - validate the name to a strict charset, for example `^[A-Za-z0-9_.-]{1,64}$`;
   - export `AWS_PROFILE=<name>` for every aws and terraform call;
   - do not require, read or export the static env credentials;
   - unset `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` and `AWS_SESSION_TOKEN` inside the script, because env credentials take precedence over `AWS_PROFILE` in both the CLI and the Terraform provider, and a stale export would defeat the mode. Say in the log that they were cleared, without printing values.
2. **Env mode** (no `SC_AWS_PROFILE`): the existing behaviour, unchanged.
3. **Safety checks, kept in both modes, in one shared helper used by every script:**
   - **Account:** `aws sts get-caller-identity` equals `--expect-account`.
   - **Region:** us-east-2 only.
   - **Temporary credentials only.** In profile mode, check with `aws configure export-credentials --profile <name> --format env` that a session token is present and that the access key ID does not start with `AKIA`. Capture that output only into shell variables or a 0600 file under `SC_TMP`. Never echo it, never put it in a log, a tee or a STEP line, and never run under `set -x`. Unset the captured variables immediately after the check. In env mode, keep the existing check and apply the same `AKIA` refusal if it is missing.
   - Credential values are never printed in either mode.
4. **Logging and records.**
   - Every script prints one line, `[<script>] credential mode: profile (<name>)` or `credential mode: env`, with no values.
   - The deployment and rollback JSON records written by deploy.sh and rollback.sh, and the pipeline record, gain a `credential_mode` field (`"profile:<name>"` or `"env"`). Bump the record schema version if one exists, and update any reader or validator of it.
5. **Tests.**
   - Extend the check.sh harness with a self-test that runs both modes against a stub `aws` placed first on PATH inside the test's `SC_TMP` (stub `sts get-caller-identity` and `configure export-credentials`). No real AWS call, and no read of `~/.aws`; set `AWS_CONFIG_FILE` and `AWS_SHARED_CREDENTIALS_FILE` to nonexistent `SC_TMP` paths in the test.
   - Cases: profile mode with an ASIA key and token passes; profile mode with an AKIA key is refused; profile mode with no session token is refused; a wrong account is refused; a bad profile name is refused; env mode still passes and refuses as before; stale env vars are cleared in profile mode; the stub's secret value never appears in captured output (grep the output for it).
   - Run under /bin/bash 3.2.
6. **Checks.** Run `bash -n` and `shellcheck -x` on every changed file and `/bin/bash scripts/check.sh --skip-sbt`, and paste the exact output.
7. **Script headers and usage text** document `SC_AWS_PROFILE`. Do not edit docs/reproduce.md (documentation-engineer) or stage-b-commands.md (orchestrator). Instead, give in the report the exact text facts they need: the variable name, the log line, the exit codes for each refusal, and the record field.

## Constraints
- Do not run any human-only script in any form, any AWS command, or anything that reads `~/.aws`.
- Do not commit.
- A hook or permission refusal ends that line of work (control rule 12).
- Report: STATUS, files, diff summary, commands and output, behaviour changes, and risks.
