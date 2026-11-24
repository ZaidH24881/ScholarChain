# Morning command sheet, Tue 24 Nov (from WO 39, deploy-engineer; edited by the orchestrator where marked [O])

No block has been executed or syntax-checked. [H] = paid or mutating, [h] = read-only or local, WAIT = an agent works first. Run in your own terminal. On any unexpected non-zero `exit=`: STOP, keep the log, report; never rerun silently. Never Ctrl-C a deploy, load or EMR run (Ctrl-C in the EMR script exits without terminating the cluster). Sections that need no edit of mine refer to work-order-13-report.md ("base") only where said.

## Time budget (estimates, start 13:00Z = 07:00 CST)
| Step | Min | Ends (Z) |
|---|---|---|
| 0 session, Neptune, ledger | 8 | 13:08 |
| 1 self-test, decisions, commit | 12 | 13:20 |
| 2 read-only checks | 3 | 13:23 |
| 3 package and local checks | 12 | 13:35 |
| 4 plan, approval, dry run, deploy, smoke | 45 | 14:20 |
| 5 load rerun, verify, live suite | 30 (rerun 10 to 20, unmeasured) | 14:50 |
| 6 hadoop-002 | 35 to 65 | 15:25 to 15:55 |
| 7 ER and Spark | 45 to 80 | 16:10 to 17:15 |
| 8 third cycle | 50 to 60 | 17:00 to 18:15 |
| 9 F, E, derive, summary, evidence | 90 | 18:30 to 19:45 |

Track 2 cutoff 19:00Z is met with 45 min to 2 h of slack only if nothing fails. Phase close 18:00Z is expected to slip 0.5 to 1.75 h: cut E first (saves 15 min), then F (45 min). Decision points: 16:30Z Spark not started, drop E; 17:00Z third cycle not started, drop F; 18:00Z third deploy not started, ask for a Track 2 ruling.

## 0. Session, Neptune, ledger [h]
0a.
```
cd /Users/zaidhaidry/ScholarChain && [ -z "${CLAUDECODE+x}" ] && echo OK-not-claude-code && "$JAVA_HOME/bin/java" -version && aws login --profile scholarchain && aws sts get-caller-identity --profile scholarchain-process --query Account --output text
```
Expect OK-not-claude-code, Java 17, 653749717498.

0b.
```
echo "$(aws neptune describe-db-clusters --profile scholarchain-process --region us-east-2 --db-cluster-identifier scholarchain-dev-graph --query 'DBClusters[0].Status' --output text) $(aws neptune describe-db-instances --profile scholarchain-process --region us-east-2 --filters Name=db-cluster-id,Values=scholarchain-dev-graph --query 'DBInstances[].DBInstanceStatus' --output text)"
```
Expect `available available`. If stopped, base section 2.

0c. Set B to the Billing figure (2.48 or your own larger conservative figure if Billing shows 0 or credits); it refuses anything not at least 2.48:
```
cd /Users/zaidhaidry/ScholarChain && B=0.00; printf '%s' "$B" | grep -Eq '^[0-9]+\.[0-9]{2}$' && awk -v b="$B" 'BEGIN { exit !(b >= 2.48) }' && sed -i '' "s/^CUMULATIVE_AWS_SPEND_USD=.*/CUMULATIVE_AWS_SPEND_USD=$B/" docs/agent-runs/phase-15/cost-ledger.md && grep '^CUMULATIVE_AWS_SPEND_USD=' docs/agent-runs/phase-15/cost-ledger.md && git commit -m "Phase 15: ledger Billing figure" -- docs/agent-runs/phase-15/cost-ledger.md && git show --name-only --format= HEAD
```
Expect your figure and only the ledger in the commit. No output after the `cd` means the figure was refused.

## 1. Self-test, decisions, commit [h]
1-0. Full check at the final tree (must print both lines; STOP otherwise):
```
cd /Users/zaidhaidry/ScholarChain && grep -F 'STEP emr-security-groups OK' docs/agent-runs/phase-15/check-05-output.txt && grep -Fx 'RESULT all gates passed' docs/agent-runs/phase-15/check-05-output.txt
```
1a.
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-derive-selftest.txt; python3 -B experiments/scripts/derive.py --self-test 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Must print `derive: self-test passed`, `exit=0`.

1b. **DECIDED, recorded in human-rulings.md: (1) keep all TCP; (2) accepted, keep the Mac awake; (3) off; (4) yes, 002 may start if S + 1.46 <= 8.00 (this replaces the S + 2.92 stop in section 6); Spark decided at 7d with actual numbers.** Original text: **Four decisions (state them as rulings):** (1) S3 egress all TCP or 443 (AWS documents all TCP for the core group only; primary matches by choice; recommended: keep). (2) Idle termination: AWS documents that auto-termination needs a public API endpoint, which our nodes cannot reach, so the 10-minute idle bound of P15-R10 may not work. Remaining bounds: `--auto-terminate` after the last step, the 2340 s step timeout, the script's termination at 3000 s (only while your machine runs it). Recommended: accept for 002 and Spark, add no internet egress. (3) The emr-7 fallback stays off (P15-R19). (4) If S + 2.92 exceeds 8.00 at 6c (from about 15:27Z): may 002 still start as long as S + 1.46 <= 8.00, with Spark decided again at 7d? Recommended: yes.

1c.
```
cd /Users/zaidhaidry/ScholarChain && git status --porcelain --untracked-files=all
```
Expect only experiments/README.md, experiments/scripts/derive.py, infra/terraform/docs/infra-design.md, infra/terraform/modules/network/main.tf, infra/terraform/tests/emr-security-groups.tftest.hcl, scripts/check.sh [O], and files in docs/agent-runs/phase-15/. STOP on anything else.

1d.
```
cd /Users/zaidhaidry/ScholarChain && git add experiments/README.md experiments/scripts/derive.py infra/terraform/docs/infra-design.md infra/terraform/modules/network/main.tf infra/terraform/tests/emr-security-groups.tftest.hcl scripts/check.sh docs/agent-runs/phase-15 && git diff --cached --name-only && git commit -m "Phase 15: EMR security group rules, derivation fixes, overnight records (checked)" && git status --porcelain --untracked-files=all && git rev-parse HEAD
```
Expect no status line, then the SHA (X2). Send X2. From here until 4b nobody writes in the repository.

## 2. Read-only AWS checks before the plan [h]
2a.
```
aws ec2 describe-security-group-rules --profile scholarchain-process --region us-east-2 --filters Name=group-id,Values=sg-0796ef377ab567239,sg-084ba22cc4749fd27,sg-0738775ecb232228f --query 'SecurityGroupRules[].[GroupId,IsEgress,IpProtocol,FromPort,ToPort,ReferencedGroupInfo.GroupId,PrefixListId,CidrIpv4,SecurityGroupRuleId]' --output table
```
STOP if any egress row is True, or an inbound 443 on sg-0738775ecb232228f from either node group (the apply would fail with InvalidPermission.Duplicate).

2b. [O] P15-6-4:
```
aws ec2 describe-vpc-endpoints --profile scholarchain-process --region us-east-2 --filters Name=vpc-id,Values=vpc-02794fd45371e8245 --query 'VpcEndpoints[].{id:VpcEndpointId,type:VpcEndpointType,svc:ServiceName,state:State,dns:PrivateDnsEnabled,groups:Groups[].GroupId,subnets:SubnetIds,routes:RouteTableIds}' --output json
```
Expect an S3 Gateway endpoint with route tables, and vpce-0546ed2ed603baaf0 (emr-service-cell01) with group exactly sg-0738775ecb232228f, state `available`. STOP and send the output if there is no S3 gateway endpoint, or the leftover's group differs. Whether EMR reuses the leftover is not known. Delete nothing.

## 3. Package from X2 [h] (sbt, then docker; alone)
3a.
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-package-data-index-only.txt; scripts/package.sh --env dev --data-run run-038f46c4fec96549c8eff2ff2e90d2d7 --data-run-root target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --data-store target/rag-store-p14 --data-er target/er-decisions/slice-er-v3-adjv2 --data-index-only 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Expect load_manifest_sha256=c27777841380ee05c58322c636b067430e5bc8011c8eb9249bc8696132ae35ae, data_index_sha256=6af8c59dcb2e0537f9724b2093d01fe0fc166a8e23c91b3bfdb80e30196bcec0, `releasable_if_packaged_now=true dirty=false approval_match=true`, `exit=0`.

3b.
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-package-releasable.txt; caffeinate -i scripts/package.sh --env dev --data-run run-038f46c4fec96549c8eff2ff2e90d2d7 --data-run-root target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --data-store target/rag-store-p14 --data-er target/er-decisions/slice-er-v3-adjv2 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Expect `releasable=true image=scholarchain-dev-services:<X2> dirty=false data=true approval_match=true`, `exit=0`.

3c.
```
cd /Users/zaidhaidry/ScholarChain && jq -c '{schema_version, git_sha, dirty, releasable, data, jars}' "target/package/$(git rev-parse HEAD | cut -c1-12)/package-manifest.json"; for j in modules/hadoop/target/scala-*/scholarchain-hadoop-assembly-*.jar modules/spark/target/scala-*/scholarchain-spark-assembly-*.jar; do ls -l "$j"; unzip -p "$j" META-INF/MANIFEST.MF | grep -i git; done
```
Expect X2, one jar per module, no `Git-Dirty: true`.

3d. Loader image check:
```
cd /Users/zaidhaidry/ScholarChain && docker run --rm --platform linux/arm64 --network none --memory 3g "scholarchain-dev-services:$(git rev-parse HEAD)" load-stores; echo "exit=$?"
```
Expect usage text and `exit=2`. Recommended: base 5b and 5c (graph role, about 4 min; 5c may run while 4a plans). Skip 5d.

## 4. Plan 02, deploy 02
4a.
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-plan-02.txt; SC_AWS_PROFILE=scholarchain-process scripts/plan.sh --env dev --phase 15 --plan-number 02 --expect-account 653749717498 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Expect status OK, image tag X2, source_git_clean true, **add=12 change=3 destroy=3**, stateful 0, IAM none; replaced only the three task definitions; change 4 or 5 only if the extras are exactly observability.aws_cloudwatch_dashboard.this and/or runtime.aws_apigatewayv2_stage.default in place. STOP otherwise.

4a2.
```
cd /Users/zaidhaidry/ScholarChain && grep -E 'aws_vpc_security_group_(egress|ingress)_rule\.emr' docs/agent-runs/phase-15/plan-normalized-02.txt; echo "--- cidr lines (none may belong to the nine)"; grep -nE 'cidr_ipv' docs/agent-runs/phase-15/plan-output-02.txt; echo "--- tfvars diff (must be empty)"; git diff --stat 1bcef4f798140df4b015bc344a7740c4dc831030 HEAD -- infra/terraform/environments/dev.tfvars
```
Expect nine creates (seven egress `emr[...]`, two `emr_service_from[...]`), nothing on `aws_security_group.*`.

4b. Approval record after your review, then commit:
```
cd /Users/zaidhaidry/ScholarChain && test "$(grep -Ec '^plan_file_sha256=[0-9a-f]{64}$' docs/agent-runs/phase-15/plan-summary-02.txt)" = 1 && printf 'plan_sha256: %s\nenv: dev\naccount: 653749717498\nregion: us-east-2\nsource_git_sha: %s\napproved_by: Zaid Haidry\napproved_utc: %s\n' "$(sed -n 's/^plan_file_sha256=//p' docs/agent-runs/phase-15/plan-summary-02.txt)" "$(sed -n 's/^git sha: //p' docs/agent-runs/phase-15/plan-summary-02.txt)" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "releases/approvals/dev-$(sed -n 's/^plan_file_sha256=//p' docs/agent-runs/phase-15/plan-summary-02.txt | cut -c1-12).md" && cat "releases/approvals/dev-$(sed -n 's/^plan_file_sha256=//p' docs/agent-runs/phase-15/plan-summary-02.txt | cut -c1-12).md"
```
```
cd /Users/zaidhaidry/ScholarChain && git add "releases/approvals/dev-$(sed -n 's/^plan_file_sha256=//p' docs/agent-runs/phase-15/plan-summary-02.txt | cut -c1-12).md" docs/agent-runs/ && git commit -m "Phase 15: plan 02 approval" && git show --name-only --format= HEAD && git status --porcelain --untracked-files=all
```
STOP if the file is `dev-.md` or any other path is in the commit.

4c. **WAIT:** send X2, the plan sha256 and the counts (release-tree check). Continue only on exit 0.

4d. Dry run, then **WAIT** for AGREE:
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-dryrun-deploy-02.txt; SC_AWS_PROFILE=scholarchain-process scripts/deploy.sh --env dev --plan-file "$(sed -n 's/^plan file: //p' docs/agent-runs/phase-15/plan-summary-02.txt)" --approved-plan-sha256 "$(sed -n 's/^plan_file_sha256=//p' docs/agent-runs/phase-15/plan-summary-02.txt)" --package-manifest "target/package/$(sed -n 's/^git sha: //p' docs/agent-runs/phase-15/plan-summary-02.txt | cut -c1-12)/package-manifest.json" --expect-account 653749717498 --dry-run 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
4e. Deploy [H]:
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-deploy-02.txt; SC_AWS_PROFILE=scholarchain-process caffeinate -i scripts/deploy.sh --env dev --plan-file "$(sed -n 's/^plan file: //p' docs/agent-runs/phase-15/plan-summary-02.txt)" --approved-plan-sha256 "$(sed -n 's/^plan_file_sha256=//p' docs/agent-runs/phase-15/plan-summary-02.txt)" --package-manifest "target/package/$(sed -n 's/^git sha: //p' docs/agent-runs/phase-15/plan-summary-02.txt | cut -c1-12)/package-manifest.json" --expect-account 653749717498 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Expect three services verified, a record, `exit=0`. On failure STOP: rollback.sh accepts only ECS changes, so a partly applied security-group change needs another cycle (P15-6-3).

4f. Readiness:
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-readiness.txt; { scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json --http-only --readyz-wait 600; aws ecs describe-services --profile scholarchain-process --region us-east-2 --cluster scholarchain-dev --services scholarchain-dev-query scholarchain-dev-graph scholarchain-dev-evidence --query 'services[].[serviceName,desiredCount,runningCount,pendingCount,taskDefinition]' --output text; } 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
`exit=` covers only describe-services: read the smoke RESULT line. Expect readyz, graph_readyz and evidence_readyz 200, `smoke=http-only`, 1/1/0 per service (evidence or graph may show 2/2 after startup: report it, continue). STOP otherwise.

4g. Smoke [H, paid, LLM call 10 of 20]:
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-smoke.txt; SC_SMOKE_API_KEY="$(cat ~/scholarchain-secrets/smoke-api-key)" SC_AWS_PROFILE=scholarchain-process scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json --researcher "Mengying Zhao" --graph-node sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c --require-query --readyz-wait 600 --alarm-wait 600 --expect-sha "$(sed -n 's/^git sha: //p' docs/agent-runs/phase-15/plan-summary-02.txt)" --expect-digest "$(jq -r .image.pushed_digest "$(ls -t releases/deployments/dev-*-$(sed -n 's/^git sha: //p' docs/agent-runs/phase-15/plan-summary-02.txt | cut -c1-12).json | head -1)")" 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
- Known unreliable answer, report and continue to 5: `STEP query FAIL` with ABSTAINED (or a 504 whose poll returns ABSTAINED) and `STEP evidence FAIL no claim with evidence`, everything else OK. `api-latency-p95 ALARM` may come with it.
- Deploy failure, STOP: healthz, readyz, ecs sha or digest, neptune, dynamodb, s3-vectors, graph-route, idempotency or error-path FAIL; query 401, 403, 500, 502, 503 or NOT_READY; any other alarm.
- No second paid smoke without a ruling.

4h. Save answer, explain and ID resolution:
```
cd /Users/zaidhaidry/ScholarChain && API="$(jq -r '.api_endpoint.value | rtrimstr("/")' target/deploy/dev-terraform-outputs.json)"; J="$(grep -o 'job-[0-9a-f]\{32\}' "$(ls -t ~/scholarchain-runs/phase-15/*-smoke.txt | head -1)" | head -1)"; echo "job=$J"; printf 'X-Api-Key: %s\n' "$(cat ~/scholarchain-secrets/smoke-api-key)" | curl -sS --fail --max-time 30 -H @- "$API/v1/jobs/$J/result" > docs/agent-runs/phase-15/smoke-answer-02.json; jq -c '{status, verificationStatus, queryId, n: ((.evidenceIds // []) | length)}' docs/agent-runs/phase-15/smoke-answer-02.json; printf 'X-Api-Key: %s\n' "$(cat ~/scholarchain-secrets/smoke-api-key)" | curl -sS --max-time 30 -H @- "$API/v1/explain/$(jq -r .queryId docs/agent-runs/phase-15/smoke-answer-02.json)" > docs/agent-runs/phase-15/smoke-explain-02.json; jq -c '.counters // .' docs/agent-runs/phase-15/smoke-explain-02.json
```
```
cd /Users/zaidhaidry/ScholarChain && jq -r '((.evidenceIds // [])[] | "evidence/" + .), "explain/" + .queryId' docs/agent-runs/phase-15/smoke-answer-02.json | while IFS= read -r p; do printf 'X-Api-Key: %s\n' "$(cat ~/scholarchain-secrets/smoke-api-key)" | curl -sS -o /dev/null -w '%{http_code} ' --max-time 30 -H @- "$(jq -r '.api_endpoint.value | rtrimstr("/")' target/deploy/dev-terraform-outputs.json)/v1/$p"; echo "$p"; done 2>&1 | tee docs/agent-runs/phase-15/smoke-resolve-02.txt
```
4i.
```
cd /Users/zaidhaidry/ScholarChain && git add releases/deployments docs/agent-runs && git commit -m "Phase 15: deploy 02 record and smoke evidence" && git status --porcelain --untracked-files=all
```

## 5. Load rerun [H] (critical path for Track 2)
Neptune and DynamoDB are COMPLETE and are skipped (WO 32); vectors are compared per key; nothing is deleted.
5a.
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-load-stores-load.txt; SC_AWS_PROFILE=scholarchain-process caffeinate -i scripts/load-stores.sh --env dev --run-id run-038f46c4fec96549c8eff2ff2e90d2d7 --run-root target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --data-store target/rag-store-p14 --terraform-outputs target/deploy/dev-terraform-outputs.json --expect-account 653749717498 --cost-ledger docs/agent-runs/phase-15/cost-ledger.md --load-only 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Expect three stores COMPLETE (neptune 129068, dynamodb 184161, s3-vectors 6039, rejected 0), LOAD_RESULT COMPLETE, the task image X2 (STOP if it shows 1bcef4f), `exit=0`. On rejects STOP: send every LOAD_DETAIL line; no max-rejects change (P15-R18).

5b.
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-load-stores-verify.txt; SC_AWS_PROFILE=scholarchain-process scripts/load-stores.sh --env dev --run-id run-038f46c4fec96549c8eff2ff2e90d2d7 --terraform-outputs target/deploy/dev-terraform-outputs.json --expect-account 653749717498 --cost-ledger docs/agent-runs/phase-15/cost-ledger.md --verify-only 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Expect every `VERIFY ... ok=true`, `VERIFY_RESULT status=OK`.

5c. (sbt alone)
```
cd /Users/zaidhaidry/ScholarChain && sbt -batch "storage/Test/compile"
```
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-loaded-run-live-suite.txt; ( eval "$(aws configure export-credentials --profile scholarchain --format env)"; export SCHOLARCHAIN_AWS_LIVE_ENV=dev SCHOLARCHAIN_AWS_REGION=us-east-2 SCHOLARCHAIN_LIVE_RUN_ID=run-038f46c4fec96549c8eff2ff2e90d2d7 SCHOLARCHAIN_LIVE_RESEARCHER_ID=sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX="$(jq -r .dynamodb_table_prefix.value target/deploy/dev-terraform-outputs.json)" SCHOLARCHAIN_VECTOR_BUCKET="$(jq -r .vector_bucket_name.value target/deploy/dev-terraform-outputs.json)" SCHOLARCHAIN_VECTOR_DIMENSION=1024 SCHOLARCHAIN_EMBEDDING_PROVIDER=voyage SCHOLARCHAIN_EMBEDDING_MODEL_ID=voyage-4-lite SCHOLARCHAIN_EMBEDDING_MODEL_VERSION=ems1-8904872500bf63ee; sbt -batch "storage/AwsLiveTests/testOnly scholarchain.storage.LoadedRunAwsLiveSuite" ) 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Expect 2 passed, 0 failed, 0 ignored. Never `sbt storageAwsLive`.

5d.
```
cd /Users/zaidhaidry/ScholarChain && git add releases/load-runs docs/agent-runs && git commit -m "Phase 15: load rerun records" && git status --porcelain --untracked-files=all
```

## 6. exp-a-hadoop-002
**Cost rule before 6c and again before 7d.** The block computes S, the Phase 15 spend so far as an ESTIMATE (baseline 0.082/h from 00:30Z, Neptune 0.093/h from 02:16:51Z, two reader tasks 0.054/h from 02:57Z, leftover endpoint 0.01/h from 05:00Z (an assumed rate), load 0.50, load rerun 0.10, D and API 0.50, alarms and logs 0.50, 001 0.25; RUNS = each finished EMR run at 0.50 or its actual). Use the larger of S and (Billing month-to-date minus 2.48). Set RUNS=0 before 6c, RUNS=0.50 before 7d:
```
RUNS=0 python3 -c 'import os,datetime as d; n=d.datetime.now(d.timezone.utc); h=lambda s:(n-d.datetime.fromisoformat(s)).total_seconds()/3600; S=h("2026-11-24T00:30:00+00:00")*0.082+h("2026-11-24T02:16:51+00:00")*0.093+h("2026-11-24T02:57:00+00:00")*0.054+h("2026-11-24T05:00:00+00:00")*0.01+0.50+0.10+0.50+0.50+0.25+float(os.environ["RUNS"]); print("S=%.2f  S+1.46=%.2f  S+2.92=%.2f  limit 8.00" % (S,S+1.46,S+2.92))'
```
Before 6c: continue only if S + 1.46 <= 8.00 (decision 4). Before 7d: send me S with 002's actual cost and state your Spark decision first. Expected S=4.97 at 15:00Z; S + 2.92 passes 8.00 at about 15:27Z (decision 4 in 1b). Run this block and send me the line BEFORE 6b and before the second 7c block; I add the ledger row, and those blocks commit it. An uncommitted row makes 6c or 7d refuse (exit 4, nothing lost).

Emergency [H, only if the script has died or your machine will sleep and the cluster is still running; check the cluster first with 6d]: `aws emr terminate-clusters --profile scholarchain-process --region us-east-2 --cluster-ids <cluster id>`

6a. Must print nothing:
```
cd /Users/zaidhaidry/ScholarChain && git diff --name-only "$(sed -n 's/^git sha: //p' docs/agent-runs/phase-15/plan-summary-02.txt)" HEAD -- modules/core modules/hadoop modules/spark modules/entity-resolution project build.sbt scripts
```
Dry run:
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-dryrun-exp-a-hadoop-002.txt; SC_AWS_PROFILE=scholarchain-process scripts/run-bounded-pipeline.sh --env dev --cost-ledger docs/agent-runs/phase-15/cost-ledger.md --terraform-outputs target/deploy/dev-terraform-outputs.json --stage hadoop --inputs scripts/config/bounded-pipeline.slice.conf --label exp-a-hadoop-002 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Expect bound 1.46, cap 2.00, 2340/3000/600 s, emr-spark-8.0.0, budget ok, inputs_sha256 4a4bc344d905cc4869beec010682c8e09cd0f44c18c1e8a9b5bf528d75cd4a30 (a changed jar or label does not change it). STOP if different.

6b.
```
cd /Users/zaidhaidry/ScholarChain && test "$(sed -n 's/.*RESULT pipeline approval record to write and commit: .* inputs_sha256: \([0-9a-f]*\), .*/\1/p' "$(ls -t ~/scholarchain-runs/phase-15/*-dryrun-exp-a-hadoop-002.txt | head -1)")" = 4a4bc344d905cc4869beec010682c8e09cd0f44c18c1e8a9b5bf528d75cd4a30 && printf 'label: exp-a-hadoop-002\ninputs_sha256: 4a4bc344d905cc4869beec010682c8e09cd0f44c18c1e8a9b5bf528d75cd4a30\nenv: dev\naccount: 653749717498\nmax_cost_usd: 2.00\napproved_by: Zaid Haidry\napproved_utc: %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > releases/approvals/dev-pipeline-exp-a-hadoop-002.md && cat releases/approvals/dev-pipeline-exp-a-hadoop-002.md && git add releases/approvals/dev-pipeline-exp-a-hadoop-002.md docs/agent-runs && git commit -m "Phase 15: pipeline approval exp-a-hadoop-002" && git status --porcelain --untracked-files=all
```
6c. [H, paid]
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-exp-a-hadoop-002.txt; SC_AWS_PROFILE=scholarchain-process caffeinate -i scripts/run-bounded-pipeline.sh --env dev --cost-ledger docs/agent-runs/phase-15/cost-ledger.md --terraform-outputs target/deploy/dev-terraform-outputs.json --stage hadoop --inputs scripts/config/bounded-pipeline.slice.conf --label exp-a-hadoop-002 --execute --approval-ref releases/approvals/dev-pipeline-exp-a-hadoop-002.md 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
6d. Second terminal, about 5 and 10 minutes after `cluster id=`:
```
aws emr describe-cluster --profile scholarchain-process --region us-east-2 --cluster-id "$(sed -n 's/.*cluster id=\(j-[A-Z0-9]*\).*/\1/p' "$(ls -t ~/scholarchain-runs/phase-15/*Z-exp-a-hadoop-002.txt | head -1)" | head -1)" --query 'Cluster.Status.[State,StateChangeReason.Code,StateChangeReason.Message,Timeline.ReadyDateTime]' --output text
```
```
aws emr list-instances --profile scholarchain-process --region us-east-2 --cluster-id "$(sed -n 's/.*cluster id=\(j-[A-Z0-9]*\).*/\1/p' "$(ls -t ~/scholarchain-runs/phase-15/*Z-exp-a-hadoop-002.txt | head -1)" | head -1)" --query 'Instances[].[Ec2InstanceId,InstanceType,Status.State,Status.StateChangeReason.Code,Status.StateChangeReason.Message]' --output text
```
Good: STARTING, BOOTSTRAPPING, then RUNNING. VALIDATION_ERROR or TERMINATING with a reason, or still STARTING at 15 min: send it at once; do not kill the cluster.

6e. Commit either way. If 002 failed, A ends without Spark: go to 8.
```
cd /Users/zaidhaidry/ScholarChain && git add releases/pipeline-runs docs/agent-runs && git commit -m "Phase 15: run record exp-a-hadoop-002" && git status --porcelain --untracked-files=all
```

## 7. Download, ER, Spark
7a.
```
cd /Users/zaidhaidry/ScholarChain && aws s3 sync "$(jq -r .outputs.run_prefix releases/pipeline-runs/dev-exp-a-hadoop-002.json)" ~/scholarchain-exp-a/"$(jq -r '"run_id=" + .run.run_id + "/dataset_snapshot=" + .dataset_snapshot.tag' releases/pipeline-runs/dev-exp-a-hadoop-002.json)"/ --exclude '*' --include '_run-manifest.json' --include '_run-summary.json' --include 'j07-export/*' --profile scholarchain-process --region us-east-2 --only-show-errors; echo "exit=$?"; ls -R ~/scholarchain-exp-a | head -40
```
7b. (sbt alone)
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-exp-a-er.txt; sbt -J-Xmx3g -batch "entityResolution/runMain scholarchain.entityresolution.review.decisions.DecisionExportMain --run-root $HOME/scholarchain-exp-a/$(jq -r '"run_id=" + .run.run_id + "/dataset_snapshot=" + .dataset_snapshot.tag' releases/pipeline-runs/dev-exp-a-hadoop-002.json) --out-dir /Users/zaidhaidry/ScholarChain/target/er-decisions/exp-a-er-v4-adjv2 --decided-at 2026-11-17T00:00:00Z --adjudication /Users/zaidhaidry/ScholarChain/target/er-adjudication-v4-run2/adjudication-decisions.jsonl --adjudication-summary /Users/zaidhaidry/ScholarChain/target/er-adjudication-v4-run2/adjudication-summary.json --adjudication-model claude-haiku-5-5 --adjudication-scope queue:review-queue-v4.tsv --adjudication-prompt-version er-adj-prompt-v2 --adjudication-reuse-policy er-v2" 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Expect `DECISION_EXPORT ... policy=er-v4`, `REUSE_COUNTS`, `exit=0`. STOP if evidence_mismatch, key_mismatch, failed or ineligible_ignored is not 0, if reused is not 61, or if no_decision differs from no_matching_decision. [Corrected 2026-11-24: the original rule also required no_matching_decision = 0, which is wrong: the recorded adjudication covers 61 queue rows, so every other eligible pair has no decision and stays UNRESOLVED. 18667 = 18727 + 1 eligible minus 61 reused. The same error is in work-order-13-report.md 8h.]

7c. Spark label exp-a-spark-001 (say so if you want 002):
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-dryrun-exp-a-spark-001.txt; SC_AWS_PROFILE=scholarchain-process scripts/run-bounded-pipeline.sh --env dev --cost-ledger docs/agent-runs/phase-15/cost-ledger.md --terraform-outputs target/deploy/dev-terraform-outputs.json --stage spark --hadoop-run-id "$(jq -r .run.run_id releases/pipeline-runs/dev-exp-a-hadoop-002.json)" --hadoop-snapshot "$(jq -r .dataset_snapshot.tag releases/pipeline-runs/dev-exp-a-hadoop-002.json)" --decisions-dir target/er-decisions/exp-a-er-v4-adjv2 --label exp-a-spark-001 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
```
cd /Users/zaidhaidry/ScholarChain && test "$(sed -n 's/.*RESULT pipeline approval record to write and commit: .* inputs_sha256: \([0-9a-f]*\), .*/\1/p' "$(ls -t ~/scholarchain-runs/phase-15/*-dryrun-exp-a-spark-001.txt | head -1)" | grep -Ec '^[0-9a-f]{64}$')" = 1 && printf 'label: exp-a-spark-001\ninputs_sha256: %s\nenv: dev\naccount: 653749717498\nmax_cost_usd: 2.00\napproved_by: Zaid Haidry\napproved_utc: %s\n' "$(sed -n 's/.*RESULT pipeline approval record to write and commit: .* inputs_sha256: \([0-9a-f]*\), .*/\1/p' "$(ls -t ~/scholarchain-runs/phase-15/*-dryrun-exp-a-spark-001.txt | head -1)")" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > releases/approvals/dev-pipeline-exp-a-spark-001.md && cat releases/approvals/dev-pipeline-exp-a-spark-001.md && git add releases/approvals/dev-pipeline-exp-a-spark-001.md docs/agent-runs && git commit -m "Phase 15: pipeline approval exp-a-spark-001" && git status --porcelain --untracked-files=all
```
7d. Cost rule first, then [H, paid]:
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-exp-a-spark-001.txt; SC_AWS_PROFILE=scholarchain-process caffeinate -i scripts/run-bounded-pipeline.sh --env dev --cost-ledger docs/agent-runs/phase-15/cost-ledger.md --terraform-outputs target/deploy/dev-terraform-outputs.json --stage spark --hadoop-run-id "$(jq -r .run.run_id releases/pipeline-runs/dev-exp-a-hadoop-002.json)" --hadoop-snapshot "$(jq -r .dataset_snapshot.tag releases/pipeline-runs/dev-exp-a-hadoop-002.json)" --decisions-dir target/er-decisions/exp-a-er-v4-adjv2 --label exp-a-spark-001 --execute --approval-ref releases/approvals/dev-pipeline-exp-a-spark-001.md 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
```
cd /Users/zaidhaidry/ScholarChain && git add releases/pipeline-runs docs/agent-runs && git commit -m "Phase 15: run record exp-a-spark-001" && git status --porcelain --untracked-files=all
```
7e. A manifest hashes (only if both records exist):
```
cd /Users/zaidhaidry/ScholarChain && test -s releases/approvals/dev-pipeline-exp-a-hadoop-002.md && test -s releases/approvals/dev-pipeline-exp-a-spark-001.md && sed -i '' -e 's#"hadoop_approval_record": "releases/approvals/dev-pipeline-exp-a-hadoop-001.md"#"hadoop_approval_record": "releases/approvals/dev-pipeline-exp-a-hadoop-002.md"#' -e "s/PENDING-after-step-8d/$(shasum -a 256 releases/approvals/dev-pipeline-exp-a-hadoop-002.md | cut -c1-64)/" -e "s/PENDING-after-step-8j/$(shasum -a 256 releases/approvals/dev-pipeline-exp-a-spark-001.md | cut -c1-64)/" experiments/manifests/a-emr-baseline.json && jq empty experiments/manifests/a-emr-baseline.json && git diff --stat && test "$(grep -c PENDING-after experiments/manifests/a-emr-baseline.json)" = 0 && git add experiments/manifests/a-emr-baseline.json && git commit -m "Phase 15: experiment A approval hashes (hadoop 002)"
```

## 8. Third cycle (Track 2; cutoff 19:00Z)
Preconditions: load COMPLETE, 5b VERIFIED, 5c passed with 0 skipped, Neptune available. Otherwise keep image-standin and document (P15-R17). **WAIT:** ask for infra-engineer to flip both dev.tfvars lines, with review (about 15 min). The edit may start after 7d's POLL lines. Do not package or plan while a pipeline record is uncommitted.

8a.
```
cd /Users/zaidhaidry/ScholarChain && git status --porcelain --untracked-files=all && git add infra/terraform/environments/dev.tfvars infra/terraform/docs/infra-design.md docs/agent-runs && git diff --cached -- infra/terraform/environments/dev.tfvars && git commit -m "Phase 15: serving switch to aws hybrid (Track 2)" && git status --porcelain --untracked-files=all && git rev-parse HEAD
```
[P15-9-1] STOP unless the final `git status` prints nothing (a dirty tree would package as not releasable). Exactly two changed lines in the dev.tfvars diff. Precondition: full check-06 passed on this tree. 8b. Repeat 3a to 3c, then 4a, 4b, 4d, 4e with 02 replaced by 03; expect **add=3 change=3 destroy=3**; WAIT at 4c and after 4d. 8c. Readiness (4f), then:
```
aws logs filter-log-events --profile scholarchain-process --region us-east-2 --log-group-name /scholarchain/dev/ecs/query --filter-pattern '"services.started"' --start-time "$(( ($(date +%s) - 1800) * 1000 ))" --query 'events[].message' --output text
```
Expect ready true, `backend=aws-hybrid graph=neptune vectors=s3-vectors analytics=image` (field layout not checked). These are separate JSON fields: `ready` true, `runtimeSource` aws-hybrid, `serving` "backend=aws-hybrid graph=neptune vectors=s3-vectors analytics=image", `semanticQueryVectors` stored-document, runId 038f...; otherwise look for `runtime.unavailable` and its `reason`. The new revision's startup line decides, not the first 200 of /readyz (the old task can still answer during the roll). On AwsRefused or 503: STOP and send the reason. If the reason is AWS_OPEN_FAILED with a timeout text (P15-9-2: the first DynamoDB call on a cold task can use the whole 5 s), a fresh task may fix it; do not stop tasks without a ruling. A query 504 alone is not a Track 2 failure (about 106 GetItems, 23 Neptune queries; the job continues to 45 s and 4h reads its result). 8d. Smoke 4g with plan-summary-02 replaced by plan-summary-03 (both places, --expect-sha and --expect-digest; paste the block into an editor and confirm it contains no `-02`), then 4h with suffix -03 (LLM call 11 of 20). Track 2 evidence: `semanticItems` at least 1 and `graphFacts` above 0 in the explain counters (expected exactly 1: the subject's own profile, the self-match; it proves a runtime S3 Vectors search and document read, NOT similarity ranking; reports must say so). 0 with graphFacts above 0 points to the query role's S3 or S3 Vectors read; 0 with graphFacts 0 is an earlier abstention and says nothing about vectors. 8e. Commit 4i with "deploy 03".

## 9. F, E, derivation, close
F starts within 45 min of 8d (IDs expire at 3600 s); check graph and evidence at desired 1 first. If `smoke-resolve-03.txt` shows every ID as 200, fill the manifest:
```
cd /Users/zaidhaidry/ScholarChain && test "$(grep -c '^200 ' docs/agent-runs/phase-15/smoke-resolve-03.txt)" = "$(grep -c / docs/agent-runs/phase-15/smoke-resolve-03.txt)" && grep -q 'evidence/' docs/agent-runs/phase-15/smoke-resolve-03.txt && jq --slurpfile a docs/agent-runs/phase-15/smoke-answer-03.json '($a[0].evidenceIds) as $ev | ($a[0].queryId) as $q | (.parameters.phases[].mix[]?.ids) |= (if . == ["FILL-EVIDENCE-IDS"] then $ev elif . == ["FILL-QUERY-ID"] then [$q] else . end) | .approval = {status: "approved", record: ("releases/approvals/dev-experiment-" + .experiment_id + ".md")}' experiments/manifests/f-failure-recovery.json > target/f-failure-recovery.filled.json && jq -e '([.parameters.phases[].mix[]?.ids[] | select(type != "string" or startswith("FILL-"))] | length) == 0 and .approval.status == "approved"' target/f-failure-recovery.filled.json && cp target/f-failure-recovery.filled.json experiments/manifests/f-failure-recovery.json && git add experiments/manifests/f-failure-recovery.json docs/agent-runs && git commit -m "Phase 15: approve manifest f-failure-recovery"
```
Otherwise STOP: rule on a graph-only F. Then base 9g, 9h (terminal 2 first, one stop-task only), 9i unchanged.

E: base 9j approval, then (sbt alone):
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; D="experiments/e-retrieval-modes/raw/e-retrieval-modes-$(date -u +%Y%m%dt%H%M%Sz)-$(git rev-parse HEAD | cut -c1-12)"; mkdir -p "$D"; { echo "git_sha: $(git rev-parse HEAD)"; echo "manifest_sha256: $(shasum -a 256 experiments/manifests/e-retrieval-modes.json | cut -c1-64)"; echo "start_utc: $(date -u +%Y-%m-%dT%H:%M:%SZ)"; } > "$D/provenance.md"; sbt -J-Xmx3g -batch "rag/runMain scholarchain.rag.runtime.benchmark.RetrievalModesMain --run-root target/spark-graph-p14/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p14 --er-decisions target/er-decisions/slice-er-v3-adjv2 --audit target/e-retrieval-audit --manifest experiments/manifests/e-retrieval-modes.json --prompts-dir prompts --out $D/image-standin.txt" 2>&1 | tee "$D/console.log"; RC=$?; { echo "end_utc: $(date -u +%Y-%m-%dT%H:%M:%SZ)"; echo "exit: $RC"; } >> "$D/provenance.md"; cat "$D/provenance.md"; git add experiments/e-retrieval-modes && git commit -m "Phase 15: raw results e-retrieval-modes"
```
Derive (machine idle; omit the emr flags if A failed). It can also run early on D alone, without the emr flags:
```
cd /Users/zaidhaidry/ScholarChain && shasum -a 256 ~/scholarchain-runs/phase-15/d-raw/requests.jsonl && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-derive.txt; { python3 -B experiments/scripts/derive.py --self-test && python3 -B experiments/scripts/derive.py --emr-hadoop "$HOME/scholarchain-exp-a/run_id=run-0a8c9d7d27edc29d44b2ac28e6a78691" --emr-spark target/pipeline-runs/dev-exp-a-spark-001; } 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Expect sha256 019198abb0f683461afb9fd4aff02c7f31d0a278d6ea2da85ecec741f9867015; D: status partial, 186525 requests, 6 scaling rows.
Summary draft:
```
cd /Users/zaidhaidry/ScholarChain && mkdir -p experiments/results && sed '1,/^<!-- DRAFT START -->$/d' docs/agent-runs/phase-15/work-order-46-report.md > experiments/results/summary-draft.md && grep -c run-0a8c9d7d experiments/results/summary-draft.md && head -3 experiments/results/summary-draft.md
```
Commit the results first (after your review; no binaries), then collect, then commit the evidence directory:
```
cd /Users/zaidhaidry/ScholarChain && git add experiments/results docs/agent-runs && git diff --cached --name-only && git commit -m "Phase 15: derived results and summary draft" && git status --porcelain --untracked-files=all
```
Evidence (then `git add evidence && git commit -m "Phase 15: evidence"` after checking the list has only text files):
```
cd /Users/zaidhaidry/ScholarChain && set -o pipefail; F=~/scholarchain-runs/phase-15/$(date -u +%Y%m%dT%H%M%SZ)-collect-evidence.txt; scripts/collect-evidence.sh --phase 15 2>&1 | tee "$F"; echo "exit=$?" | tee -a "$F"
```
Neptune stop [H], only when no load, smoke, plan or demo is pending (after Track 2 a stopped Neptune breaks queries):
```
date -u +%Y-%m-%dT%H:%M:%SZ && aws neptune stop-db-cluster --profile scholarchain-process --region us-east-2 --db-cluster-identifier scholarchain-dev-graph --query 'DBCluster.Status' --output text
```

## 10. Parallelism
One sbt or docker at a time; nothing writes in the repository at 3b, at the start of 6c, 7d or F, or between 1d and 4b. Agent edits only between 4i and 6a, or after 7d's POLL lines. LLM calls: 9 used; 10 after 4g, 11 after 8d, F adds at most 2, so at most 14 of 20.

## Not verified by anyone
Live AWS state, Neptune, Billing; vector load duration; EMR bootstrap and system-bucket access; ER and job times; hybrid memory; log formats in 4a2 and 8c; that explain records exist for abstained answers.
