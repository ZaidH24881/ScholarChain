# Work order 08: code-reviewer (Phase 13 review, round 1, P13-R14)

Owner: code-reviewer (read-only). Phase 13. Orchestrator, 2026-11-21.

Read first: `docs/agent-runs/phase-13/prompt.md` (the work order, the gate, P13-R1 to P13-R14), `human-rulings.md` (Q1 to Q4; binding), `standing-instructions.md`, and `common-rules.md`.

Then read every work-order report in `docs/agent-runs/phase-13/`: `work-order-01-report-and-diff.txt` (holds the constitutional diff), `-02-report.md`, `-03-report.md`, `-04-report.md`, `-05-report.md`, `-06-report.md`, and the WO 07 summary below. Also read `check-evidence.txt`, `collect-evidence-pointer.md`, `refusals.md`, and `package-manifest.json`.

## Phase 13 change set (from `git status --porcelain`)

Modified:
- `.claude/agents/deploy-engineer.md`, `.claude/commands/deploy.md`, `.claude/commands/rollback.md`
- `.claude/hooks/lib-policy.sh`, `.claude/hooks/validate-agent-files.sh`
- `docs/agents.md`
- `infra/terraform/README.md`, `infra/terraform/docs/infra-design.md`
- `modules/storage/docs/storage-contract.md`
- `scripts/README.md`, `scripts/check.sh`, `scripts/cleanup.sh`, `scripts/deploy.sh`, `scripts/lib/common.sh`, `scripts/package.sh`, `scripts/plan.sh`, `scripts/rollback.sh`, `scripts/run-bounded-pipeline.sh`, `scripts/smoke-test.sh`

New:
- `docs/reproduce.md`
- `experiments/README.md`, `experiments/manifests/example-query-load.json`, `experiments/schema/experiment-manifest.schema.json`
- `scripts/archive-evidence.sh`, `scripts/collect-evidence.sh`, `scripts/run-experiment.sh`, `scripts/verify-release-tree.sh`
- `scripts/config/terraform-outputs.dev.example.json`
- `evidence/20261121T095648Z-7fcb210ff858/` (generated)

No `*.tf` or `*.tfvars` change is expected. Confirm it by reading `infra/terraform/**` for anything that contradicts plan-02's 173 creates.

WO 07 (infra-engineer) set mode 755 on the four new scripts and added an executable-bit gate to the `shell-syntax` step of `check.sh`. The orchestrator's check-02 run confirms `RESULT top-level scripts executable: 12` and all gates passed: 1809 tests, 0 failed, 1 skipped, 472 s.

## Review the whole change set

Scripts must be read in full; `scripts/lib/common.sh` is the core. Report verified findings only, each with `file:line`, severity (blocker, major, minor), the owning agent, and a concrete fix. Check at least:

1. **Strict mode and error handling.** `set -Eeuo pipefail`, the ERR traps, subshell and pipeline pitfalls (for example `local x=$(cmd)` masking failures, and `|| true` swallowing gates), and the fail-fast order in `check.sh` (P13-R6).
2. **Timeouts (P13-R10).** Every `aws` and `terraform` call goes through the timeout helper. Look for any direct call. Check that the portable `sc_timeout` is correct: exit code, kill escalation, and the child process tree.
3. **Retry safety.** Only idempotent reads and idempotent puts are retried, attempts are bounded, there is backoff, and every retry is logged. Nothing creates, deletes, or applies inside a retry. The ECR push and archive put idempotency logic is sound.
4. **Secret leakage.** No script prints or reads a secret value. The API key is redacted in dry runs and logs. collect-evidence exclusions and the secret screen work, and the screen never prints matched text. No real account ID is in the committed files: check `terraform-outputs.dev.example.json`, the docs, and the example manifest.
5. **Approval bypasses (P13-R3, Q1, P13-R9).** Can `deploy.sh` or `rollback.sh` apply anything without all of these?
   - the clean-tree plan;
   - the sha256 equal to `--approved-plan-sha256`;
   - the committed, unmodified approval record at the right name and content;
   - the release-tree rule exactly as in Q1 (only `docs/agent-runs/` and that one approval file in descendant commits);
   - account and region equal to expected;
   - a releasable package manifest matching the plan SHA.
   
   Look for path tricks (symbolic links, `..`, renames, merges, other files under `releases/approvals/`), TOCTOU between check and apply, and bootstrap-mode gaps: the bootstrap plan may hold only ECR, its lifecycle policy, and the 3 secret containers.
   - Does `run-experiment.sh` refuse every not-approved, uncommitted, modified, or mismatched manifest, and enforce the $8 cap and the remaining budget?
   - Does `run-bounded-pipeline.sh` keep its cap, budget, and clean-tree gate? WO 06 notes that its `--approval-ref` is free text, not a verified record. Judge this against the work order and the rulings.
6. **Dry-run purity (P13-R2).** Trace every `--dry-run` path in `deploy.sh`, `rollback.sh`, `run-bounded-pipeline.sh`, `run-experiment.sh`, `archive-evidence.sh`, `cleanup.sh`, and `smoke-test.sh`. A dry run must reach no `aws`, `curl`, `docker push`/`login`, or network-capable `terraform` call, and every network helper must be guarded. Check that the CLAUDECODE refusal comes first in each human-only script, in every mode.
7. **plan.sh normalized digest (P13-R4).** Is it deterministic for the same commit, env, and account? Check unknown handling, key order, and sensitive values (hashed only, never printed). Does it really exclude timestamps? Does `--plan-number` refuse an overwrite? Does `--target ecr-bootstrap` now add exactly the 3 secret containers?
8. **package.sh (P13-R5).** The dirty tag and the not-releasable flag; the dirty rule (changes under `docs/agent-runs/` are not counted; this is open question 1 for the human); the Docker daemon check (exit 3); sequential builds; the manifest content. Can `deploy.sh` be fooled by a hand-edited manifest? Does it check the image ID locally?
9. **check.sh (P13-R6).** Every work-order item 1 gate is present in the documented order. Check whether the "contract validation" and "schema validation" claims are true. It must work from a clean clone: no dependence on untracked or ignored files. It needs no credentials.
10. **Local state (Q3).** Backups happen after every apply (deploy, rollback) and before the destroy (cleanup), with modes 600/700. Only the path and sha256 are printed. No agent-run script reads state. `smoke-test.sh` without `--terraform-outputs` reads the state through `terraform output` (WO 06 risk). Judge whether agent-run paths can do that.
11. **cleanup.sh.** The inventory includes the Project-tag fallback. The preserve policy downloads `reports/` before the buckets are emptied. The confirmation is documented.
12. **Constitutional diff (WO 01).** It is confined to R2, R3/Q1, R5, R8/Q2, R11/Q4, and the B16-2 text. The ownership precedence is correct. `verify-release-tree.sh` exit codes are consistent with `docs/agents.md` (WO 06 disagreement 3). The `/deploy` bootstrap step 6 mentions committing the deployment record (WO 06 disagreement 6). The probes really test what they claim. Any change beyond the authorized scope is a finding that needs escalation.
13. **Consistency of `docs/reproduce.md` with the scripts.** Check every command line, flag, environment variable name, exit code, and evidence path against the scripts, and every approval-record template against what `deploy.sh` and `run-experiment.sh` parse.
14. **Experiment schema and example (WO 03).** Read them and verify the fields that the guard refused to machine-check: the consts, enums, patterns, `resource_limits` types and bounds, `parameters`, and `metrics`. Check that the jq validator in `common.sh` mirrors the schema (the approval `oneOf`, bounds, file-name equality). Also cover WO 03 open questions 2 and 4.
15. **storage-contract.md (WO 02).** It is accurate against the code and the Terraform.
16. **Gate items** (prompt.md "Gate"): for each, say whether the change set can meet it, and what still depends on the human (dry runs, plan-03, clean-checkout run).

Also give your view on each open question for the human in the WO 01, WO 03, WO 04, and WO 06 reports. Mark it as advice, not a finding.

Return `APPROVE` or `REQUEST_CHANGES` with the verified findings table (id `B08-n` style with the prefix `P13-1-`), and the evidence for each finding (`file:line` quotes).
