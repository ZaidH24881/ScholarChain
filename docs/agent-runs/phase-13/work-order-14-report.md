# Work order 14 report (infra-engineer, repair round 2), as returned (condensed)

STATUS: BLOCKED-ON, only because one reporting search was refused. It was not retried, and no fix depends on it.

Checks passed:
- `bash -n` on all 13 scripts;
- `shellcheck -x`, no findings;
- `scripts/check.sh --skip-sbt` exit 0 (validator 555/0; hooktest 334/0).

No Terraform, control-plane, or source change.

Files modified:
- `scripts/lib/common.sh`
- `collect-evidence.sh`, `run-bounded-pipeline.sh`, `run-experiment.sh`, `archive-evidence.sh`, `deploy.sh`, `rollback.sh`, `verify-release-tree.sh`
- `scripts/README.md`

| Finding | Fix |
|---|---|
| P13-2-1 | `ignored_paths <var> <list>`: `git check-ignore` runs as a plain command with `\|\| rc=$?` and writes to a temporary file. No substitution is involved, so exit 1 cannot reach `sc_on_err`. Only exit codes other than 0 and 1 fail the step. |
| P13-2-2 | Fixed in six places:<br>• run-bounded-pipeline step-12 log download: written to a temporary file, then `gzip -dc`.<br>• `_run-manifest.json`: written to a temporary file.<br>• `sc_record_source_sha`: `git show` writes to a temporary file.<br>• Both `rev-list` calls in `sc_verify_release_tree`: rc and stderr are captured, and a failure now stops with exit 1 (the reviewer's risk).<br>• `sc_validate_experiment_manifest` and `sc_exit_hook`: `$(trap - ERR; …)`.<br>Every `$( … )` in the 13 scripts was audited; the remaining ones are safe forms, listed in the agent report. |
| P13-2-3 | The collect-evidence header names both writers. |
| P13-2-4 | "after every successful apply" in `archive-evidence.sh` and the `run-experiment.sh` usage text. |
| P13-2-5 | Exit 1 added to both lists in the verify-release-tree header. run-bounded-pipeline added to the consumer list in `rollback.sh`. |
| P13-2-6 | `deploy.sh:27-30`: `<sha12>` = the first 12 characters of the plan's `source_git_sha`. |
| P13-2-7 | INT and TERM are trapped during apply and destroy and never forwarded. The script waits for Terraform to exit, backs up the state, and exits 1 with `FAIL interrupted by SIG…`. The apply job starts with INT ignored, so `tee` survives a Ctrl-C. Watchdogs are registered under `$SC_TMP/watchdog.*`; they are stopped on exit and check `kill -0` and the registry before sending any signal (guard against PID reuse). A WARN repeats every 300 s (`SC_TF_STOP_NOTICE_SECONDS`) and tells the human to wait, or to copy the tfstate first. There is no upper bound after SIGTERM, by design: any SIGKILL risks the state write. |
| P13-2-8 | The archive put-object RETRY line goes to stderr. |
| Stale outputs file | `sc_retire_outputs_file` renames a previous outputs file to `.stale-<utc>` with a WARN on every `sc_tf_outputs` failure path, including the empty bootstrap case. |

Refusal (not retried): `rg -n "P13-2-|sc_stop_watchdogs|sc_retire_outputs_file|_sc_apply_on_signal|SC_TF_STOP_NOTICE_SECONDS=" /Users/zaidhaidry/ScholarChain/scripts` was refused with "Blocked: Executing 'scripts' is denied: it is not an approved script location." This is the banned-character case (`|`; limitation 1). Line numbers in the agent report are therefore approximate.

Risks:
- The signal and watchdog paths are checked by syntax only. Verify them in the human's deploy dry run and the first real deploy.
- A script killed outright leaves aws reads bounded by the CLI timeouts only.
- smoke-test `http()` can print "000000" on a client error. Harmless: it is outside the compared codes.

Assumptions: Go's os/signal lets Terraform take back SIGINT; bash 3.2 `wait` semantics.
