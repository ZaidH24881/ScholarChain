# Phase 11, work order 35: final re-read of the complete diff (repair-loop step 5; gate)

Owner: `code-reviewer`, three fresh contexts (35a, 35b, 35c). None of them took part in any earlier Phase 11 review or repair.
Issued by: orchestrator, 2026-11-20. Authority: `human-rulings.md` ("then a final code-reviewer re-read of the complete diff").
Read-only. Use Read, Grep and Glob.

Read first:
- `docs/agent-runs/phase-11/human-rulings.md` (binding scope)
- `rulings-interpretation-01.md`, `rulings-round-2-plan.md`, `carry-forward.md`, `repair-log.md`, `review-report.md`
- the work-order reports for your area
- `work-order-02-code-reviewer-template.md` (severity definitions)

## Test evidence (verified by the orchestrator)
check-23 passed: 1,800 tests, 1,799 passed, 0 failed, 1 skipped, 388 s. The marker is fresh and newer than every changed file (`check-23-evidence.txt`). You cannot run tests.

## The diff
All uncommitted changes against HEAD `060e458`. Without git, find the changed files from the work-order reports' FILES CREATED and FILES MODIFIED lists, then read the current text.

| Context | Area | Reports to read |
|---|---|---|
| 35a | `modules/core/**`, `modules/hadoop/**`, `modules/entity-resolution/**`, `datasets/**`, `scripts/**`, `build.sbt`, `project/**`, and the control plane (`.mcp.json`, `.claude/**`, `docs/agents.md`) | WO 09, 11, 15, 23, 28, 29, 30, 31, 33 |
| 35b | `modules/spark/**`, `modules/storage/**` (including `modules/storage/docs/storage-contract.md`) | WO 13, 24, 25, 34 |
| 35c | `modules/rag/**`, `prompts/**`, `modules/services/**`, `tests/**` | WO 01, 07, 08, 10, 12, 14, 17, 18, 19, 21, 26, 27, 32 |

## What to check
1. Apply all twelve review items to your area of the diff.
2. Verify that each ruling is implemented as written and goes no further: rulings 1 to 7, 9 and 10 in `human-rulings.md`. Treat the orchestrator's applications in `rulings-interpretation-01.md` as reviewable choices.
3. Confirm that every finding marked FIXED in `repair-log.md` for your area is actually fixed, and that the fix introduced no regression.
4. Confirm that `carry-forward.md` correctly records what was not fixed. Report anything left open that is neither fixed nor carried forward.
5. For `tests/**` (35c): check R6 (no weakened test). Review the documented er-v4 `rulesFired` update and the fixture changes.
6. For the control plane (35a): check that ruling 7 was implemented exactly, and that privileges only narrowed.

## Output
Your role's report contract. Use finding ids `B35a-<n>`, `B35b-<n>` and `B35c-<n>`. `APPROVE` means no critical or major verified finding remains in your area. Do not re-report items already listed in `carry-forward.md` unless the diff makes them worse.
