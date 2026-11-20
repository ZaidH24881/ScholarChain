# Phase 11, work order 10 report (service-engineer): request desync after an early 413. Archived and summarized by the orchestrator, 2026-11-20. Results are as the agent reported them; the orchestrator read the main-code diff.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending)
OWNER: service-engineer

Diagnosis (confirmed and reproduced deterministically on raw sockets):
- When Content-Length exceeds the bound, `CaskRoutes.bodyOf` returns `RequestBody.TooLarge` without reading the body.
- Under Undertow 2.3.27 the typed 413 went out with `Connection: keep-alive` and the socket stayed open.
- The client's remaining body bytes were then parsed as the next request. Pre-fix evidence: `Raw(400,Map(content-length -> 0, connection -> close),)`. It failed on the first of 20 iterations.
- LifecycleSuite failed only intermittently, because the JDK HttpClient reuses the connection only when its upload overlaps the early 413.
- The agent infers from the test's history that 2.3.18 closed the connection; it had no Undertow sources to confirm this.

Fix: `modules/services/src/main/scala/scholarchain/services/Server.scala`, `CaskRoutes.all`. On `RequestBody.TooLarge` it calls `request.exchange.setPersistent(false)`, so the typed 413 is sent with `Connection: close` and the connection then closes. No other request leaves bytes unread. No build change, and LifecycleSuite is unchanged.

New feature test: `modules/services/src/test/scala/scholarchain/services/TransportSuite.scala` (4 raw-socket tests):
1. "413 on Content-Length: the body sent after the refusal never becomes the next request" (20 iterations).
2. "413 on Content-Length: the refusal closes the connection and says so".
3. "413 on an oversized chunked body: the rest of the body never becomes the next request".
4. "a body within the bound keeps the connection alive for the next request".
Tests 1 and 2 failed before the fix. Test 3 failed before the fix only because of the agent's first assertion, which it corrected to Undertow's real chunked behaviour; that test does not depend on the fix. All 4 pass after the fix.

Narrow results: `services/test` passed 3 times in a row (Total 63, Failed 0; 59 existing + 4 new). `scalafmtCheckAll` passed after `services/Test/scalafmt`, a shell-side formatting run that the stop hook does not record. No refusals. Three zsh glob errors came from the agent's own commands and were not hook refusals.

Risks reported:
1. A chunked body over the bound makes Undertow throw RequestTooBigException (UT000020) and terminate the connection itself. Cask's later write then fails with UT000002, and both stack traces go to stderr. The client gets no typed 413, but a desync is impossible. This existed before; it is a separate minor (C02-2, service-engineer).
2. Closing while the client is still uploading may show up as a TCP reset, so the client can lose the 413. Not checked under full-check load.
