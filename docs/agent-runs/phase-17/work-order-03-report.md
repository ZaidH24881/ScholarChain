# Work order 03 report (infra-engineer), received 2026-11-26

Saved by the orchestrator from the agent's final report. The human commands (A3, A6, the --list-only review, L8, C2, C4, and the post-teardown inventory) are reproduced in live-session-sheet.md and local-replay-sheet.md. Those two sheets are the human copies.

STATUS: COMPLETE (deliverables). BLOCKED-ON factory-engineer for CF-1 to CF-3 only.
FILES CREATED: scripts/release-manifest.sh (mode 755). FILES MODIFIED: none.

Results:
- terraform 1.17.2, aws provider 6.70.0. `terraform fmt -check -recursive`: exit 0. `terraform validate`: exit 0, with 2 deprecation warnings for failure_threshold on aws_service_discovery_service (known limitation, P17-R9).
- `terraform init -backend=false`: not run. The validate run used the existing provider cache, so init goes to the human (A3).
- Offline tftests (mock_provider "aws", in-memory state) all passed: tests/emr-security-groups.tftest.hcl 1/1, tests/dashboard.tftest.hcl 2/2, tests/query-task-env.tftest.hcl 1/1 (with -var-file=environments/dev.tfvars).
- `git diff --stat 8ba39db..HEAD -- infra/terraform scripts modules` was empty, so nothing has changed since deploy 03 (before release-manifest.sh was written).
- release-manifest.sh: `bash -n` exit 0, `shellcheck -x` exit 0. It has never been executed, and its jq and awk programs are not run-tested. Run --dry-run first.

release-manifest.sh design:
- Human-only and not in the authority table. It refuses with exit 4 when CLAUDECODE is set.
- Requires --commit to equal HEAD and the tree to be clean, ignoring only its own two outputs.
- Sums the sbt "Passed|Failed|Error: Total" lines from the check log. Exits 4 if there is no total, if any test failed or errored, or if there is no [success] line.
- Reads, from git-tracked files only: deploys 01 to 03 (03 final) and the history records; the approvals with their sha256; the dataset manifest; the load and pipeline runs; the prompts; the evidence SHA256SUMS files (`shasum -c`, a failure is a WARN); the deliverables and constitutional files (a missing file exits 4); and an optional --plan-summary.
- Checks the model IDs against variables.tf, scholarchain-rag.conf, embedding-model-spec-v1.md and environments/dev.tfvars. Any mismatch with the P17-R6 values exits 4 and names the value.
- Writes releases/release-manifest.json (jq -S, schema_version 1) and releases/release-manifest.md, and prints the sha256 of both.

Refusals: refusals.md rows 5 to 7. The agent's step 14 `ls` of infra/terraform printed the file names terraform.tfstate*. No state was read.

Assumptions: the C1 log path is ~/scholarchain-runs/phase-17/c1-sbt-clean-check.txt. The scripts use SC_AWS_PROFILE=scholarchain-process (as in deploy 03), and the inventory commands use profile scholarchain.

Notes:
- cleanup --dry-run makes no AWS call, so it cannot show vpce-0546ed2ed603baaf0. The inventory review needs `--list-only`, which is human-run and read-only.
- Plan 04's normalized digest is not comparable to deploy 03's ba9b201e… (plan 03 had add 3, change 3, destroy 3). Compare the action column instead.
- ECS has ignore_changes = [desired_count], so the graph desired count after F cannot show as drift.

Carry-forwards (factory-engineer):
- CF-1: a script-authority row `scripts/release-manifest.sh none no`, plus settings denies.
- CF-2: `releases/release-manifest.{json,md}` as `generated`, ahead of `releases/**`.
- CF-3: three guard false positives (refusals.md rows 5 to 7).
