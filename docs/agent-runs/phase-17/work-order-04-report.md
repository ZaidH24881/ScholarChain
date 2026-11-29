# Work order 04 report (deploy-engineer), received 2026-11-26T02:44Z

Saved by the orchestrator from the agent's final report. The command blocks are reproduced in docs/agent-runs/phase-17/live-session-sheet.md, which is the authoritative human copy. Status and the non-command fields are given verbatim below.

STATUS: BLOCKED-ON
OWNER: deploy-engineer
WORK ORDER: Phase 17 WO 04, live-session commands L0 to L10 (preparation only)
APPROVAL: commit=8ba39db96a7cf332e5bd5da6ef9745744d319499 (deploy 03, final) plan-checksum=34bf89342946c8fbb8da3ccb5d271f53e41aa961d21cd5f3d5821c3f08a755ab account=653749717498 region=us-east-2 env=dev. No deploy or rollback is prepared, so verify-release-tree.sh was not run. Source: releases/deployments/dev-20261124T095237Z-8ba39db96a7c.json and .md.
FILES CREATED: none. FILES MODIFIED: none.

COMMANDS RUN, in order (R = Read, Bash with exit code): R WO04; R common-rules.md; R prompt.md; R plan.md; R deploy-03 .md; Bash ls phase-16 and phase-17, wc of the sheets (0); R phase-16/human-sheet.md; R phase-15/morning-sheet.md; Bash rg for start-db-cluster, stop-db-cluster, and Neptune in the ledger (output shown; rg also printed an error for a vanished temp file docs/agent-runs/phase-17/cost-ledger.md.tmp.*); Bash sed on WO13 report + rg: REFUSED (1); R phase-15/work-order-13-report.md:75-114; Bash rg on scripts/smoke-test.sh: REFUSED (2); R smoke-test.sh 1-120, 330-440, 600-760, 800-890; Bash ls phase-15 smoke files (0); R smoke-explain-03.json; R smoke-resolve-03.txt; Bash rg "async" modules/services (0); R QueryService.scala 1-60; Bash rg curl in README.md, docs/reproduce.md, docs/runbook.md (exit 2: README.md and docs/runbook.md do not exist); R target/deploy/dev-terraform-outputs.json; Bash rg in infra/terraform/modules/storage: REFUSED (3); Bash ls releases/load-runs and releases/deployments (0); R load verify-20261124T082112Z.json; R deploy-03 .json; R infra/terraform/environments/dev.tfvars (single-file read); Bash rg query-records in modules/services and modules/storage (0); R RequestRecords.scala 30-218; Bash rg query in the P15 and P16 ledgers (0); R phase-16/cost-ledger.md.

Refusals (verbatim):
(1) "Blocked: 'deploy-engineer' may run only approved scripts and read-only inspection commands ('sed' is not allowed)." Not retried. The agent then read the file with Read, the designated tool.
(2) "Blocked: 'deploy-engineer' may run only approved scripts and read-only inspection commands ('--graph-node' is not allowed)." The agent calls it a false positive: the guard took the -e alternation as a command word. It did not search again; it read the script with Read.
(3) "Blocked: 'deploy-engineer' may run only approved scripts and read-only inspection commands ('range_key' is not allowed)." The agent's own error: the common rules forbid searching infra/terraform. That line stopped. The DynamoDB key came from the storage contract instead.

Key facts used: API=https://gsaqqyw5g0.execute-api.us-east-2.amazonaws.com; Neptune cluster scholarchain-dev-graph; image digest sha256:57c44467413c738f4b384a6a2fa4d1fb01cf65dda900e02085798b8fe78e9d01; graph node sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c; query-records table scholarchain-dev-query-records (key jobId = explain/<queryId>); vector bucket scholarchain-dev-653749717498-vectors, index researcher-profile-v1; revisions query:8, graph:3, evidence:3 (recorded, not live).

COST: about 0.002 to 0.003 USD per query (phase-16/cost-ledger.md:14; phase-15/cost-ledger.md:58); worst case of 6 queries about 0.02. Neptune 0.093 USD per hour from L1 to L10.

ASSUMPTIONS:
- The smoke-04 question is the current text at smoke-test.sh:403. Smoke 03 records only its hash; L6 checks it.
- request_records="dynamodb" is the working-tree value in dev.tfvars:58. The effective env of deploy 03 is NOT VERIFIED; L7b shows it.
- /v1/jobs/<id>/result also serves a job that answered 200 synchronously: assumed, not verified.

RISKS:
- The query service after the Neptune restart is not recorded.
- The 504 path is likely: smoke 03 took 17404 ms against a 15000 ms deadline.
- Evidence and explain records expire after 1 h.
- The s3vectors CLI flags are not verified.

NOT DETERMINED: the DynamoDB key names for researcher-metrics (refusal 3); a read-only Neptune data read (the endpoint is inside the VPC); the plan 04 command (WO 03); whether cleanup handles a stopped Neptune cluster.

CARRY-FORWARDS (factory-engineer): the operator fence refuses `sed -n` file reads and `rg -e "a|b"` alternations, which are false positives (refusals 1 and 2).

BLOCKED-ON OWNER: human. BLOCKED-ON EVIDENCE: the live session has not run.
