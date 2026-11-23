# Work order 37: deploy-engineer, read dry run 08 and confirm readiness

Authority: the human's report (2026-11-23): "Declare READY-FOR-HUMAN-APPLY if deploy-engineer agrees." This is the work order 30 procedure (docs/agent-runs/phase-14/work-order-30-deploy-engineer.md) applied to plan 08.

## Inputs
- docs/agent-runs/phase-14/dryrun-deploy-08.txt. Read it in full.
- The expected values, from docs/agent-runs/phase-14/work-order-36-report.md:
  - Z 633efd9d4b1ebd0bec7223a785a6082e40d07392;
  - PSHA8 cdf8704e5615fc60a0322df790904ffa451408531fe7ec2a3cb4c00591e12988;
  - HEAD 11ef9c5b089dd2454740026ebc8502229b56894e;
  - manifest sha256 1f3473a00cc095ffecb324559d22bfbb543ca9d5cb3bcf8d8b666c529681dd8f;
  - image sha256:99ea83569dfc15ffcbf3cfbd72043e300f1260cc585bd9fc032196a8692b5bc2;
  - the load record's three values.

## Tasks
1. Quote and confirm each item listed in work order 30 task 1, against these values.
2. Run `scripts/verify-release-tree.sh --env dev --source-sha 633efd9d4b1ebd0bec7223a785a6082e40d07392 --plan-sha256 cdf8704e5615fc60a0322df790904ffa451408531fe7ec2a3cb4c00591e12988` once. Also run `git rev-parse HEAD` and `git status --porcelain`.
3. State AGREE or DISAGREE that deploy command C in work-order-36-report.md is ready.
4. Use Read, and single-pattern `rg -F` only. Do not run deploy.sh or any human-only script, any AWS command, or read a .tfplan or state file. If a command is refused, do not retry it.
