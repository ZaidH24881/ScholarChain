# Group 6 metric definitions (fixed before counting, 2026-11-24)

Scope: docs/agent-runs/phase-00 to phase-15, read-only. Every counted item is one CSV row: metric, phase, agent, item id, value, class or severity, source path, line or quote (at most 160 characters). Nothing is counted without a row. If the record does not decide, the value is `unknown`: excluded from rates, shown as missing data.

| Metric | Definition | Sources | Not counted |
|---|---|---|---|
| Work order | One distinct work order of one phase routed to one roster agent (a work-order file, or a named repair prompt acting as one in early phases) | work-order-*.md, repair-*.md | Templates, rulings prompts |
| First-pass accepted | The first report was accepted with no later correction of the same artifact before phase close. A correction asked by a reviewer, the orchestrator, a failed check or the human makes it not first-pass; new scope does not | repair-log.md, review reports, later work orders | Reviewer and test-engineer orders, listed apart: their job is finding |
| First-pass rate by agent | accepted / (accepted + not accepted), unknown excluded, n shown, Wilson 95% interval | ledger | No interval for n below 5 |
| BLOCKED-ON event | One agent report whose final status is BLOCKED-ON, by owner: orchestrator for `sbt check` (expected practice), human, other agent, policy | reports | Mentions, templates, quotations |
| Violation caught | One recorded refusal or stop by a hook, permission rule or stop hook in real work. Class: ownership, dangerous command, secret or state, stop hook, false positive (as the record says), other | refusals.md, orchestrator-refusals.md, reports | Deliberate probes (class `probe`, separate) |
| Control rule 12 violation | A retry after a refusal, as recorded | refusals.md, human gates | |
| Reviewer finding | One finding in a code-reviewer report at first statement, with the severity the reviewer gave, verbatim | review reports | Restatements in later rounds |
| Repair iteration | One repair round after a REQUEST_CHANGES verdict or failed check, ending in re-review or re-check | repair-log.md, repair-NN files | Scope additions |
| Manual intervention | One numbered human ruling made after the phase prompt, or a human unblocking step or direct human edit. Class: ruling, unblocking step, direct edit, gate condition | human-rulings*.md, rulings-NN.md, human-gate.md | Prompt rulings; planned human-run steps |
| Prevented unsafe action | A hook, permission, script gate or test that stopped a concrete unsafe or wrong action in real work, as the record describes | refusals, repair logs, incidents | Probes; author speculation |
| Substantial human rewrite | An agent-generated artifact whose content the record shows the human rewrote or replaced directly | rulings, gates, repair logs | Agent repairs after human findings |
