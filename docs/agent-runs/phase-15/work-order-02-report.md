# Work order 02 report: infra-engineer (saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (code written; NOTHING executed: no bash -n, shellcheck, self-test or chmod). Not accepted.

Created: scripts/load-stores.sh (NOT executable yet; check.sh's syntax gate fails until chmod 755), scripts/lib/test-evidence-screen.sh, scripts/lib/test-load-stores.sh. Modified: scripts/lib/common.sh, scripts/collect-evidence.sh, scripts/check.sh (gates 7d, 7e).

## load-stores.sh
- Steps: guard, args, tools, outputs, approval, budget, stage, region, credentials, account, neptune, upload-{inventory,(main),verify,record}, load-{preflight,run-task,wait,logs,record}, verify-{preflight,run-task,wait,logs,record}, result. Exit codes 0 to 4.
- run-task override: taskRoleArn = role_arns.loader_task; container `query`; command `load-stores --run-id <id> --export-prefix s3://<graph bucket>/<graph prefix>load/<id>/export/ --stores neptune,dynamodb,s3-vectors` (verify: `verify-stores --run-id <id>`); env LOADER_ROLE_ARN, POLL_INTERVAL_MS=5000, MAX_STATUS_POLLS=360 (bounded flags; load wait 7200 s, verify wait 900 s).
- `--cost-ledger` required; `--cost-estimate-usd` default 1.00; `--data-index` optional.
- Approval: the data index (sha256 6af8c59d..., matches the record) and every export file against it.
- Records in releases/load-runs/: `<env>-<run>.json` (COMPLETE only, write-once), plus .upload-, .verify- and .attempt-<utc> variants (failures recorded with reason).

## Assumptions to confirm (WO 07, WO 09)
1. Success value `LOAD_RESULT status=COMPLETE`; export prefix ends with `/`; log stream `query/query/<task-id>`.
2. verify also runs under the loader role.
3. Cache objects are uploaded decoded from the local `.obj` envelope with metadata `sc-format=embedding-cache-entry-v1`; names starting `.` or `_` are verified but not uploaded.
4. Neptune CSVs at graph/load/... vs Terraform's graph/neptune-staging/: the bulk-load role must be able to read whichever prefix the loader passes.

## Risks
- Upload is `aws s3 cp --recursive --no-overwrite`. That it sends If-None-Match is from the agent's memory (unverified); guarded by a listing before and an ETag check after. Reviewer to judge against section 5 "conditional puts".
- The evidence name allowlist is empty: reports whose path contains key/token/secret/credential are listed as EXCLUDED.
- Hard links to secret files are not detected.

Refusals 9 to 12 (refusals.md). Compound read-only Bash calls (disclosed).
