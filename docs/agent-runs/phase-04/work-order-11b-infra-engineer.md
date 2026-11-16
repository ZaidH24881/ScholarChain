# Phase 4 work order 11b: infra-engineer (rerun of work order 11: bounded EMR smoke-run script; author only)

Owner: infra-engineer. Territory: `scripts/**`.

## Tool route (rulings-08 item 1; read first)
Use the **Read, Grep, and Glob tools** for all reading and searching. Use **Bash only for sbt commands** (you should not need any). If the Grep tool is unavailable, use Read and Glob; never fall back to shell grep, sed, awk, find, cat, head, tail, ls, or pipelines. Create and edit files only with Write and Edit. This is the designated route from the start, not a retry.

Consequence: do **not** run `bash -n` or `shellcheck` on the script in this work order. Report script syntax and security scan as "not run (rulings-08: Bash only for sbt)". The orchestrator will raise the syntax check with the human.

## Context
- The work order being rerun: `work-order-11-infra-engineer.md`. All its requirements stand (script `scripts/run-bounded-pipeline.sh`, Hadoop stage only, dry run by default, configuration not literals, bounded cost, `mapreduce.job.user.classpath.first` option, example config with placeholders, never executed).
- Findings from the previous attempt (before its refusal): `work-order-11-report.md`. Use them, but verify against the code.
- Files you will likely need: `datasets/dataset-manifest.yaml` (snapshot dates), `build.sbt` (packageJobs, assembly jar name, version), `.gitignore`, `infra/terraform/**` (placeholders only), `modules/hadoop/src/main/scala/scholarchain/hadoop/HadoopPipelineMain.scala` and `HadoopPipeline.scala`.
- `mcp__aws-docs` and `mcp__aws-api` are not connected in this session; cite `CLAUDE.md` and `prereq-01-emr-mapreduce-evidence.md` for EMR and S3 facts, and say so.
- hadoop-engineer is changing `modules/hadoop` in parallel (work order 14b: comment handling and outcome counters). The entry point's arguments are not expected to change; if you depend on anything else in that module, say so.

## Rules
- On any refusal by a hook, permission rule, or classifier: stop immediately and report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner. Do not retry in any form.
- Do not commit.

## Report
Your report contract, plus: the exact dry-run invocation deploy-engineer would use, every configuration variable name, the enforced bounds, and what the smoke run proves for each carry-over.
