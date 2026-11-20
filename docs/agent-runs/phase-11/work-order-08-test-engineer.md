# Phase 11, work order 08: adversarial tests, part A3 (services and cross-cutting), and the coverage-matrix input

Owner: `test-engineer` (fresh context)
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` (work order A), R6, R7.
Territory: `tests/**` only (R6).

Read first:
- `docs/agent-runs/phase-11/common-rules.md` (binding).
- `prompt.md`.
- `work-order-01-report.md` and `work-order-07-report.md`: your predecessors' parts A1 and A2, including their process deviations. Do not repeat them.
- The services and configuration findings in `review-report.md`, `work-order-04-report.md` (R5 carry-overs, B04-4 to B04-6), `work-order-05-report.md`, `dependency-review.md`, `work-order-10-report.md` and `work-order-02b-report.md` (B02b-1, B02b-10).

## Process, restated
- One command per Bash call. No pipes, no redirects, no chains, no background runs, no `tail`.
- `rg -F` fixed strings must not contain `(`, `)`, a backslash, `$`, `>`, `|` or `;`. WO 01, WO 07 and WO 12 each hit a refusal or a deviation over this. Search for a shorter literal substring instead.
- Run sbt from the repository root, in the foreground. When the console output is cut off, read the JUnit XML with Read.
- **Runtime budget:** the full check takes 392 s against a 480 s limit. Keep the total added runtime of your new tests under 20 s. Use no sleeps longer than about 100 ms, and keep loops and corpora small.

## Scope of part A3 (category numbers follow `prompt.md`)
18. Replayed workflow and idempotency. Cover the same Idempotency-Key with the same and with a different body, a concurrent duplicate POST, replay after failure, and R5 items 2, 3, 4 and 6 where they are observable through the routes: eviction of an in-progress reservation, records keyed by session and question, reservation release on exception, and IDs in a replayed 504 body.
19. API authentication, authorization, malformed bodies, and timeouts. Cover a missing, wrong or placeholder key (B04-6: a Secrets Manager placeholder through a fake key source); the wrong role's routes; a malformed JSON body; an oversized body (Content-Length and chunked, see C02-2); a wrong content type; and deadline and downstream timeouts. Also check that the body is not read before authentication, if that is observable (`dependency-review.md`).
20. Logging redaction. Cover the API key, Secrets Manager errors, and model text in logs, metrics and audit records. Also cover B02b-1 (the ORCID email and address in reject excerpts), using a fixture and a raised excerpt limit through configuration.
21. Configuration omissions. Cover required keys that are missing or blank; bounds (B02b-10: an unbounded storage timeout); region values (R3: whether a non-us-east-2 region is accepted, and assert the current behaviour as a documented test); and `CHANGE_ME` placeholders.

## Coverage-matrix input (R7)
Also return a table for categories 18 to 21 in the same form as WO 01 and WO 07. Then list each production module (core, hadoop, entity-resolution, spark, storage, rag, services) with its main behaviours and the suites that cover them, module suites included, so the orchestrator can build `coverage-matrix.md`. Mark gaps explicitly.

## Requirements
The same as WO 01 and WO 07: concrete assertions; failing tests stay failing and are reported with their owner; never weaken a test; deterministic and bounded; test names start with the category number, as `"<category>. <assertion>"`; no live AWS and no paid API.

## Commands
- `sbt -batch adversarialTests/test` (and any other `tests/**` project you change)
- `sbt -batch scalafmtCheckAll`

## Report
Your role's report contract, with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
