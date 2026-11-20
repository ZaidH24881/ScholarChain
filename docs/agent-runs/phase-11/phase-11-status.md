# Phase 11 status (orchestrator, 2026-11-20)

**State: READY-FOR-HUMAN-GATE.** Nothing has been committed, tagged or pushed. The human writes `human-gate.md`.

- **Final full check:** check-25 PASSED. 1,809 tests: 1,808 passed, 0 failed, 1 skipped (gated probe). 391 s. Marker fresh, and no source file is newer than it.
- **Final reviews:** WO 35a APPROVE, WO 35c APPROVE, WO 38 APPROVE (re-review of the WO 35b repairs). No critical or major finding remains.
- **Human rulings:** R1 to R11 are implemented; see `phase-close-report.md` section 2. The orchestrator's interpretations are in `rulings-interpretation-01.md`.
- **External spend:** $0.00.

## Deliverables (this directory)
| File | Contents |
|---|---|
| `prompt.md`, `standing-instructions.md`, `human-rulings.md` | inputs |
| `test-report.md` | work order A |
| `review-report.md` | work order B, round 1, plus updates |
| `dependency-review.md` | R4 |
| `coverage-matrix.md` | R7 |
| `repair-log.md` | R8; final states and check evidence |
| `carry-forward.md` | ruling 9 |
| `cost-ledger.md` | R2 |
| `phase-close-report.md` | close report |
| `rulings-round-2-plan.md`, `rulings-interpretation-01.md` | rulings round |

Also present: work orders 01 to 38 with their reports, `check-01` to `check-25` evidence and output, `orchestrator-refusals.md`, and `work-order-34-interruption.md`.

## Work-order summary
| WO | Owner | Result |
|---|---|---|
| 01, 07, 08, 32 | test-engineer | 157 adversarial tests (47 → 204), all 21 categories |
| 02-05, 02b-04b, 16a/b, 20, 22, 35a/b/c, 38 | code-reviewer | reviews and re-reviews; final verdicts APPROVE |
| 06 | dependency-updater | R4 review |
| 09 | build-engineer | Jackson test classpath; Undertow 2.3.27.Final |
| 10, 14, 19, 27 | service-engineer | desync fix; R5 items; v3 examples; services side of rulings 3, 4, 6, 9, 10 |
| 11, 15 | hadoop-engineer | CDATA; personal-data redaction |
| 12, 17, 18, 21, 26, 37 | rag-engineer | B04-1 chain (3 rounds); answer-synthesis-v3; LLM cap; pinned vector search |
| 13, 25, 34, 36 | storage-engineer | Neptune retry; RunLedger; COMPLETE gating; fail closed; key schemas; no-write reloads; re-stamp on recovery |
| 23, 33 | domain-engineer | load-manifest-v3.1; ruling 10 keys; er-v4 config |
| 24 | spark-engineer | v3.1 manifests; invariant gate; checkpoint cleanup; top-K |
| 28 | entity-resolution-engineer | rulings 1 and 2 (er-v4); paid adjudication persistence |
| 29 | dataset-engineer | fetch-script hardening; region |
| 30 | infra-engineer | pipeline region and profile; $8 cap; idle termination |
| 31 | factory-engineer | ruling 7 (constitutional) |

## Actions for the human at the gate
See `phase-close-report.md` section 8:
1. Ratify the WO 31 constitutional diff and start a fresh session.
2. Remove `"aws-api"` from `.claude/settings.local.json`.
3. Decide on aws-docs and on which agents may run read-only AWS CLI (B35a-2 and B35a-3).
4. Decide the same-venue signal question for the B02-2 residual.
5. Run the dataset validators.
6. Sign off the $8 pipeline cap.
7. Review the rulings interpretations.
8. Write `human-gate.md` and commit.

## Refusals
All were known false positives (the banned-character rule or text rule). None was retried and none needed a ruling: orchestrator 2, plus agents in WO 01, 07, 08, 12, 14, 23, 25, 30 and 31. One network interruption (WO 34) was recovered on the human's instruction.
