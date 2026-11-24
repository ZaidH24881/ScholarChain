# Work order 26: experiment-engineer, derive.py minors, summary draft, A manifest references

Read common-rules.md, human-rulings.md (P15-R9 to R14 and later), review-report.md (round 3), cost-ledger.md, work-order-10-report.md (template). Time-box 60 minutes. experiments/** only; execute nothing there. Do NOT edit d-query-load, d-query-load-100, f-failure-recovery or e-retrieval-modes manifests (their approvals are coming).

1. derive.py: P15-3-1, 3-2 (break lines on gaps), 3-3, 3-5, 3-6, 3-7, 3-8, with self-test cases.
2. P15-R12: draft experiments/results/summary-draft.md from the template, all values PENDING, with P15-R9 disclosures and hardening, the N7 policy text, P15-R13, the raw-data location note, the corrected SampleCount text, E's documents-as-query and image-standin limits, the A fallback rule, and the deploy 01 facts recorded so far (smoke=full, PARTIALLY_SUPPORTED, evidence 2/2 at 6f as an unexplained observation). If the write is refused, end that line and return the text.
3. P15-R12: a-emr-baseline.json references the two pipeline approval records by path (releases/approvals/dev-pipeline-exp-a-hadoop-001.md, dev-pipeline-exp-a-spark-001.md). Their sha256 values exist only after the human writes them: put explicit PENDING placeholders and give the human the exact jq command to fill them after 8d and 8j. Update the caps to 2.00 per run and the 3000/600/2340 s limits. Keep the schema valid (by reading).
4. P15-R11: text for the gzip rule (25 MB) where the manifests/README describe raw data; say which file you changed.
