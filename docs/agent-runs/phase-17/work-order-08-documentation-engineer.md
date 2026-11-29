# Work order 08 (documentation-engineer): demo cut and human rulings

Rules: docs/agent-runs/phase-17/common-rules.md. Estimate 45 min. Human decisions: docs/agent-runs/phase-17/human-rulings.md, "Decisions received" and "Orchestrator notes". Read them first.

1. **docs/demo-script.md: cut to 12 to 15 minutes of recording.** The specs set no length limit (orchestrator search).
   - Show each required item once, briefly. That means the 22 demonstration requirements of grading-requirements.md, plus project-spec.md:392 "at least three safe probes showing that the guard blocks prohibited commands" (three probes, not one) and project-spec.md:2783 D19 "Narrated system demonstration".
   - Give each item one screen, one sentence of narration and the seconds it takes, with a running total of 15:00 or less.
   - Move detail to the README or the final report and link it, instead of showing it.
   - Split the script into **Part 1, before Neptune starts (no AWS)**, recorded first: repository structure, ownership map, role file, three probes, test-stop gate, phase report and repair record, clean sbt check result (the archived log; the C1 log once it exists), dataset manifest and samples, Hadoop and Spark evidence and counters (archived EMR records), reproduction scripts and agent replay instructions, the bounded-run evidence (the Q5 wording), Terraform plan evidence (plan 04 file if recorded), and the dashboard and scale evidence from the archived D and F results. **Part 2, live** (live-session-sheet.md L9): the API query (a free replay of L4), evidence and explain, the unsupported-claim behaviour (from the answer's verification), the DynamoDB record, the S3 Vectors read, the graph node (say it is image-standin, not Neptune), and the CloudWatch dashboard if it is live. Then the cleanup or inventory evidence.
   - Keep the live-session-sheet.md step IDs and the budget (the default free replay, at most 3 of 6 queries). Never show the API key.
   - For each probe, take the probe command and its expected refusal from validate-agent-files.sh's block probes or from the README step 6. Pick three different policy classes (for example destructive Terraform, a secret read, and a write outside the agent's territory). Read them with Read; do not search with rg patterns that hold `(`, `|`, `->` or `$` (refusals.md rows 11, 13 and 16).
2. **docs/deliverables.md.**
   - (a) The final-gate item "The bounded pipeline can be rerun", and any row that depends on it: use exactly "MET BY ARCHIVED EVIDENCE, NOT RE-EXECUTED IN PHASE 17: the Phase 15 EMR rerun (exp-a-hadoop-002 + exp-a-spark-001, proven, 390/390 counters equal to the local run) plus LocalBoundedPipelineSuite in the clean check plus the Phase 17 dry run." Link the pipeline-run JSONs, modules/hadoop/src/test/scala/scholarchain/hadoop/LocalBoundedPipelineSuite.scala, and docs/agent-runs/phase-17/replay-a4-pipeline-dryrun.txt (PENDING A4). Add the final-gate items of the Phase 17 prompt as their own section if they are not there.
   - (b) ER gold set: MET, confirmed by the human (175 decided pairs, 111 same + 64 different, ≥ 170).
   - (c) The deadline row: "extended by the instructor according to the project owner (2026-11-26); safety tag submission-candidate-1 at 45aabd8". Make no other claim about the extension.
   - (d) Demo items: point them to the new demo-script steps, including the three probes.
   - (e) The link-check item: PENDING, run by the human (docs/agent-runs/phase-17/link-check.txt).
   - (f) Cleanup: teardown with `--keep-log-groups` (docs/agent-runs/phase-17/log-group-decision.md); the log groups expire after 7 days.
3. **README.md and reports/final-report.md.** Where the bounded rerun or cleanup is described, use the same Q5 wording and the log-group decision. No other changes.

Report: the edits with file and line, the new demo total in minutes and seconds, the three probes chosen with their sources, and anything you could not source.
