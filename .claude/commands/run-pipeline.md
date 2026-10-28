---
description: Run a bounded ScholarChain Hadoop and Spark data pipeline through the approved script, executed by deploy-engineer.
argument-hint: <environment> <dataset-manifest-or-subset> [commit-sha]
---

# /run-pipeline

Responsible agent: `deploy-engineer`

Pipeline arguments: $ARGUMENTS

You are the orchestrator. Do not submit EMR steps or upload data inline. Delegate one work order to `deploy-engineer`, which runs only `scripts/run-bounded-pipeline.sh`.

## Gates

1. The environment is an approved environment in `docs/agents.md`, and the infrastructure it needs has been deployed through `/deploy`.
2. The dataset subset is defined in `datasets/dataset-manifest.yaml` and is bounded: no full-corpus run without explicit human approval and a cost estimate.
3. The human has approved this run in this session, naming the environment, manifest or subset, and commit SHA.
4. The working tree is clean, and the latest `sbt check` passed on that commit.
5. A larger manifest, higher partition count, or EMR scale-out counts as an expensive scale change and needs a separate human cost approval.

## Work order to send

```text
Use the deploy-engineer agent to run the bounded ScholarChain pipeline in environment <env>
for dataset subset <subset> at commit <sha>, approved by the human in this session.
Run only scripts/run-bounded-pipeline.sh --env <env> with that subset.
Record dataset snapshot, run IDs, configuration, output locations, counters, and duration in a
release record under releases/. Do not edit code, scripts, or Terraform.
Return the deploy-engineer report contract.
```

## After the agent returns

Present run IDs, counters, and output locations. Route data-quality questions to the owning engineer: `hadoop-engineer`, `entity-resolution-engineer`, or `spark-engineer`.
