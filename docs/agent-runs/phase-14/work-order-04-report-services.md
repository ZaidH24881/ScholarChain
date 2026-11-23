# Work order 04 report: service-engineer part (final report, saved by the orchestrator; command list summarized)

STATUS: BLOCKED-ON (human: estimate above the about-8-hour cap, human-rulings.md D1)
OWNER: service-engineer. No file changed; no sbt; no AWS.

Bottom line: services part about 8.5 h; Track 1 total about 13.5 h (range 11.5-16 h), above the cap: escalate.

COMMANDS RUN: 24 read-only steps. Item 9 (`jq -c` with parentheses in the filter on export/manifests/dynamodb.json) REFUSED: "Blocked: Executing 'target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7/export/manifests/dynamodb.json' is denied: it is not an approved script location." Not retried; facts taken from core source instead. See refusals.md row 4.

## Q1 Inputs
`--run-root` about 163 MB (manifests, export/neptune, export/load/dynamodb, `_run-manifest.json` when ER is given; parquet and load/s3-vectors not needed) (LocalRuntime.scala:245-247, 256; Main.scala:203-208). `--store` whole 124 MB, read-only wrappers; its vector pointers must name the served run (LocalRuntime.scala:259-267, 303-321, 88-96). `--er-decisions` optional, 315 MB (whole directory; storage measured the slice at 157 MB). `--audit` the only writable input. `--prompts-dir` 184 KB. The four inputs must be disjoint (LocalRuntime.scala:228-236). Total about 287 MB without ER, about 602 MB with. S3 via gateway endpoint (network/main.tf:216-222). Recommends omitting ER: `forResearcher` is `Unavailable` on real data anyway (phase-09/work-order-03-report.md:25).

## Q2 Checksums
Per table `fileContentHash` (TableContentHash), rowCount, fileCount, logicalContentHash (LoadManifest.scala:180-187, 215-219; ExportIds.scala:149-166); `runManifestHash` (LoadManifest.scala:669); manifests themselves unpinned; ER checked (LocalErDecisions.scala:105-132); stand-in and prompts none. Proposed: `load-stores.sh --upload-only` also uploads `_upload-index.json` (every key, size, sha256); the service pins the index sha256 by config (value recorded in the human's `releases/approvals/dev-load-<run-id>.md`), checks it, every object's size and sha256, every table's fileContentHash and fileCount, and the run id; then LocalRuntime.open's own checks.

## Q3 Memory and startup
Measured 816 MB without ER, 1,132 MB with ER (`-Xmx2g`) (phase-09/work-order-02-report.md:18; work-order-03-report.md:27-29). 1024 MiB task does not fit. 512/2048 tight without ER; recommended 512 CPU / 3072 MiB. Startup about 1.5-3 min; synchronous fetch, verify, open, serve.

## Q4 Design (services)
Config keys (domain): `services.runtime.serving-backend` (`s3-standin` | `aws`, default `s3-standin`), `.s3-standin.{bucket, prefix, run-id, index-sha256, local-root, max-download-bytes, download-timeout-ms}`, env `SCHOLARCHAIN_SERVING_BACKEND`, `SCHOLARCHAIN_STANDIN_BUCKET`, `_PREFIX`, `_RUN_ID`, `_INDEX_SHA256`. `StandinFetch` via existing `S3ObjectStore.get` and `AwsClients.s3`, GetObject only, path-traversal refusal, size and sha256 checks, bounded bytes and deadline. Main selector: `aws` is "not implemented until Track 2" and unready; any fetch failure uses the existing unready fallback (Main.scala:171-175). Readiness unchanged (Composition.scala:182-190). Prompts copied into the image at /opt/scholarchain/prompts (build-engineer) with the default path set (service). Tests with `InMemoryObjectStore` and a small fixture.

## Q5 Effort
service about 8.5 (fetch 2.5, selector 1, readiness and prompts 0.5, tests 3, repairs 1.5); domain 1.5-2; build 0.5; infra 1.5-2.5 (query role GetObject on the artifacts prefix, today only reports overflow and semantic-context, identity/main.tf:327-343; env; 512/3072; index writing in load-stores.sh; fresh plan); storage 0-1 (optional streaming); rag 0. Total about 13.5 (11.5-16).

Risks: run-id coupling (if the v3.1 regeneration changes the run id, rag-store-p8 must be rebuilt; possible Voyage call); audit records only in /tmp (lost on stop); 3 GiB task cost; open at 0.5 vCPU unmeasured; shared selector with Track 2.
