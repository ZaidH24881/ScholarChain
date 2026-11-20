# Phase 11 close report: adversarial testing and full repository review (orchestrator, 2026-11-20)

**Status: READY-FOR-HUMAN-GATE.** All final reviews are APPROVE: 35a, 35c, and 38, which re-reviewed the 35b repairs. The final full check, check-25, passed with zero failures. The human writes `human-gate.md`, ratifies the constitutional change from ruling 7, and closes the phase. Nothing has been committed, tagged or pushed.

## 1. Gate status (prompt, verbatim items)
| Gate item | Status | Evidence |
|---|---|---|
| No critical or major verified finding remains | **MET** (subject to WO 38). All majors are fixed and re-reviewed: B02-1, B02-2, B03-1 to B03-3, B04-1 (3 rounds), B04-2, B05-1, plus those found during repair: C02-1, B16a-1, B20-1, B35b-1. B03-4 is ruled deferred to Phase 14 (ruling 5). The final reviews approved: 35a, 35c, plus 38 for the 35b repairs. | `repair-log.md`, `work-order-35*`, `work-order-38-report.md` |
| Every production behavior has a relevant test | **MET, with gaps listed.** All 21 categories are covered. Module gaps are named in `coverage-matrix.md`, and the deferred live tests in section 6. | `coverage-matrix.md`, `test-report.md` |
| All tests pass under their declared profiles | **MET.** check-25: **1,809 tests, 1,808 passed, 0 failed, 1 skipped** (the gated storage probe), 391 s. Tests tagged `AwsLive` are excluded (R1). The marker is fresh and newer than every changed file. | `check-25-evidence.txt` |
| No reviewer wrote production code | **MET.** Every code-reviewer report says FILES MODIFIED: none. | WO 02-05, 02b-04b, 16a/b, 20, 22, 35a/b/c, 38 |
| Repair records identify owners and rerun evidence | **MET.** | `repair-log.md` (rewritten with final states after B35c-2) |

## 2. Human rulings: how each was implemented
| Ruling | Implementation | Work orders |
|---|---|---|
| R1 generic titles | gtl-v1 list, er-v4 amendment (`POLICY-AMENDMENTS.md`). A match needs DOI equality, or venue + year + DBLP-key agreement (WorkRecord has no page field; disclosed). Tests: distinct Editorials do not merge; the same Editorial by DOI merges. | 28, 33, 32 |
| R2 weak coauthor evidence | er-v4 gate. One round. Slice merges: ACCEPTED 13,257 → 13,222 (probabilistic −35). Gold precision stays 1.0; recall 0.2162 → 0.2152. The same-venue headline case stays ACCEPTED, because the ruling lists venue as an independent signal. CARRIED for a human decision and Phase 16 measurement. | 28, 33 |
| R3 complete-run serving | `load-manifest-v3.1` (run ID, expected per-store counts). Spark writes the summary first and writes no manifest when invariants fail. Storage COMPLETE only when counts match. Pointers move only to COMPLETE runs. Readiness checks agreement through `agreedRun`; mismatch returns 503. Re-stamp before COMPLETE after a partial failure (B35b-1). Semantic search pinned to the agreed run (B35b-5). | 23, 24, 25, 27, 34, 36, 37 |
| R4 fail closed | Typed NO_ACTIVE_RUN, RUN_NOT_COMPLETE, RUN_MISMATCH → 503. Never partial data. Single reads re-checked after the read (B35b-2). Partial-load tests in storage, rag, services and adversarial. | 25, 26, 27, 32, 34, 36 |
| R5 deferred stores | Key schemas for `service-jobs`, `idempotency-keys` and `query-records` in `modules/storage/docs/storage-contract.md` §3. In-memory stores documented as single-instance and non-durable. Implementation carried to Phase 14. | 25, 27 |
| R6 LLM spend cap (major) | `scholarchain-rag.runtime.llm.max-total-usd-per-process` = 2.00, reserved atomically before each call and shared across the process. 503 LLM_BUDGET_EXHAUSTED, no Retry-After, log line with no secrets. Concurrency tests show overshoot is at most one call. Query embeddings are not metered, so they are not counted. | 26, 27, 32 |
| R7 remove aws-api MCP | Removed from `.mcp.json`, settings, four agent tool lists and `docs/agents.md`. Control text inserted verbatim; changelog added. The validator now fails if the server is re-added. **Constitutional: needs human ratification and a fresh session.** | 31 |
| R8 spec region | Verified read-only: `project-spec.md:2636` = us-east-2. | — |
| R9 minor scope | (a) no us-east-1 default, constant or test value remains; (b) security, logging, auth, timeouts, cost and deploy-dependent minors fixed; (c) B16a-3 and B16a-5 fixed. Everything else is in `carry-forward.md`. | 23-37 |
| R10 config keys | Storage timeout upper bounds (B02b-10); `services.query.max-records` (default 100, max 1000); `services.http.read-timeout-ms` (default 10000). All fail fast and are documented in the reference conf. Fit check: storage per-call timeout + LLM timeout ≤ workflow bound (interpretation I-1). LLM timeout default lowered from 60 s to 30 s. | 23, 26, 27 |
| R11 semantic-claim check | Lexical R5b accepted with its documented residual risk. False-VERIFIED measurement CARRIED to Phase 16. | 12, 17-22 |

The orchestrator's interpretations are in `rulings-interpretation-01.md` (I-1 fit bound, I-2 owner split, I-3 v3.1). The human may overrule any of them.

## 3. Work orders (summary)
- **Testing (work order A):** WO 01, 07, 08 and 32 added 157 adversarial tests (47 → 204) covering all 21 categories.
- **Review (work order B):** WO 02-05 and 02b-04b, then re-reviews 16a/b, 20, 22, 35a/b/c and 38.
- **R4 dependency review:** WO 06.
- **Repairs:** WO 09-15, 17-19, 21, 23-31, 33, 34, 36 and 37.
- **Refusals:** every one was the known banned-character or text-rule false positive. None was retried, and none needed a ruling. The details are in the reports and `orchestrator-refusals.md`.
- **Interruption:** WO 34 was cut off by a network outage and recovered on the human's instruction (`work-order-34-interruption.md`).

## 4. Phase 10 carry-overs (R5)
- **Fixed:** items 1-8, including R5-7 (via R10b) and R5-8.
- **Storage C1** = B03-4, deferred to Phase 14 (ruling 5).
- **C2:** deferred live test.
- **C3:** carried (B03-6).
- **Rag carry-overs:** carried to Phase 14.

## 5. R4 dependency review
- Undertow was raised to 2.3.27.Final for CVE-2025-12543, CVE-2025-9784 and CVE-2024-4109. The resulting request-desync regression was found and fixed (C02-1).
- Re-checks of CVE-2026-3260, CVE-2026-90584, a newer Cask and smallrye-common are carried to Phase 12 (the github MCP server was unavailable).
- See `dependency-review.md`.

## 6. Deferred live tests (R1): "deferred, profile scholarchain, Phase 14/15"
- `storageAwsLive` (AwsLiveSuite, GraphVectorAwsLiveSuite) and `LiveAwsSuite`, using the `aws login` default chain.
- Neptune: timeouts, bounded-neighbourhood semantics, duplicate `~id`, empty-cell retention, loaded-count verification.
- S3 Vectors: PutVectors overwrite, filtered recall, index lag.
- DynamoDB GSI consistency.
- Live Secrets Manager.
- Undertow behind the ALB.
- EMR smoke runs, including `--auto-termination-policy` together with `--auto-terminate`.
- Crossref `%2F` DOI URLs.

## 7. Cost
External spend: **$0.00** (`cost-ledger.md`). No AWS calls and no paid API calls.

## 8. Human actions at the gate
1. Ratify the WO 31 constitutional diff (ruling 7) and restart the session.
2. Remove `"aws-api"` from `.claude/settings.local.json`, which is human-owned (B35a-1).
3. Decide whether ruling 7 also covers `aws-docs`, and which agents may run read-only AWS CLI (B35a-2, B35a-3; `CLAUDE.md` wording).
4. Decide whether a bare same-venue match counts as an independent signal (B02-2 residual).
5. Run `datasets/scripts/validate-manifest.sh` and `test-validate-manifest.sh`, and record the output (WO29-H1).
6. Sign off the pipeline per-run cap of $8 (WO 30).
7. Review the interpretations in `rulings-interpretation-01.md`.
8. Write `human-gate.md` and commit.

## 9. Final review verdicts
| Review | Scope | Verdict | Minors (dispositions in `carry-forward.md`) |
|---|---|---|---|
| WO 35a | core, hadoop, ER, datasets, scripts, build, control plane | APPROVE | B35a-1 to B35a-8: 2 fixed by the orchestrator (records); the rest carried or waiting on human decisions (section 8) |
| WO 35b | spark, storage | REQUEST_CHANGES: B35b-1 major | B35b-1, -2, -3, -4 fixed in WO 36; B35b-5 fixed in WO 37; B35b-6 and -7 fixed by the orchestrator; B35b-8 carried |
| WO 35c | rag, prompts, services, tests | APPROVE | B35c-1 carried; B35c-2 fixed by the orchestrator (repair-log rewrite) |
| WO 38 | re-review of WO 36 and WO 37 | **APPROVE** | B38-1, B38-2 and WO38-R1 carried |

No critical or major verified finding remains. Ruling 9 limited each minor to one round, so new minors from the final reviews are carried forward with an owner, a target phase and a reason.
