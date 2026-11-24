# Work order 25: deploy-engineer, deploy 01 verification and deployment report

Read common-rules.md, human-rulings.md, plan-summary-01.txt, releases/deployments/dev-20261124T025700Z-1bcef4f79814.json, docs/agent-runs/phase-15/smoke-answer-deploy.json, and the human's logs in ~/scholarchain-runs/phase-15/ (deploy, readiness, smoke; list the directory with ls, Read the files; never a file under ~/scholarchain-secrets). One simple command per Bash call; no alternation patterns; run no script.

1. Verify against the plan and the approvals: image digest vs package, revisions, three services, readiness, smoke=full steps, alarms as recorded, evidence resolution. State what was recorded, not what is assumed.
2. The answer: PARTIALLY_SUPPORTED, 7 evidence IDs (Phase 14: VERIFIED). From smoke-answer-deploy.json only, say which claims are unsupported or weak, if the file shows it. No cause beyond the file.
3. evidence service 2/2/0 at 6f: record as an OBSERVATION. The human's "probably startup CPU" is unconfirmed; what evidence would decide it (scaling activity text, CPU series). It is not yet counted as the gate's scale-out.
4. Write releases/deployments/dev-20261124T025700Z-1bcef4f79814.md (P14-R9 contents plus the three services, P15-R9 disclosures, the execution model P14-R0). Mark anything not recorded as NOT RECORDED.
