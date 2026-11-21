---
description: Route a controlled ScholarChain elasticity, load, retrieval, or evaluation experiment to experiment-engineer, which prepares the exact human-run command and derives results from the recorded raw data.
argument-hint: <experiment-id> <environment> <manifest-path> <cost-bound>
---

# /experiment

Responsible agent: `experiment-engineer`

Experiment arguments: $ARGUMENTS

You are the orchestrator. Do not run load or experiments inline. No tool call runs `scripts/run-experiment.sh`: the human runs it outside Claude Code (executor `none` in `docs/agents.md`). `experiment-engineer` prepares the exact command, then derives results from the recorded raw data. Delegate one work order per stage.

## Gates

1. A committed experiment manifest exists under `experiments/**` and records commit SHA, dataset snapshot, configuration, resource limits, and Region.
2. The environment is an approved environment in `docs/agents.md`.
3. The human has approved the cost bound and concurrency or scale limits in this session.
4. No production algorithm, configuration, or threshold may change during the run. Needed changes go to the owner, and the run restarts as a new experiment.
5. Raw results are immutable once collected. Failed runs are reported, never discarded.

## Work order to send: preparation

```text
Use the experiment-engineer agent to prepare experiment <id> from manifest <path> in
environment <env> within the human-approved cost bound <bound>.
Do not run scripts/run-experiment.sh. Write the exact scripts/run-experiment.sh --env <env>
command with that manifest under MANUAL ACTION REQUIRED and return BLOCKED-ON OWNER: human
with the experiment-engineer report contract.
```

## Human step

The human runs the prepared command outside Claude Code, which writes raw results into a new run directory under `experiments/<id>/raw/`, and records the complete command output under `docs/agent-runs/<phase>/` or pastes it into the next work order.

## Work order to send: results

```text
Use the experiment-engineer agent to derive the results of experiment <id> from the raw
results under experiments/<id>/raw/<run> and the human-recorded output at <path>.
Derive tables and plots by script, and report measured facts separately from interpretation,
including failures. Do not modify production code or configuration, and do not rewrite raw
results. Return the experiment-engineer report contract.
```

## After the agent returns

- Preparation `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: human`: present the prepared command to the human. Never run it.
- Results `STATUS: COMPLETE`: present results and raw-data locations. After raw outputs are frozen, route the written evaluation to `documentation-engineer`.
