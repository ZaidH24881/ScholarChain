Phase 17: produce documentation, final review, and release.

First, save this message verbatim to docs/agent-runs/phase-17/prompt.md, and copy docs/agent-runs/phase-16/standing-instructions.md to docs/agent-runs/phase-17/standing-instructions.md, appending the Phase 17 rulings below (use the Write tool with absolute paths). All constitutional files, control rules, hooks, permission denies, the one-sbt/one-docker-at-a-time rule (8 GB RAM), and every Phase 11-16 ruling stay in force, including: after any refusal an agent stops that line of work and reports; it never rephrases or splits a refused command. Read docs/spec/grading-requirements.md, docs/spec/submission-requirements.md, docs/agent-runs/phase-15/human-gate.md, docs/agent-runs/phase-16/human-gate.md, experiments/results/summary.md and experiments/results/evaluation-summary.md first.

Purpose:
Turn the implementation and experiments into a reproducible course submission.

Why:
A distributed system that only its authors can run is a temporary performance, not an engineering deliverable.

=== Work order (verbatim) ===

Use the documentation-engineer agent to create the complete ScholarChain documentation from verified repository state and archived experiment evidence.

Required documentation:
- README.md with student name, university email, project summary, architecture, prerequisites, exact build commands, exact local test commands, exact Terraform plan commands, deployment path, bounded data-run path, query examples, cleanup path, and known limitations.
- docs/architecture.md with build-time and runtime diagrams.
- docs/agents.md already owned by factory-engineer and referenced, not rewritten.
- docs/data-lineage.md tracing source dataset to Hadoop output, Spark output, stores, evidence, and answer.
- docs/threat-model.md covering prompt injection, data poisoning, credential exposure, over-permission, denial of service, destructive commands, and provenance tampering.
- docs/service-limits.md recording the current verified limits and Region availability used by the implementation.
- docs/runbook.md covering deployment, smoke tests, common failures, rollback, incident escalation, and cleanup.
- docs/evaluation.md with methods, raw-result pointers, tables, plots, uncertainty, and threats to validity.
- reports/final-report.md with problem, motivation, architecture, implementation, agentic workflow, experiments, results, costs, failures, lessons, and limitations.
- docs/demo-script.md for the final demonstration.
- An API specification or route reference.
- A complete deliverable index.

Rules:
- Replay commands before documenting them.
- Do not invent successful results.
- Link every result table to raw or derived evidence.
- State when an optional component was not implemented.
- Do not edit docs/agents.md or constitutional artifacts; route corrections to factory-engineer.

After documentation, use code-reviewer for a final read-only repository review and test-engineer for a final test run.
Create a release manifest containing commit SHA, image digests, Terraform plan checksum, dataset snapshots, run IDs, prompt versions, model versions, test counts, and artifact checksums.

=== Final gate (verbatim) ===
- sbt clean check succeeds from a clean checkout.
- Terraform validates and the archived plan matches the deployed environment or documented final state.
- README commands have been replayed.
- The bounded pipeline can be rerun.
- Query and evidence examples work.
- Final reviewer returns APPROVE.
- Cleanup script has been rehearsed in a safe environment.
- Release manifest is complete.

=== Human rulings for Phase 17 ===

P17-R0. Deadline and mode. Submission is due Monday 2026-11-30 20:00 CST. Targets: all drafts by Wednesday night 2026-11-25; one live session (P17-R4) on Thursday 2026-11-26 or Friday 2026-11-27; final gate by Friday night; hard stop Saturday 2026-11-28 23:00 CST (anything unfinished is documented as missing). Start with a 20-minute plan (docs/agent-runs/phase-17/plan.md): work orders, owners, estimates, every human-run step grouped into (a) local replays, (b) the single live AWS session, (c) final checks. Then PROCEED without waiting. Stop only for: a time-box overrun above 50%, a decision outside these rulings, spend beyond R8, or a constitutional change. Batch questions.

P17-R1. Identity: student Zaid Haidry, university email zhaid3@uic.edu, course CS441, UIC. Use exactly these; invent nothing else about me.

P17-R2. Grading first. Map every item in docs/spec/grading-requirements.md and docs/spec/submission-requirements.md to a file in a deliverable index (docs/deliverables.md: requirement, file, evidence, status MET / PARTIAL / NOT MET with reason). In particular the README must contain the agent catalog and the "Reproducing the agentic workflow" section the submission requirements name; the catalog summarises and links docs/agents.md without editing it. Check the submission requirements for the demo-video items and for whether a live endpoint must exist at submission; report what they say.

P17-R3. Sources and honesty. Every number, result and status comes from a committed file (Phase 11-16 records, experiments/results, releases/) and is linked. Reuse evaluation.md and summary.md: docs/evaluation.md may be a short entry page that links experiments/results/evaluation.md and summary.md rather than a copy (avoid two diverging copies). Negative results, deviations (B, C, D-100, image-standin readers, answer quality, guard false positives) and not-implemented optional components (OpenSearch, SQS embedding consumer, EMR managed scaling run) are stated plainly. Diagrams as Mermaid in Markdown.

P17-R4. Replay plan. (a) Local, human-run, no AWS: the README build and test commands; terraform fmt -check, validate and the offline tftests; the local bounded pipeline (or the smallest documented local replay of it) once; derive.py. (b) One live AWS session, human-run, in this order: restart Neptune; wait available; smoke test (one paid query); replay the README query and evidence examples with curl against the deployed API, saving outputs; a read-only terraform plan (plan 04) that should show no changes against the deployed environment; then I record the demo video following docs/demo-script.md; then stop. Prepare one human sheet for this session (docs/agent-runs/phase-17/live-session-sheet.md) with literal commands, expected outputs and stop rules, so the session takes at most 2 hours. (c) Final checks after the documentation commit: sbt clean check in a fresh clone of the release candidate commit (human-run), and the release manifest script.

P17-R5. Cleanup. Rehearse scripts/cleanup.sh with its dry-run mode against dev (safe: no changes) and record the output. The real teardown follows the demo recording, after you confirm the evidence is committed and the resource inventory (including vpce-0546ed2ed603baaf0 and any EMR leftovers) is reviewed — unless the submission requirements need a live endpoint at submission, in which case tell me and I decide. Record the teardown and a post-teardown inventory check in docs/agent-runs/phase-17/.

P17-R6. Release manifest: a committed script (human-run) that writes releases/release-manifest.json and a Markdown rendering: final commit SHA, image digests of deploys 01-03 (03 is the final), plan sha256s and approvals, dataset snapshot and run IDs (run-038f…, the EMR runs), prompt and schema versions with sha256, model IDs and versions (claude-haiku-5-5, voyage-4-lite ems1-8904872500bf63ee), test counts from the final clean-clone check, evidence directory checksums (SHA256SUMS), and checksums of every deliverable document.

P17-R7. Reviews. code-reviewer: one final read-only review of the whole documentation set and the release manifest against the repository; must return APPROVE (repairs by the owners, re-review once). test-engineer: interprets the final clean-clone check I run; no agent runs sbt while I do.

P17-R8. Budget. Phase 17 AWS spend: the always-on cost until teardown plus the live session; at most 1 paid smoke query plus at most 5 demo queries (LLM at most $0.10). No new AWS resources. Ledger as before (P16 ruling 11).

P17-R9. No production code changes. Documentation, the release-manifest script and test-only fixes. Defects become known limitations. docs/agents.md and constitutional files are not edited; any needed correction is listed for factory-engineer as a carry-forward.

P17-R10. Repository visibility: the submission requires a private repository. Give me the read-only command to check it (gh repo view --json visibility) and, if it is public, the command to make it private, for me to run.

Deliverables in docs/agent-runs/phase-17/: prompt.md, standing-instructions.md, plan.md, human-rulings.md, review-report.md, repair-log.md, cost-ledger.md, phase-close-report.md, phase-17-status.md, live-session-sheet.md, work orders and reports; plus every required document above, docs/deliverables.md, releases/release-manifest.json and its rendering. Do not commit, tag, push, or run AWS-mutating or paid steps. I write human-gate.md.
