# Work order 53: deploy-engineer, read dry run 10 and confirm readiness

Authority: the human's report (2026-11-23): "Declare READY-FOR-HUMAN-APPLY if deploy-engineer agrees." The procedure is that of work order 37 (docs/agent-runs/phase-14/work-order-37-deploy-engineer.md and work-order-30-deploy-engineer.md), applied to plan 10.

## Inputs
- docs/agent-runs/phase-14/dryrun-deploy-10.txt. Read it in full.
- Expected values (docs/agent-runs/phase-14/work-order-51-report.md and work-order-52-report.md):
  - Z f159038ac0d18570b83b1dd23da1d3289c827b0a;
  - PSHA10 d345c92675da9f2aaa9a0e02a4ff14895d1f50880783c2ca202c5d571c6fed56;
  - HEAD 40d85d9af366f1c7684427a1e5a66d0ef01d5a6f;
  - manifest target/package/f159038ac0d1/package-manifest.json (human-recorded sha256 starts 66a4b0c5);
  - image sha256:7f6053df9c0c26dddba87220c4fba128592d5cd52d0679ebf0eb513ff28c3732;
  - the load record's three values.
- Human notes:
  - The first dry-run attempt failed with "local tag ... does not exist" while Docker was starting. The retry passed; the log is the retry.
  - The human accidentally ran an extra package.sh at HEAD 40d85d9a (image tag 40d85d9a..., manifest target/package/40d85d9af366/). It is unused.

## Tasks
1. Quote and confirm each item of work order 30 task 1 against these values. In particular, the log must name target/package/f159038ac0d1/package-manifest.json and image 7f6053df..., not the 40d85d9a package. Quote the manifest sha256 the log prints and compare it with 66a4b0c5.
2. Say whether the extra 40d85d9a package can affect deploy C. Base this on deploy.sh's text: which manifest and local tag it pushes. Also say whether the extra build could have changed the f159038a image, by comparing the image ID in the dry-run log with work order 51's value.
3. Run `scripts/verify-release-tree.sh --env dev --source-sha f159038ac0d18570b83b1dd23da1d3289c827b0a --plan-sha256 d345c92675da9f2aaa9a0e02a4ff14895d1f50880783c2ca202c5d571c6fed56` once, exactly as written: no cd prefix, no echo suffix, no redirect. Report its output.
4. State AGREE or DISAGREE that deploy C in work-order-52-report.md is ready.
5. Use Read and single-pattern `rg -F` only, with no pipes. Do not run deploy.sh or any human-only script, any AWS command, or read a .tfplan or state file. If a command is refused, do not retry it.
