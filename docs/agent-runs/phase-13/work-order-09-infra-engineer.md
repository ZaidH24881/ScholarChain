# Work order 09: infra-engineer (repair round 1)

Owner: infra-engineer. Phase 13. Orchestrator, 2026-11-21. Common rules: `docs/agent-runs/phase-13/common-rules.md`.

Read `docs/agent-runs/phase-13/review-report.md` (round 1). The reviewer's full evidence is summarized there with `file:line` references. Fix each finding below in your files only. No Terraform change; no sbt run; execute nothing except `scripts/check.sh --skip-sbt` at the end.

1. **P13-1-B08-1 (major).** collect-evidence must not produce paths that `.gitignore` hides. In the destination path (not the source), map every path segment named `target` to `_target`. In `index.json`, record both the source and destination path. Search `.gitignore` for any other pattern that could match a destination path, and handle it too: `*.tfstate*`, `*.tfplan`, `.env*`, and `*.dev.conf` are already excluded as sources; confirm that. Add a self-check after writing: run `git check-ignore --no-index` on every destination path, and fail with exit 1 if any path would be ignored. `archive-evidence.sh` must keep working on the new layout. The old directory `evidence/20261121T095648Z-7fcb210ff858/` is generated output. Do not touch it; the orchestrator re-collects, and the human deletes the stale directory before committing.
2. **P13-1-B08-2 (major).** RETRY lines and every other log line from the shared helpers go to stderr, never to stdout, anywhere that stdout can be captured. Audit every `printf` and `sc_log`-style call in `common.sh` that runs inside a function whose stdout is captured: `sc_aws_stdout`, `$(...)` users, `awsp`, `sc_capture`. List them in your report.
3. **P13-1-B08-3 (major).** `package.sh` adds the image labels `org.scholarchain.releasable=<true|false>`, `org.scholarchain.dirty=<true|false>`, and `org.scholarchain.git-sha=<sha>`. `deploy.sh` (both modes) refuses unless all of these hold:
   - `docker image inspect` of the manifest's `image_id` shows `releasable=true`, `dirty=false`, and a `git-sha` label equal to the plan's `source_git_sha`;
   - the local tag `scholarchain-<env>-services:<sha>` (no `-dirty`) resolves to that same image ID;
   - the manifest's `git_sha` equals the plan SHA.
   
   Also refuse a manifest whose path is not `target/package/<sha12>/package-manifest.json`. These checks also run in `--dry-run`, because they are local.
4. **P13-1-B08-4 (major).**
   - `smoke-test.sh` refuses (exit 4) the `terraform output` path when CLAUDECODE is set. Agents must pass `--terraform-outputs` or `--api-endpoint`.
   - `deploy.sh` and `rollback.sh` (human-run), after a successful apply, write the non-sensitive Terraform outputs to `target/deploy/<env>-terraform-outputs.json`. Write only outputs whose `sensitive` is false; drop sensitive ones by name; print the dropped names, not their values.
   - smoke-test.sh, run-experiment.sh, and archive-evidence.sh document this file as their `--terraform-outputs` source.
   - Confirm from `infra/terraform/outputs.tf` (read only) which outputs are sensitive.
   - Do not touch `docs/agents.md`; the `plan.sh` row is a human decision.
5. **P13-1-B08-5.** `deploy.sh` and `rollback.sh` copy the plan file once into the mode-700 `SC_TMP` directory, then do the checksum, `show`, and `apply` on that copy only.
6. **P13-1-B08-6.** If the ECR tag already exists, compare its digest with the digest of the image being pushed (or the local image's repo digest). Refuse (exit 4) on a mismatch. Record the digest that is actually in ECR.
7. **P13-1-B08-7.** `terraform apply` and `terraform destroy` use a long grace of at least 600 s, or SIGTERM only with no SIGKILL. Document the choice in the header. Make sure the state backup still runs after a timed-out apply.
8. **P13-1-B08-12.** Strengthen `check.sh` schema-validation with a stdlib-only structural meta-check, `python3 -I -c` inline (no third-party modules). For every JSON Schema file:
   - the `$schema` is a known draft URI;
   - every `type` value is a valid JSON Schema type name;
   - every `required` entry is present in `properties` where `properties` exists;
   - `pattern` values compile with Python `re` (note any ECMA versus Python differences you skip);
   - `minimum`, `maximum`, and `exclusiveMinimum` are numbers;
   - recurse into nested schemas.
   
   Update the header text to state exactly what is and is not validated.
9. **P13-1-B08-13.** `smoke-test.sh` ends with `RESULT smoke=full` only when the query, evidence, and idempotency steps all ran and passed. Otherwise it ends `RESULT smoke=partial (query not run)`. Add `--require-query`, which makes partial a failure (exit 1). docs/reproduce.md will tell the human to use `--require-query` for gate item 4.
10. **P13-1-B08-14.** In `run-experiment.sh`:
    - `RUN_STATUS` is `completed` only if every step met its recorded expectations. It is `failed` if every request failed and `partial` if some failed, and the exit code is non-zero for `failed`.
    - Do every refusal check (account, Region, approval, budget, tree) before creating the raw run directory.
    - Never silently discard a failed run: a failed run after creation still writes its `run-record.json`.

11. **Schema mirror (WO 11, running in parallel).** experiment-engineer is adding these constraints to the manifest schema:
    - `minLength: 1` on `metrics[].namespace` and `metrics[].metric_name`;
    - `maxProperties: 30` on `metrics[].dimensions`;
    - a non-empty name for every dimension key and value.

    Mirror them in `sc_validate_experiment_manifest`. The example's `max_ecs_tasks` becomes 2.

After the fixes: `bash -n` and `shellcheck -x` on every script, then `scripts/check.sh --skip-sbt` once. Write its output to a file under the scratchpad and read it with `Read`. Never grep it with patterns that contain `(`, `|`, or `$`.

Report per finding: the change made (`file:line`) and how it closes the finding. Also update `scripts/README.md`. Report `STATUS: COMPLETE` only if the checks passed.
