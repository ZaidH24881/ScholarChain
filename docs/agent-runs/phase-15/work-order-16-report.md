# Work order 16 report: infra-engineer (saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (edits done in scripts/deploy.sh, rollback.sh, smoke-test.sh; NO syntax check, lint, or run: refused by the guard). Not accepted.

Before: deploy and rollback verified query only and did not check rolloutState or the newest revision.

## Changes
- deploy.sh, rollback.sh: `verify_service` for query, graph, evidence (revision = latest ACTIVE, one deployment, COMPLETED, running >= desired >= 1, pending 0; 300 s after services-stable; FAILED or timeout exits 1). Record adds `ecs.services[]`; schema string stays /3 (open question). Plan must name both readers, else exit 4.
- rollback.sh: exit 4 for a target commit without readers.tf (pre-Phase-15 state: full revert and deploy needed).
- smoke-test.sh: reader readyz steps, ecs covers three services, `graph-route` step, `--http-only` (RESULT smoke=http-only), `--alarm-wait` (waits only for -running-tasks alarms; still fails at the bound). COMMAND CHANGE: `--require-query` with a name also needs `--graph-node <id>`.
- Needs outputs graph_service_name and evidence_service_name. No new AWS permission.

## Risks / open
Routes.scala currently lacks the section 2 role groups (WO 09 pending): the smoke job poll depends on it. No retry on an evidence 404. scripts/README.md and reproduce.md not updated (WO 12). WO 13 command sheet needs `--graph-node sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c`.

Refusals 19 and 20 (refusals.md). Minor search-rule deviations disclosed.
