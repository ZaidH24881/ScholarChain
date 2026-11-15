The re-review came back REQUEST_CHANGES, with one blocking finding left. Eight
  of the nine items are resolved: findings 2, 3, 4, 5, 7, 9 and 10, plus ruling
  3. Finding 1 is only partly resolved. All changes stayed inside modules/core,
  and the reviewer accepted the hardcoded upper limits on the hadoop config
  numbers.

  Blocking (major), owned by domain-engineer

  Finding 1 still has gaps. Four kinds of validator check have no test that
  fails without them, so any of them could be deleted and all 313 tests would
  still pass:
  - IdentifierLink provenance check (Validation.scala:850): no test gives a link
    invalid provenance.
  - Schema-version check: missing for MatchCandidate (:806), IdentifierLink
    (:849) and RejectRecord (:896).
  - RejectRecord ID format check (:920): the only test uses a well-formed but
    stale ID.
  - RejectRecord blank sourceRecordId (:910): never tested.

  Only tests need to be added; no production code changes.

  Minor

  1. Same-record duplicate links can still collide. This needs your decision.
     The IdentifierLink ID doesn't include rawValue. Take one DBLP record with
     two URLs for the same DOI, both derived the same way: both get one il: ID,
     and the second write overwrites the first. Your two original cases
     (different source records, and different derivation) are fixed.
  2. Names and identifiers with control characters are now rejected. The new
     trimming no longer strips characters such as U+0001 or U+001F, so values
     the earlier code accepted are now rejected. That's arguably safer, but it
     isn't documented or tested.

  Decision for you: for minor 1, should rawValue go into the IdentifierLink ID,
  or should these be treated as one link on purpose and counted by a Hadoop
  counter? I recommend adding rawValue. That fits your ruling that duplicates
  are counted, never overwritten. The cost is that il: changes again, so you'd
  recompute that one ID a second time.

  If you agree, I'll send domain-engineer the four missing tests, the rawValue
  change, and a documented test for the control-character change. Then I'll run
  sbt check and have a fresh code-reviewer re-review it.

  Your cross-check is still needed for these IDs:
  - il:81e360198536f6f78622f5aee3568c4c, unless rawValue changes it
  - rj:99fe6d640599bcc64eb6dac4dc6e6f09
  - MatchCandidate and the OpenAlex mention ID, carried over from earlier
  
  The reviewer confirmed the part lists are complete and gave the recipe.
  Everything is recorded in docs/agent-runs/phase-04/review-03-report.md.
  Nothing has been committed.

