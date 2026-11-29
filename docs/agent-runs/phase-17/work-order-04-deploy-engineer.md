# Work order 04 (deploy-engineer): live-session commands L1 to L10

Rules: docs/agent-runs/phase-17/common-rules.md. Estimate 1 h. You prepare commands and verify recorded output only. You run no AWS command (not even read-only) and no script. You write no file: the orchestrator assembles docs/agent-runs/phase-17/live-session-sheet.md from your report. Sources: releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md and .json (deploy 03, final), the Phase 14 to 16 records (Neptune start, stop, and status commands used before; smoke runs; human sheets such as docs/agent-runs/phase-15/morning-sheet.md and docs/agent-runs/phase-16/human-sheet.md), scripts/smoke-test.sh usage, and the route sources in modules/services for the paths and the auth header.

Budget (P17-R8): 1 paid smoke query plus at most 5 demo queries; LLM at most 0.10 USD in total. No new AWS resources.

Prepare, in order, unwrapped commands with literal values (account, region us-east-2, profile scholarchain, cluster identifiers, and the API endpoint from the recorded outputs), one per block. Give each one an expected output and a stop rule:
- **L0**: credentials export, as used before (the human's own step); `read -s` for the API key into a variable that is never echoed; tee all output to ~/scholarchain-runs/phase-17/.
- **L1**: Neptune start. **L2**: a bounded wait loop or a repeated status command until `available`, about 10 minutes; stop rule if not available after 20 minutes.
- **L3**: smoke-test.sh with the real query (`--require-query`, the researcher Mengying Zhao from the gold pairs, the same as smoke 03), output saved to docs/agent-runs/phase-17/smoke-04.txt with the key redacted. Expected: /healthz 200, /readyz 200, and an answer with evidence IDs that the evidence endpoint returns. Expected status: PARTIALLY_SUPPORTED as in smoke 03 is acceptable; record it as it is.
- **L4**: the README query example with curl (POST /v1/query, the same question as smoke 03, an Idempotency-Key), saved to docs/agent-runs/phase-17/live-query-01.json. This counts as demo query 1.
- **L5**: the evidence endpoint for one evidence ID taken from L4 (the human copies it), saved. **L6**: the explain endpoint, saved.
- **L7**: a graph node read through the API (graph service), and read-only `aws dynamodb get-item` or `query` for the run or query record (the table and key names from the Terraform outputs and the storage contract), and one S3 Vectors query showing source pointers, if a read-only CLI form exists (`aws s3vectors query-vectors` needs a query vector; if it is not feasible, say so and use the recorded storageAwsLive evidence instead). Each saved.
- **L8**: the plan 04 command. infra-engineer prepares it in work order 03; reference it only.
- **L9**: the demo recording window. List which commands are re-run on camera and keep the query count at 5 or fewer.
- **L10**: Neptune stop, and the status check until `stopped`; or, if the human tears down the same day (plan.md finding 5), point to C4.
For every paid step, give its cost estimate (from the Phase 15 and 16 ledgers: about 0.002 to 0.003 USD per query), and keep a running count toward the limit of 6 queries.

## Report
Return the report in the work order format. Include: every command with its source record, the expected output and stop rule for each, the evidence IDs or values the human must copy between steps, and anything you could not determine from the records.
