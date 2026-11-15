The re-review approved the review-03 fixes, with no blocking findings. sbt 
  check passes: 322 core tests and 4 contract tests. The test marker covers both
  changed files.

  All three items are resolved:
  - The four missing failure-case tests: each one now fails if the rule it
    covers is removed. The reviewer accepted the extra error in the blank
    sourceRecordId test, because it can't be avoided under the current rules.
  - Same-record links collapse: the ID formula is unchanged and the collapse is
    documented. The new test confirms the frozen il: ID didn't move.
  - Control-character rejection: it is now documented and tested, and ordinary
    spaces at the ends are still stripped.

  No frozen ID, JSON example or production logic changed.

  Two minor findings, both optional:
  1. Some normalizers still accept control characters. DBLP_KEY, GRID and the
     Phase 3 normalizers (DOI, arXiv, ORCID, OpenAlex) still strip U+0001 or
     U+001F at the ends, while ROR, ISSN, ISBN and DBLP person names reject
     them. The new comment on trimAll reads as if every normalizer rejects them.
     I recommend narrowing that comment to name the normalizers it covers.
     Making the others reject control characters would change ratified Phase 3
     behavior.
  2. One test example is unrealistic. The same-record test uses a bare DOI as a
     URL-derived raw value. It is a clarity issue only.

  The reviewer also noted two risks that are outside this scope:
  - The IdentifierLink validator never checks that rawValue normalizes to
    normalizedValue. Without that check, the "keep the smallest rawValue" rule
    can't be enforced at the contract level.
  - A blank sourceRecordId always produces two errors, so any counter that
    counts errors rather than records will count it twice.

  Before you commit: you still need to recompute these four IDs:
  - il:81e360198536f6f78622f5aee3568c4c
  - rj:99fe6d640599bcc64eb6dac4dc6e6f09
  - MatchCandidate mc:0ed96c449635e841102a9c1823ea4370
  - OpenAlex mention am:9cf5ee7a073a6fd039586e4c5d889a42
  
  The full inputs are in work-order-06-report.md (il:, rj:) and
  review-02-report.md (mc:, am:). The verdict is recorded in
  docs/agent-runs/phase-04/review-04-report.md. Nothing has been committed.

  Should I route the two minor fixes to domain-engineer, using the narrower
  comment for the first, or leave them as carry-overs? I can also add the
  rawValue check to the carry-overs if you want it tracked.
