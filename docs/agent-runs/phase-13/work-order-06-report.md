# Work order 06 report (documentation-engineer), as returned (condensed by the orchestrator)

STATUS: COMPLETE. FILES CREATED: `docs/reproduce.md` (edited twice after creation, same file). Nothing was executed.

The page states: "Commands verified by: the human dry runs (Phase 13) and the clean-checkout check.sh run; cloud steps first run in Phase 14/15".

Commands:
- Reads of all listed files and scripts, and `ls` link checks.
- Several `rg` searches (items 8, 10, 13, 20, 22). They were read-only, but some were not in the plain `rg -F -n` form. None was refused. The agent self-reported them.
- Two aws-docs MCP lookups: "aws login" needs AWS CLI 2.32.0 or later, from `cli-configure-sign-in.html` Prerequisites, 2026-11-21.

Link check: 22 relative links exist (checked with `ls`). The 9 anchors were derived from heading slugs and not tool-checked.

## Script-versus-report disagreements (the page follows the scripts)
1. **Docker scope.** deploy.sh also needs `docker` and a running daemon. It runs `docker image inspect` of the packaged image, and the check also runs in `--dry-run`.
2. **plan.sh executor.** The script-authority table lists infra-engineer, but in practice the human runs it, because it needs credentials.
3. **verify-release-tree.sh exit codes.** The script uses 0/2/3/4. `docs/agents.md` (WO 01) says 0/2/4 and leaves out 3. This goes to factory-engineer.
4. **collect-evidence.sh** also exits 4 on "nothing to collect".
5. **smoke-test.sh** exit codes also include 2 (bad input) and 4 (environment, Region, static key, outputs of another environment).
6. **Bootstrap step 6.** The deploy.sh header and the scripts README have the human commit the bootstrap evidence *and the deployment record*. `/deploy` step 6 says only the bootstrap evidence. This goes to factory-engineer.
7. **Pipeline approval.** `--approval-ref` is a free-text reference, checked only for its characters. No committed record is verified, unlike deploy.sh and run-experiment.sh.
8. **Clean trees.** run-bounded-pipeline.sh `--execute` and run-experiment.sh need a fully clean tree, with no `docs/agent-runs/` exception. deploy.sh and rollback.sh allow changes under `docs/agent-runs/`.

## Unverified or missing
- Docker version: pending WO 05.
- AWS CLI version: not observed.
- The installed sbt launcher version: not observed. check.sh prints `build.properties`.
- awk, curl, and shasum versions: not recorded.
- The dry-run, plan-03, package manifest, and evidence outputs do not exist yet, so the page marks them as expected.
- The clean-checkout commands are a shape only.

## Risks
- smoke-test.sh without `--terraform-outputs` runs `terraform output` on the local state. Agents must pass `--terraform-outputs` or `--api-endpoint`. No script produces a saved outputs file, and its location is undefined.
- Script repairs must be followed by a documentation update.
