# Work order 55: incident-responder, incident report for the deploy-07 crash loop through the deploy-08 recovery

Authority: the human's Stage E instruction (2026-11-23): "Have incident-responder write one incident report under docs/incidents/ for the deploy-07 crash loop through to the deploy-08 recovery (detection, diagnosis, root cause, fix, verification, prevention via the new required-env gate), to be used as the course demo's 'failure and recovery example'."

## Sources (read only; quote from them, invent nothing)
- **Rulings and evidence:**
  - docs/agent-runs/phase-14/human-rulings.md, "Ruling F3" (the human's verbatim detection report: the CloudWatch line, ECS rollback to :1, stopCode EssentialContainerExited, exit 1, running 0) and "Ruling F4";
  - docs/agent-runs/phase-14/deploy-07.txt (the failed verify);
  - docs/agent-runs/phase-14/deploy-08.txt (the recovery).
- **Diagnosis and fix:** docs/agent-runs/phase-14/work-order-31-report.md (service-engineer diagnosis), work-order-32-report.md (infra fix, the query-task-env gate and review), work-order-34-report.md (the F4 Dockerfile fix and the AWS doc quote).
- **Verification:** human-local-container-check-f4.txt; work-order-36-report.md and work-order-38-report.md (the deploy 08 checks and record); the "D08 verified" line in human-rulings.md (Ruling F5 record: task definition :3, startup 118493 ms, keySource secrets-manager, ready=true).
- **Deployment records:** the deployment records under releases/deployments/ for deploy-07 and deploy-08, if present.

## Task
Write `docs/incidents/2026-11-23-deploy-07-query-crash-loop.md`. Sections:
1. **Summary.** Two or three sentences.
2. **Impact.** The query service had 0 running tasks from deploy-03 until deploy-08, and no user traffic was served. Give the time window from the records. Data and cost impact: none beyond hourly burn.
3. **Detection.** How it surfaced: deploy-07's verify step failed. Quote it, and quote the human's CloudWatch and ECS findings.
4. **Timeline (UTC).** From the records only.
5. **Diagnosis.**
   - the ECS stopped reason and the CloudWatch line;
   - the code trace: the required keys and where they refuse, with file:line from work order 31;
   - the second latent issue found during diagnosis: /tmp ownership on Fargate (F4), with the AWS doc quote.
6. **Root cause.**
   - `var.embedding_model_version` defaulted to CHANGE_ME and dev.tfvars did not set it.
   - Contributing cause: the local container check supplied the variables by hand, so it could not catch a task-definition gap.
   - Latent: the /tmp volume was root-owned 0755.
7. **Fix.**
   - F3: the dev.tfvars value, with the source of ems1-8904872500bf63ee.
   - F4: the Dockerfile VOLUME /tmp with 10001 ownership.
   - Both were fixed forward through reviewed commits and an approved plan (plan 08). No rollback and no manual change, per P14-R8.
8. **Verification.**
   - The F4 local check under Fargate /tmp semantics.
   - Deploy-08: exit 0, task definition :3, ready=true, startup 118493 ms, readyz 200, alarms PASS.
9. **Prevention.**
   - The new check.sh gate query-task-env. It renders the task-definition environment offline and asserts every required key from ConfigLoader's own lists, with no blank or CHANGE_ME value and the runtime format rules applied. Show that it failed on the pre-fix configuration and passes now.
   - The F4 local check procedure.
   - Remaining gaps: review findings P14-G-1 and P14-G-2 (gate robustness), and the agent smoke test, which cannot run without credentials.
10. **Lessons**, for the demo narrative.
11. **Evidence index:** file paths.

Every number and quote must come from a source file. Write "not recorded" where it is missing. Never include secret values; secret lengths, ARNs and version IDs are allowed.

## Constraints
- Write only that file.
- Read-only diagnosis: no AWS command (none is authorized by this work order), no smoke test, no human-only script, no read of state, .tfplan or key files.
- Use Read and single-pattern `rg -F`, with no pipes. If a command is refused, do not retry it.

## Report
- STATUS;
- the path written;
- anything "not recorded".
