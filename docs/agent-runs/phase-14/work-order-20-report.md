# Work order 20 report (infra-engineer): credential profile mode (ruling C1), recorded by the orchestrator

STATUS: COMPLETE. The full report was delivered to the orchestrator session; this file records its substance.

## Files
- New: scripts/lib/test-credentials.sh.
- Modified:
  - scripts/lib/common.sh: `sc_guard_credentials` now has a profile path and an env path.
  - scripts/check.sh: gate 7c `credential-modes` and the `--credentials-selftest` option.
  - scripts/run-bounded-pipeline.sh: its inline credential code is replaced by the shared helper; record schema `pipeline-run-record/2` with `credential_mode`.
  - scripts/deploy.sh and scripts/rollback.sh: record schema `deployment-record/3` with `credential_mode`.
  - plan.sh, smoke-test.sh, cleanup.sh, archive-evidence.sh and run-experiment.sh: header and usage text only.
  - scripts/README.md and scripts/config/bounded-pipeline.dev.example.conf.

## Behaviour
- **Profile mode.** `SC_AWS_PROFILE` must match `^[A-Za-z0-9_.-]{1,64}$`; otherwise exit 2, and the name is not printed. When it is valid:
  - `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`, `AWS_CREDENTIAL_EXPIRATION` and `AWS_DEFAULT_PROFILE` are unset, and `AWS_PROFILE` is exported.
  - `export-credentials --format env` is captured into 0600 files under `SC_TMP` and parsed without eval, with xtrace off. The files and variables are removed right after the check.
  - Refused with exit 4: an AKIA key, no session token, no key ID or secret, or a failed export.
  - A dry run makes no aws call.
- **Env mode:** unchanged.
- **Both modes:** the account check and the Region rule are unchanged.
- **Addition:** profile mode is refused under CLAUDECODE (exit 4), so an agent-run plan.sh or smoke-test.sh cannot make the aws CLI read the human's ~/.aws. The only exception is the self-test, whose AWS config paths sit inside its own SC_TMP. The orchestrator accepts this as being within C1 ("no agent reads ~/.aws").
- **Pipeline configs:** a config-file `SC_AWS_PROFILE` line is ignored with a WARN.

## Tests and checks
- `/bin/bash scripts/check.sh --credentials-selftest`: passed=37 failed=0 on bash 3.2.57. It uses a stub aws on PATH under SC_TMP, with AWS_CONFIG_FILE and AWS_SHARED_CREDENTIALS_FILE pointed at nonexistent paths. None of the 7 fake secret values appears in any output.
- The records self-test still passes 11/11.
- `bash -n` and `shellcheck -x` pass on all 15 scripts.
- `/bin/bash scripts/check.sh --skip-sbt` exits 0. The sbt gates were skipped, since no Scala changed.

## Risks
1. The real credential_process path has not run against AWS. Plan 03 is the live check.
2. Agent runs of plan.sh and smoke-test.sh must stay in env mode.
3. The experiment run record has no `credential_mode` field; its log does print the mode.
4. load-stores.sh, once it is written, must call the shared helper.
5. Error redaction hides tokens of 16 or more characters.
6. The search for emptied-environment commands was not done (refusal 29).

Refusals: rows 27-29.
