# Work order 01 report (documentation-engineer), received 2026-11-26

Saved by the orchestrator from the agent's final report. The agent was then resumed with two orchestrator notes it had not received in time: the query shapes, and the WO 02 findings. Any changes it makes after that are reported in a second notification, which is appended below.

STATUS: BLOCKED-ON. Owner: the orchestrator for the link check (declined, see refusals.md row 14), and the human for replays A1 to A7 and L3 to L8.

FILES CREATED:
- README.md (366 lines)
- docs/deliverables.md (171)
- docs/api.md (203)
- docs/runbook.md (96)
- docs/demo-script.md (68)
- docs/versions.md (51; needed because reproduce.md has no Claude Code, model or AWS CLI record)

FILES MODIFIED: none.

Replayed: `bash .claude/hooks/validate-agent-files.sh`, exit 0. "630 shell-level passes, 0 shell-level failures"; hooktest "545 passed, 0 failed".

Also run: `claude`, `aws`, `terraform`, `java`, `docker` and `uv` with `--version`. `gh` is not found on the agent's PATH.

Refusals: refusals.md rows 10 to 14, plus the docker --version disclosure.

Link check: NOT RUN (refusal 14).

NOT MET / PARTIAL in deliverables.md:
- NOT MET: the approved 10,000 and 50,000-work runs. The actual run is one slice of 5,421 works.
- PARTIAL:
  - Neptune graph queries: the graph service runs on image-standin.
  - S3 Vectors retrieval: self-match only.
  - Graph plus vector RAG: aws-hybrid query service only; smoke 03 PARTIALLY_SUPPORTED.
  - Evidence-backed claims: 0 of 5 smokes fully verified; 48 of 94 claims supported.
  - Enrichment datasets: linked as samples only; link count NOT RECORDED.
  - Automation: archive-evidence execute never run; cleanup pending.
  - Elasticity: no B, C or D-100.
  - ER gold-set size NOT RECORDED; test split n = 85.
  - Phase records: phase 00 has no human-gate or commit.txt; phases 00 to 04 have no close report.
  - Version record: model configuration NOT RECORDED.
  - Demo item 17: the bounded run shown is only a dry run.
  - Demo item 13: S3 Vectors.

Everything else is MET or PENDING a human step.

Demo video and live endpoint (the agent's reading):
- The logistics list requires a "Link to the demonstration video".
- The 22 demonstration items must be shown "without relying only on prerecorded screenshots".
- A live endpoint is not required: the deployed-application link is asked for only "when the deployment is still available". The orchestrator reads it the same way (plan.md finding 2).

Unverified or missing:
- startup-line-03.txt is 0 bytes.
- The smoke question text is rebuilt from smoke-test.sh:403.
- The effective request_records env of deploy 03.
- No observed /readyz 503 case caused by a missing COMPLETE run.
- Whether cleanup handles a stopped Neptune cluster.
- The bounded exercise's expected results are not recorded.
- CloudWatch dashboard retention.

A4 (the smallest documented local pipeline replay): the run-bounded-pipeline.sh dry run, which makes no AWS call. The command of the local Hadoop run (run-725dd1e5…) is not in any committed file, and Phase 16 group 7 did not rerun the pipeline. This means the final-gate item "The bounded pipeline can be rerun" is shown only by a dry run plus the archived EMR runs.

Human items:
- Fill in FINAL-TAG, FINAL-COMMIT-SHA, DEMO-VIDEO-URL and TEARDOWN-DATE in README section 9.
- Confirm the Claude Code version, the model configuration and the AWS CLI version in docs/versions.md.

Carry-forwards (factory-engineer):
- CF-6: guard false positives (`->` read as a redirect; rg over a loop variable).
- CF-7: no recorded Claude Code version or model configuration in CLAUDE.md or docs/agents.md.

## Addendum (second notification, after the orchestrator notes)
STATUS: BLOCKED-ON (unchanged). Files modified: docs/deliverables.md (three Edits) and README.md (section 6).

Commands: rg for `inMemory` in Composition.scala and Main.scala; rg for create-cluster in run-bounded-pipeline.sh; rg -c of `"id"` in prompts/benchmark/collab-benchmark-v2.json. All exit 0, with no refusal.

All four WO 02 findings were confirmed against their sources:
1. Jobs and idempotency keys are in memory (`Stores.inMemory` defined at Composition.scala:74, used at Main.scala:289). The baseline item "DynamoDB stores run or query state" stays MET, with the caveat that only query records are stored. The minimum criterion "Operational state is stored in DynamoDB" changes from MET to PARTIAL.
2. EMR is started with `emr create-cluster` directly (run-bounded-pipeline.sh:1559-1563), not through Step Functions. This is a deviation row (PARTIAL) and a README limitation.
3. Sizes: the integrated run at about 10,000 and 50,000 works stays NOT MET. S3 Vectors stays PARTIAL (within the 10,000-vector limit, but retrieval was only a self-match). "23" is a line count of `"id"`, and the document says so.
4. docs/deliverables.md exists, so the final report's link to it resolves.

The link check is still not run.
