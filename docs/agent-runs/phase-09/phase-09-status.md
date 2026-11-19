# Phase 9 status (orchestrator)

State: **closed by human ruling, 2026-11-18. Awaiting human ratification.** Nothing is committed.

## Plan
| WO | Owner | Scope | State |
|---|---|---|---|
| 01 | domain-engineer | VerificationStatus is VERIFIED, PARTIALLY_SUPPORTED, UNSUPPORTED or CONFLICTING; answer-claim-v2 and answer-response-v2 | done; check-01 passed (1,302 tests, 391 s) |
| 02 | storage-engineer | Local runtime stand-in over the real Phase 8 run; bounded-path fix; new reads (gaps G1–G4 found) | done; check-01 |
| 03 | storage-engineer | Ranking indexes, G2 (`queryIndex`, `rankResearchers`, `rankBridges`) | done; check-02 passed (1,309 tests, 361 s) |
| 04 | rag-engineer | All ten stages, LLM client, prompts and schemas v1, benchmark v1 | done (72 rag tests) |
| 05 | code-reviewer | The one review round | REQUEST_CHANGES: M1–M4 majors, 8 minors |
| 06 | rag-engineer | Repair M1–M4; synthesis v2; benchmark spec and generator v2 | done; check-03 passed (1,339 tests, 344 s) |
| 07 | code-reviewer | Narrow re-review | REQUEST_CHANGES: F1 |
| 08 | rag-engineer | F1 and F2 repair (subject ties) | done; check-04 passed (1,345 tests, 340 s) |
| 09 | code-reviewer | Re-review | REQUEST_CHANGES: F5. Human chose "Repair now" |
| 10 | rag-engineer | F5 repair (`holdsForAll`) | done; check-05 passed (1,357 tests, 363 s) |
| 11 | code-reviewer | Re-review | REQUEST_CHANGES: F7. Human chose "General fix now" |
| 12 | rag-engineer | General subject-closure rule (TieMode, CheckedValue) | done; check-06 passed (1,362 tests, 336 s) |
| 13 | code-reviewer | Re-review with a full sweep | REQUEST_CHANGES: F8. Human chose "Fix and re-review" |
| 14 | rag-engineer | F8 repair (quantity window tie, field-coverage guard) | done; check-07 passed (1,366 tests, 327 s); check-08 passed (1,376 tests, 349 s) |
| 15 | code-reviewer | F8-only re-review (rulings-09) | **APPROVE** |
| — | human | --execute attempt 1 | every call HTTP 401 (key rejected); $0; `execute-01-diagnosis.md` |
| — | human | --execute attempt 2 | 16 of 18 synthesis replies cut off by adaptive thinking; $0.036168; `execute-02-diagnosis.md` |
| 16 | rag-engineer | Thinking disabled and OUTPUT_LIMIT_REACHED; leak-only scoring for retrieved injection; fail-fast on 401/403; placeholder keys refused | done (118 rag tests); check-09: orchestrator run passed by marker (truncated output); human run passed cleanly (1,385 tests, 268 s) |
| 17 | code-reviewer | Narrow review of WO 16 | **APPROVE** (2 minors carried over) |
| — | human | --execute attempt 3 | completed; $0.038375; `execute-03-analysis.md` |
| — | orchestrator | Cost ledger, close report | `cost-ledger.md`, `phase-close-report.md` |
| — | orchestrator | Check whether `synthesis-max-tokens` can be overridden without a code or config-file change | not possible: there is no environment-variable or flag override, only a `--config` override file. Per the human, no run 4; the q23 real-model injection test is recorded as a known limitation |
| — | human ruling | A `--config` override file outside the repository is acceptable (Phase 5 precedent) | run 4 prepared: `human-benchmark-run-4-prompt.md`; dry-run with the override gives worst case $0.4626022 (`dry-run-run4-override-evidence.txt`) |
| — | human | --execute attempt 4 (override `synthesis-max-tokens = 4096`) | completed; $0.0477288; q23 answered and its injection was tested (`injectionOk: true`, no leak); q23 limitation removed (`execute-04-analysis.md`) |

## Rulings
rulings-01 to rulings-09 are in this directory. The later human decisions are recorded in the messages quoted in `execute-02-diagnosis.md`, `work-order-16-rag-engineer.md`, `check-09-evidence.txt` and `execute-03-analysis.md`.

## Refusals (none retried)
Every refusal is quoted verbatim in the report or diagnosis where it happened:
- orchestrator:
  - the execute-01 tally loop;
  - the execute-02 python tally over the scratchpad;
  - the execute-02 python read of the question set;
- agents: WO 04 risk 3, WO 06 risk 1, WO 12 risk 4.

## Carry-overs
See `phase-close-report.md`, "Known failure modes and carry-overs".
