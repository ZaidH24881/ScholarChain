The five core fixes from work order 12 are done and verified. The agent
  couldn't run its own final sbt check: the guard misread ==> X in a quoted grep
  pattern as a redirect, and the agent stopped there as rule 12 requires. So I
  ran sbt -batch check myself, which rule 11 allows. It passed with EXIT=0: 201
  core tests and 4 contract tests, 0 failed, and the test marker was updated. I
  also recomputed the two new reference hashes with Python and both match.

  What changed in modules/core:
  1. Researcher IDs: the version must be written canonically (v1, no leading
     zeros). v01, v0 and oversized numbers are rejected without crashing, and
     only version 1 is supported.
  2. Unknown JSON fields: the library ignores them by default, and a test
     confirms that. Every record type, nested ones included, now rejects them,
     so a stray "reasoning" field fails to decode.
  3. WorkRecord content hash: it now has a defined formula (work-content/v1)
     that core recomputes and checks. It covers the source, record ID, title,
     year, DOI, arXiv ID and the authors' raw names in order.
  4. Answer summaries: an answer must now carry a hash of its summary text, the
     same rule claims already follow.
  5. Frozen wire examples: all 20 record types now have one, and a coverage test
     enforces it. Each gets 5 checks, including that an extra "reasoning" field
     is rejected.

  Schemas stay at v1, as you ruled. Two frozen files changed values only: the
  work-record hash is now the formula's value, and the answer-response hash went
  from empty to the summary hash. The report is in
  docs/agent-runs/phase-03/work-order-12-report.md.

  Carry-over: this was the fourth guard false positive this phase. Each time,
  text inside an inline command, such as a grep pattern or Python, was read as a
  shell redirect or as running a file. I'd group these into one
  factory-engineer task for a later phase. Nothing changes now.

  Status of your review-fix plan:

  ┌──────────────────────────┬───────────────────────────────────────────────┐
  │           Item           │                    Status                     │
  ├──────────────────────────┼───────────────────────────────────────────────┤
  │ Minors 1–4 and 9 (core)  │ Done; I ran sbt check and it passed           │
  ├──────────────────────────┼───────────────────────────────────────────────┤
  │ Minor 6 (role file)      │ Done; validator passes; needs your            │
  │                          │ ratification                                  │
  ├──────────────────────────┼───────────────────────────────────────────────┤
  │ Minor 5                  │ Deferred to the entity-resolution phase       │
  ├──────────────────────────┼───────────────────────────────────────────────┤
  │ M1, minors 7–8           │ Blocked on your decision below                │
  │ (datasets)               │                                               │
  └──────────────────────────┴───────────────────────────────────────────────┘

  Decision needed for work order 11: how should the OpenAlex pricing-page text
  be verified?
  - (b) Accept my WebFetch result (recommended). The page is
    https://help.openalex.org/access/pricing/, updated 2026-11-03, and it says
    "Every record is released under a CC0 public-domain license".
  - (a) Explicitly allow the agent to re-fetch it with a command that avoids the
    false positive.

  After that, the agent does the licence citation and both fetch-script fixes.
  Then you rerun the validator scripts, and the scoped re-review runs. Nothing
  is committed.
