# Work order 30: deploy-engineer, read dry run 07 and confirm readiness

Authority: the human's report (2026-11-23): "Declare READY-FOR-HUMAN-APPLY if deploy-engineer agrees." This is the work order 24 procedure applied to plan 07.

## Inputs
- docs/agent-runs/phase-14/dryrun-deploy-07.txt. Read it in full with `Read`.
- The expected values, from docs/agent-runs/phase-14/work-order-29-report.md:
  - Z d2018e63ecc6dcbfd64734ec2e8ea3ecb6de832f;
  - PSHA7 3ae45c822e89d29bd14d22623a8eb1c5a7b6363a09e9fda3ac909b660f59f880;
  - HEAD 1ce00e6c08fbc50704cc63941df40fd537d3d0d0;
  - manifest sha256 24101d374b5273cecce5230e34a3228216a6f4a24a84c5f3a535b83e8bc22632;
  - image sha256:cbad29540c473f3e3abc03061799e47338b217602147a507a80a48f2f2ca232e;
  - the load record's three values.

## Tasks
1. From the log, confirm each of these and quote the line:
   - profile credential mode;
   - region and account;
   - plan sha256 = PSHA7;
   - release tree OK with dev-3ae45c822e89.md;
   - package manifest and image values as expected, releasable, git_sha Z;
   - data-approval matching;
   - every local STEP OK, with the AWS, push and apply steps marked DRY-RUN and no FAIL;
   - any WARN, quoted;
   - the RESULT dry-run line and exit=0.
2. Run `scripts/verify-release-tree.sh --env dev --source-sha d2018e63ecc6dcbfd64734ec2e8ea3ecb6de832f --plan-sha256 3ae45c822e89d29bd14d22623a8eb1c5a7b6363a09e9fda3ac909b660f59f880` once. Also run `git rev-parse HEAD` and `git status --porcelain`.
3. State AGREE or DISAGREE that deploy command C in work-order-29-report.md is ready, with your reasons.
4. Do not run deploy.sh or any human-only script, any AWS command, or read a .tfplan or state file. Use `Read`, and single-pattern `rg -F` only. If a command is refused, do not retry it.
