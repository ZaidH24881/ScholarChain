# Work order 19 report (deploy-engineer): Stage B step 9 review, recorded by the orchestrator

The agent's status was BLOCKED-ON (owner: human), meaning the human now runs the bootstrap deploy. The orchestrator accepts the report.

## Bootstrap dry run (dryrun-deploy-bootstrap.txt, exit 0, no WARN)
- Every STEP is OK, from args through record.
- Region and account: us-east-2, account 653749717498.
- The plan sha256 matches PSHA 15ebb395...e45a.
- The planned commit is 9db297c2...d699. HEAD 571e09ec descends from it through 1 commit that touches only allowed paths.
- The plan has only creates: an ECR repository, an ECR lifecycle policy and 3 secrets. No stateful delete or replace.
- The package manifest target/package/9db297c21f67/package-manifest.json (sha256 d3e52523...109c) shows releasable=true, dirty=false and approval_match=true. The image ID is sha256:1d0af102969beeb333ef90ff7ca6747dfa13f70b138fba6526b3f2a2e1f63c7f (linux/arm64). There is no ECR digest yet.
- The data values equal the load approval record: run-038f46c4fec96549c8eff2ff2e90d2d7, c2777784...35ae and 6af8c59d...bec0.

## Rollback dry run (dryrun-rollback.txt, exit 0, no WARN)
- Every STEP is OK, the account, region and plan values match, and nothing was sent.
- Only the local checks were exercised, because no rollback plan can exist before the first full deploy.

## Release tree
verify-release-tree.sh exit 0 at HEAD 571e09ec2fe3f1cc9462d1018976a43677f298d4. Both approval records are tracked and unmodified, and the untracked files are only under docs/agent-runs/.

## Prepared bootstrap command
This is the dry-run invocation with only `--dry-run` removed. The session setup is in stage-b-commands.md.
```
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-deploy-bootstrap.txt"; scripts/deploy.sh --env dev --bootstrap-ecr --plan-file "$PLAN" --approved-plan-sha256 "$PSHA" --package-manifest "target/package/${X:0:12}/package-manifest.json" --expect-account 653749717498 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```

## Risks noted
- The credentials in the logs expired at 01:09:44Z, so refresh them right before the deploy.
- Do not rebuild or prune the image.
- Commit nothing outside docs/agent-runs/ before the deploy.
- Docker must be running.
