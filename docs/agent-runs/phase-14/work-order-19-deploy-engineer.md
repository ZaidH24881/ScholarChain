# Work order 19: deploy-engineer, read the Stage B step 9 dry runs and prepare the bootstrap deploy command

Authority: the human's Stage B report (2026-11-23), "Have deploy-engineer read them and confirm READY-FOR-HUMAN-APPLY with the exact bootstrap command". Execution model P14-R0. Deploy procedure: /deploy, first-deploy bootstrap variant.

## Inputs (human-recorded)
- The two dry-run logs, both exit 0. Read each one in full with `Read`.
  - docs/agent-runs/phase-14/dryrun-deploy-bootstrap.txt: "RESULT dry run complete (bootstrap-ecr): every local check passed; nothing was sent or applied".
  - docs/agent-runs/phase-14/dryrun-rollback.txt: "RESULT dry run complete (rollback): every local check passed; nothing was sent or applied".
- Release tree: X = 9db297c21f67016ca607793905fc491c5515d699; PSHA = 15ebb395dee9de6f70906719d032ef29d9766e5943c9698574a673fefe0ae45a; NN = 01. The approval record is releases/approvals/dev-15ebb395dee9.md.
- Work order 18 (docs/agent-runs/phase-14/work-order-18-report.md): verify-release-tree.sh exited 0 at HEAD 571e09ec2fe3f1cc9462d1018976a43677f298d4.
- The bootstrap plan: add=5 change=0 destroy=0 (an ECR repository, an ECR lifecycle policy and 3 Secrets Manager secret containers).
- The load approval record: releases/approvals/dev-load-run-038f46c4fec96549c8eff2ff2e90d2d7.md. Read only its three pinned values.
- The command list: docs/agent-runs/phase-14/stage-b-commands.md, for the bootstrap step and the log path convention ~/scholarchain-runs/phase-14/.

## Tasks
1. From the dry-run logs, confirm all of the following and quote the supporting lines:
   - every STEP is OK;
   - account 653749717498 and region us-east-2;
   - the plan sha256 equals PSHA, and source_git_sha equals X;
   - the package manifest is releasable, with its data values (run_id, load_manifest_sha256, data_index_sha256) equal to the load approval record;
   - the image digest, if the log shows one;
   - nothing was sent or applied.

   Flag any WARN line verbatim.
2. Run `scripts/verify-release-tree.sh --env dev --source-sha 9db297c21f67016ca607793905fc491c5515d699 --plan-sha256 15ebb395dee9de6f70906719d032ef29d9766e5943c9698574a673fefe0ae45a` once more at the current HEAD. Report its exit code and RESULT line. Run `git rev-parse HEAD` and `git status --porcelain` as supporting evidence.
3. If both checks pass, prepare the exact bootstrap command the human will run outside Claude Code:
   - start from the dry-run invocation recorded in dryrun-deploy-bootstrap.txt and stage-b-commands.md, with `--dry-run` removed and nothing else changed;
   - include `--env dev`, `--approved-plan-sha256 <PSHA>` and the releasable `--package-manifest`;
   - tee the output to a file under ~/scholarchain-runs/phase-14/.

   Also list what the human must record afterwards: the exit code, the RESULT lines, the generated deployment record path (`releases/deployments/dev-*.json`) to commit, and the target/deploy/dev-terraform-outputs.json presence. Then list the Stage C steps that follow (the three secret puts in the S1 stdin form, then the full plan), referenced from stage-b-commands.md and not retyped.
4. Do not run deploy.sh or any human-only script in any form, run any AWS command, or read a plan file. If a check fails, stop and report verbatim (control rule 12).
5. Report: STATUS, the quoted evidence, the verify result, the exact command, and the record-afterwards list.
