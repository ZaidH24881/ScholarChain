# Work order 31: deploy-engineer, Track 2 cycle command sheet. PREPARED, NOT STARTED

Start after the full check passes on the Track 2 tree. Run no script in this work order. Base: work-order-13-report.md sections 3 to 6, adapted; unwrapped, self-contained blocks.

1. Preconditions: 7c COMPLETE, 7d VERIFIED and 7e passed with 0 skipped (cite the committed records); D's raw results committed; Neptune available; ledger checked.
2. Prep commit (Track 2 paths only), package, 5b/5c for the query role's changes where possible without AWS (say what a local container cannot show: the aws backend), plan NN 02 (counts as confirmed by work order 27; stop otherwise), approval record, WAIT for the release-tree check, dry run, WAIT for AGREE, deploy, readiness (query `services.started` should show `backend=aws-hybrid graph=neptune vectors=s3-vectors analytics=image`: give the read-only log command), smoke (one paid query; count it in the 20), answer and explain records saved with a logged resolution of every ID (a tee'd form of 6i), semanticItems in the explain counters as the Track 2 evidence.
3. If the query task stays unready or the smoke fails: stop; report; the switch-back is the two lines and another cycle (no improvised change). Cutoff Tue 13:00 CST (P15-R17): after it, keep image-standin and document the deviation with the 7e evidence.
4. F then runs against this deployment: list what in sheet section 9f to 9i changes, if anything (the graph reader backend stays image-standin).
5. The LLM query count so far and after each step.
