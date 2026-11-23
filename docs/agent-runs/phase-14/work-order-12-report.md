# Work order 12 report: infra-engineer, scripts (final report, saved by the orchestrator; command list summarized, interface changes verbatim in substance)

STATUS: BLOCKED-ON (orchestrator: two refusals recorded; golden-value cross-check with WO 08 pending)
OWNER: infra-engineer

FILES MODIFIED (scripts/ only): package.sh, lib/common.sh, deploy.sh, rollback.sh, smoke-test.sh, collect-evidence.sh, run-bounded-pipeline.sh, verify-release-tree.sh, cleanup.sh (header and dry-run text), run-experiment.sh (two literals quoted for shellcheck SC2100; no behaviour change), README.md.

COMMANDS RUN: 145 steps (Read, rg -F, ls, find, du, Edit, Write, bash -n, shellcheck, aws-docs reads of DescribeAlarms and API_Container). Refusals (not retried; see refusals.md rows 8 and 9):
- 23: jq on the p8 run manifests: "Blocked: Executing '$r/_run-manifest.json' is denied: it cannot be resolved to a literal repository path." (own variable and parentheses).
- 41: rg with a regex alternation on run-bounded-pipeline.sh: "Blocked: 'scripts/run-bounded-pipeline.sh' requires explicit human invocation outside Claude Code." (own `|`). The agent continued to Read the file it had to edit.
- 144: `scripts/check.sh --skip-sbt --env dev` exit 0: "RESULT all gates passed except sbt-check and test-report, which were skipped (--skip-sbt): partial check" (includes agent-files, json-config, schema-validation; terraform fmt/init/validate against the tree at that moment).

VALIDATION: bash -n on all 13 scripts; shellcheck -x on scripts/**/*.sh exit 0 (0.11.0). No package.sh, docker, sbt, AWS, plan or human-only script run.

## package.sh
- Flags `--data-run <run-id>`, `--data-run-root <dir>`, `--data-store <dir>`, `--data-er <dir>` (all four or exit 2; run id `run-<32 hex>` or exit 2); `--data-index-only` (args, tools, git, data-select, data-stage, data-approval, RESULT lines, exit 0; no sbt, docker or manifest).
- Steps: args, tools, git, manifest-dir, [data-select, data-stage, data-approval], jobs, image, manifest. Tools add find, sort, xargs, cmp, sha256sum or shasum; `prompts/` required (exit 3). manifest-dir created only at the manifest step.
- data-select: existing non-symlink dirs, required files (exit 3); run root named `run_id=<run-id>`; every manifest `provenance.runId` and `runId` (when present) and `_run-manifest.json` top-level `runId` (when present) equal `--data-run` (exit 4). Staged: run/ (`_run-manifest.json`, `_run-summary.json`, `export/manifests/*.json` with neptune, dynamodb, s3-vectors required, `export/neptune/**`, `export/load/dynamodb/**`, `export/load/s3-vectors/**`, all regular files incl. `.crc` and `_SUCCESS`); store/ (`STANDIN.txt`, `kv/**`, `vectors/**` required; `objects/**` without `embedding-cache/` and `embedding-work/`); er/ (`_decision-manifest.json`, `researcher-decisions/**`). Not staged: `export/parquet`, rest of run root, `store/rag-reports`, `er/work-decisions`. Path rules: segments `[A-Za-z0-9._=+@%,-]`, no `.`/`..`, no leading `-`, no symlinks or special files, at most 200000 files and 4 GiB (exit 4).
- data-stage: copies to `target/package-data/.staging-<run-id>.XXXXXX`, modes u=rwX,go=rX, exact-selection check (exit 1), writes `data-index.json`, moves to `target/package-data/<run-id>/`; prints `RESULT data run_id=... load_manifest_sha256=... data_index_sha256=... file_count=... total_bytes=... staging=target/package-data/<run-id>`.
- data-approval: `releases/approvals/<env>-load-<run-id>.md` via `sc_check_load_approval` (committed, unmodified, exactly one each of run_id, load_manifest_sha256, data_index_sha256, env, approved_by, approved_utc); on failure WARN plus `RESULT data_run_id=<id> load_manifest_sha256=<hex> data_index_sha256=<hex>`, not releasable.
- `releasable` only with a clean tree, the data flags, and a matching record. Image build context: app.jar plus prompts/; with data `--build-context scholarchain-data=target/package-data/<run-id>`; labels org.scholarchain.data-run-id, data-load-manifest-sha256, data-index-sha256 ("none" without data); org.scholarchain.releasable carries the full decision.
- Manifest schema `scholarchain.package-manifest/2`, new `data` object (null without data): run_id, load_manifest_sha256, data_index_sha256, file_count, total_bytes, approval_record, approval_match. Final line `RESULT releasable=... image=... dirty=... data=... approval_match=...`. Exit codes 0/1/2/3/4.

## deploy.sh
Expects package-manifest/2. New step data-approval after package-manifest (also in --dry-run and --bootstrap-ecr): exit 4 when no data object, malformed values, record missing/untracked/not committed at HEAD/modified/differing, `data.approval_match` not true, or image data labels differ. verify: every RUNNING container's imageDigest equals the pushed digest (tag-suffix check stays). Deployment record gains a `data` block and `image.running_digest_verified`.

## rollback.sh
No package or load check (builds nothing); verify requires the ECR digest of the --to-sha tag on every running container; record gains `image.running_digest_verified`.

## common.sh
`sc_on_err` always exits 1 (P13-3-2). Helpers `sc_check_load_approval`, `sc_load_approval_path`, `sc_verify_image_data_labels`, `SC_RUN_ID_RE`. `sc_build_image <ref> <sha> <dirty> <releasable> [<data dir> <run> <lms> <dis>]`. `sc_verify_revision` optional 5th arg expected digest (sets SC_VERIFY_DIGEST). run-bounded-pipeline.sh's `on_err` also exits 1.

## smoke-test.sh
`--expect-unready` (503 passes with `RESULT readyz=503 expected`, result partial; 200 passes with a note; other statuses fail; with --require-query exit 2). `--expect-digest sha256:<64-hex>` (ecs step requires it; malformed exit 2). New step alarms (needs outputs file): `aws cloudwatch describe-alarms --region us-east-2 --alarm-names <alarm_names minus TargetTracking-*> --alarm-types MetricAlarm CompositeAlarm --output json` (read-only, retried, 120 s); `ALARM-STATE <name> <state>` lines; `RESULT alarms=PASS no critical alarm active (...)` or `RESULT alarms=FAIL critical alarm(s) active: <names>; missing: <names>` plus `STEP alarms FAIL`. Plain run prints `RESULT readyz=200`; summary adds digest= and readyz_ready=.

## collect-evidence.sh
`--runs-dir <dir>` (exists, not a symlink, else exit 2; outside the repo, else exit 4); default `~/scholarchain-runs/phase-<NN>` when --phase is given and it exists, else skipped. Run logs copied to `runs/<dir name>/<path>` through the same screen; sources recorded with `~`. Also gathers `releases/deployments/*.md` and `releases/load-runs/*.json`. Exit 4 on a tab in a runs path. Run logs count as `remapped: true`.

## run-bounded-pipeline.sh
--execute needs --label or --run-id (exit 2); --approval-ref must equal `releases/approvals/<env>-pipeline-<label>.md`. New step approval-record (after budget, before any AWS call): committed, unmodified, exactly one each of label, inputs_sha256 (sha256 of one `<sha256>  <path>` line per configured input, LC_ALL=C sorted), env, account (= SC_AWS_ACCOUNT_ID), max_cost_usd (>= estimate, <= 8), approved_by, approved_utc. Values to pin logged every run; execute refuses with exit 4 on mismatch; dry run warns. WARN wrap fixed (`join_words`).

## Header-only
P13-3-3 (deploy, rollback, cleanup: state backup after INT or TERM); P13-3-4 (verify-release-tree exit-2 and exit-4 cases). docs/reproduce.md:407 and :530 still say package-manifest/1 (documentation-engineer).

## Golden-value cross-check (orchestrator, after WO 08)
Build storage's fixture under target/ in the package.sh layout; run `scripts/package.sh --env dev --data-run <run> --data-run-root ... --data-store ... --data-er ... --data-index-only`; compare `target/package-data/<run>/data-index.json` byte for byte and the two RESULT sha256 values. Alignment points: data-root-relative manifest paths; all non-dot `run/export/manifests/*.json` (four in the real run, including s3.json); jq -c format, key order, LC_ALL=C sort, final newline, ASCII paths; `.crc` and `_SUCCESS` indexed; rag-reports and work-decisions not baked; verifier bounds at least 200000 files and 4 GiB.

## Follow-up: golden cross-check (infra-engineer, 2026-11-21)
Fixture built with Write under the session scratchpad (`pkgfix/`): the 10 golden files mapped to `run_id=run-6394382d0df697dbc0d0884225a702c1/`, `store/`, `er/`, plus 5 extra files each `{}`+LF (`_run-summary.json`, `export/load/dynamodb/part-00000.json`, `export/load/s3-vectors/part-00000.json`, `store/kv/item.json`, `store/vectors/v.json`). Command: `scripts/package.sh --env dev --data-run run-6394382d0df697dbc0d0884225a702c1 --data-run-root <pkgfix>/run_id=... --data-store <pkgfix>/store --data-er <pkgfix>/er --data-index-only`, exit 0.
RESULT lines:
```
RESULT data run_id=run-6394382d0df697dbc0d0884225a702c1 load_manifest_sha256=397dd5395544df901f44456c729a6324c893d0c3fb8ededeffa33149f6de6d02 data_index_sha256=e53e6ecf5cfb254b610416c04449ccd8bf969d939e43647373806fd240b92811 file_count=14 total_bytes=475 staging=target/package-data/run-6394382d0df697dbc0d0884225a702c1
RESULT data_run_id=run-6394382d0df697dbc0d0884225a702c1 load_manifest_sha256=397dd5395544df901f44456c729a6324c893d0c3fb8ededeffa33149f6de6d02 data_index_sha256=e53e6ecf5cfb254b610416c04449ccd8bf969d939e43647373806fd240b92811
RESULT data-index-only: releasable_if_packaged_now=false dirty=true approval_match=false (no sbt, Docker, or manifest)
```
Comparison: loadManifestSha256 equals the golden value; the 9 shared files have identical size and sha256; key order, sort, `jq -c` form and final LF identical. Index differs by the 5 extra files (expected) and by one recipe difference: package.sh does not bake `run/export/manifests/.neptune.json.crc` (non-dot `*.json` only, per prep-interfaces section 2), which the golden index lists. Orchestrator ruling: Option A (keep section 2; recorded in prep-interfaces.md); storage-engineer adds the package.sh-produced tree and index as a second golden fixture that the verifier must accept.
package.sh-produced data-index.json (2000 bytes, one line plus LF):
```
{"schemaVersion":"scholarchain-data-index-v1","runId":"run-6394382d0df697dbc0d0884225a702c1","loadManifestSha256":"397dd5395544df901f44456c729a6324c893d0c3fb8ededeffa33149f6de6d02","files":[{"path":"er/_decision-manifest.json","size":16,"sha256":"1eefc427befa004e6a864ce36e856ad86838a12b85bad6ced2193abd462993bc"},{"path":"er/researcher-decisions/part-00000.jsonl","size":3,"sha256":"ca3d163bab055381827226140568f3bef7eaac187cebd76878e0b63e9e442356"},{"path":"run/_run-manifest.json","size":164,"sha256":"287fa6299d62eb9b41d4dbd6fd118a3ab0f9456bd50aeaabc5f5971b368c3473"},{"path":"run/_run-summary.json","size":3,"sha256":"ca3d163bab055381827226140568f3bef7eaac187cebd76878e0b63e9e442356"},{"path":"run/export/load/dynamodb/part-00000.json","size":3,"sha256":"ca3d163bab055381827226140568f3bef7eaac187cebd76878e0b63e9e442356"},{"path":"run/export/load/s3-vectors/part-00000.json","size":3,"sha256":"ca3d163bab055381827226140568f3bef7eaac187cebd76878e0b63e9e442356"},{"path":"run/export/manifests/dynamodb.json","size":84,"sha256":"34045356115aeb440b60b9c0c5d2a5953500fb99c6cd1a3dbb730a14f49c2d8f"},{"path":"run/export/manifests/neptune.json","size":83,"sha256":"beae28f35d6b529a0da3c53de2e4b9a552a53d80515ded893534fef4aaaec7a3"},{"path":"run/export/manifests/s3-vectors.json","size":86,"sha256":"9494fa5c228d1bd16cf3c65438142775fb69342b46459e0ed0bc339af3bbd162"},{"path":"run/export/neptune/nodes/researcher/_SUCCESS","size":0,"sha256":"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"},{"path":"run/export/neptune/nodes/researcher/part-00000.csv","size":16,"sha256":"78d10d88098a0edb888ed62d0a18bd780620b8d73f40cf553bada07993adff5a"},{"path":"store/STANDIN.txt","size":8,"sha256":"65019116c933294c351a8cd3c4546a26af2f93212bf717e5667033dfdb16936d"},{"path":"store/kv/item.json","size":3,"sha256":"ca3d163bab055381827226140568f3bef7eaac187cebd76878e0b63e9e442356"},{"path":"store/vectors/v.json","size":3,"sha256":"ca3d163bab055381827226140568f3bef7eaac187cebd76878e0b63e9e442356"}]}
```
The staged tree `target/package-data/run-6394382d0df697dbc0d0884225a702c1/` holds exactly these 14 files plus data-index.json.

## Risks
The bootstrap deploy also needs a data package and a committed load record (data-approval runs in --bootstrap-ecr), so D2, the store rebuild and the load record come before the Stage B bootstrap package; a data-less bootstrap image would need a ruling. collect-evidence.sh reads outside the repository by default with --phase (factory wording). Package-manifest /2 makes Phase 13 manifests unusable (intended). Hash and size batching not exercised until the first package run.
