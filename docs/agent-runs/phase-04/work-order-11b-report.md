# Phase 4 work order 11b: infra-engineer report (summary recorded by orchestrator)

STATUS: COMPLETE (authoring only). No refusals. No Bash calls; Grep and Glob were unavailable, so only Read, Write, and Edit were used. The script was never executed. Not source or build files for control rule 11 (no Scala/sbt change).

## Files created
- `scripts/run-bounded-pipeline.sh`
- `scripts/config/bounded-pipeline.dev.example.conf` (CHANGE_ME placeholders; named `.conf` because `.env*` paths are secret paths)
- `scripts/config/bounded-pipeline.inputs.conf` (committed sample inputs and snapshot dates)

## Validation
fmt/validate/plan: not applicable (no Terraform). Script syntax and security scan: **not run** (rulings-08: Bash only for sbt). Unconfirmed construct: `readonly -a NAME=(...)` under macOS bash 3.2.

## Invocation (deploy-engineer)
Dry run (default, no AWS call): `scripts/run-bounded-pipeline.sh --env dev --stage hadoop --config scripts/config/bounded-pipeline.dev.conf`. Execute: add `--execute --approval-ref <human approval record>`. Carry-over 2 rerun: add `--user-classpath-first`.

## Behavior and bounds
- `--env dev` only; `--stage hadoop` only (other stages exit 3). Strict mode, greppable `[run-bounded-pipeline]` markers, every command printed resolved.
- Config parsed as allowlisted KEY=VALUE (never sourced), pattern-checked; `--execute` refuses CHANGE_ME, a dirty tree, an account mismatch, an existing run prefix. Uploads use `put-object --if-none-match '*' --expected-bucket-owner` (never overwrite or delete).
- Run prefix `s3://<bucket>/<prefix>/run_id=<run ID>/dataset_snapshot=<tag>/`, run ID generated up front as `run-<32 hex>`.
- One transient cluster, `--auto-terminate`, step concurrency 1, two command-runner steps (jar copy, `hadoop jar` HadoopPipelineMain), `ActionOnFailure=TERMINATE_CLUSTER`.
- Hard bounds: 1 primary + 1–2 core on allowlisted xlarge types; step timeout 300–7200 s (default 3600); max runtime 900–10800 s (default 5400), after which the script terminates only the cluster it created; inputs only from `datasets/samples/`, ≤ 1,048,576 bytes; cost estimate ≤ `SC_COST_CAP_USD` ≤ 25 USD (rate supplied by the human).
- Approval checklist printed in both modes. Read-only post-run checks: step status, logs, `_run-summary.json`, `j07-export/`.
- Carry-over 1: `RESULT carry-over-1 PROVEN|NOT PROVEN`; fallback by `SC_EMR_RELEASE_LABEL=emr-7.x.y` (switches defaults to applications=Hadoop and `s3`). Carry-over 2: user-classpath-first off by default so a conflict is observable; `--user-classpath-first` sets `-D mapreduce.job.user.classpath.first=true` and `HADOOP_USER_CLASSPATH_FIRST=true`.
- S3: `s3a://` for job and `hadoop fs` paths, `s3://` for AWS CLI, per CLAUDE.md and prereq-01 (no docs lookup possible).

## Configuration variable names
SC_AWS_ACCOUNT_ID, SC_AWS_REGION, SC_PIPELINE_BUCKET, SC_PIPELINE_PREFIX, SC_EMR_RELEASE_LABEL, SC_EMR_APPLICATIONS, SC_JOB_URI_SCHEME, SC_EMR_PRIMARY_INSTANCE_TYPE, SC_EMR_CORE_INSTANCE_TYPE, SC_EMR_CORE_INSTANCE_COUNT, SC_EMR_SUBNET_ID, SC_EMR_LOG_URI, SC_EMR_SERVICE_ROLE, SC_EMR_INSTANCE_PROFILE, SC_EMR_SECURITY_CONFIGURATION, SC_EMR_STEP_TIMEOUT_SECONDS, SC_EMR_MAX_RUNTIME_SECONDS, SC_POLL_INTERVAL_SECONDS, SC_EMR_LOCAL_JAR_DIR, SC_USER_CLASSPATH_FIRST, SC_S3_KMS_KEY_ARN, SC_COST_USD_PER_INSTANCE_HOUR, SC_COST_CAP_USD, SC_PROJECT_TAG, SC_HADOOP_JAR; inputs: SC_INPUT_DBLP, SC_INPUT_DBLP_DTD, SC_INPUT_OPENALEX_WORKS, SC_INPUT_OPENALEX_AUTHORS, SC_INPUT_CROSSREF, SC_INPUT_ORCID, SC_SNAPSHOT_DBLP, SC_SNAPSHOT_OPENALEX, SC_SNAPSHOT_CROSSREF, SC_SNAPSHOT_ORCID; AWS_PROFILE read by the CLI.

## Assumptions and risks (abridged)
- Unverified until the smoke run: Spark-only application selection installs the `hadoop` client and hadoop-mapred; S3A instance-profile credentials; whether the DBLP DTD is read through the Hadoop FileSystem API from `s3a://`.
- Depends on HadoopPipelineMain arguments, `HadoopPipeline.snapshotTag`, output layout, `j07-export`, `_run-summary.json` (work order 14b should not change these).
- The filled `bounded-pipeline.dev.conf` must not be committed; `.gitignore` entry for `scripts/config/bounded-pipeline.*.conf` (keeping `.example.conf` and `inputs.conf`) is a build-engineer item.
- Approved-environment list mirrored as a literal in the script.
