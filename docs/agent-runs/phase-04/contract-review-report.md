The code-reviewer's verdict is REQUEST_CHANGES, with 3 blocking findings, all
  owned by domain-engineer.
     
  Everything else you asked about passed review:
  - Additive: the changes are additive only, and no Phase 3 record, enum or
    frozen example changed.
  - Six new records: all six decode strictly, carry provenance, and follow the
    v1 ID conventions.
  - Team cap (ruling 4): it is fully removed, with no remaining way to skip a
    team, and the oversize threshold is used only for reporting.
  - Check digits: ROR, ISSN and ISBN check digits are correct.
  - Configuration: no threshold default is hardcoded in Scala.

  Blocking (major)

  1. Three validators have no failure-case tests. The rules for MatchCandidate,
     IdentifierLink and RejectRecord are never tested against bad input. You
     could turn any of those three validators into one that accepts everything,
     or drop MatchCandidate's pair-ordering check, and all 275 tests would still
     pass (Validation.scala:782, 829, 861).
  2. The reject excerpt limit is not enforced. Validation.validate accepts a
     reject excerpt of any length. The only length check, checkExcerpt
     (Validation.scala:36-45), is never called by the RejectRecord validator or
     by any test.
  3. Two different link records can get the same IdentifierLink ID. The ID
     leaves out the source record ID and how the identifier was found
     (Ids.scala:617-650). Two duplicate source records with the same DOI
     therefore get one il: ID, so the last one written overwrites the other.
     That loses provenance, undercounts duplicates and makes the output depend
     on write order. Fixing this changes the IdentifierLink ID you already
     verified, so you would need to recompute it.

  Minor

  4. Reject IDs can collide. When a record has a source ID, the reject ID
     ignores which file and offset it came from. The same record rejected in two
     partition files gets the same rj: ID.
  5. Reject hash wording is wrong. The reject hash is documented as a hash of
     the raw bytes, but core can only hash decoded text.
  6. Policy version is not required everywhere. Only MatchCandidate requires
     policyVersion in its provenance. This matches what Phase 3 did.
  7. Hadoop config numbers have no maximum. For example, an excerpt limit of
     2147483647 loads without error.
  8. The TRUNCATE block policy drops candidates. Records past the block limit
     are not compared. The default is SPLIT, so this is a policy question for
     entity-resolution-engineer.
  9. Some identifier formats are rejected. Examples: "ISBN 978…" or "ISSN …"
     without a colon, ROR without https://, names containing a no-break space,
     and DBLP person keys that contain spaces.
  10. Wrong error code. A badly formed reject reason code is reported as a blank
      field.
  11. For you: the MatchCandidate and OpenAlex mention IDs are still checked
      only against the code that produced them. You can now recompute them from
      the full inputs:
      - MatchCandidate: AUTHOR_MENTION, am:9cf5ee7a073a6fd039586e4c5d889a42,
        am:c8ab010515821e9c73eda858a0e08980, features-v1, hadoop-v1.
      - OpenAlex mention: AuthorMentionId.derive(OPENALEX, "W123", 0).

  The reviewer also flagged one risk. hadoop is now a required configuration
  section, so a badly formed SCHOLARCHAIN_HADOOP_* variable would stop services
  and rag from loading their configuration.

  I recorded the findings in docs/agent-runs/phase-04/review-02-report.md.
  Nothing has been committed.

  Decision for you: for finding 3, should the ID include the source record ID
  and derivation, or should records be collapsed on purpose with a documented
  test? I recommend including both fields. Along with that decision, tell me
  which minor findings to include: I'd fix 4, 5, 7 and 10 now and leave 6, 8 and
  9 for later. Then I'll send the repair to domain-engineer, run sbt check, and
  have a fresh code-reviewer re-review it.
