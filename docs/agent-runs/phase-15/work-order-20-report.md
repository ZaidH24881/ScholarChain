# Work order 20 report: infra-engineer (saved by the orchestrator; condensed)

STATUS: COMPLETE per the agent (pending review and human plan). readers.tf drops the model-key secrets; new module output container_secret_names; test assertion 8 (seen failing against the old behavior by a temporary mutation, restored); iam-review.md and security-scan.md updated.
Tests: query-task-env 1 passed, dashboard 2 passed, after the last edit. fmt (two files) and validate clean. trivy not re-run. Prediction unchanged: add 25, change 3, destroy 1 (no plan run).
Open for the human: query role shared by the readers; AWS-0104 acceptance for query SG reuse; container check of the graph role without a model key before deploy. Risk: an image without WO 09 cannot start readers.
Deviations: prompt.md and Phase 14 rules not read; regex searches; reads outside infra/terraform. No refusals.
