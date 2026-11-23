# Work order 23: deploy-engineer, Stage C step 5 (release-tree check for plan 03) and the full-deploy commands

Authority: the human's Stage C report (2026-11-23): "Run step 5 ..., then have deploy-engineer prepare the exact normal-mode dry-run and deploy commands (profile mode)." Also P14-R0, ruling C1 (human-rulings.md) and /deploy (the normal deploy).

## Human-recorded values
- Y (source_git_sha) = 0aef78df98a47db4023bcf6f85a7f19ab6f19e4b.
- Package at Y: releasable=true; image scholarchain-dev-services:0aef78df98a4...; manifest target/package/0aef78df98a4/package-manifest.json (sha256 d0cf95a4...).
- Plan NN = 03: PSHA3 = 348afc237ffd4508e9ac02ac23639111d4c985308a4c0affebeae65f3a68abbd; add=168 change=0 destroy=0; stateful 0; `credential mode: profile (scholarchain-process)`. Its normalized digest 2c49d200... is identical to the void plan 02.
- The approval record releases/approvals/dev-348afc237ffd.md is committed. It is human-owned: read only.
- The human-recorded plan summary is docs/agent-runs/phase-14/plan-summary-03.txt; plan-output-03.txt and plan-normalized-03.txt sit beside it. These are text files and may be read. Never read the .tfplan file.

## Tasks
1. Run exactly this, once: `scripts/verify-release-tree.sh --env dev --source-sha 0aef78df98a47db4023bcf6f85a7f19ab6f19e4b --plan-sha256 348afc237ffd4508e9ac02ac23639111d4c985308a4c0affebeae65f3a68abbd`. Report the exit code and the full output verbatim. Also run `git rev-parse HEAD` and `git status --porcelain` as supporting evidence. If the exit code is not 0, stop (control rule 12).
2. Read plan-summary-03.txt. Confirm, quoting the lines, and report any mismatch with the human-recorded values:
   - the sha256 equals PSHA3;
   - git sha Y with source_git_clean true;
   - the image tag is Y;
   - account 653749717498 and region us-east-2;
   - add=168 change=0 destroy=0, with 0 stateful deletes or replacements;
   - the credential mode line;
   - the plan file path.
3. Read the package manifest target/package/0aef78df98a4/package-manifest.json. It is not a plan file. Confirm:
   - releasable true, dirty false, approval_match true;
   - git_sha equals Y;
   - its data values equal the load approval record releases/approvals/dev-load-run-038f46c4fec96549c8eff2ff2e90d2d7.md (read only its three pinned values).
4. If tasks 1-3 pass, prepare the exact human commands (normal mode, no `--bootstrap-ecr`):
   - The session preamble from docs/agent-runs/phase-14/stage-b-commands.md, "Stage C from ruling C1 onward" (`SC_AWS_PROFILE=scholarchain-process`), with Y, PSHA3 and PLAN filled in.
   - The dry run: `scripts/deploy.sh --env dev --plan-file <plan 03> --approved-plan-sha256 <PSHA3> --package-manifest target/package/0aef78df98a4/package-manifest.json --expect-account 653749717498 --dry-run`. Check the exact flags against the deploy.sh usage and header text, which you may read. Tee the output to ~/scholarchain-runs/phase-14/.
   - What the dry-run log must show: every STEP OK, `credential mode: profile (scholarchain-process)`, plan sha256, release tree, releasable package with data-approval matching, the RESULT dry-run line, and exit=0.
   - The real deploy: the identical command without `--dry-run`. Mark it to be run only after the orchestrator has read the dry-run log and declared READY-FOR-HUMAN-APPLY. Give the expected duration (Neptune 15-25 minutes) and warn not to interrupt it.
   - What to record after the deploy: the exit code, every RESULT line, the state backup line, the ECR digest, the deployment JSON path (schema /3 with credential_mode), the presence of target/deploy/dev-terraform-outputs.json, and the "next" line. Then the agent smoke check that follows (`scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json`, agent-run, env mode, no paid query) and the Stage D items, referenced but not retyped.
   - P14-R8: on any failure during the apply, stop, collect the logs and send them to the orchestrator. No rerun, no rollback and no manual fix before a ruling.
5. Do not run deploy.sh or any human-only script in any form, run any AWS command, or read a plan file.
6. Report: STATUS, the verbatim verify output, the quoted evidence, the commands, and the record list.
