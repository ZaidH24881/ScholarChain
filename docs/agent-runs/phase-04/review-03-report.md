# Phase 4 review 03: code-reviewer re-review report (summary recorded by orchestrator)

Work order: `review-03-work-order.md`. Reviewer status: COMPLETE. Verdict: **REQUEST_CHANGES**.

## Per-item status
- Finding 1: NOT RESOLVED. Some rules are still untested; see the major finding.
- Finding 2: resolved.
- Findings 3 and 4: resolved. The formulas match the reported parts in order. The `opt` encoding is unambiguous.
- Finding 5: resolved. The String hash is unchanged, so the Phase 3 hashes are intact.
- Finding 7: resolved. The literal upper limits are acceptable as sanity bounds. A limit kept in configuration could raise itself. The Phase 3 precedent is the `neptune.port` range. The specific values are policy choices for the human to acknowledge.
- Finding 9: resolved. The `%`/space escape is injective.
- Finding 10: resolved. The new code is appended last.
- Ruling 3: resolved. `ScholarChainConfig` is back to the Phase 3 shape. The tests are real.
- Ownership: all changes are in `modules/core/**`.

## Blocking (major), owner domain-engineer
1. **Finding 1 remainder.** These validator rules still have no failing-case test. Deleting any one of them leaves all 313 tests passing.
   - (a) IdentifierLink provenance check, Validation.scala:850.
   - (b) `schema(...)` version check on MatchCandidate (806), IdentifierLink (849), and RejectRecord (896).
   - (c) RejectRecord rejectId format check, line 920. The current test uses a well-formed stale ID.
   - (d) RejectRecord blank `sourceRecordId`, line 910.

   Required: add tests for (a) to (d) with the expected codes and paths given in the agent report.

## Minor
2. **IdentifierLinkId omits `rawValue`.** Two same-method observations in one record still share an ID. For example, one DBLP record with two `ee` URLs for the same DOI produces one ID, with last-write-wins on `rawValue`. Human decision: either document an intended merge counted by a Hadoop counter, or add `rawValue` to the formula, which refreezes `il:` again.
3. **Undocumented narrowing in `PrefixSupport.trimAll` and `DblpPersonName`** (Ids.scala:384-389, 446-451). Control characters at or below U+0020 that `String.trim` used to strip, such as U+001F and U+0001, now cause rejection. This is arguably safer. Document it or test it. Owner: domain-engineer.

## Risks
- The human must recompute these frozen IDs:
  - `il:81e360198536f6f78622f5aee3568c4c`
  - `rj:99fe6d640599bcc64eb6dac4dc6e6f09`
  - MatchCandidateIdV and OpenAlexMention0Id, carried over from review 02.
- Recompute recipe: `<n>#` then `<utf8 byte length>:<bytes>` per part, then SHA-256, first 32 hex. n is 8 for the link and 10 for the reject, counting the domain tag.

Next gate: domain-engineer adds the missing tests and addresses or documents the minor findings, then a fresh `sbt check` and a fresh re-review.
