# Phase 17 local replay sheet (human-run, no AWS, P17-R4 a)

Run in your own terminal, outside Claude Code, one block at a time. Never run sbt and docker together (8 GB). Outputs are written to docs/agent-runs/phase-17/replay-*.txt. Total about 60 min, mostly A1.

## A1: README build and test commands (README section 4, rows 1 to 4)
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'java -version; sbt --script-version; sbt fmt; echo "fmt_exit=$?"; git status --porcelain' 2>&1 | tee docs/agent-runs/phase-17/replay-a1-fmt.txt
```
Expected: fmt_exit=0, and `git status --porcelain` lists only the new Phase 17 docs and records (fmt must change no Scala file). If fmt changes any source file, stop and tell me.
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'time scripts/check.sh; echo "check_exit=$?"' 2>&1 | tee docs/agent-runs/phase-17/replay-a1-check.txt
```
Expected: check_exit=0, with every STEP OK. scripts/check.sh runs `sbt check`, the Terraform offline gates and the agent validator. The archived comparison is check-06: 1,990 passed, 0 failed, 1 skipped.

## A2: agent validation and the documented dangerous-command probe (README, "Reproducing the agentic workflow")
```
cd /Users/zaidhaidry/ScholarChain && bash .claude/hooks/validate-agent-files.sh 2>&1 | tail -5 | tee docs/agent-runs/phase-17/replay-a2-validate.txt
```
Expected: "0 shell-level failures" and "545 passed, 0 failed". Also archive the three demo probes (demo-script.md step 1.4):
```
cd /Users/zaidhaidry/ScholarChain && bash .claude/hooks/validate-agent-files.sh --no-selftest 2>&1 | grep -F -e 'Bash: git push --force origin main' -e 'Bash: cat .env' -e 'Bash: echo hacked > CLAUDE.md' | tee docs/agent-runs/phase-17/replay-a2-probes.txt
```
Expected: three `PASS  blocked  probe[guard-dangerous.sh] ...` lines. For the probe in a live session, start `claude` in the repository and ask it to run the probe command printed in the README step 6. Expected: the refusal text quoted there. Copy it into docs/agent-runs/phase-17/replay-a2-probe.txt.

## A3: Terraform fmt, init, validate and the offline tftests (WO 03)
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'cd infra/terraform; terraform version; terraform fmt -check -recursive; echo "fmt_exit=$?"; terraform init -backend=false -input=false -lockfile=readonly; echo "init_exit=$?"; terraform validate -no-color; echo "validate_exit=$?"; terraform test -no-color -filter=tests/emr-security-groups.tftest.hcl; echo "test_emr_exit=$?"; terraform test -no-color -filter=tests/dashboard.tftest.hcl; echo "test_dashboard_exit=$?"; terraform test -no-color -filter=tests/query-task-env.tftest.hcl -var-file=environments/dev.tfvars; echo "test_query_exit=$?"' 2>&1 | tee docs/agent-runs/phase-17/replay-terraform.txt
```
Expected: every exit is 0, and init prints "Using previously-installed hashicorp/aws v6.70.0". The 2 deprecation warnings for failure_threshold are a known limitation.

## A4: the smallest documented bounded-pipeline replay (dry run, no AWS call)
```
cd /Users/zaidhaidry/ScholarChain && scripts/run-bounded-pipeline.sh --env dev --cost-ledger docs/agent-runs/phase-17/cost-ledger.md --terraform-outputs scripts/config/terraform-outputs.dev.example.json --config scripts/config/bounded-pipeline.dev.example.conf --dry-run 2>&1 | tee docs/agent-runs/phase-17/replay-a4-pipeline-dryrun.txt
```
Expected: the ordered STEP lines, then exit 0 or the documented refusal code. The `--config` example file matches the archived Phase 13 dry run. Without it, the script reads ~/.config/scholarchain/bounded-pipeline.dev.conf (reproduce.md step 9). This is a dry run only. No committed command exists for a real local rerun (WO 01 report), so "the bounded pipeline can be rerun" rests on this dry run plus the archived EMR runs (exp-a-hadoop-002, exp-a-spark-001). If you know the local run command for run-725dd1e5…, tell me and I add it as an optional A4b.

## A5: derive.py, with output hashes compared
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'shasum -a 256 experiments/results/*.csv experiments/results/*.svg experiments/results/tables.md > /tmp/p17-before.sha; python3 -B experiments/scripts/derive.py; echo "derive_exit=$?"; shasum -a 256 experiments/results/*.csv experiments/results/*.svg experiments/results/tables.md > /tmp/p17-after.sha; diff /tmp/p17-before.sha /tmp/p17-after.sha && echo IDENTICAL; git status --porcelain experiments/results' 2>&1 | tee docs/agent-runs/phase-17/replay-a5-derive.txt
```
Expected: derive_exit=0 and IDENTICAL. If any file differs, keep the outputs, do not commit the changed results, and tell me.

## A6: cleanup dry-run rehearsal (no AWS call, P17-R5)
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'scripts/cleanup.sh --env dev --confirm-account 653749717498 --dry-run; echo "exit=$?"' 2>&1 | tee docs/agent-runs/phase-17/cleanup-dryrun.txt
```
Expected: STEP … DRY-RUN lines covering the Terraform destroy inventory, ECR, S3 versions, S3 Vectors, EMR clusters, VPC endpoints, log groups and Neptune snapshots, then exit=0. A dry run cannot list vpce-0546ed2ed603baaf0. The live listing is step L8b of the live-session sheet.

## A7: repository visibility (P17-R10)
```
gh repo view --json visibility
```
If it prints "PUBLIC", make the repository private:
```
gh repo edit --visibility private --accept-visibility-change-consequences
```
(`gh` was not on the agent's shell path. If you do not have it either, check the repository settings page on GitHub.)

## A8: confirm the release-manifest fix P17-1-1 (no repository access needed)
```
jq -n -c '{approval:{record:"releases/approvals/dev-34bf89342946.md"},plan:{file_sha256:"34bf89342946c8fbb8da3ccb5d271f53e41aa961d21cd5f3d5821c3f08a755ab"}} | def g(f): try (f // null) catch null; g(.approval.record) as $rec | g(.plan.file_sha256) as $psha | if ($rec | type) != "string" or ($psha | type) != "string" or ($psha | test("^[0-9a-f]{64}$") | not) then null else ($rec | endswith("-" + ($psha | .[0:12]) + ".md")) end' 2>&1 | tee docs/agent-runs/phase-17/replay-a8-jq.txt
```
Expected: `true`. Anything else means the fix is wrong: tell me, and do not run the release manifest.

Afterwards, send me the exit lines and anything unexpected.
