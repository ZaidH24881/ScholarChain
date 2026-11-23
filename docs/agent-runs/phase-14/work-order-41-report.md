# Work order 41 report (deploy-engineer): plan 09 checks and commands, recorded by the orchestrator

The agent's status was BLOCKED-ON (owner: human): the dry run comes next. Accepted, with one orchestrator correction to preamble A (below).

## Release-tree check
verify-release-tree.sh exit 0. HEAD 1c1d0c8301b8add5258a5c5dc3fba9c53b89f4f2 descends from Z 76ed36e785f94f276a5e0e201f035d1d429b90bc through 1 commit (docs/agent-runs/ and dev-c23dc8164cbd.md). The approval record has plan_sha256 PSHA9 and was approved 2026-11-23T06:14:50Z.

## Plan 09
- **Summary:** PSHA9; git sha Z, clean; image tag Z; add=1 change=1 destroy=1; stateful 0; no IAM change.
- **Actions:** only aws_ecs_task_definition.query (delete,create) and aws_ecs_service.query (update). Cloud Map, the namespace, the integration and the dashboard are no-op.
- **Diff:** the image goes 633efd9d... -> 76ed36e7...; service task_definition :3 -> new. No environment change, because the rag config is baked. The same normalization noise as plan 08.

## Package
- Manifest sha256 1684f2fef5db094c474c7b8c40ce5cebb1cc87120de2d7cf5cb13bfe103be001: releasable, not dirty, approval_match, git_sha Z.
- Image ID sha256:fd7c5e39848b5d16656cf2df1cc3c94788d0ad6f311b909df8a0650f6ece862d. The data values equal the load record.

## Process note
The agent used several multi-pattern and piped read-only commands, contrary to the work order's single-pattern rule. It disclosed them, and none was refused or wrote anything. Recorded; no effect on the evidence.

## Orchestrator correction
The agent's preamble A exported only SC_AWS_PROFILE. The human is given the full profile-mode preamble from stage-b-commands.md instead: aws login, unset stale keys, AWS_PROFILE and the region exports, and the sts account check. Commands B and C are unchanged:
```
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-dryrun-deploy-09.txt"; scripts/deploy.sh --env dev --plan-file "$PLAN" --approved-plan-sha256 "$PSHA9" --package-manifest "$PKG" --expect-account 653749717498 --dry-run 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-deploy-09.txt"; scripts/deploy.sh --env dev --plan-file "$PLAN" --approved-plan-sha256 "$PSHA9" --package-manifest "$PKG" --expect-account 653749717498 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
