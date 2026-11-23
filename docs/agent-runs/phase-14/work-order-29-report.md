# Work order 29 report (deploy-engineer): plan 07 checks and commands, recorded by the orchestrator

The agent's status was BLOCKED-ON (owner: human): the dry run comes next. Accepted.

## Release-tree check
verify-release-tree.sh exit 0. HEAD 1ce00e6c08fbc50704cc63941df40fd537d3d0d0 descends from Z d2018e63ecc6dcbfd64734ec2e8ea3ecb6de832f through 1 commit (docs/agent-runs/ and dev-3ae45c822e89.md only). The approval record shows plan_sha256 PSHA7, account 653749717498, region us-east-2, approved 2026-11-23T03:35:11Z.

## Plan 07
- **Summary:** PSHA7; git sha Z with source_git_clean true; image tag Z; add=2 change=1 destroy=1; stateful 0; no IAM change; normalized digest d472ac34...29db6. The plan log, line 9, shows profile credential mode.
- **Actions:** a dashboard create; an aws_ecs_task_definition.query replace (image 0aef78df... to d2018e63...); an aws_ecs_service.query in-place update (task_definition only).
- **Unchanged:** aws_service_discovery_service.query and aws_apigatewayv2_integration.query are both no-op, so F2 holds. The other 170 entries are all no-op.

## Package
- Manifest sha256 24101d374b5273cecce5230e34a3228216a6f4a24a84c5f3a535b83e8bc22632: releasable, not dirty, approval_match true, git_sha Z.
- Image ID sha256:cbad29540c473f3e3abc03061799e47338b217602147a507a80a48f2f2ca232e, arm64.
- The data values equal the load record, which is tracked and unmodified.

## Prepared commands
Dry run B:
```
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-dryrun-deploy-07.txt"; scripts/deploy.sh --env dev --plan-file "$PLAN" --approved-plan-sha256 "$PSHA7" --package-manifest "target/package/${Z:0:12}/package-manifest.json" --expect-account 653749717498 --dry-run 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Deploy C, only after READY-FOR-HUMAN-APPLY:
```
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-deploy-07.txt"; scripts/deploy.sh --env dev --plan-file "$PLAN" --approved-plan-sha256 "$PSHA7" --package-manifest "target/package/${Z:0:12}/package-manifest.json" --expect-account 653749717498 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
The preamble A, the record list D and the failure rule E are as given to the human.

Refusal: row 38.
