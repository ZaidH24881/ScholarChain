# Phase 02 — Work order 02 — skeleton placeholders (one sub-order per owner)

Ruling: `docs/agent-runs/phase-02/rulings-01.md`, item 2. Context: `docs/agent-runs/phase-02/work-order-01-report.md`, BLOCKED-ON section.

Each owner creates **only** an empty `.gitkeep` file in each directory listed for it, so git tracks the directory. No source code, no scripts, no configuration, no README, no logic. Do not create any file outside your list. If your Stop hook requires a passing `sbt check` (writes under `modules/`, `tests/`, `prompts/` count as source), run `sbt -batch check` once and report the real tail.

| Sub-order | Owner | Placeholder files to create |
|---|---|---|
| 02a | domain-engineer | `modules/core/src/main/scala/.gitkeep`, `modules/core/src/test/scala/.gitkeep` |
| 02b | entity-resolution-engineer | `modules/entity-resolution/src/main/scala/.gitkeep`, `modules/entity-resolution/src/test/scala/.gitkeep` |
| 02c | hadoop-engineer | `modules/hadoop/src/main/scala/.gitkeep`, `modules/hadoop/src/test/scala/.gitkeep` |
| 02d | spark-engineer | `modules/spark/src/main/scala/.gitkeep`, `modules/spark/src/test/scala/.gitkeep` |
| 02e | storage-engineer | `modules/storage/src/main/scala/.gitkeep`, `modules/storage/src/test/scala/.gitkeep` |
| 02f | rag-engineer | `modules/rag/src/main/scala/.gitkeep`, `modules/rag/src/test/scala/.gitkeep`, `prompts/runtime/.gitkeep`, `prompts/schemas/.gitkeep` |
| 02g | service-engineer | `modules/services/src/main/scala/.gitkeep`, `modules/services/src/test/scala/.gitkeep` |
| 02h | dataset-engineer | `datasets/scripts/.gitkeep`, `datasets/schemas/.gitkeep`, `datasets/samples/.gitkeep` |
| 02i | infra-engineer | `infra/terraform/environments/.gitkeep`, `infra/terraform/modules/.gitkeep`, `scripts/.gitkeep` (do NOT create `scripts/check.sh` or any script) |
| 02j | deploy-engineer | `releases/.gitkeep` |
| 02k | experiment-engineer | `experiments/.gitkeep`, `load-tests/.gitkeep` |
| 02l | documentation-engineer | `reports/.gitkeep` |
| 02m | incident-responder | `docs/incidents/.gitkeep` |

Work order 03 (test-engineer) is separate: `docs/agent-runs/phase-02/work-order-03-test-engineer.md`.

Report with your normal report contract.
