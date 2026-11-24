# Work order 48: code-reviewer, round 9 (results draft against evidence)

Read common-rules.md, work-order-46-report.md (draft after the marker), work-order-47-report.md, the two new releases/deployments .md files, repair-log.md, human-rulings.md. Read-only. Check by reading and counting named files (no shell):
1. Numbers: sample every table in the draft against its source (F: requests per phase and status from run-record.json and phases.json, API Gateway metrics; timeline from actions.jsonl, ecs-services.jsonl, ecs-service-events.json, scaling-activities.json; A: pipeline-run records; D: phases, scaling activities, metrics 06 and 18-20; Track 2: load records, smoke explain files). List each wrong or unsupported number.
2. Claims: anything stated as fact that is inferred, anything that overclaims (elasticity, failover, vector retrieval, Neptune), any failure or partial run missing (compare with the phase records and refusals).
3. Consistency between the draft, the deployment reports, the ledger, and human-rulings.
4. Gate mapping against docs/spec and prompt.md: which gate items are met, met with a caveat, or not.
5. The draft's reproduction section and the derive.py options (--emr-hadoop, --emr-spark): are the paths and flags right (read derive.py argument parsing)?
Verdict per section; findings P15-10-N with severity and owner.
