# Phase 4 work order 11: infra-engineer (bounded EMR smoke-run script for the Hadoop pipeline; author only)

Owner: infra-engineer. Territory: `scripts/**` for this work order. Write the script; never run it.

## Context
- Infrastructure carry-overs in `docs/agent-runs/phase-04/prereq-rulings.md`:
  1. The first EMR smoke run must prove that a Hadoop job jar runs on `emr-spark-8.0.0`; fallback is EMR 7.x for the Hadoop jobs.
  2. Possible scala-library classpath conflict between the bundled 2.13.16 and the cluster MapReduce classpath; candidate fix `mapreduce.job.user.classpath.first`.
- Evidence: `prereq-01-emr-mapreduce-evidence.md`, `prereq-02-report.md` (the Hadoop job jar bundles scala-library 2.13.16 and scala3-library_3 unshaded; Hadoop is Provided).
- Hadoop entry point (from `work-order-09-report.md`): main class `scholarchain.hadoop.HadoopPipelineMain`, arguments `--run-id`, `--output-root`, `--input-root`, `--dblp-dtd`, `--dblp`, `--openalex-works`, `--openalex-authors`, `--crossref`, `--orcid`, `--snapshot SOURCE=date` (repeatable). It refuses existing output. Read `modules/hadoop/src/main/scala/scholarchain/hadoop/HadoopPipelineMain.scala` for exact argument forms; do not change it.
- Jar: built by `sbt packageJobs`, output `modules/hadoop/target/scala-3.3.7/scholarchain-hadoop-assembly-<version>.jar`.
- Bounded inputs: the committed samples under `datasets/samples/**` (DBLP excerpt and DTD, OpenAlex, Crossref, ORCID), snapshots from `datasets/dataset-manifest.yaml`.
- No Terraform exists yet (`infra/terraform` has only placeholders). The script must not assume Terraform outputs exist; take every resource name from configuration.

## Script
Write `scripts/run-bounded-pipeline.sh`. This name is already in the script-authority table (executor `deploy-engineer` only, `--env` required), so no constitutional change is needed. For this work order it implements only the Hadoop stage (for example `--stage hadoop`); Spark stages come later and must be refused clearly until implemented.

Requirements:
- Bash strict mode, no interactive prompts, greppable step markers, `--env <name>` required and checked against the approved environments (`dev`).
- **Dry run by default.** Without an explicit `--execute` flag it only prints every AWS command it would run, with resolved values, and exits 0. Execution mode refuses a dirty Git tree and records the Git SHA.
- **Configuration, not literals:** account, Region, S3 bucket and prefix, EMR release label (default `emr-spark-8.0.0`, overridable to an EMR 7.x label for the fallback), instance types and counts, subnet, log URI, service and instance-profile roles, and the step timeout come from a committed example config with `CHANGE_ME` placeholders and/or environment variables. No account IDs, bucket names, or ARNs in the script. No secrets.
- **Bounded cost:** one transient cluster with a small fixed instance count and a documented hard maximum the script enforces, `--auto-terminate` after the step, step failure action that terminates the cluster, an idle-timeout or maximum-runtime guard, and tags (project, environment, run ID, Git SHA).
- **Steps:** upload the jar and the bounded sample inputs to a run-scoped prefix that contains the run ID and dataset snapshot (refuse if it already exists; never delete or overwrite S3 data); one `command-runner.jar` step running `hadoop jar` on the job jar with main class `scholarchain.hadoop.HadoopPipelineMain`; an option to set `mapreduce.job.user.classpath.first=true` (carry-over 2), off or on by a documented default you justify; after the step, read-only fetch of step status and the job counters/log location, and a check that `j07-export` exists under the run prefix.
- **S3 access** uses `s3://` paths for EMR steps as appropriate to Hadoop on EMR, and the report states what the release guide says about EMRFS on `emr-spark-8.0.0` (CLAUDE.md: EMRFS is not available there; S3A is used). Look this up with `mcp__aws-docs` if available; it is currently not connected in this session, so say so and cite what you rely on.
- Prints the human approval checklist (account, Region, release label, instance counts, estimated cost bound) before any execution.
- Add a short committed example config file under `scripts/` (for example `scripts/config/bounded-pipeline.dev.example.env`) with placeholders only.

## Validation
- Run `bash -n` and, if installed, `shellcheck` on the script. Do not execute the script in any mode.
- If any command is refused by a hook, permission rule, or classifier, stop that line of work immediately and report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner (control rule 12). Do not retry in another form.
- No Terraform plan is needed for this work order; report the plan fields as "not applicable (no Terraform change)".
- Edit files only with Write and Edit. Do not commit.

## Report
Use your report contract. Also list: the exact dry-run invocation deploy-engineer would use, every configuration variable name, the enforced bounds, and what the smoke run proves for each carry-over.
