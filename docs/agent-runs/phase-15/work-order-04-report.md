# Work order 04 report: infra-engineer (saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (code written; NOTHING executed or syntax-checked: bash -n and shellcheck were refused by the guard crash; edits only partly re-read). Not accepted.

Created: scripts/config/bounded-pipeline.slice.conf, scripts/config/spark-run-spec.template.json. Modified: scripts/run-bounded-pipeline.sh, scripts/config/bounded-pipeline.dev.example.conf.

## Implemented
- Slice: one hard-coded external path, pinned sha256 and bytes (conf only), in inputs_sha256. shasum-verified: slice dd7bdeba... (44,564,216 bytes), DTD 03ec35cb.... Hadoop parameters: reference.conf defaults equal the local manifest. EMR inputs are s3a URIs, so the Hadoop run ID always differs from the local one.
- Spark: --hadoop-run-id, --hadoop-snapshot, --decisions-dir; decision manifest run, snapshot and hashes checked; one cluster; spark-submit client mode; only emr-spark-8.x.
- Evidence: waits up to 900 s for the cluster to end; counters, shuffle bytes, durations (gaps between _SUCCESS times, including submission), .jhist names; Spark statistics; missing parts null. Run record schema /2 -> /3 (consumers NOT checked: search refused; reviewer must check).

## Facts
- The AWS release page for emr-spark-8.0.0 lists Spark 4.0.2 and no Hadoop application; MapReduce on it is unproven. Fallback for the Hadoop stage: emr-7.x.y, Hadoop, s3.
- Both current jars predate the prep commit (the Spark jar says Git-Dirty true): rebuild with `sbt packageJobs` at the clean prep commit.
- ER policy: run-038f... used er-v3; current code is er-v4 and cannot reproduce er-v3 (accepted 13257 vs 13222, unresolved 26586 vs 26621 mention decisions). Spark differences from run-038f... are expected from policy and must not be called nondeterminism. No local er-v4 Spark run was found.
- Hashes: Hadoop has file bytes and counters only (records carry the run ID). Spark has logicalContentHash per table; rows holding a run ID may differ.

## Human sequence (full commands in stage-commands.md when WO 13 runs; agent text preserved here)
1. `scripts/run-bounded-pipeline.sh --env dev --cost-ledger docs/agent-runs/phase-15/cost-ledger.md --terraform-outputs target/deploy/dev-terraform-outputs.json --stage hadoop --inputs scripts/config/bounded-pipeline.slice.conf --label exp-a-hadoop-001` (dry run first; then add `--execute --approval-ref releases/approvals/dev-pipeline-exp-a-hadoop-001.md`)
2. `aws s3 sync` of `_run-manifest.json`, `j07-export/match-candidates/*`, `j07-export/works/*` from `smoke/hadoop/run_id=RUN/dataset_snapshot=<tag>/` to `~/scholarchain-runs/phase-15/exp-a/dataset_snapshot=<tag>/` (read-only on S3).
3. `sbt -batch "entityResolution/runMain scholarchain.entityresolution.review.decisions.DecisionExportMain --run-root $HOME/scholarchain-runs/phase-15/exp-a/dataset_snapshot=crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13 --out-dir /Users/zaidhaidry/ScholarChain/target/er-decisions/exp-a-er-v4-adjv2 --decided-at 2026-11-17T00:00:00Z --adjudication /Users/zaidhaidry/ScholarChain/target/er-adjudication-v4-run2/adjudication-decisions.jsonl --adjudication-summary /Users/zaidhaidry/ScholarChain/target/er-adjudication-v4-run2/adjudication-summary.json --adjudication-model claude-haiku-5-5 --adjudication-scope queue:review-queue-v4.tsv --adjudication-prompt-version er-adj-prompt-v2 --adjudication-reuse-policy er-v2"` (flags from the recorded manifest; both input hashes re-verified; check REUSE_COUNTS).
4. `scripts/run-bounded-pipeline.sh ... --stage spark --hadoop-run-id RUN --hadoop-snapshot <tag> --decisions-dir target/er-decisions/exp-a-er-v4-adjv2 --label exp-a-spark-001` (dry run, then `--execute --approval-ref releases/approvals/dev-pipeline-exp-a-spark-001.md`).
Approval record: label, inputs_sha256, env, account, max_cost_usd, approved_by, approved_utc; the dry run prints the values. Commit each run record before the next run.

## Cost
Script bound about $1.92 per run (2 nodes x 2 h x 0.23 + 1.00 allowance) vs the ledger's 0.90 for both.

## Deviations (disclosed)
Several non-`Read` reads, a compound `ls`, regex searches (one on two named .tf files, not recursive), one unused scratch heredoc, `ls infra/terraform` (state file names only). Refusals 7 and 8.
