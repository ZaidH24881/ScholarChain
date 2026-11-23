# Phase 14 prep interfaces (orchestrator, 2026-11-21)

Binding for work orders 05 to 13. These names and formats are fixed so that parallel owners agree. If one cannot work, stop and report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator`; do not rename anything. Authority: `human-rulings.md` (D1 to D12; the E1 ruling; interpretation notes I1 to I7).

## 1. Local data inputs (human-produced, under the repository-root build scratch `target/`)
- `target/spark-graph-p14/run_id=<run-id>/`: the D2 v3.1 regeneration (a NEW directory; `target/spark-graph-p8` is never modified).
- `target/rag-store-p14/`: the rebuilt vector stand-in (E1 point 4), seeded from a copy of the p8 embedding cache; `target/rag-store-p8` is never modified.
- `target/er-decisions/slice-er-v3-adjv2/`: the ER decisions, unchanged (read only).

## 2. Image data layout (read-only in the container)
```
/opt/scholarchain/app.jar
/opt/scholarchain/prompts/                  copy of the repository prompts/ directory
/opt/scholarchain/data/data-index.json      the data index (section 3)
/opt/scholarchain/data/run/                 run root subset: _run-manifest.json, _run-summary.json,
                                            export/manifests/*.json, export/neptune/**,
                                            export/load/dynamodb/**, export/load/s3-vectors/**
/opt/scholarchain/data/store/               the rebuilt vector stand-in serving subset
/opt/scholarchain/data/er/                  _decision-manifest.json, researcher-decisions/**
```
Ruling (orchestrator, 2026-11-21, golden cross-check): in `run/export/manifests/` only non-dot `*.json` files are baked (Option A); the Spark `.crc` sidecars there are not baked. Under `export/neptune/**` and `export/load/**`, every regular file is baked, `.crc` and `_SUCCESS` included. The verifier still accepts any file the index lists.
Not baked: `export/parquet/**`, the embedding cache, embedding-work. (Owners may report that a listed subtree is not read by `LocalRuntime.open`; keep it in or out consistently in package.sh and the verifier, and say which.) Writable at runtime: `/tmp/scholarchain/audit` only.

## 3. Data index `data-index.json`
UTF-8 JSON, keys in this order, files sorted by `path` (byte order), no trailing whitespace, one final newline:
```
{"schemaVersion":"scholarchain-data-index-v1","runId":"<run-id>","loadManifestSha256":"<64 hex>","files":[{"path":"run/export/manifests/dynamodb.json","size":123,"sha256":"<64 hex>"}, ...]}
```
- `path` is relative to `/opt/scholarchain/data/`, uses `/`, has no `.` or `..` segment, and never names `data-index.json` itself.
- `loadManifestSha256` (I1) = the sha256 of the text made of one line per file `run/export/manifests/*.json`, sorted by path, each line `<sha256 hex lowercase><two spaces><path>\n` (the `shasum -a 256` line format).
- `dataIndexSha256` = the sha256 of the exact bytes of `data-index.json`.
- package.sh writes it (with `jq -c` or equivalent, deterministic); the service verifies against it; both must agree byte for byte on the recipe. Tests use a tiny fixture tree.

## 4. Serving configuration (core keys; env bindings)
| Key | Env | Default |
|---|---|---|
| `services.runtime.serving-backend` (`image-standin` \| `aws`) | `SCHOLARCHAIN_SERVING_BACKEND` | `image-standin` |
| `services.runtime.image-standin.data-root` | `SCHOLARCHAIN_DATA_ROOT` | `/opt/scholarchain/data` |
| `services.runtime.image-standin.audit-root` | `SCHOLARCHAIN_AUDIT_ROOT` | `/tmp/scholarchain/audit` |
| `services.runtime.prompts-dir` | `SCHOLARCHAIN_PROMPTS_DIR` | `/opt/scholarchain/prompts` in the image (the local default stays `prompts`; owner decides how) |
| the key rag reads for the synthesis model (`runtime.llm.model-id` today) | `SCHOLARCHAIN_SYNTHESIS_MODEL_ID` (already set by Terraform) | `claude-haiku-5-5` |

`aws` returns a typed "not implemented until Track 2" and the service goes unready (503). CLI flags (`--run-root --store --audit --er-decisions --prompts-dir`) keep working for local runs.

## 5. Startup verification (E1 point 1c)
`image-standin` startup: read `data-index.json`; refuse a bad schema, a path outside the root, a missing or extra file (walk the tree), a size or sha256 mismatch, or a `loadManifestSha256` that does not recompute; then run `LocalRuntime.open` (its count, hash, and COMPLETE checks). Any failure: unready (503), one log line naming the failing path and reason, never file content. Success: `/readyz` 200 when the existing checks pass. Owner of the verifier: storage-engineer (`modules/storage`, for example `scholarchain.storage.local.DataIndexVerifier`); services calls it.

## 6. Package manifest additions (package.sh)
New flags: `--data-run <run-id>`, `--data-run-root <dir>`, `--data-store <dir>`, `--data-er <dir>` (all four required together; absent means no data: the image has an empty data root and the package is not releasable for deploy). New manifest object:
```
"data": {"run_id": "...", "load_manifest_sha256": "...", "data_index_sha256": "...", "file_count": N, "total_bytes": N, "approval_record": "releases/approvals/dev-load-<run-id>.md", "approval_match": true|false}
```
plus the image digest (already recorded). `releasable` is true only when the tree is clean AND the approval record exists, is committed at HEAD and unmodified, and its three values equal the manifest's. When the record is absent or differs, package.sh prints `RESULT data_run_id=... load_manifest_sha256=... data_index_sha256=...` so the human can write it (I3).
Staging: package.sh copies exactly the indexed files into `target/package-data/<run-id>/` and builds with `docker build --build-context scholarchain-data=target/package-data/<run-id> ...`. The Dockerfile declares `FROM scratch AS scholarchain-data` as the empty default stage so `sbt dockerLocal` still builds without data.

## 7. Load approval record `releases/approvals/dev-load-<run-id>.md` (human-owned, D10)
One `key: value` per line, parsed like the existing approval records (`_sc_record_value`): `run_id`, `load_manifest_sha256`, `data_index_sha256`, `env: dev`, `approved_by`, `approved_utc`. deploy.sh refuses (exit 4) when the package manifest's `data` values differ, the record is missing, or it is not committed and unmodified. The release-tree rule is unchanged: the load record is committed BEFORE package.sh and plan.sh (I3).

## 8. Terraform values (infra)
`query_cpu = 512`, `query_memory = 3072` (or the existing variable names), health-check grace period omitted (ruling G1 superseded the 300 s), `query_max_count = 1`, T1 (drop `depends_on = [module.workflow]` from module `runtime`), T2 (output `loader_security_group_id`), D6 (drop the PutAutoTerminationPolicy tag condition, scoped to this account and region's clusters, note in `infra/terraform/docs/iam-review.md`), env `SCHOLARCHAIN_SERVING_BACKEND=image-standin`. No new resource: plan count stays 173 (bootstrap 5, full 168).

## 9. Release records (D9, D10; constitutional)
`releases/deployments/*.json`, `releases/pipeline-runs/*.json`, `releases/load-runs/*.json`: generated (script-written). `releases/deployments/*.md`: deploy-engineer (the deployment report). `releases/approvals/**`: human (unchanged).
