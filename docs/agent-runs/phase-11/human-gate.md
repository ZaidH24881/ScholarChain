# Phase 11 human gate: adversarial testing and full repository review

Date: 2026-11-20
Decision: ACCEPTED

## Evidence reviewed
- phase-close-report.md, phase-11-status.md, review-report.md, test-report.md, dependency-review.md, coverage-matrix.md, repair-log.md, carry-forward.md, rulings-interpretation-01.md, check-25-evidence.txt.
- Final full check (check-25): 1,809 tests, 1,808 passed, 0 failed, 1 skipped (gated probe), 391 s. The test marker is newer than all changed files.
- Final reviews WO 35a, 35c and WO 38 all APPROVE. B35b-1 (a partly failed load recovered as COMPLETE) fixed in WO 36, confirmed in WO 38.
- Phase 11 totals: 143+ new adversarial tests, 22 production defects plus one test-classpath defect found and fixed. The Undertow 2.3.27 security bump (R4) caused a post-413 request desync, which was caught and fixed.
- External spend: $0.00. No AWS or paid API calls.
- Dataset validators (human-run 2026-11-20, from the repository root):
  - validate-manifest.sh --root ~/ScholarChain: PASS (exit 0). "OK: 4 datasets, 8 samples, 199067 bytes of samples, 10 sample links". Output: human-validate-manifest.txt.
  - test-validate-manifest.sh: PASS (exit 0). "59 passed, 0 failed", including the WO 29 cases (OpenAlex author-ID validation, Crossref file names and --globoff, over-long DOI refusal, SC_CURL_MAX_TIME ceiling). Output: human-test-validate-manifest.txt.
- Note: when asked to only print validator commands, the orchestrator ran one read-only rg search to find the success-message format. It made no writes. Acknowledged; no action needed.

## Gate checklist
- No critical or major verified finding remains: MET.
- Every production behaviour has a relevant test: MET (21/21 categories; residual gaps named in coverage-matrix.md).
- All tests pass under their declared profiles: MET (check-25). Live AWS tests deferred to Phases 14-15 per ruling R1.
- No reviewer wrote production code: MET.
- Repair records identify owners and rerun evidence: MET (repair-log.md).

## Rulings and ratifications
- R9 rulings 1-11: recorded in human-rulings.md, all implemented (phase-close-report.md section 2).
- Ruling 7 ratified: I reviewed the diff removing the aws-api MCP server from .mcp.json, settings, the agent tool lists and docs/agents.md. I removed aws-api from my settings.local.json. A fresh session's /mcp shows no aws-api.
- aws-docs MCP server: retained (public documentation only; no account access).
- Read-only AWS CLI for the experiment and incident-responder roles: retained, only when a work order authorizes it, profile scholarchain, region us-east-2, describe/list/get/logs only. The credentials are AccountFullAccessRole, so "read-only" is a procedural control, not an IAM restriction. The Phase 12 work order aligns CLAUDE.md and the agent docs with this wording.
- Ruling 2 residual (a bare same-venue match counts as an independent signal): carried forward as a disclosed limitation. Phase 16 reports precision on common-name gold pairs; a false merge traced to a venue-only signal gets fixed then. Local slice: probabilistic merges 13,257 -> 13,222; gold precision 1.0.
- Ruling 10 interpretation (rulings-interpretation-01.md): accepted. The LLM request timeout default is 30 s inside the 45 s per-query workflow bound. Phase 16 records p95 LLM latency and timeout counts and adjusts if timeouts occur.
- The pipeline's $8 per-run cost cap: approved. Cumulative spend across runs must stay under the $25 project cap (AWS spend limit $24), and the pipeline must refuse to start when its estimate exceeds the remaining budget in the cost ledger.
- answer-synthesis-v3 has not been tested against the live model (R2). Phase 16 evaluation runs on v3 and reports the false-VERIFIED rate for semantic claims (ruling 11 residual risk).

## Carry-forwards
- As listed in carry-forward.md, plus:
  - DynamoDB jobs/idempotency/query-record stores (Phase 14, ruling 5).
  - Live AWS integration tests: storageAwsLive, PutVectors overwrite confirmation, EMR Hadoop and Spark smoke runs (Phases 14-15, R1).
  - CLAUDE.md and agent-doc alignment for AWS CLI access (Phase 12).
- AWS account facts: docs/spec/aws-account-setup.md (home region us-east-2, profile scholarchain via aws login, advanced features not activated, $24 spend limit).
