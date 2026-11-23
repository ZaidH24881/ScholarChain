---
description: Route a bounded ScholarChain Hadoop and Spark data pipeline run to deploy-engineer, which prepares the exact human-run command for the approved script and verifies the result.
argument-hint: <environment> <dataset-manifest-or-subset> [commit-sha]
---

# /run-pipeline

Responsible agent: `deploy-engineer`

Pipeline arguments: $ARGUMENTS

You are the orchestrator. Do not submit EMR steps or upload data inline. No tool call runs `scripts/run-bounded-pipeline.sh`: the human runs it outside Claude Code (executor `none` in `docs/agents.md`). Delegate one work order per stage to `deploy-engineer`, which prepares the exact command and then verifies the recorded output.

## Gates

1. The environment is an approved environment in `docs/agents.md`, and the infrastructure it needs has been deployed through `/deploy`.
2. The dataset subset is defined in `datasets/dataset-manifest.yaml` and is bounded: no full-corpus run without explicit human approval and a cost estimate.
3. The human has approved this run in this session, naming the environment, manifest or subset, and commit SHA.
4. The working tree is clean (`git status --porcelain` prints nothing), and the latest `sbt check` passed on that commit. `scripts/run-bounded-pipeline.sh` has its own rule, not the release tree rule of the plan-based scripts: with `--execute` it refuses a dirty Git tree and records the Git SHA, and its header names no `docs/agent-runs/` exception, so the human commits any evidence files first.
5. A larger manifest, higher partition count, or EMR scale-out counts as an expensive scale change and needs a separate human cost approval.
6. The human has written and committed the pipeline approval record `releases/approvals/<env>-pipeline-<label>.md` (`label`, `inputs_sha256`, `env`, `account`, `max_cost_usd`, `approved_by`, `approved_utc`; see "Load and pipeline approval records" in `docs/agents.md`). No agent writes it. The prepared command passes it as `--approval-ref releases/approvals/<env>-pipeline-<label>.md`, and `scripts/run-bounded-pipeline.sh --execute` refuses a missing, uncommitted, modified, or mismatched record. The run record `releases/pipeline-runs/<env>-<label>.json` is written by the script (generated); no tool call writes it.

## Work order to send: preparation

```text
Use the deploy-engineer agent to prepare the bounded ScholarChain pipeline run in environment
<env> for dataset subset <subset> at commit <sha>, approved by the human in this session,
with approval record releases/approvals/<env>-pipeline-<label>.md. Check read-only that the
tree is clean (git status --porcelain prints nothing) and that the record is tracked (git
ls-files --error-unmatch <record>); refuse otherwise. Do not run
scripts/run-bounded-pipeline.sh. Write the exact scripts/run-bounded-pipeline.sh --env <env>
--label <label> --execute --approval-ref releases/approvals/<env>-pipeline-<label>.md command
with that subset under MANUAL ACTION REQUIRED and return BLOCKED-ON OWNER: human with the
deploy-engineer report contract.
```

## Human step

The human runs the prepared command outside Claude Code and records its complete output under `docs/agent-runs/<phase>/` or pastes it into the next work order.

## Work order to send: verification

```text
Use the deploy-engineer agent to verify the bounded pipeline run in environment <env> for
subset <subset> at commit <sha> from the human-recorded output at <path>. Record dataset
snapshot, run IDs, configuration, output locations, counters, and duration in a release
record under releases/ (a .md report; never the script-written
releases/pipeline-runs/<env>-<label>.json), using read-only inspection only. Do not edit code, scripts, or
Terraform. Return the deploy-engineer report contract.
```

## After the agent returns

Present the prepared command, or run IDs, counters, and output locations. Route data-quality questions to the owning engineer: `hadoop-engineer`, `entity-resolution-engineer`, or `spark-engineer`.
