---
description: Route a controlled ScholarChain elasticity, load, retrieval, or evaluation experiment to experiment-engineer.
argument-hint: <experiment-id> <environment> <manifest-path> <cost-bound>
---

# /experiment

Responsible agent: `experiment-engineer`

Experiment arguments: $ARGUMENTS

You are the orchestrator. Do not run load or experiments inline. Delegate one work order to `experiment-engineer`, which runs only `scripts/run-experiment.sh`.

## Gates

1. A committed experiment manifest exists under `experiments/**` and records commit SHA, dataset snapshot, configuration, resource limits, and Region.
2. The environment is an approved environment in `docs/agents.md`.
3. The human has approved the cost bound and concurrency or scale limits in this session.
4. No production algorithm, configuration, or threshold may change during the run. Needed changes go to the owner, and the run restarts as a new experiment.
5. Raw results are immutable once collected. Failed runs are reported, never discarded.

## Work order to send

```text
Use the experiment-engineer agent to execute experiment <id> from manifest <path> in
environment <env> within the human-approved cost bound <bound>.
Run only scripts/run-experiment.sh --env <env> with that manifest.
Collect raw results into a new run directory under experiments/<id>/raw/, derive tables and
plots by script, and report measured facts separately from interpretation, including failures.
Do not modify production code or configuration.
Return the experiment-engineer report contract.
```

## After the agent returns

Present results and raw-data locations. After raw outputs are frozen, route the written evaluation to `documentation-engineer`.
