# Phase 10 rulings 04 (orchestrator, 2026-11-19)

Human instruction (2026-11-19): fix gate item 4 in Phase 10. service-engineer freezes one request and response JSON example per route plus the shared error body under `modules/services/src/test/resources/`, and adds tests in both directions: each frozen example decodes with the production codecs, and each live response from the fakes matches its example after IDs and timestamps are normalized. A renamed, removed or retyped field must fail a test. Test code and resources only; no production change. Skip the optional `tests/contracts` test. Then the full sbt check, one sbt at a time. No new review round for test-only additions. Update close-report section 10. Do not commit.

1. Routed as work order 08 to service-engineer (`work-order-08-service-engineer.md`).
2. The orchestrator checks the diff for any production change (anything outside `modules/services/src/test/**`). If there is one, it is rejected and routed back.
3. The orchestrator runs the full `sbt check` alone after the hook lock clears, and records it as check-04.
