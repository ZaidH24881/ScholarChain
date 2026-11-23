# Work order 54: deploy-engineer, deployment report for deploy 10 (Stage E, P14-R9)

Authority: docs/agent-runs/phase-14/prompt.md (P14-R9, Stage E); the human's Stage D report (2026-11-23), "Stage D PASSED ... Proceed with Stage E". /deploy verification work order.

## Recorded inputs (read only; all are human-recorded or script-written)
- **The deploy:** deploy 10 log, docs/agent-runs/phase-14/deploy-10.txt. If it is not there, look for the file under ~/scholarchain-runs/phase-14/ whose name contains deploy-10.
- **Records:** the deployment record releases/deployments/dev-20261123T090555Z-f159038ac0d1.json (script-written; never edit). The state backup is dev-20261123T090314Z-f159038ac0d1-deploy.tfstate with sha256 4dc0cebe...b269; record the path and hash only, never read the file.
- **Stage D:** docs/agent-runs/phase-14/stage-d-smoke-3.txt, stage-d-answer-3.json and stage-d-evidence-all.txt.
- **Earlier phase history:**
  - human-rulings.md: rulings C1, F1 to F7, E1, G1 and S1;
  - phase-14-status.md;
  - the work order reports 16 to 53, especially 19, 23, 38, 51, 52 and 53;
  - cost-ledger.md;
  - the earlier deployment records under releases/deployments/: the bootstrap and deploys 07, 08 and 09.
- Deploy 03, 07, 08 and 09 logs, plus the smoke 1 and 2 logs, under docs/agent-runs/phase-14/, where present.

## Task
Write `releases/deployments/dev-20261123T090555Z-f159038ac0d1.md`, the Markdown deployment report, beside the JSON. It covers:

1. **Release identity:**
   - env dev, account 653749717498, us-east-2;
   - git sha Z f159038ac0d18570b83b1dd23da1d3289c827b0a, HEAD at apply 40d85d9a;
   - plan 10 with PSHA10 and approval record dev-d345c92675da.md;
   - package manifest sha256 and image ID and digest;
   - task definition revision :5;
   - credential mode profile:scholarchain-process;
   - the data run run-038f46c4fec96549c8eff2ff2e90d2d7 with load_manifest_sha256 and data_index_sha256, and the load approval record;
   - the synthesis prompt answer-synthesis-v4 (hash edbf65a1...) and model claude-haiku-5-5.
2. **Execution model (P14-R0):** the human ran every AWS-mutating script outside Claude Code. Agents prepared the commands and verified the recorded output. No agent held AWS credentials.
3. **Deployment history this phase, as a table:**
   - the bootstrap;
   - deploy-03, failed at the dashboard (F1);
   - plan 04, rejected for a Cloud Map replace (F2);
   - plans 05 and 06, void;
   - deploy-07, verify failed with tasks exiting on CHANGE_ME (F3), plus the /tmp fix (F4);
   - deploy-08, healthy;
   - smoke 1, OUTPUT_LIMIT_REACHED (F5);
   - deploy-09;
   - smoke 2, MALFORMED_MODEL_OUTPUT (F6, F7);
   - deploy-10, passed.

   Give each its record path or log and its outcome. State that no rollback was run and no manual AWS change was made (P14-R8 fix-forward each time).
4. **Health and readiness:** startup and ready times, readyz 200 after 5 attempts, alarms PASS, ECS running count, all from the recorded logs.
5. **Smoke results (Stage D, P14-R7):** RESULT smoke=full and exit 0.
   - The query: jobId, queryId, status ANSWERED, verification VERIFIED, 7 evidence IDs, sync 504 at 15 s then a job poll 200.
   - Evidence, idempotency replay and the error path 401.
   - H5: all 7 evidence IDs resolve. The answer names Zhenge Jia with 2 joint publications, and Zhaoyan Shen ranks first with 3. Flag the gold q04 expectation for Phase 16.
   - Quote the key lines. Never copy any API key.
6. **Disclosed limitations:**
   - audit records in /tmp are lost on task stop (E1 point 5);
   - in-memory request state and the single query task overlap on deploy (D5/D7);
   - the serving path reads the image-baked stand-in, not the cloud stores (Track 2 is pending);
   - the deployed Cloud Map service has no custom health config (F2);
   - the agent smoke test cannot run under agents (no credentials), so readiness was proven by the human Stage D run;
   - /healthz answers before ready.
7. **Cost pointer:** link to docs/agent-runs/phase-14/cost-ledger.md.
8. **Rollback:** no rollback plan exists for this release. A rollback needs a human-run rollback plan, its sha256 and an approval record (/rollback). The previous image was 76ed36e7 (task definition :4).

Every figure must be quoted from a recorded file. Mark anything you cannot find as "not recorded"; do not estimate.

## Constraints
- Write only that .md file.
- No AWS command, no deploy.sh or other human-only script, no read of .tfplan, state or key files.
- Use Read and single-pattern `rg -F`, with no pipes. If a command is refused, do not retry it.

## Report
- STATUS;
- the path written;
- the sources used;
- anything "not recorded".
