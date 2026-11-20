# Phase 11, work order 08 report (test-engineer, part A3). Archived by the orchestrator, 2026-11-20. Results, failures and coverage are verbatim in substance. COMMANDS RUN is shortened; the agent listed all 111 tool calls.

STATUS: BLOCKED-ON
OWNER: test-engineer

FILES CREATED (tests/adversarial/src/test/scala/scholarchain/tests/adversarial/):
- ServicesAdversarialSupport.scala. Fixtures: production `Composition.build` over the production rag workflow, wired to the WO 07 graph and a fake Messages transport; GatedWorkflow; a throwing ID source; a step clock; audit and log sinks; a raw loopback socket helper; and an env map in us-east-2.
- ServiceIdempotencyAdversarialSuite.scala (8 tests, category 18).
- ServiceAuthAdversarialSuite.scala (14 tests, category 19).
- RedactionAdversarialSuite.scala (6 tests, category 20).
- ConfigOmissionAdversarialSuite.scala (9 tests, category 21).
FILES MODIFIED: none. `git status` shows only these 5 new files.

COMMANDS RUN (shortened): Read of the work order, the predecessor and review reports, and the services, core config, hadoop rejects and ORCID, and rag sources. Plain `rg -F` and `find` searches. Write and Edit of the 5 files. sbt runs: `adversarialTests/Test/compile` (one import fix), `testOnly` of the 4 new suites, `testOnly Redaction`, `scalafmtCheckAll` (failed), `adversarialTests/Test/scalafmt`, `adversarialTests/test` (console cut off, so counts come from 22 XML headers), and `scalafmtCheckAll` (success).
- REFUSED (step 51): `rg -n "^\s+test\(" .../modules/services/src/test/scala/scholarchain/services`. Verbatim: "ScholarChain policy BLOCKED this action. Blocked: Executing 'modules/services/src/test/scala/scholarchain/services' is denied: it is not an approved script location." This was the agent's own mistake: a regex with a banned `(` and a backslash. It was not retried, and the services module suites appear in the coverage table by name only.
- Process deviation (step 60): `rg -F -n "local(r)"` used parentheses in a fixed string. It was not refused.

TEST RESULTS: `adversarialTests/test`: total=190 passed=178 failed=12 skipped=0, errors 0. Counts are from the 22 JUnit XML headers, 2026-11-20 02:14:41 to 02:17:10; that is 153 existing tests plus 37 new.

| Suite | Tests | Failed | Time |
|---|---|---|---|
| ServiceIdempotency | 8 | 4 | 0.495 s |
| ServiceAuth | 14 | 5 | 2.271 s |
| Redaction | 6 | 2 | 0.044 s |
| ConfigOmission | 9 | 1 | 0.098 s |

The new tests add about 2.9 s. All 18 existing suites pass.

FAILURES (test | observed | expected | owner):
1. ServiceIdempotency "18. R5-4: an exception inside the run releases the reservation, so a retry is not stuck" | 500, then the retry gets 409 IDEMPOTENCY_IN_PROGRESS | the reservation is released and the retry returns 200 | service-engineer
2. ServiceIdempotency "18. R5-2: an in-progress reservation is never evicted by later keys" | with a store capacity of 2, later keys evict the running key; the duplicate gets 200 and the workflow runs twice (a duplicate paid run) | 409 and one run | service-engineer. The production capacity is 10000 (`InMemoryLimits.MaxRecords`).
3. ServiceIdempotency "18. R5-3: a job's result is its own after a later job with the same session and question" | GET /v1/jobs/{A}/result returns job B's body | job A's own result | service-engineer
4. ServiceIdempotency "18. R5-6: a replayed 504 carries the replaying request's requestId and traceId" | the body has "req-first" and the first traceId; the header has "req-second" | the body IDs match the replaying request | service-engineer
5. ServiceAuth "19. B04-6: a Secrets Manager secret that is a placeholder is refused at startup" | "CHANGE_ME", "changeme", "..." and a quote-wrapped value are accepted | refused, as EnvKeySource does | service-engineer
6. ServiceAuth "19. B04-6: a placeholder secret never authenticates a request that presents it" | `X-Api-Key: CHANGE_ME` authenticates | 401 or 503; readiness 503 | service-engineer
7. ServiceAuth "19. B04-5: after the cache TTL, a failing refresh is not retried by every request" | 6 Secrets Manager calls for 6 requests at one instant | at most 2 | service-engineer
8. ServiceAuth "19. C02-2: an oversized chunked body is a typed 413 PAYLOAD_TOO_LARGE" | the connection closes with zero bytes | a typed 413 JSON body | service-engineer
9. ServiceAuth "19. an unauthenticated POST is refused without waiting for its body" | no response within 1504 ms, because the server waits for the declared body | 401 without reading the body | service-engineer (rated low risk in dependency-review.md)
10. Redaction "20. B02b-1: a rejected ORCID summary's reject excerpt holds no email or address" | with max-excerpt-chars 65536, the excerpt contains `person.private@example.org` and `ZZ-PRIVATE-STREET-42` | neither appears | hadoop-engineer
11. Redaction "20. B02b-1: an accepted ORCID summary's origin excerpt, copied into conflict rejects, holds no email or address" | both values appear in RecordOrigin.excerpt and in the CONFLICTING_DUPLICATE reject | neither appears | hadoop-engineer
12. ConfigOmission "21. B02b-10: storage client timeouts and retry delays have an upper bound" | all 5 keys accept 604800000 ms | each value is refused | domain-engineer

COVERAGE BY REQUIREMENT:
- 18: ServiceIdempotency covers replay, conflicting bodies, concurrent duplicates, release after a failed run, and R5-2, 3, 4 and 6. GAP: cross-process stores (B03-4) and record TTL expiry.
- 19: ServiceAuth covers key variants with one uniform 401, placeholders, Secrets Manager down returning 503, roles, 15 malformed bodies plus invalid UTF-8 and 20000-deep nesting, 6 content types returning 415, the Content-Length 413, chunked 413, body before auth, the sync deadline returning 504 with the job later succeeding, and a store timeout returning 504. GAP: R5-5 (readiness timeout), Undertow header and parameter limits, graph and LLM timeouts through the routes.
- 20: Redaction checks that the API key, Secrets Manager errors, model reasoning and question text never reach logs, metrics, explain or audit. The fixture is proven live. It also covers B02b-1 at excerpt limits 512 (pass) and 65536 (fail). GAP: Crossref abstracts, stderr traces (C02-2), WireLogGuard on Secrets Manager.
- 21: ConfigOmission covers 17 required keys, each missing, blank or CHANGE_ME (51 loads); placeholders; a secret pasted in place of a key name; B02b-10; 12 out-of-range values; a missing file and config-version 2; Main.start refusing bad key variables. R3 documents current behaviour (PASS): aws.region accepts any well-formed region, including us-east-1. This is a change detector if the region is pinned (B02-5). GAP: the rag conf region (B05-3) and rag conf omissions.

Per-module coverage is in the agent's table. The orchestrator reproduces it in coverage-matrix.md. Module suite bodies were mostly not read; they are cited by name.

RISKS:
- Some tests encode reviewer readings an owner or the human may reject: the B04-5 bound, body before auth, and R5-2 (reduced capacity).
- The socket tests depend on Undertow 2.3.27 timing.
- The R3 test is a change detector.
- Deferred, profile scholarchain, Phase 14/15: live Secrets Manager (placeholder, throttling, WireLogGuard); Undertow behind the ALB; DynamoDB-backed idempotency and job stores.
- External spend: $0.00.

## Orchestrator notes
- The refusal is the known banned-character false positive. It was not retried, and no ruling is needed. The fixed string with parentheses is a recorded deviation.
- Failure 12 (B02b-10) needs a change to the configuration validation contract (new upper bounds), so it is escalated under R9 rather than repaired directly. Failures 1 to 11 go to the repair loop (WO 14 service-engineer, WO 15 hadoop-engineer).
