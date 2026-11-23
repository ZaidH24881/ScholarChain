# Work order 36 report (deploy-engineer): plan 08 checks and commands, recorded by the orchestrator

The agent's status was BLOCKED-ON (owner: human): the dry run comes next. Accepted.

## Release-tree check
verify-release-tree.sh exit 0. HEAD 11ef9c5b089dd2454740026ebc8502229b56894e descends from Z 633efd9d4b1ebd0bec7223a785a6082e40d07392 through 1 commit (docs/agent-runs/ and dev-cdf8704e5615.md). The approval record has plan_sha256 PSHA8 and was approved 2026-11-23T04:57:37Z.

## Plan 08
- **Summary:** PSHA8; git sha Z with source_git_clean true; image tag Z; add=1 change=1 destroy=1; stateful 0; no IAM change.
- **Actions:** only aws_ecs_task_definition.query (delete,create) and aws_ecs_service.query (update). Cloud Map, the namespace, the integration and the dashboard are no-op.
- **Diff lines:**
  - `SCHOLARCHAIN_EMBEDDING_MODEL_VERSION: "CHANGE_ME" -> "ems1-8904872500bf63ee"`;
  - image `...:d2018e63...` -> `...:633efd9d...`;
  - normalization noise inside the same replace (hostPort, systemControls, volumesFrom, tags, the tmp volume).

## Package and local check
- **Manifest** sha256 1f3473a00cc095ffecb324559d22bfbb543ca9d5cb3bcf8d8b666c529681dd8f: releasable, not dirty, approval_match, git_sha Z. Image ID sha256:99ea83569dfc15ffcbf3cfbd72043e300f1260cc585bd9fc032196a8692b5bc2. The data values equal the load record.
- **F4 local check log:** a /tmp volume (no tmpfs); the audit dir owned by 10001; uid 10001; read-only root; ready=true, startupMs 200615; readyz 200; peak 2359660544.

## Readiness timing
- deploy.sh verify: `aws ecs wait services-stable` (1200 s script timeout; the CLI waiter's own default is about 600 s), then tag, running count, digest, and /healthz 200. /healthz answers before ready, so readiness is proven only by the smoke test's /readyz (default wait 300 s).
- **Orchestrator check:**
  - The query task definition has no container healthCheck (single-pattern rg shows only comments).
  - health_check_grace_period_seconds is omitted (G1).
  - A deployment circuit breaker is configured.

  So nothing kills a task during its ~200 s data verification. The breaker acts only on tasks that stop.

## Prepared commands
Dry run B:
```
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-dryrun-deploy-08.txt"; scripts/deploy.sh --env dev --plan-file "$PLAN" --approved-plan-sha256 "$PSHA8" --package-manifest "$PKG" --expect-account 653749717498 --dry-run 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Deploy C, only after READY-FOR-HUMAN-APPLY:
```
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-deploy-08.txt"; scripts/deploy.sh --env dev --plan-file "$PLAN" --approved-plan-sha256 "$PSHA8" --package-manifest "$PKG" --expect-account 653749717498 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Preamble A adds `PKG=target/package/${Z:0:12}/package-manifest.json` and checks for HEAD 11ef9c5b.

Refusal: row 46.
