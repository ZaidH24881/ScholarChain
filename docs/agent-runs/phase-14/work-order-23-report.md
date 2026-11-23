# Work order 23 report (deploy-engineer): Stage C step 5 and the full-deploy commands, recorded by the orchestrator

The agent's status was BLOCKED-ON (owner: human), meaning the human now runs the dry run. Accepted.

## Release-tree check
verify-release-tree.sh exit 0. Output:
```
[verify-release-tree] HEAD 77159aeb0e98c8e02129e97255a7b0645f62320d descends from the planned commit 0aef78df98a47db4023bcf6f85a7f19ab6f19e4b through 1 commit(s) that touch only docs/agent-runs/ and releases/approvals/dev-348afc237ffd.md
RESULT release tree OK: env=dev head=77159aeb0e98c8e02129e97255a7b0645f62320d source_git_sha=0aef78df98a47db4023bcf6f85a7f19ab6f19e4b plan_sha256=348afc237ffd4508e9ac02ac23639111d4c985308a4c0affebeae65f3a68abbd approval_record=releases/approvals/dev-348afc237ffd.md account=653749717498 approved_by=Zaid Haidry approved_utc=2026-11-23T02:25:56Z
```
The agent's report holds the full output.

## Evidence checks
- **plan-summary-03.txt:** matches the recorded values: PSHA3; git sha Y, not dirty, source_git_clean true; image tag Y; account 653749717498 and region us-east-2; add=168 change=0 destroy=0 with 0 stateful; normalized digest 2c49d200f05a...bc32; plan file infra/terraform/plans/dev-03-0aef78df98a4.tfplan.
- **Credential mode:** plan.sh does not write it to the summary files. The human's plan log (20261123T022140Z-plan-full-03.txt, line 9) shows `[plan] credential mode: profile (scholarchain-process)`. That log also ends with the matching plan sha256 and counts, and exit=0.
- **Package manifest:** sha256 d0cf95a4409cf894c944ebae61846bb1d9f234dd15271c01aeeb7b6945ffe397; releasable true, dirty false, approval_match true, git_sha Y. Image ID sha256:2f64528b99f8907e90f289e5491280b02c5207d5b1034320d2f0b8f448aa8830, linux/arm64. The data values equal the load approval record, which is tracked and unmodified.

## Prepared commands
These are the profile-mode preamble A, dry run B, deploy C, record list D and failure rule E, as given in the agent's report and in the orchestrator's message to the human. Command C is the dry-run B command with `--dry-run` removed and nothing else changed. It is recorded here verbatim, as work order 24 asked:
```
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-deploy-03.txt"; scripts/deploy.sh --env dev --plan-file "$PLAN" --approved-plan-sha256 "$PSHA3" --package-manifest "target/package/${Y:0:12}/package-manifest.json" --expect-account 653749717498 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```

Refusals: rows 32-34.
