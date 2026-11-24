# Work order 49: experiment-engineer, Experiment E text and derived cells

Read first: common-rules.md, human-rulings.md (last human entry), work-order-46-report.md (the draft), experiments/manifests/e-retrieval-modes.json. Time-box: 10 minutes for part 1.

Read only. Write no file: not under experiments/ and not elsewhere. No sbt, docker, AWS, derive.py run, or git write. One simple command per call; `Read` for files; a refusal ends that line of work (control rule 12).

Part 1, now: from experiments/e-retrieval-modes/raw/e-retrieval-modes-20261124t202535z-da95dc40575f/ (image-standin.txt, console.log, provenance.md), return exact OLD and NEW edits to the draft in work-order-46-report.md:
1. The Experiment E section: design as run, per-mode results (30 rows: 10 questions, 3 modes), counted by you from the raw file, with the fields' meaning from the benchmark source; what is and is not shown. Report the empty, zero and skipped rows as they are. Backend is the recorded one (image-standin); no S3 Vectors or Neptune claim. Latencies are local, single samples.
2. The E row of All runs, and the E parts of the Gate mapping, Failures, Limits and Reproduction text that are now stale.
3. Billing: the human says credits, about 0, keep 2.48 and estimates. Cost-section cells that say PENDING Billing follow from that; also the cost-ledger row of 20:30Z.
4. Experiment D, 100 clients: the human has not ruled. Say "not run; the approved manifest stops at 50".
Any claim not supported by a file you read: say so. Also list what is wrong or surprising in E, including anything that makes the mode comparison weak.

Part 2, by message after the human runs derive.py: the remaining PENDING derive.py cells from experiments/results/, and the stale status lines.

Report: STATUS, COMMANDS RUN, findings, edits. End with STATUS: BLOCKED-ON, owner human (derive.py).
