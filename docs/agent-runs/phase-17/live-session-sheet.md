# Phase 17 live-session sheet (human-run, P17-R4 b)

Prepared by deploy-engineer (WO 04: L0 to L7, L9, L10) and infra-engineer (WO 03: L8, the inventory review, the teardown and the post-teardown inventory). The orchestrator assembled it on 2026-11-26. Run every block in one terminal, in order, outside Claude Code. Every value is a literal from deploy 03 (releases/deployments/dev-20261124T095237Z-8ba39db96a7c.json and .md): account 653749717498, us-east-2, env dev, commit 8ba39db96a7cf332e5bd5da6ef9745744d319499, API https://gsaqqyw5g0.execute-api.us-east-2.amazonaws.com.

**Time box: 2 h.** L0 to L2: 25 min. L3 to L7: 25 min. L8: 10 min. L9 demo: 15 min (with retakes). L10: 10 min. docs/demo-script.md (WO 08) is 14:15 of recording: Part 1, 10:00 with no AWS, recorded **before L1, while Neptune is still stopped**; Part 2, 4:15 live (L9). The session therefore fits in about 1 h 25 min.
**Budget (P17-R8):** at most 6 paid queries (1 smoke + 5 demo), LLM at most 0.10 USD. The running count is shown as [q n/6]. Planned: 3 of 6.
**General stop rules:** any account other than 653749717498; any replace or destroy in L8; any FAIL in a health, readiness, ECS, Neptune, DynamoDB, S3 Vectors, alarm, idempotency or error-path check in L3. On any of these, stop paid steps, keep the files, and report. Never rerun the smoke test. Never send a query again with a new key to "fix" it.
**Expiry:** evidence and explain records expire 3600 s after their query, so L5 to L7b must run within 1 h of L4.

## L0: identity and key
```
mkdir -p /Users/zaidhaidry/scholarchain-runs/phase-17 && cd /Users/zaidhaidry/ScholarChain && [ -z "${CLAUDECODE+x}" ] && echo OK-not-claude-code && aws login --profile scholarchain && aws sts get-caller-identity --profile scholarchain-process --query Account --output text 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-17/L0-identity.txt
```
Expected: OK-not-claude-code, then 653749717498. Stop if you see any other account, or no OK line.
```
echo "paste the API key, then Enter:"; read -rs SC_SMOKE_API_KEY; echo; export SC_SMOKE_API_KEY; [ -n "$SC_SMOKE_API_KEY" ] && echo key-set; set -o pipefail
```
Expected: key-set. The key is never echoed. The curl blocks pass it through `printf ... | curl -H @-`, so it never appears in argv.

## L1: Neptune start
```
date -u +%Y-%m-%dT%H:%M:%SZ && aws neptune describe-db-clusters --profile scholarchain-process --region us-east-2 --db-cluster-identifier scholarchain-dev-graph --query 'DBClusters[0].Status' --output text 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-17/L1-status-before.txt
```
Expected: stopped. If it prints available, skip the next block.
```
date -u +%Y-%m-%dT%H:%M:%SZ && aws neptune start-db-cluster --profile scholarchain-process --region us-east-2 --db-cluster-identifier scholarchain-dev-graph --query 'DBCluster.Status' --output text 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-17/L1-neptune-start.txt
```
Expected: starting. Record the time for the ledger (0.093 USD per hour). Stop on any error other than a cluster that has already started.

## L2: wait for available (bounded to 20 min)
```
for i in $(seq 1 60); do S="$(aws neptune describe-db-clusters --profile scholarchain-process --region us-east-2 --db-cluster-identifier scholarchain-dev-graph --query 'DBClusters[0].Status' --output text) $(aws neptune describe-db-instances --profile scholarchain-process --region us-east-2 --filters Name=db-cluster-id,Values=scholarchain-dev-graph --query 'DBInstances[].DBInstanceStatus' --output text)"; echo "$(date -u +%H:%M:%SZ) $S"; [ "$S" = "available available" ] && break; sleep 20; done 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-17/L2-wait.txt
```
Expected: `available available` after about 10 min. Stop if it is not available when the loop ends.

L2b, free readiness check:
```
cd /Users/zaidhaidry/ScholarChain && scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json --http-only --readyz-wait 600 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-17/L2b-readiness.txt; echo "exit=$?"
```
Expected: three readyz 200, RESULT smoke=http-only, exit=0. Stop if readyz is still 503 at the bound. Do not stop or restart tasks without a ruling. Whether the query service reconnects to Neptune by itself after the restart is not recorded.

## L3: smoke test [paid, q 1/6]
```
cd /Users/zaidhaidry/ScholarChain && SC_AWS_PROFILE=scholarchain-process scripts/smoke-test.sh --env dev --terraform-outputs target/deploy/dev-terraform-outputs.json --researcher "Mengying Zhao" --graph-node sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c --require-query --readyz-wait 600 --alarm-wait 600 --expect-sha 8ba39db96a7cf332e5bd5da6ef9745744d319499 --expect-digest sha256:57c44467413c738f4b384a6a2fa4d1fb01cf65dda900e02085798b8fe78e9d01 2>&1 | tee docs/agent-runs/phase-17/smoke-04.txt; echo "exit=$?" | tee -a docs/agent-runs/phase-17/smoke-04.txt
```
Redaction check. It must print 0:
```
cd /Users/zaidhaidry/ScholarChain && grep -c -F -f <(printf '%s\n' "$SC_SMOKE_API_KEY") docs/agent-runs/phase-17/smoke-04.txt
```
Expected, as in smoke 03:
- healthz and readyz 200 for all three services.
- ecs, neptune, dynamodb (16 tables), s3-vectors and alarms OK; graph-route 200.
- The query returns 200, or 504 DEADLINE_EXCEEDED followed by a job poll that returns 200, with ANSWERED and evidence IDs. PARTIALLY_SUPPORTED is acceptable: record it as it is.
- Then evidence 200, idempotency OK, error-path 401, WARN emr_network_leftovers=1 (vpce-0546ed2ed603baaf0), RESULT smoke=full, exit=0.

If the query or evidence step fails (for example ABSTAINED), do not rerun. Whether L4 still runs is your decision.

## L4: query example [paid, q 2/6 = demo query 1]
```
cd /Users/zaidhaidry/ScholarChain && IK="demo-$(date -u +%Y%m%dT%H%M%SZ)-01"; echo "idempotency_key=$IK" | tee /Users/zaidhaidry/scholarchain-runs/phase-17/L4-key.txt; printf 'X-Api-Key: %s\n' "$SC_SMOKE_API_KEY" | curl -sS --max-time 90 -X POST -H @- -H 'Content-Type: application/json' -H "Idempotency-Key: $IK" -D /Users/zaidhaidry/scholarchain-runs/phase-17/L4-headers.txt -o docs/agent-runs/phase-17/live-query-01-post.json -w 'http=%{http_code}\n' --data '{"question":"Who are the five most frequent direct coauthors of Mengying Zhao, and how many joint publications does each share with them?","mode":"sync"}' https://gsaqqyw5g0.execute-api.us-east-2.amazonaws.com/v1/query
```
Expected: http=200, or http=504 (smoke 03 took 17404 ms against a 15000 ms deadline). Stop on 401, 403, 422, any 5xx other than 504, or 000.

L4b, free job poll:
```
cd /Users/zaidhaidry/ScholarChain && J="$(jq -r '.jobId // .error.details.jobId // empty' docs/agent-runs/phase-17/live-query-01-post.json)"; echo "job=$J"; for i in $(seq 1 12); do C="$(printf 'X-Api-Key: %s\n' "$SC_SMOKE_API_KEY" | curl -sS --max-time 30 -H @- -o docs/agent-runs/phase-17/live-query-01.json -w '%{http_code}' "https://gsaqqyw5g0.execute-api.us-east-2.amazonaws.com/v1/jobs/$J/result")"; echo "poll $i http=$C"; [ "$C" = 200 ] && break; sleep 5; done; jq -c '{status, verificationStatus, queryId, evidenceIds}' docs/agent-runs/phase-17/live-query-01.json
```
Expected: poll http=200, ANSWERED, and a queryId with evidence IDs. Stop if the job is empty or there is no 200 after 12 polls. Not verified: whether /v1/jobs/<id>/result also serves a query that answered 200 synchronously. If L4 returned 200 and the poll fails, use live-query-01-post.json as the answer file for L5 and L6. Replace live-query-01.json with live-query-01-post.json in those commands.

## L5: evidence (free)
```
cd /Users/zaidhaidry/ScholarChain && EV="$(jq -r '.evidenceIds[0]' docs/agent-runs/phase-17/live-query-01.json)"; echo "evidence=$EV"; printf 'X-Api-Key: %s\n' "$SC_SMOKE_API_KEY" | curl -sS --max-time 30 -H @- -o docs/agent-runs/phase-17/live-evidence-01.json -w 'http=%{http_code}\n' "https://gsaqqyw5g0.execute-api.us-east-2.amazonaws.com/v1/evidence/$EV"; grep -c -F "$EV" docs/agent-runs/phase-17/live-evidence-01.json
```
Expected: http=200 and a count of at least 1. Stop on 404.

## L6: explain (free)
```
cd /Users/zaidhaidry/ScholarChain && Q="$(jq -r .queryId docs/agent-runs/phase-17/live-query-01.json)"; printf 'X-Api-Key: %s\n' "$SC_SMOKE_API_KEY" | curl -sS --max-time 30 -H @- -o docs/agent-runs/phase-17/live-explain-01.json -w 'http=%{http_code}\n' "https://gsaqqyw5g0.execute-api.us-east-2.amazonaws.com/v1/explain/$Q"; jq -c '{questionHash, graphRunId, counters, answerStatus: .verification.answerStatus}' docs/agent-runs/phase-17/live-explain-01.json
```
Expected: http=200 and graphRunId run-038f46c4fec96549c8eff2ff2e90d2d7. questionHash should be sha256:289874f0eb0333c3f66682a4d1191cd043ca26489c7f53f7ac3cedd15cac0a16, the smoke-03 value. A difference is a finding, not a stop.

## L7: graph node, DynamoDB record, S3 Vectors (free)
L7a: the graph node through the API. The graph service runs on image-standin, so this is **not a Neptune read**. Say so on camera.
```
cd /Users/zaidhaidry/ScholarChain && printf 'X-Api-Key: %s\n' "$SC_SMOKE_API_KEY" | curl -sS --max-time 30 -H @- -o docs/agent-runs/phase-17/live-graph-node-01.json -w 'http=%{http_code}\n' https://gsaqqyw5g0.execute-api.us-east-2.amazonaws.com/v1/graph/nodes/sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c; jq -c . docs/agent-runs/phase-17/live-graph-node-01.json | head -c 600; echo
```
L7b: the DynamoDB query record (read-only; key jobId = explain/<queryId>, from RequestRecords.scala).
```
cd /Users/zaidhaidry/ScholarChain && aws dynamodb get-item --profile scholarchain-process --region us-east-2 --table-name scholarchain-dev-query-records --consistent-read --key "{\"jobId\":{\"S\":\"explain/$(jq -r .queryId docs/agent-runs/phase-17/live-query-01.json)\"}}" --projection-expression 'jobId,schemaVersion,recordHash,finishedAtMillis,expiresAt,itemFormat' --output json 2>&1 | tee docs/agent-runs/phase-17/live-dynamodb-01.json
```
Expected: one Item. An empty result is a finding (request records not in DynamoDB), not a stop.
L7c: S3 Vectors, read-only. The flags are not checked against the CLI help. On a usage error, do not iterate. Cite the recorded load verify instead (releases/load-runs/dev-run-038f46c4fec96549c8eff2ff2e90d2d7.verify-20261124T082112Z.json: query-hits 5/5, source-pointers 5/5).
```
aws s3vectors list-vectors --profile scholarchain-process --region us-east-2 --vector-bucket-name scholarchain-dev-653749717498-vectors --index-name researcher-profile-v1 --max-results 1 --no-paginate --return-metadata --output json 2>&1 | tee /Users/zaidhaidry/ScholarChain/docs/agent-runs/phase-17/live-s3vectors-01.json
```
L7d (optional): query-vectors with a stored vector as the query. This is a self-match, not a similarity ranking. Say so on camera.
```
aws s3vectors query-vectors --profile scholarchain-process --region us-east-2 --vector-bucket-name scholarchain-dev-653749717498-vectors --index-name researcher-profile-v1 --top-k 5 --return-metadata --return-distance --query-vector "$(aws s3vectors list-vectors --profile scholarchain-process --region us-east-2 --vector-bucket-name scholarchain-dev-653749717498-vectors --index-name researcher-profile-v1 --max-results 1 --no-paginate --return-data --query 'vectors[0].data' --output json)" --output json 2>&1 | tee /Users/zaidhaidry/ScholarChain/docs/agent-runs/phase-17/live-s3vectors-query-01.json
```

## L8: read-only plan 04 (expect no changes)
The image tag is pinned to deploy 03. Otherwise HEAD would replace the task definitions.
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'set -o pipefail; SC_AWS_PROFILE=scholarchain-process scripts/plan.sh --env dev --phase 17 --plan-number 04 --image-tag 8ba39db96a7cf332e5bd5da6ef9745744d319499 --expect-account 653749717498; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-17/plan-04-console.txt
```
This writes docs/agent-runs/phase-17/plan-output-04.txt, plan-summary-04.txt and plan-normalized-04.txt. Expected: add=0 change=0 destroy=0.
- **Acceptable:** output-only differences (source_git_sha and source_git_clean). The graph desired count cannot drift (ignore_changes), and a Neptune start or stop is not drift.
- **Stop:** any replace or destroy of Neptune, DynamoDB, S3, S3 Vectors, or secrets.
- **Do not compare the normalized digest with deploy 03's** (ba9b201e…); plan 03 had changes. Compare the actions instead:
```
cd /Users/zaidhaidry/ScholarChain && cut -f2 docs/agent-runs/phase-17/plan-normalized-04.txt | sort | uniq -c
```
Expected: no-op only (and possibly read).
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'diff <(cut -f1 docs/agent-runs/phase-15/plan-normalized-03.txt | sort) <(cut -f1 docs/agent-runs/phase-17/plan-normalized-04.txt | sort)'
```
Expected: no output (an empty diff). Plan 03 replaced the 3 task definitions (delete,create; plan-summary-03.txt lines 25 to 27), so every plan-03 address still exists in plan 04. Any line in the diff is a finding to report, not a stop by itself (review finding 7, repaired).

## L8b: resource inventory for the teardown review (read-only, P17-R5)
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'set -o pipefail; SC_AWS_PROFILE=scholarchain-process scripts/cleanup.sh --env dev --confirm-account 653749717498 --list-only; echo "exit=$?"' 2>&1 | tee docs/agent-runs/phase-17/cleanup-list-only.txt
```
Expected: a LEFTOVER line for vpce-0546ed2ed603baaf0 and no EMR cluster.

## L9: demo recording (docs/demo-script.md)
- Follow the order in docs/demo-script.md. **Default on camera (free):** re-run L4 with the **same** key from L4-key.txt (set `IK` to that value instead of generating a new one). This replays the stored response for free; a stored 504 replays as 504, and L4b then reads the result for free. Then L5 and L6 on the same IDs (within 1 h of L4), L7a to L7c, and the plan-summary-04 file.
- **Optional paid take:** only if you want a fresh query on camera, run L4 and L4b with a new key (change `-01` to `-02` in IK and in the output file names), then L5 and L6 on the new IDs. Count: smoke 1 + L4 1 + this take 1 = 3 of 6. At most 3 spares remain, used only if a take fails. (Review finding 8, repaired: the sheet and the demo script now give the same plan.)
- Never show the key. It stays in the variable from L0.

## L10: Neptune stop, or straight to teardown
If you tear down the same evening (recommended, human-rulings.md Q2), skip L10 and go to C4 below after the commit. Otherwise:
```
date -u +%Y-%m-%dT%H:%M:%SZ && aws neptune stop-db-cluster --profile scholarchain-process --region us-east-2 --db-cluster-identifier scholarchain-dev-graph --query 'DBCluster.Status' --output text 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-17/L10-neptune-stop.txt
```
```
for i in $(seq 1 60); do S="$(aws neptune describe-db-clusters --profile scholarchain-process --region us-east-2 --db-cluster-identifier scholarchain-dev-graph --query 'DBClusters[0].Status' --output text)"; echo "$(date -u +%H:%M:%SZ) $S"; [ "$S" = stopped ] && break; sleep 20; done 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-17/L10-wait.txt
```
Then `unset SC_SMOKE_API_KEY`, and send me the `exit=` lines and the list of saved files.

---

## C4: teardown (only after the evidence commit and your review of cleanup-list-only.txt)
Not part of the 2 h session. Not determined: whether cleanup handles a stopped Neptune cluster. If you ran L10, say so before C4.

**Preconditions (all three, review finding 3, repaired):**
1. The evidence commit is done: smoke-04, the live-*.json files, plan 04, and cleanup-list-only.txt.
2. You have reviewed cleanup-list-only.txt, including vpce-0546ed2ed603baaf0 and any EMR leftovers.
3. **The log-group decision is recorded** in docs/agent-runs/phase-17/log-group-decision.md (cleanup.sh header, policy 3; runbook.md). cleanup.sh deletes the project log groups. Note that the startup lines of the graph and evidence services are NOT RECORDED (deploy 03 report, section 5), so deleting the log groups destroys them. Choose one:
   - (a) Write "no export needed" with your reason, and run the command below as it is.
   - (b) Keep them and let the 7-day retention expire them: add `--keep-log-groups` to the command below. They are then not counted as REMAINING, and they cost almost nothing.
   - (c) Export first with `scripts/archive-evidence.sh --export-metrics` (human-only; ask me for the exact command first).
   Recommendation: (b), because it costs almost nothing and is not destructive.

The run log goes outside the repository, as in runbook.md step 4. Copy it into docs/agent-runs/phase-17/teardown.txt afterwards.
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'set -o pipefail; SC_AWS_PROFILE=scholarchain-process scripts/cleanup.sh --env dev --confirm-account 653749717498; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-17/teardown.txt
```
**Decided: option (b)** (log-group-decision.md). Use this command, not the one above:
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'set -o pipefail; SC_AWS_PROFILE=scholarchain-process scripts/cleanup.sh --env dev --confirm-account 653749717498 --keep-log-groups; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-17/teardown.txt
```
In the inventory below, the `aws logs describe-log-groups` line is expected to still list the scholarchain log groups until their 7-day retention ends. That is not a failure.
Expected: STEP verify OK, and no REMAINING lines.

Post-teardown inventory: every command appends to the same file and is expected to print nothing unless noted. The profile is as prepared by infra-engineer (`scholarchain`). If it fails, use `scholarchain-process` as in the steps above.
```
aws neptune describe-db-clusters --profile scholarchain --region us-east-2 --query 'DBClusters[?starts_with(DBClusterIdentifier, `scholarchain`)].[DBClusterIdentifier,Status]' --output text 2>&1 | tee -a docs/agent-runs/phase-17/post-teardown-inventory.txt
```
```
aws ecs describe-clusters --clusters scholarchain-dev --profile scholarchain --region us-east-2 --query 'clusters[?status==`ACTIVE`].[clusterName,activeServicesCount]' --output text 2>&1 | tee -a docs/agent-runs/phase-17/post-teardown-inventory.txt
```
```
aws ec2 describe-nat-gateways --filter Name=state,Values=pending,available,deleting --profile scholarchain --region us-east-2 --query 'NatGateways[].NatGatewayId' --output text 2>&1 | tee -a docs/agent-runs/phase-17/post-teardown-inventory.txt
```
```
aws ec2 describe-vpc-endpoints --profile scholarchain --region us-east-2 --query 'VpcEndpoints[?State!=`deleted`].[VpcEndpointId,VpcId,ServiceName,State]' --output text 2>&1 | tee -a docs/agent-runs/phase-17/post-teardown-inventory.txt
```
```
aws ec2 describe-vpc-endpoints --vpc-endpoint-ids vpce-0546ed2ed603baaf0 --profile scholarchain --region us-east-2 2>&1 | tee -a docs/agent-runs/phase-17/post-teardown-inventory.txt
```
Expected: InvalidVpcEndpointId.NotFound, or State deleted.
```
aws emr list-clusters --cluster-states STARTING BOOTSTRAPPING RUNNING WAITING TERMINATING --profile scholarchain --region us-east-2 --query 'Clusters[].[Id,Name,Status.State]' --output text 2>&1 | tee -a docs/agent-runs/phase-17/post-teardown-inventory.txt
```
```
aws s3api list-buckets --profile scholarchain --region us-east-2 --query 'Buckets[?starts_with(Name, `scholarchain`)].Name' --output text 2>&1 | tee -a docs/agent-runs/phase-17/post-teardown-inventory.txt
```
```
aws s3vectors list-vector-buckets --profile scholarchain --region us-east-2 --query 'vectorBuckets[].vectorBucketName' --output text 2>&1 | tee -a docs/agent-runs/phase-17/post-teardown-inventory.txt
```
```
aws dynamodb list-tables --profile scholarchain --region us-east-2 --query 'TableNames[?starts_with(@, `scholarchain`)]' --output text 2>&1 | tee -a docs/agent-runs/phase-17/post-teardown-inventory.txt
```
```
aws ecr describe-repositories --profile scholarchain --region us-east-2 --query 'repositories[?starts_with(repositoryName, `scholarchain`)].repositoryName' --output text 2>&1 | tee -a docs/agent-runs/phase-17/post-teardown-inventory.txt
```
```
aws secretsmanager list-secrets --include-planned-deletion --profile scholarchain --region us-east-2 --query 'SecretList[?starts_with(Name, `scholarchain`)].[Name,DeletedDate]' --output text 2>&1 | tee -a docs/agent-runs/phase-17/post-teardown-inventory.txt
```
```
aws logs describe-log-groups --profile scholarchain --region us-east-2 --query 'logGroups[?contains(logGroupName, `scholarchain`)].logGroupName' --output text 2>&1 | tee -a docs/agent-runs/phase-17/post-teardown-inventory.txt
```
```
aws ec2 describe-addresses --profile scholarchain --region us-east-2 --query 'Addresses[].[AllocationId,PublicIp,AssociationId]' --output text 2>&1 | tee -a docs/agent-runs/phase-17/post-teardown-inventory.txt
```
