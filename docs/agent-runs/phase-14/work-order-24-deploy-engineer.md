# Work order 24: deploy-engineer, read dry run 03 and confirm readiness for the full deploy

Authority: the human's Stage C report (2026-11-23): "Declare READY-FOR-HUMAN-APPLY if deploy-engineer agrees." P14-R0 applies.

## Inputs
- docs/agent-runs/phase-14/dryrun-deploy-03.txt, the human-recorded log. Read it in full with `Read`.
- docs/agent-runs/phase-14/work-order-23-report.md, for the expected values: Y 0aef78df98a47db4023bcf6f85a7f19ab6f19e4b, PSHA3 348afc237ffd4508e9ac02ac23639111d4c985308a4c0affebeae65f3a68abbd, manifest sha256 d0cf95a4409cf894c944ebae61846bb1d9f234dd15271c01aeeb7b6945ffe397, image ID sha256:2f64528b99f8907e90f289e5491280b02c5207d5b1034320d2f0b8f448aa8830, and the load record values.

## Tasks
1. From the log, confirm each of the following and quote the line:
   - `credential mode: profile (scholarchain-process)`;
   - region us-east-2 and account 653749717498;
   - the plan sha256 equals PSHA3;
   - release tree OK with dev-348afc237ffd.md, at HEAD 77159aeb or a descendant touching only allowed paths;
   - package manifest releasable, git_sha Y, with the image ID and labels matching;
   - data-approval matching the load record (all three values);
   - every local STEP OK, with the AWS, push and apply steps marked DRY-RUN and no FAIL;
   - no WARN, or each WARN quoted;
   - the RESULT dry-run line and exit=0.
2. Run `scripts/verify-release-tree.sh --env dev --source-sha 0aef78df98a47db4023bcf6f85a7f19ab6f19e4b --plan-sha256 348afc237ffd4508e9ac02ac23639111d4c985308a4c0affebeae65f3a68abbd` once more, with `git rev-parse HEAD` and `git status --porcelain` as supporting evidence. Report the exit code and the RESULT line.
3. State AGREE or DISAGREE that command C in work-order-23-report.md (the deploy without `--dry-run`, otherwise identical) is ready for the human to run, with your reasons. Do not run it.
4. Do not run deploy.sh or any human-only script, any AWS command, or read a .tfplan file. If a command is refused, do not retry it. Use `Read` for files and single-pattern `rg -F` only.
