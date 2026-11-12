The scoped re-review returned APPROVE. There are no blocking findings, and all
  nine scoped items (M1 and minors 1–4 and 6–9) are confirmed fixed in the
  files themselves. The reviewer also confirmed the points I'd flagged:
  - The OpenAlex quotes match the verified wording exactly.
  - Strict JSON decoding covers every nested type, and the tests would fail if
    it were removed.
  - The no-network tests are sound, because every script calls curl through PATH
    and none by an absolute path.
  - The full-download approval flag can't be set from the environment.

  I supplied the two things it couldn't check without a shell. The sample
  checksums matched all three times I ran shasum: after work orders 01, 06 and
  11b. No source file is newer than the test marker. The report is in
  docs/agent-runs/phase-03/review-02-report.md.

  Three minor findings, none blocking:
  - A. Time limit on one dataset request: the scripts' size-check request has a
    fixed 30-second limit that SC_CURL_MAX_TIME can't lower, though the comment
    says it can lower every request. The test for "30 is accepted" uses the same
    value of 30, so it would pass for the wrong reason. Owner:
    dataset-engineer; a small fix.
  - B. Hash coverage gap: the work content hash doesn't cover the authors'
    source IDs (such as a dblp-supplied ORCID) or their affiliations, and author
    entries carry no hash of their own. A changed ORCID on an author entry
    would therefore pass validation. It's documented, but it is a provenance
    gap. Owner: domain-engineer, with entity-resolution-engineer; a reasonable
    carry-over to entity resolution.
  - C. Schema-version ruling needed: work order 12 changed v1 behavior in place.
    Those changes are strict rejection of unknown fields, a new meaning for the
    work hash, and a required summary hash. Your earlier keep-v1 ruling covered
    only the Semantic Scholar removal. My recommendation is to confirm v1 now,
    since no data exists yet, and record it.

  One record correction: when you chose "(b)" for work order 11, you meant
  option (b) in my message, "accept my WebFetch result". In rulings-07, that
  corresponds to option (a), citing an official page. So M1 was resolved by
  citing official pages, with my WebFetch accepted as the verification. I've
  written that clarification into the review report.

  To close Phase 3:
  1. Rule on C: confirm v1 for the work order 12 changes.
  2. Decide A and B: fix now, or carry over (I'd fix A now and carry over B).
  3. Ratify the control-plane changes: rule 12, the CLAUDE.md bullet, the 
     human-run gate bullet in docs/agents.md and the dataset-engineer role-file
     change. Then start a fresh session.
  4. Commit the phase yourself. 
  
  The carry-overs so far:
  - the full dblp download and subset counts, deferred to the Hadoop phase;
  - the OpenAlex key and budget measurement, deferred to the first data-fetch
    phase;
  - minor 5, the 0.93 threshold boundary;
  - the guard false positives on inline text;
  - pinning only junit-interface 1.3.6 as an option.
  
  Nothing is committed.


