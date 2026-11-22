# Work order 09 report (infra-engineer, repair round 1), as returned (condensed)

STATUS: BLOCKED-ON orchestrator. The cause is two refused read-only searches, which the agent dropped and did not retry; it says it needs no ruling. All 11 items are fixed.

Checks:
- `bash -n`: 13/13 OK.
- `shellcheck -x`: exit 0 (an SC2016 info at check.sh:269 was suppressed with a comment).
- `scripts/check.sh --skip-sbt`: exit 0, 134 s. agent-files 555 passes and 0 failures; schema meta-check 7 schemas, 0 problems; example manifest structure-valid.

No Terraform change. Not touched: the old evidence directory, `docs/agents.md`, `docs/reproduce.md`, `experiments/**`, `infra/terraform/**`.

Files modified:
- `scripts/lib/common.sh`
- `collect-evidence.sh`, `package.sh`, `deploy.sh`, `rollback.sh`, `cleanup.sh`, `smoke-test.sh`, `run-experiment.sh`, `check.sh`
- `archive-evidence.sh` (text only)
- `scripts/README.md`

| Finding | Fix |
|---|---|
| B08-1 | `collect-evidence.sh` maps every `target` segment to `_target` in the destination path only (`dest_rel`, :77). New steps `destinations` (refuses duplicates with exit 4, and ignored destinations with exit 1, before anything is written; it also covers index.json and SHA256SUMS) and `ignore-check` (re-checks after writing), both using `git check-ignore --no-index`. index.json records source and destination. Confirmed with `git check-ignore -v`: a `target` path is ignored at .gitignore:23, a `_target` path is not. |
| B08-2 | RETRY, CMD, and log lines go to stderr in `_sc_attempts`, `sc_capture`, `sc_try`, `sc_tf_outputs`, `sc_plan_json`, `sc_http_expect` (only the body stays on stdout), and `sc_ecr_push_local`. Audit list in the agent report. |
| B08-3 | Image labels `org.scholarchain.git-sha`, `dirty`, and `releasable` are added in `sc_build_image`. `sc_verify_packaged_image` checks the labels, and checks that the clean tag resolves to the manifest image ID. deploy.sh requires the exact physical manifest path `target/package/<sha12>/package-manifest.json`. These checks also run in dry runs. |
| B08-4 | smoke-test.sh exits 4 under CLAUDECODE without `--terraform-outputs` or `--api-endpoint`. deploy.sh and rollback.sh write `target/deploy/<env>-terraform-outputs.json` (non-sensitive outputs only; dropped names are printed, never values) through `sc_save_outputs`. No root output is sensitive today (`outputs.tf`). |
| B08-5 | `sc_private_plan_copy`: one copy into a mode-700 temporary directory. checksum, show, and apply all use that copy, in deploy.sh and rollback.sh. |
| B08-6 | An existing tag must hold the packaged image, matched by one of three rules (RepoDigests, the image ID under containerd, or the config digest under the classic store; uses the read-only `ecr batch-get-image`). A mismatch exits 4. The digest in ECR and the rule used are recorded. |
| B08-7 | terraform apply and destroy are stopped with SIGTERM only, never SIGKILL (`sc_kill_grace_for`). The state is backed up after a timed-out apply. cleanup.sh's destroy now runs through `sc_tf_apply`, so it is backed up too. |
| B08-12 | A stdlib `python3 -I -c` structural meta-check: draft URIs, type names, required in properties, patterns compile with `re`, numeric and count keywords, non-empty enums and combinators, local `$ref`, recursive. What is not checked is stated in the header (full meta-schemas, unknown keywords, remote refs, `format`, ECMA versus Python regex differences). |
| B08-13 | New `--require-query`. The result is `RESULT smoke=full` only when query, evidence, idempotency, and the AWS checks all ran; otherwise `partial` (exit 1 with `--require-query`). A dry run ends `RESULT smoke=dry-run`. |
| B08-14 | All refusal checks run before the raw directory is created (step `run-dir`). Every abort after it is created still writes a `run-record.json` with status `failed`. Status rules: query-load is completed, partial (exit 0 with a WARN), or failed (exit 1); pipeline is completed only on SUCCEEDED. |
| WO 11 mirror | `SC_JQ_MANIFEST` requires a non-empty namespace and metric_name, at most 30 dimensions, and non-empty dimension names and values. |

Refusals (verbatim excerpts; not retried):
- `rg -n -F "| tee" docs/reproduce.md scripts/README.md`: "Blocked: tee would modify 'docs/reproduce.md' outside the territory of 'infra-engineer'."
- `rg -n "^sc_save_outputs|...|^sc_timeout\(\)" scripts/lib/common.sh; rg ...; rg ...`: "Blocked: 'scripts/lib/common.sh' is not listed in the script-authority table."

Risks:
- CMD lines are now on stderr, so prepared tee commands need `2>&1`.
- With SIGTERM only, a hung Terraform keeps the script waiting.
- The ECR digest rules and the outputs file are untested live (Phase 14).
- A bootstrap apply may produce no outputs file.
- Images packaged before this change lack the labels, so deploy.sh refuses them; package again at the approved commit.
- The meta-check's negative paths were not exercised.
- collect-evidence was not run.

Assumptions for the human:
- A query-load run where some requests fail (`partial`) exits 0.
- Terraform persists state on SIGTERM.

Follow-ups for documentation-engineer: `--require-query`, the outputs file, the new exit codes, the `_target` layout, and `2>&1` in tee commands.
