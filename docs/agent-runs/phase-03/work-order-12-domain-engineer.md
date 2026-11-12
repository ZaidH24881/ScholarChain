# Phase 03 — Work order 12 — domain-engineer: review 01 minors 1, 2, 3, 4, 9

Authority: `docs/agent-runs/phase-03/rulings-07.md` item 2. Review: `docs/agent-runs/phase-03/review-01-report.md` (Minor section). Your previous reports: `work-order-03-report.md` and `work-order-07-report.md`. Your writes must stay under `modules/core/**`.

**Control rule 12 applies.** On any refusal, stop and report it verbatim. Do not retry in another form.

## Fixes

1. **Strict researcher-ID version parsing** (`Ids.scala:176,209-210`; `Validation.scala:264`).
   - Accept only the canonical form `v<positive integer without leading zeros>`, and only versions in the supported set (currently {1}).
   - `sc:r:v01:`, `sc:r:v0:`, and an oversized version such as `sc:r:v99999999999:` must be rejected as `MalformedId` (or as unsupported), never by throwing.
   - Validation must never throw. Tests must cover each of those inputs at both levels: `ResearcherId` parse and record validation.
2. **Reject unknown JSON fields** (`Json.scala`).
   - Decoding any wire record, including nested records, must fail when the JSON has a key that is not part of that record's schema.
   - First establish uPickle 4.4.3's actual default with a test.
   - Implement strictness with uPickle's supported mechanism, for example `allowUnknownKeys = false` in the custom config or the annotation. Do not use a hand-rolled post-check, unless the library mechanism cannot cover nested records; if so, explain why.
   - Tests:
     - an extra top-level key such as `"reasoning"` is rejected;
     - an extra key inside nested `provenance` is rejected;
     - an extra key inside a nested `AuthorMention` is rejected;
     - all frozen wire files still decode.
   - Schema versions stay at v1 (human ruling, rulings-05 item 3). Note in your report that this narrows v1 decoding before any data exists.
3. **Define the WorkRecord content-hash preimage** (`Validation.scala:229`, `Records.scala:68-82`, `Fixtures.scala:32-33`).
   - Define exactly what `provenance.contentHash` covers for a WorkRecord, as a documented and versioned formula. Prefer one that core can recompute and validate: for example SHA-256 over a canonical, length-prefixed encoding of the source dataset, source record ID, title, year, DOI, arXiv ID, and the ordered author raw names.
   - If you choose the raw source-record bytes instead, explain why, and say what core can and cannot check.
   - Validation must reject a WorkRecord whose hash does not match the formula, wherever core can recompute it.
   - Update the fixture and the frozen `work-record.json`, and record a fixed known-answer vector computed independently with Python `hashlib`, as you did before.
   - Changing the frozen value is a fixture correction, not a wire-shape change. The schema stays at `work-v1`, per the human ruling. Say so.
4. **Require a content hash on AnswerResponse summary text** (`Validation.scala:612`).
   - AnswerResponse provenance must carry `contentHash = sha256(summary)`, and validation must check it, as it does for AnswerClaim.
   - Update the fixture and the frozen `answer-response.json`.
   - Add a failing case (missing or wrong hash) and a valid case.
5. **Frozen wire examples for the seven missing records** (review minor 9): CanonicalResearcher, AuthorshipRecord, PublicationTeam, Venue, Institution, Topic, and GraphNode, plus a standalone AuthorMention if it is not already standalone.
   - Add golden files under `src/test/resources/wire/` and register them in `WireContractSuite` with both checks: encoding matches the golden text exactly, and decoding the golden text gives the expected value.
   - Each example must pass validation.

## Verify and report
- Run `sbt -batch check` without a pipe, then `echo "EXIT=$?"` (the shell is zsh). Paste the real tail with the test counts. It must pass after your last source change.
- In the report:
  - give the new researcher-ID grammar;
  - state the uPickle unknown-key default you observed, and how strictness is enforced;
  - give the WorkRecord content-hash formula with one worked known-answer example;
  - give the AnswerResponse hash rule;
  - list the new golden files, with the exact JSON for two of them;
  - list every changed frozen file and why it changed.
- Use your report contract.
