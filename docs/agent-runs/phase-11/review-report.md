# Phase 11 review report (work order B), round 1 (orchestrator consolidation, 2026-11-20)

**Merged verdict: REQUEST_CHANGES.** 9 major findings, 0 critical, 59 minor findings, across 7 independent read-only code-reviewer contexts. No reviewer wrote any file.

Source reports, archived verbatim except where they note a summary: `work-order-02-report.md`, `-02b-`, `-03-`, `-03b-`, `-04-`, `-04b-`, and `-05-report.md`. Each finding there carries the file and line, the failure input, the expected impact, the owner, and what the reviewer read.

## Review contexts
| WO | Area | Verdict | Major | Minor |
|---|---|---|---|---|
| 02 | core, hadoop, entity resolution, datasets | REQUEST_CHANGES | 2 | 6 |
| 02b | gaps of 02 | APPROVE (gap scope) | 0 | 11 |
| 03 | spark, storage, storage carry-overs | REQUEST_CHANGES | 4 | 8 |
| 03b | gaps of 03 | REQUEST_CHANGES (first-pass majors open) | 0 | 9 |
| 04 | rag, prompts, services, R5 carry-overs | REQUEST_CHANGES | 2 | 5 |
| 04b | gaps of 04 | APPROVE (gap scope) | 0 | 7 |
| 05 | cross-cutting, region sweep, ownership, current diff | REQUEST_CHANGES | 1 | 13 (B05-13 already fixed) |

Remaining coverage gaps, as each reviewer reported them: entity-resolution review and gold-set classes; parts of adjudication; LocalStandIn 310-500, LocalGraph query evaluation, the EmbeddingWork runner, RunRecords and BenchmarkMain; most module test bodies (item 10 is only partly covered).

## Major findings
| Id | Item | Owner | Defect (short) | Needs a human ruling (R9)? |
|---|---|---|---|---|
| B02-1 | 6 | entity-resolution-engineer | `WORK_TITLE_YEAR_AUTHORS_EQUAL` deterministically accepts distinct works with a generic title, the same year and the same first surname (no venue or co-author check) → fabricated coauthor edges with confidence 1.0 | Yes: match-policy change |
| B02-2 | 6 | entity-resolution-engineer | Common-name researchers merge at 0.986 on one `surname\|initial` coauthor collision plus venue; no name-frequency term | Yes: policy or threshold change |
| B03-1 | 1 | spark-engineer, storage-engineer | Load manifests are written even when graph invariants fail (non-converged components, null coreness, ID collisions), and before the run summary; loaders never check the summary | Yes: contract change (run-summary gate in LoadManifest), per the reviewer |
| B03-2 | 1 | storage-engineer | Separate Neptune and DynamoDB active-run pointers; one answer can mix run R2 graph values with run R1 evidence and provenance, with no check | Yes: contract change (cross-target run consistency), per the reviewer |
| B03-3 | 7 | storage-engineer | A partial DynamoDB load rewrites items in place, so reads under the old pointer silently return none or short results | Possibly: read-side fail-closed semantics |
| B03-4 | 9 | storage-engineer, then service-engineer | No DynamoDB stores for jobs, idempotency or query records; separate service roles cannot share state (Phase 10 carry-over C1, accepted then) | Yes: re-rating an accepted carry-over; large scope |
| B04-1 | 8 | rag-engineer | A SEMANTIC_DESCRIPTION claim can state a graph fact, cite a graph-fact ID, and still verify as VERIFIED | No (verifier fix within rag) |
| B04-2 | 12 | service-engineer, domain-engineer (new key) | LLM budget is per query only; no per-process, time-window or total cap and no rate limit. The reviewer notes it could be rated critical | Yes: severity, and a new config key (contract) |
| B05-1 | 4 | factory-engineer | `docs/agents.md` claims the aws-api MCP runs under a read-only IAM role, but the account offers only `aws login` AccountFullAccessRole; `aws-account-setup.md:11` also warns against an AWS MCP for coding agents | Yes: constitutional security change |

## Region sweep (R3)
- **Main configuration:** `modules/rag/src/main/resources/scholarchain-rag.conf:252` `aws-region = "us-east-1"` (rag-engineer; B05-3, B04-3, B02-8, B03-5).
- **Control plane:** `.mcp.json:32` and `docs/agents.md:245` default to us-east-1 (factory-engineer; B05-2).
- **Spec:** `docs/spec/project-spec.md:2636` `region: "us-east-1"` (human; B05-5).
- **Tests and fixtures:** core, storage and services tests, the storage Neptune loader golden file, and `datasets/scripts/test-validate-manifest.sh:240` (B05-4, B02-3, B02-4, B03-5, B04-4).
- **Validation:** regions are only checked as well-formed, never pinned to us-east-2 (domain-engineer B02-5; infra-engineer B05-6 for the pipeline script).
- **IAM:** no IAM user or long-term access key was assumed anywhere. The AwsLive suites use `ProfileCredentialsProvider`, which may not resolve `aws login` sessions (B05-7, deferred).

## R5 carry-overs (verified by WO 04 and WO 03)
| # | Carry-over | State | Owner |
|---|---|---|---|
| 1 | Secret refresh under lock | STILL PRESENT; made worse by B04-5 (failed refresh retried on every request) | service-engineer |
| 2 | ExpiringMap evicts in-progress entries; O(n) insert | STILL PRESENT | service-engineer |
| 3 | Query records keyed by (session, question) | STILL PRESENT | service-engineer |
| 4 | Reservation release on exception | STILL PRESENT (no try/finally; key stuck 86400 s) | service-engineer |
| 5 | Readiness without a timeout | STILL PRESENT | service-engineer |
| 6 | Replayed 504 body IDs | STILL PRESENT | service-engineer |
| 7 | `InMemoryLimits.MaxRecords` constant | STILL PRESENT | domain-engineer (key), service-engineer |
| 8 | Nested decode in ApiExamplesSuite | STILL PRESENT | service-engineer |
| C1 | DynamoDB adapters for jobs, idempotency, query records | STILL PRESENT (B03-4, rated major) | storage-engineer |
| C2 | Neptune check of bounded-neighbourhood | NOT VERIFIABLE (deferred, profile scholarchain, Phase 14/15) | storage-engineer |
| C3 | StorageExtraKeys / GraphVectorExtraKeys stopgaps | STILL PRESENT (B03-6) | storage-engineer |

## Deferred live checks (R1): "deferred, profile scholarchain, Phase 14/15"
- `storageAwsLive` (AwsLiveSuite, GraphVectorAwsLiveSuite), including credential resolution under `aws login` (B05-7).
- Neptune: UNION ALL per-branch ORDER BY/LIMIT and list `IN` (C2, B03-7); behaviour on duplicate `~id` (B03-8); empty-cell property retention (B03b-6).
- S3 Vectors: PutVectors overwrite confirmation; filtered-query recall (B03b-8c).
- EMR smoke runs of the Hadoop and Spark jobs.

## Repair state
Repair has not started. The majors that need a human ruling are escalated under R9, and the minors are grouped by owner. See `repair-log.md`.

## Round 2 and later (updated 2026-11-20)
- **Repaired and re-reviewed:**
  - B04-1 (major), over three rounds: WO 12, WO 17-19 and WO 21. Two review rounds raised new majors, B16a-1 (over-removal) and B20-1 (coverage regression); both are fixed. WO 22 gave **APPROVE**, and states that the remaining residual risk is inherent to the lexical approach (ruling 11).
  - New majors found during repair: C02-1 (request desync caused by the Undertow bump, fixed in WO 10), B16a-1, and B20-1.
- **Re-review verdicts:**
  - 16b (test diff): APPROVE, with minors B16b-1 and B16b-2.
  - 16a (production diff): REQUEST_CHANGES. B16a-1 was repaired. B16a-3 and B16a-5 remain open minors, and B16a-4 is folded into C02-3.
  - 20: REQUEST_CHANGES. B20-1 was repaired.
  - 22: APPROVE, with minors B22-1 to B22-4.
- **Majors still open (escalated under R9):** B02-1, B02-2, B03-1, B03-2, B03-3, B03-4, B04-2, B05-1. The merged verdict stays REQUEST_CHANGES until these are ruled on and repaired.
