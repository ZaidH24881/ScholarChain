# Work order 14: infra-engineer (repair round 2)

Owner: infra-engineer. Phase 13. Orchestrator, 2026-11-21. Common rules: `docs/agent-runs/phase-13/common-rules.md`.

Read `docs/agent-runs/phase-13/review-report.md` (round 2 table). Fix these in `scripts/**` only. No Terraform change, no sbt run, and execute nothing except `scripts/check.sh --skip-sbt` at the end. Write its output to a scratchpad file and read the file with `Read`; never grep it.

1. **P13-2-1.** In `collect-evidence.sh`, no command substitution may end in a command that is expected to fail. Write the output of `git check-ignore` to a temporary file (`|| rc=$?` on the plain command), then process the file. Verify: grep nothing; just make sure the logic cannot reach `sc_on_err` on the "nothing ignored" path.
2. **P13-2-2.** Apply the same treatment to `run-bounded-pipeline.sh:1225` and `:1287`. Audit every `$( … )` in `scripts/**` whose inner command can fail as an expected outcome (in a conditional, after `||`, or with `rc` captured): for example `common.sh:872` `git show`, and `common.sh:813` `rev-list`. Fix each one: use a temporary file, or put `trap - ERR` as the first command inside the substitution. List every site in your report. Also make sure the `rev-list` failure at `common.sh:813` is not hidden (reviewer risk).
3. **P13-2-3 (script part).** In `collect-evidence.sh:55-56`, name both writers: this script writes `evidence/<utc>-<sha12>/`, and the human-run archive-evidence.sh writes `evidence/<name>-cloudwatch/`.
4. **P13-2-4 (script part).** `archive-evidence.sh:19` and `run-experiment.sh:123`: the outputs file is written "after every successful apply". Do not change the state-backup sentences.
5. **P13-2-5.** Add "1 failure during execution" to both exit-code lists in the `verify-release-tree.sh` header (`:23, :44`). Add run-bounded-pipeline.sh to the outputs-file consumer list at `rollback.sh:39`.
6. **P13-2-6.** `deploy.sh:27`: the manifest path is `target/package/<sha12>/package-manifest.json`, where `<sha12>` is the first 12 characters of the plan's `source_git_sha`.
7. **P13-2-7.** In `sc_tf_apply`, or around the terraform apply and destroy:
   - trap INT and TERM; do not forward the signal; wait for Terraform; run `sc_backup_state`; then exit non-zero with a FAIL marker;
   - kill the watchdog in `sc_on_exit` (and wherever a timed command finishes early), so that it cannot outlive the script or signal a reused PID;
   - in the WARN at `common.sh:369`, tell the human to wait, and, if they must stop, to copy `infra/terraform/terraform.tfstate` first;
   - if you decide an upper bound after SIGTERM is needed, make it a documented, long, human-overridable bound;
   - state your design in the header.
8. **P13-2-8.** `archive-evidence.sh:344`: the RETRY line goes to stderr.
9. **Stale outputs file (reviewer risk).** If `terraform output -json` fails after a successful apply, remove or rename any previous `target/deploy/<env>-terraform-outputs.json`, so that it cannot be mistaken for current, and print a WARN.

Then run `bash -n` on every script, `shellcheck -x`, and `scripts/check.sh --skip-sbt` once. Update `scripts/README.md`. Report per finding with `file:line`. Report `STATUS: COMPLETE` only if the checks passed.
