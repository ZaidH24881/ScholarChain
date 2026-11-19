# Phase 10 rulings 05 (orchestrator, 2026-11-19)

1. **WO 08 ended on a refusal; that intent is closed.** The refused intent was to find out whether core defines uPickle readers for `AnswerResponse`, `Provenance` and `QueryPlan` (`work-order-08-report.md`). Under control rule 12, neither the orchestrator nor any agent pursues that intent in another form in Phase 10. That rules out a fixed-string search, reading core sources to answer it, and compiling a trial decode.
2. **Gate item 4 is re-issued as work order 09 to service-engineer in a fresh context, with the refused intent removed.**
   - **Decode direction (a)** uses only the services-side production parsers and renderers named in the WO 08 report:
     - `QueryRequestParser.parse` for query requests;
     - `JobViews.json` for job bodies;
     - `ApiError(...).response` and `ErrorCode` for the error body;
     - `Cursor.decode` for neighbour cursors.
   - **Embedded core values** (`answer`, `provenance`, `plan`) and the routes with no production reader (node, health, readiness, metrics) are covered by the whole-value match direction (b). That direction fails on any renamed, removed, added or retyped field, at any depth.
3. **This is narrower than the human's instruction.** The instruction says each frozen example decodes with the production codecs. Decoding the embedded core values with core readers is left out, because whether those readers exist is the refused question. This is reported to the human, who can rule on it.
4. All other WO 08 terms stand: test code and resources only, the normalized paths are listed, there is no production change, and the orchestrator runs the full check.
