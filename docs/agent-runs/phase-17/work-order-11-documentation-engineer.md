# Work order 11 (documentation-engineer): live-session, teardown and cost results

Rules: docs/agent-runs/phase-17/common-rules.md (every number comes from a committed or recorded file and is linked; not-run and deviation items are stated plainly; no sbt or docker; report under 150 lines). Estimate 30 min. Do not edit docs/agent-runs/**, docs/agents.md or any file you do not own.

Sources. Read them with Read; the two teardown logs are large, so read only the cited lines:
- docs/agent-runs/phase-17/gate-draft.md, sections 1 to 3 (an orchestrator summary; cite the primary files below, not the draft).
- smoke-04.txt (lines 27, 33, 39, 135, 151, 171-179); live-query-01.json; live-explain-01.json; live-dynamodb-01.json; live-graph-node-01.json; live-s3vectors-01.json; plan-summary-04.txt; cleanup-list-only.txt (do not read in full).
- teardown.txt lines 11084-11089; teardown-2.txt lines 10605, 10877-10883, 10916, 11446-11462 and 11540.
- repair-log.md rows T-1 and T-2; cost-ledger.md; human-rulings.md, "Cost ruling".
All are under docs/agent-runs/phase-17/. Evidence commit: 78ed82c.

Edits:
1. **README.md, docs/deliverables.md, reports/final-report.md.**
   - Replace every PENDING or "to be recorded" item that these sources answer: smoke 04, the live query example, explain, the DynamoDB record, the graph node (state it is image-standin, not a Neptune read), S3 Vectors, plan 04 (0/0/0, source_git_clean=false and why) and teardown.
   - Where a document says no smoke was fully verified (for example "0 of 5"), add that smoke 04 (Phase 17) ended `RESULT smoke=full`, exit 0, with query verification PARTIALLY_SUPPORTED. Quote the facts; do not call it "fully verified" unless the file says so.
   - The deployed application was torn down on 2026-11-29. Say that the API URL no longer serves, wherever the deployment link is given.
   - Teardown: state both runs plainly (T-1 and T-2, including `verify FAIL` with 47 Tagging-API entries and the service-level checks). Add that the by-ID confirmation is PENDING (step B2), and that log groups are kept until their retention ends.
   - Cost: measured 18.09 USD (Billing, 2026-11-28T14:11Z); estimate about 20.6 USD at teardown. The 20 USD project target is "probably NOT MET; final Billing figure PENDING (gate)". The 24 USD limit was not exceeded on these figures. Use exactly these numbers everywhere; they replace "about 14.7 USD AWS estimated to 02:40Z".
   - Final report: the sections on live operation and cost (previously sections 21 and 26; check the numbering).
2. **docs/runbook.md**, teardown section: add the two observed cleanup.sh behaviours as known issues, with their sources:
   - delete-images fails on multi-arch manifest lists, and a rerun of the same command completed it;
   - verify counts Tagging-API entries for deleted resources as REMAINING.
   Name the script owner (infra-engineer) and the carry-forwards CF-11 and CF-12. Do not suggest commands that the scripts do not have.
3. **docs/demo-script.md**: the order changed by the human cost ruling (human-rulings.md, "Cost ruling"). Part 2 was recorded during the live session on 2026-11-29. Part 1 is recorded after teardown with no AWS.
   - Update the "Order" bullet.
   - Update the narration of 1.12 ("plan 04 follows in Part 2" becomes a reference to plan 04 already shown, or to plan-summary-04.txt) and of 1.13 (the live dashboard no longer exists after teardown).
   - Keep the total at or under 15:00.
   - Leave 1.7, 1.11 and A-step references as they are: WO 12 updates them after the human's local replays.
4. Leave every item that depends on A1 to A8, the link check, C1 or C2 as PENDING.

Report:
- each edit with file and line;
- the list of remaining PENDING items, with file and line;
- the output of `rg -F -n "14.7" README.md docs reports` and `rg -F -n "PENDING" README.md docs/deliverables.md reports/final-report.md` after the edits.
