# Phase 14 Stage B: human command list (from the committed prep to READY-FOR-HUMAN-APPLY)

Prepared by deploy-engineer (read-only), checked and saved by the orchestrator, 2026-11-22. Order fixed by the pre-rulings: commit the prep, D2, cache-only rebuild, package (index values, load record, releasable package), local container check, prices, bootstrap plan and approval, release-tree check, dry runs. Orchestrator corrections to the agent's draft are marked [orch].

Run everything in your own terminal, outside Claude Code, from `/Users/zaidhaidry/ScholarChain`. Every log goes to `~/scholarchain-runs/phase-14/` (P14-R9), never into the repository.

## Hard rules
- **JVM and Docker:** steps 2, 3 (sub-steps 2, 3, 5), 4c and 5 each run alone: no other sbt, Metals or IntelliJ sbt server, `docker build`, or running container (8 GB RAM).
- **Commit hazard:** package (4c) and the plan (7) must both run at the same commit X. Commit NOTHING between 4b and the plan-approval commit in step 7, not even under `docs/agent-runs/`; otherwise deploy.sh refuses (exit 4, package SHA differs from the plan's source SHA). The step 7 commit may include all `docs/agent-runs/` evidence.
- **Keep the image:** do not prune Docker images or rebuild between 4c and Stage C (the dry run and the deploy need the exact packaged image).

## Session preamble (every new terminal)
```
cd /Users/zaidhaidry/ScholarChain
[ -z "${CLAUDECODE+x}" ] && echo OK-not-claude-code
mkdir -p -m 700 ~/scholarchain-runs/phase-14
set -o pipefail
L=~/scholarchain-runs/phase-14
RUN=run-038f46c4fec96549c8eff2ff2e90d2d7
R=target/spark-graph-p14/run_id=$RUN
"$JAVA_HOME/bin/java" -version      # must report 17
```
Recording form: `F="$L/$(date -u +%Y%m%dT%H%M%SZ)-<name>.txt"; <command> 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"` (with pipefail, `exit=` is the script's own code).

## (1) Commit the prep
```
git status --porcelain --untracked-files=all     # review: every path is prep you intend to commit
git add -A
git commit -m "Phase 14: Stage A prep"
git status --porcelain --untracked-files=all     # must print nothing
P=$(git rev-parse HEAD); echo "$P"
```
Stop if any unrecognized or secret-looking path appears before `git add`. [orch] The commit includes the constitutional diff (CLAUDE.md, docs/agents.md, .claude/**; list in section 10 of the READY report); committing it does not ratify it: it takes effect only after your ratification at the gate and a fresh session. Note that hooks load live, so the new denies (for example `*.tfplan`) already apply.

## (2) D2: v3.1 regeneration (no paid call; about 4-7 min; runs alone)
```
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-p8-hashes-before.txt"; shasum -a 256 target/spark-graph-p8/run_id=$RUN/_run-manifest.json target/spark-graph-p8/run_id=$RUN/export/manifests/*.json 2>&1 | tee "$F"; P8BEFORE="$F"
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-d2-regeneration.txt"; sbt -J-Xmx2g -batch "sparkAnalytics/Test/runMain scholarchain.spark.LocalSliceRun target/spark-graph-p8/run_id=$RUN/_run-manifest.json --output-root target/spark-graph-p14 --compare-to target/spark-graph-p8/run_id=$RUN" 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"; D2LOG="$F"
```
Success: `SPARK_GRAPH_RUN runId=run-038f46c4fec96549c8eff2ff2e90d2d7`, `SPARK_GRAPH_OUTPUT .../target/spark-graph-p14/run_id=run-038f...`, `SPARK_GRAPH_COMPARE tables=... logicalMatches=...`, `exit=0`.
**Stop** on "recomputed run ID <x> differs from the manifest's run-038f...", any other run ID, or `SPARK_GRAPH_FAILED` (incl. RunNotLoadable). Do not run step 3 or the spec form; report the ID (a new ID needs a ruling: rag re-pins the gold plans).

Verification:
```
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-d2-verify.txt"; {
grep -F -n "SPARK_GRAPH_RUN" "$D2LOG"
for m in neptune dynamodb s3-vectors s3; do jq -c '{target, schemaVersion, runId, manifestId, expectedCounts}' $R/export/manifests/$m.json; done
for m in neptune dynamodb s3-vectors; do jq '[.entries[].rowCount] | add' $R/export/manifests/$m.json; done
jq -c '[.entries[] | [.neptune.role, .tableName, .rowCount]]' $R/export/manifests/neptune.json
jq -c '{invariantFailureCount, load}' $R/_run-summary.json
jq -c '.export.expectedCounts' $R/_run-summary.json
jq -c '{runIdA, runIdB, tables, logicalMatches, logicalMismatches}' $R/_reproducibility.json
} 2>&1 | tee "$F"
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-p8-hashes-after.txt"; shasum -a 256 target/spark-graph-p8/run_id=$RUN/_run-manifest.json target/spark-graph-p8/run_id=$RUN/export/manifests/*.json 2>&1 | tee "$F"; diff "$P8BEFORE" "$F" && echo P8-UNCHANGED
```
Expected: 4 manifests `load-manifest-v3.1`, runId run-038f...; expectedCounts `{"neptune":129068,"dynamoDb":184161,"s3Vectors":6039}`; row sums 129068, 184161, 6039; Neptune NODE 20977, EDGE 108091; invariantFailureCount 0, load.loadable true; logicalMismatches 0; `P8-UNCHANGED`. Stop on any difference.

## (3) Cache-only vector stand-in rebuild ($0 Voyage; sbt sub-steps run alone)
```
# 0
test ! -e target/rag-store-p14 && echo OK-no-p14-store
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-p8-store-hash-before.txt"; find target/rag-store-p8 -type f -exec shasum -a 256 {} + | sort | shasum -a 256 | tee "$F"
# 1
mkdir -p target/rag-store-p14/objects/local-rag/semantic-context
cp -Rp target/rag-store-p8/objects/local-rag/semantic-context/embedding-cache target/rag-store-p14/objects/local-rag/semantic-context/
find target/rag-store-p8/objects/local-rag/semantic-context/embedding-cache -type f | wc -l
find target/rag-store-p14/objects/local-rag/semantic-context/embedding-cache -type f | wc -l
# 2 (dry run, no key)
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-standin-dry-run.txt"; sbt -batch "rag/runMain scholarchain.rag.ingest.IngestionMain --run-root $R --store target/rag-store-p14 --dry-run" 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
# 3 (invalid placeholder key, never the real key)
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-standin-execute.txt"; VOYAGE_API_KEY=invalid-cache-only sbt -batch "rag/runMain scholarchain.rag.ingest.IngestionMain --run-root $R --store target/rag-store-p14 --execute --nonce p14-standin-1 --max-calls 1 --token-budget 1" 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
# 4
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-standin-readiness.txt"; { jq -c 'select(.item.artifactId.S | startswith("load-state/")) | [.item.artifactId.S, .item.status.S, .item.runId.S, .item.expectedCount.N, .item.loadedCount.N]' target/rag-store-p14/kv/sc-local-artifact-registry/*.json; jq -c 'select(.item.artifactId.S | startswith("active-run/")) | select(.item.entryKey.S == "ACTIVE") | [.item.artifactId.S, .item.runId.S]' target/rag-store-p14/kv/sc-local-artifact-registry/*.json; } 2>&1 | tee "$F"
# 5 (optional, no key)
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-standin-smoke-docs.txt"; sbt -batch "rag/runMain scholarchain.rag.smoke.SmokeTestMain --run-root $R --store target/rag-store-p14 --documents-only" 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
# 6
find target/rag-store-p8 -type f -exec shasum -a 256 {} + | sort | shasum -a 256     # must equal step 0
```
Expected: step 0 `OK-no-p14-store`; step 1 equal counts (6038); step 2 `EMBEDDING mode=dry-run ... version=ems1-8904872500bf63ee units=6039 skipped=6038 duplicates=1 to_embed=0 cache_hits=6038 cache_misses=0 ... planned_calls=0 calls=0 est_tokens=0`; step 3 `EMBEDDING mode=execute ... cache_hits=6038 cache_misses=0 embedded=0 ... calls=0 ... actual_usd=0 limit_reached=none failures=0`, `exit=0`; step 4: 6 `load-state/...` COMPLETE on run-038f... with expected = loaded (s3-vectors 6039, researcher-profile-v1 500, collaboration-community-v1 100, collaboration-path-v1 8, paper-abstract-v1 5419, topic-institution-summary-v1 12) and 5 ACTIVE pointers; step 6 equals step 0.
**Stop** if step 1 counts differ; step 2 `cache_misses` is not 0 or `version=` differs (do not run step 3; report the miss count); step 3 shows `limit_reached=TOKEN_BUDGET` or a non-zero exit (report N); step 4 differs; step 6 changed. Do not set JAVA_TOOL_OPTIONS or wire-logging options.

## (4) Package
4a. Values to pin, at P (no sbt or Docker):
```
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-package-data-index-only.txt"; scripts/package.sh --env dev --data-run $RUN --data-run-root $R --data-store target/rag-store-p14 --data-er target/er-decisions/slice-er-v3-adjv2 --data-index-only 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Expected: `RESULT data run_id=run-038f... load_manifest_sha256=<64hex> data_index_sha256=<64hex> file_count=<n> total_bytes=<n> staging=...`; a WARN (record absent); `RESULT data_run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 load_manifest_sha256=<A> data_index_sha256=<B>`; `RESULT data-index-only: releasable_if_packaged_now=false dirty=false approval_match=false ...`; `exit=0`. Stop if `dirty=true`, exit 3 (missing data path or file) or exit 4 (run id mismatch, unsafe path, bounds).

4b. Load approval record (yours). Keys at column 1, one line each, no bullets or backticks:
```
LMS=<A>
DIS=<B>
mkdir -p releases/approvals
printf 'run_id: %s\nload_manifest_sha256: %s\ndata_index_sha256: %s\nenv: dev\napproved_by: %s\napproved_utc: %s\n' "$RUN" "$LMS" "$DIS" "<your name>" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > releases/approvals/dev-load-$RUN.md
cat releases/approvals/dev-load-$RUN.md
git add releases/approvals/dev-load-$RUN.md
git commit -m "Phase 14: load approval record for $RUN"
X=$(git rev-parse HEAD); echo "$X ${X:0:12}"
git status --porcelain --untracked-files=all
```
X is the commit for steps 4c to 9.

4c. Releasable package at X (sbt, then docker build; runs alone; Docker running):
```
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-package-data-index-only-X.txt"; scripts/package.sh --env dev --data-run $RUN --data-run-root $R --data-store target/rag-store-p14 --data-er target/er-decisions/slice-er-v3-adjv2 --data-index-only 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"     # expect releasable_if_packaged_now=true dirty=false approval_match=true
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-package-releasable.txt"; scripts/package.sh --env dev --data-run $RUN --data-run-root $R --data-store target/rag-store-p14 --data-er target/er-decisions/slice-er-v3-adjv2 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
jq -c '{schema_version, git_sha, dirty, releasable, data}' target/package/${X:0:12}/package-manifest.json
```
Expected: the same A and B; "after docker build: data-index.json sha256 ... equals data_index_sha256, the file list is unchanged, and the image's data labels match"; `RESULT manifest=target/package/<X12>/package-manifest.json sha256=<hex>`; last line `RESULT releasable=true image=scholarchain-dev-services:<X> dirty=false data=true approval_match=true`, `exit=0`; jq: `scholarchain.package-manifest/2`, git_sha X, approval_match true. Stop on different values, `releasable=false`, `STEP image FAIL ...`, or non-zero exit (exit 4 "manifest directory exists": ask before removing it).

## (5) Local container check (no AWS, no paid call; runs alone)
Follow `docs/agent-runs/phase-14/local-container-check.md` exactly with `SHA=$X`. Record `docker logs sc-local-check 2>&1 | tee "$L/$(date -u +%Y%m%dT%H%M%SZ)-local-container-logs.txt"`, the curl and memory outputs; copy the outputs (never the key files) to `docs/agent-runs/phase-14/human-local-container-check.txt` (untracked until step 7). Never send POST /v1/query.
Pass [orch, corrected to the final rule P14-3-1]: `arm64 linux`; /healthz 200 after `services.listening`; `services.started` `"ready":true` with startupMs **below 840000**, runId run-038f..., dataIndexSha256 = B; /readyz 200 with all four checks ok; memory.peak below 3221225472. Record startupMs: if it is **above 240000**, the Stage D smoke test needs `--readyz-wait` of at least ceil(startupMs/1000) + 60 (at most 900). Stop on any `runtime.unavailable` line or failed criterion.

## (6) Prices (no AWS write)
Verify the us-east-2 on-demand prices of Neptune db.t4g.medium and NAT Gateway (hourly and per GB) and your Neptune free-trial eligibility (public pricing pages, Billing console). Record them in `docs/agent-runs/phase-14/cost-ledger.md` (keep exactly one line `CUMULATIVE_AWS_SPEND_USD=0.00`); leave it uncommitted until step 7. Stop if the projection through Tuesday exceeds $20.

## (7) ECR bootstrap plan, approval record, commit
```
aws login --profile scholarchain
eval "$(aws configure export-credentials --profile scholarchain --format env)"
export AWS_REGION=us-east-2 AWS_DEFAULT_REGION=us-east-2
[ "$(git rev-parse HEAD)" = "$X" ] && echo HEAD-IS-X
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-plan-bootstrap.txt"; scripts/plan.sh --env dev --phase 14 --target ecr-bootstrap --expect-account 653749717498 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Expected in `docs/agent-runs/phase-14/plan-summary-NN.txt`: `status: OK`, account 653749717498, region us-east-2, `git sha: <X>`, `source_git_clean: true`, `image tag: <X>`, `target: ecr-bootstrap`, `add=5 change=0 destroy=0`, `stateful deletes or replacements: 0`; `RESULT plan file .../infra/terraform/plans/dev-NN-<X12>.tfplan sha256 <PSHA>`, `exit=0`. Stop if the sha is not X, not clean, not exactly 1 aws_ecr_repository + 1 aws_ecr_lifecycle_policy + 3 aws_secretsmanager_secret (check plan-output-NN.txt), or errored.
Approval record (keys required by `sc_verify_release_tree`):
```
PSHA=<plan_file_sha256 from plan-summary-NN.txt>
PLAN=infra/terraform/plans/dev-<NN>-${X:0:12}.tfplan
printf 'plan_sha256: %s\nenv: dev\naccount: 653749717498\nregion: us-east-2\nsource_git_sha: %s\napproved_by: %s\napproved_utc: %s\n' "$PSHA" "$X" "<your name>" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "releases/approvals/dev-${PSHA:0:12}.md"
cat "releases/approvals/dev-${PSHA:0:12}.md"
git add "releases/approvals/dev-${PSHA:0:12}.md" docs/agent-runs/phase-14/
git commit -m "Phase 14: bootstrap plan approval and Stage B evidence"
git show --name-only --format= HEAD        # only releases/approvals/dev-<PSHA12>.md and docs/agent-runs/ paths
git status --porcelain --untracked-files=all
```
Stop if the commit touches any other path. Then tell the orchestrator X, NN and PSHA (from the summary text file).

## (8) Agent check (deploy-engineer, new work order; read-only git)
`scripts/verify-release-tree.sh --env dev --source-sha <X> --plan-sha256 <PSHA>`; success `RESULT release tree OK: ...`, exit 0. Any non-zero exit: no deploy command is prepared; output reported verbatim.

## (9) Dry runs (no AWS call; Docker running; the 4c image still in the daemon)
```
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-dryrun-deploy-bootstrap.txt"; scripts/deploy.sh --env dev --bootstrap-ecr --plan-file "$PLAN" --approved-plan-sha256 "$PSHA" --package-manifest "target/package/${X:0:12}/package-manifest.json" --expect-account 653749717498 --dry-run 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-dryrun-rollback.txt"; scripts/rollback.sh --env dev --to-sha "$X" --plan-file "$PLAN" --approved-plan-sha256 "$PSHA" --expect-account 653749717498 --dry-run 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Expected: deploy `RESULT dry run complete (bootstrap-ecr): every local check passed; nothing was sent or applied`, exit 0 (release-tree, package-manifest and data-approval pass; the log names the load record with A and B); rollback `RESULT dry run complete (rollback): every local check passed; nothing was sent or applied`, exit 0. The rollback dry run exercises local checks only (no rollback plan can exist before a first deploy; a real rollback with the bootstrap plan would be refused at plan-verify). Stop on any non-zero exit. Copy both logs to `docs/agent-runs/phase-14/dryrun-deploy-bootstrap.txt` and `dryrun-rollback.txt` (untracked is fine).
Stage B ends: STATUS: READY-FOR-HUMAN-APPLY (after the orchestrator reads the outputs).

## First Stage C command (only after READY-FOR-HUMAN-APPLY)
```
F="$L/$(date -u +%Y%m%dT%H%M%SZ)-deploy-bootstrap.txt"; scripts/deploy.sh --env dev --bootstrap-ecr --plan-file "$PLAN" --approved-plan-sha256 "$PSHA" --package-manifest "target/package/${X:0:12}/package-manifest.json" --expect-account 653749717498 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Then the secret puts (P14-R5; ruling S1: stdin form only). Names checked against Terraform: `scholarchain-dev/anthropic-api-key`, `scholarchain-dev/voyage-api-key`, `scholarchain-dev/api-auth-token`. Run each line on its own; no value is echoed, written into the repository, or placed in any process's argv:
```
read -s SC_SECRET_VALUE
printf '%s' "$SC_SECRET_VALUE" | aws secretsmanager put-secret-value --region us-east-2 --secret-id scholarchain-dev/anthropic-api-key --secret-string file:///dev/stdin --query '{arn:ARN,version:VersionId}' --output text
unset SC_SECRET_VALUE
read -s SC_SECRET_VALUE
printf '%s' "$SC_SECRET_VALUE" | aws secretsmanager put-secret-value --region us-east-2 --secret-id scholarchain-dev/voyage-api-key --secret-string file:///dev/stdin --query '{arn:ARN,version:VersionId}' --output text
unset SC_SECRET_VALUE
SC_SECRET_VALUE="$(openssl rand -hex 32)"
printf '%s' "$SC_SECRET_VALUE" | aws secretsmanager put-secret-value --region us-east-2 --secret-id scholarchain-dev/api-auth-token --secret-string file:///dev/stdin --query '{arn:ARN,version:VersionId}' --output text
install -m 600 /dev/null ~/scholarchain-runs/phase-14/smoke-api-key && printf '%s' "$SC_SECRET_VALUE" > ~/scholarchain-runs/phase-14/smoke-api-key
unset SC_SECRET_VALUE
```
Record only the ARN and version ID each put prints. Then follow the deploy.sh "next" line: commit the bootstrap evidence and the deployment JSON, make the full plan (expect add=168), package at the new commit, write its approval record, and deploy normally.

## Stage C from ruling C1 onward (profile credential mode; supersedes the env export above for every later step)
Ruling C1 (human-rulings.md): exported env credentials last about 15 minutes, but the full apply creates Neptune, which takes 15-25 minutes. From here on every script runs with `SC_AWS_PROFILE=scholarchain-process`. The scripts then export `AWS_PROFILE` themselves, clear any exported `AWS_*` keys for the run, check that the credentials are temporary (no AKIA key, a session token present) and check the account. Each script logs `[<script>] credential mode: profile (scholarchain-process)`, and the deployment record carries `"credential_mode": "profile:scholarchain-process"` (schema `scholarchain.deployment-record/3`). Plan 02 is void: it was never approved or committed.

Session preamble, replacing the `eval "$(aws configure export-credentials ...)"` line. Keep `aws login`, because the credential_process profile reads that login session:
```
cd /Users/zaidhaidry/ScholarChain
[ -z "${CLAUDECODE+x}" ] && echo OK-not-claude-code
set -o pipefail
L=~/scholarchain-runs/phase-14
RUN=run-038f46c4fec96549c8eff2ff2e90d2d7
R=target/spark-graph-p14/run_id=$RUN
aws login --profile scholarchain
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_CREDENTIAL_EXPIRATION
export SC_AWS_PROFILE=scholarchain-process AWS_PROFILE=scholarchain-process AWS_REGION=us-east-2 AWS_DEFAULT_REGION=us-east-2
aws sts get-caller-identity --query Account --output text      # must print 653749717498
```
Ad hoc aws calls, such as the secret puts above if any are still outstanding, then use the same profile through `AWS_PROFILE`.

Order. Each script's log must show `credential mode: profile (scholarchain-process)`; stop if it shows `env`.
1. Commit the C1 fix (the orchestrator gives the exact command), together with the bootstrap evidence and the generated `releases/deployments/dev-*-9db297c21f67.json` if they are not yet committed. Then `Y=$(git rev-parse HEAD)` and confirm `git status --porcelain --untracked-files=all` prints nothing. Y replaces X for every step below. Commit nothing else until step 5.
2. Package at Y. This is the 4c pair with the same flags, which rebuilds the image for Y. Expect the same A and B values, `releasable=true dirty=false approval_match=true`, and git_sha Y. The load approval record stays valid, because it pins data, not a commit.
3. Full plan at Y, NN 03: `F="$L/$(date -u +%Y%m%dT%H%M%SZ)-plan-full-03.txt"; scripts/plan.sh --env dev --phase 14 --plan-number 03 --expect-account 653749717498 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"`. Use the same form as step 7 without `--target ecr-bootstrap`; if plan.sh needs further flags for the full plan, use the ones in its usage text and tell the orchestrator. Expect `git sha: <Y>`, `source_git_clean: true`, add=168 (or report the count), destroy=0, and 0 stateful deletes or replacements. Send the orchestrator NN, PSHA3 and the summary counts.
4. Write the plan approval record `releases/approvals/dev-${PSHA3:0:12}.md` with `source_git_sha` Y (step 7 form). Commit it with `docs/agent-runs/` only.
5. Release-tree check (deploy-engineer work order): `scripts/verify-release-tree.sh --env dev --source-sha <Y> --plan-sha256 <PSHA3>`.
6. Normal-mode deploy dry run (no `--bootstrap-ecr`), prepared exactly by deploy-engineer after step 5. Expect `credential mode: profile (scholarchain-process)` and exit 0.
7. The deploy, prepared by deploy-engineer after reading the step 6 log. It ends at READY-FOR-HUMAN-APPLY for the full apply.

## Stage C after ruling F1 (plan 04; supersedes plan 03 for the apply)
Deploy-03 failed at the dashboard (167 of 168 created). Neptune and the NAT are billing. Use the profile-mode preamble above, with `Z` in place of `Y`.
1. Commit the F1 fix with the deploy-03 evidence (the orchestrator gives the command). Then run `Z=$(git rev-parse HEAD)`; the tree must be clean. Commit nothing else until step 4.
2. Package at Z: the 4c pair, same flags. Expect `releasable=true dirty=false approval_match=true` and git_sha Z.
3. Plan 04: `F="$L/$(date -u +%Y%m%dT%H%M%SZ)-plan-full-04.txt"; scripts/plan.sh --env dev --phase 14 --plan-number 04 --expect-account 653749717498 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"`.
   - Predicted: add=2 (aws_cloudwatch_dashboard.this, plus the replacement aws_ecs_task_definition.query), change=1 (aws_ecs_service.query), destroy=1 (the old task definition revision), stateful 0. The log must show `credential mode: profile (scholarchain-process)`.
   - Stop and report if anything stateful changes, if any other resource is replaced or destroyed, or if the counts differ.
4. Approval record `releases/approvals/dev-${PSHA4:0:12}.md` with `source_git_sha` Z, in the step 7 form. Commit it with `docs/agent-runs/` only.
5. Send the orchestrator Z, PSHA4 and the counts. deploy-engineer then runs the release-tree check and prepares the dry run and deploy (profile mode, normal mode).
6. The dry run, then the deploy once the orchestrator declares READY-FOR-HUMAN-APPLY. The deploy replaces the task definition with the image for Z (a rolling ECS deployment) and creates the dashboard.

## Morning sequence after ruling F5 (plan 09)
Use the profile-mode preamble with `Z` set to the new commit. [N] marks a step that needs Neptune available. Only H4 needs it, because smoke-test.sh has a neptune step; plan, deploy and serving (image-standin) do not use Neptune.
1. Commit the F5 fix with the evidence (the orchestrator gives the command), then `Z=$(git rev-parse HEAD)`. The tree must be clean. Commit nothing else until step 5.
2. Package at Z, with the two 4c package.sh commands. Expect releasable, approval_match true, git_sha Z. The image changes because the baked rag config changed.
3. Optional, recommended: the F4 local check (local-container-check-f4.md) at Z. Readiness is unchanged by F5; this only re-proves the new image. Never send POST /v1/query locally.
4. Plan 09: `F="$L/$(date -u +%Y%m%dT%H%M%SZ)-plan-full-09.txt"; scripts/plan.sh --env dev --phase 14 --plan-number 09 --expect-account 653749717498 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"`.
   - Predicted: add=1 change=1 destroy=1, stateful 0 (the aws_ecs_task_definition.query replace for the new image tag, and aws_ecs_service.query in place). No Cloud Map, integration or dashboard change.
   - Stop on anything else.
5. Write and commit the approval record `releases/approvals/dev-${PSHA9:0:12}.md` (source_git_sha Z), with docs/agent-runs/ only. Send the orchestrator Z, PSHA9 and the counts.
6. Release-tree check, run by deploy-engineer.
7. Dry run (work order 36 form, with 09 values), read by deploy-engineer.
8. READY-FOR-HUMAN-APPLY, then the deploy.
9. Readiness: H1 (services.started ready=true), H2 (ECS running 1 on the new revision), H3 (alarms).
10. [N] If Neptune is stopped, start it and wait for `available`: `aws neptune start-db-cluster --region us-east-2 --db-cluster-identifier scholarchain-dev-graph`, then poll describe-db-clusters. Then run H4, the Stage D smoke (paid, once). With 4096 output tokens the answer may take more than 15 s; the 504 DEADLINE_EXCEEDED plus job polling (up to 75 s) is the expected path.
11. H5: every evidence ID resolves, and the answer names Zhenge Jia with 2 joint publications.
12. N1 and N2: stop Neptune again unless Phase 15 starts within 2 h. Record the times and the LLM cost.

## Sequence after ruling F7 (plan 10)
Use the profile-mode preamble with `Z` set to the new commit. Neptune has been running throughout; confirm it is `available` before H4.
1. Commit the F7 change set (the orchestrator gives the command). Run `Z=$(git rev-parse HEAD)`; the tree must be clean.
2. Optional, approved by the human in F7 point 4: a local RawCapture confirmation on the fixed code, with 2 calls (about $0.004). Commands are in f6-repro-commands.md, with `-J-Xmx3g`, new paths audit-f7 and capture-f7.json, `--max-calls 2`, and no fallback config. Expect `provider_calls=2 abstention=none`, both calls strict ACCEPTED, and synthesisPrompt answer-synthesis-v4. If it abstains, stop before deploying and report.
3. Package at Z, using the 4c pair. Expect releasable, approval_match true, git_sha Z. The image changes (prompts and rag config are baked in).
4. Plan 10: `F="$L/$(date -u +%Y%m%dT%H%M%SZ)-plan-full-10.txt"; scripts/plan.sh --env dev --phase 14 --plan-number 10 --expect-account 653749717498 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"`. Expect add=1 change=1 destroy=1 (task definition replace, ECS service in place) and stateful 0. Stop on anything else.
5. Commit the approval record `releases/approvals/dev-${PSHA10:0:12}.md`, together with docs/agent-runs/ only. Send the orchestrator Z, PSHA10 and the counts.
6. Release-tree check and dry run, both read by deploy-engineer. Then READY-FOR-HUMAN-APPLY, then the deploy.
7. H1 to H3: readiness, ECS, alarms.
8. Confirm Neptune is available: `aws neptune describe-db-clusters --region us-east-2 --db-cluster-identifier scholarchain-dev-graph --query 'DBClusters[0].Status' --output text` must print `available`. Then H4 (smoke 3, paid, once) and H5.
9. N1 and N2, unless Phase 15 starts within 2 h.

## Notes
- The D2 and rebuild commands in docs/reproduce.md 11.5 and in work-order-06/07 reports tee into `docs/agent-runs/`; this list replaces them with `~/scholarchain-runs/phase-14/`. (The scripts tolerate untracked files under `docs/agent-runs/`, so either works for release; outside the repo follows P14-R9.)
- prep-interfaces.md section 8 still mentions a 300 s grace; ruling G1 superseded it (grace omitted).
