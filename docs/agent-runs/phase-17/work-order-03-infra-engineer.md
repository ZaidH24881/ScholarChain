# Work order 03 (infra-engineer): release-manifest script, Terraform checks, plan 04, cleanup commands

Rules: docs/agent-runs/phase-17/common-rules.md. Estimate 1.5 h. No AWS calls in this work order: no read-only verbs either, because the human runs every AWS command. No terraform plan or apply.

## 1. scripts/release-manifest.sh (new, human-run, P17-R6)
Local only: no AWS, no network, no docker, no sbt. Strict mode and STEP markers in the style of the other scripts. Refuse when CLAUDECODE is set, like the other human-only scripts. It is not in the script-authority table, so no tool call may run it. Record that in its header. `--help` and `--dry-run` print what it would read and write. Inputs:
- `--commit <40-hex>`, which must equal `git rev-parse HEAD`, and a clean tree (`git status --porcelain` empty), else exit 4.
- `--check-log <path>`: the human's clean-clone `sbt clean check` log (C1). Parse the test totals (passed, failed, ignored or skipped, total) from the sbt summary lines. Exit 4 if failed is not 0 or no total is found.
- `--out-dir releases` (default).
Reads from committed files only:
- the image digests of deploys 01 to 03 from releases/deployments/dev-20261124T025700Z-1bcef4f79814.json, dev-20261124T080114Z-28185d37c89b.json, and dev-20261124T095237Z-8ba39db96a7c.json (03 is final). List the earlier deployment JSONs as history. Plan sha256s, normalized digests, and approval records from those JSONs and releases/approvals/dev-*.md (sha256 of each approval file).
- the dataset snapshots from datasets/dataset-manifest.yaml (each source: name, snapshot, checksum fields as present). The run IDs: run-038f46c4fec96549c8eff2ff2e90d2d7 (releases/load-runs/*.json) and the EMR runs (releases/pipeline-runs/*.json, with status).
- the prompt and schema versions under prompts/** (path, version field if present, sha256 of each file).
- the model IDs: claude-haiku-5-5 and voyage-4-lite with the embedding model version ems1-8904872500bf63ee. Take both from the config or prompt files where they are defined and record the source path. If a value is not found, exit 4 and name it. Never hardcode a value without checking it against a source.
- the evidence directories evidence/*/SHA256SUMS (sha256 of each SHA256SUMS file, and whether it verifies: run `shasum -a 256 -c` inside the directory).
- the deliverable documents: sha256 of README.md, docs/*.md except agents.md, reports/final-report.md, experiments/results/summary.md, evaluation.md, evaluation-summary.md, and docs/agents.md, CLAUDE.md, .claude/settings.json, .mcp.json.
Writes releases/release-manifest.json (sorted keys, schema_version 1, generated_utc) and releases/release-manifest.md (a Markdown rendering of the same data). It prints the sha256 of both. A run with the same commit and check log produces the same content except generated_utc.
Check with `bash -n` and `shellcheck`, and record the exit codes. You do not run the script.

## 2. Terraform checks (replay, P17-R4 a)
Run in infra/terraform: `terraform fmt -check -recursive`, `terraform init -backend=false` (only if it needs no network beyond the provider cache; if it needs downloads, do not run it, and give it to the human), and `terraform validate`. Record the exit codes. Name the offline tftest files with `find infra/terraform -name '*.tftest.hcl'`, or with an `ls` of named directories. Give the exact `terraform test` command for each, and say whether it is offline (mock providers). Do not run terraform test if it could reach AWS. Mark it A3 for the human instead.

## 3. Commands for the human (put them in your report)
- **A3**: the fmt, validate, and test commands above, with tee to docs/agent-runs/phase-17/replay-terraform.txt.
- **A6**: the cleanup.sh dry-run against dev, from the script's usage: `scripts/cleanup.sh --env dev --confirm-account <id> --dry-run`, with the account ID taken from the committed records, and tee to docs/agent-runs/phase-17/cleanup-dryrun.txt. Say what the output should list (Terraform destroy inventory, ECR, S3 versions, vector indexes, EMR clusters, log groups, vpce-0546ed2ed603baaf0).
- **L8**: the read-only plan 04 against the deployed environment with scripts/plan.sh (exact flags from its usage, phase 17, output under docs/agent-runs/phase-17/plan-*-04.txt), and the expected result: 0 to add, 0 to change, 0 to destroy against deploy 03's commit 8ba39db. Say what drift would be acceptable and explainable (for example the desired count of the graph service after F, Phase 15 carry-forward), and how the human compares the normalized digest with deploy 03.
- **C2**: the release-manifest command.
- **C4**: the real teardown command (cleanup.sh, not dry-run), and the read-only post-teardown inventory commands (aws CLI describe, list, and get, in us-east-2 with the scholarchain profile): Neptune clusters, ECS services, NAT gateways, VPC endpoints (including vpce-0546ed2ed603baaf0), EMR clusters in non-terminated states, S3 buckets, S3 Vectors buckets, DynamoDB tables, ECR repositories, Secrets Manager secrets, log groups, Elastic IPs. Each with tee to docs/agent-runs/phase-17/post-teardown-inventory.txt. Give the expected empty results.

## Report
Return the report in the work order format. Include: the file written, `bash -n` and shellcheck results, the terraform results, the tftest list, the commands above, and the carry-forwards (for example a script-authority row for release-manifest.sh, and `generated` ownership for releases/release-manifest.*).
