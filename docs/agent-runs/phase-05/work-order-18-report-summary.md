Work order 18 (your ORCID ruling) is done and passes the full check. Before I
  send anything to review, though, the agent found a rule bug that could reshuffle
  the queue again, so I've stopped there.

  The test gate: I ran the full sbt check alone and it passed with no failures:
  
  ┌───────────────────┬──────────────┐
  │      Project      │ Tests passed │
  ├───────────────────┼──────────────┤
  │ core              │ 391          │
  ├───────────────────┼──────────────┤
  │ entity-resolution │ 170          │
  ├───────────────────┼──────────────┤
  │ hadoop            │ 118          │
  ├───────────────────┼──────────────┤
  │ adversarial       │ 47           │
  ├───────────────────┼──────────────┤
  │ contracts         │ 4            │
  └───────────────────┴──────────────┘

  The agent had no refusals.

  What changed in the policy (it's still called er-v1, now with rules revision
  er-v1-rules-2):
  - New REJECT reasons: two different ORCIDs is now a REJECT with reason
    ORCID_DISAGREEMENT, on the exact-ID path. It's checked before the
    deterministic rules and the score bands, so it can never be accepted or sent
    to the LLM. OpenAlex author IDs, DOIs and arXiv IDs work the same way, each
    with its own *_DISAGREEMENT reason.
  - CONFLICT is now narrower. It only covers:
    - a contradiction inside one entity, such as one mention with two ORCIDs;
    - a shared ID plus a disagreeing ID of another kind, such as one ORCID linked
      to two OpenAlex IDs;
    - a shared ID plus a deterministic reject.
  - On the whole slice: researcher CONFLICTs went from 39 to 1, and work CONFLICTs
    from 2 to 0. Those pairs are now REJECTs. The unresolved rate didn't change.
  - New tests: a new 7-test suite covers your cases, and each test fails without
    the change.

  Queue v2. It's modules/entity-resolution/gold/review-queue-v2.tsv; v1 is left
  untouched.
  - 260 rows, 131 calibration and 129 test, and 259 of its pair IDs are the same
    as v1's.
  - The 17 former CONFLICT rows moved to new "ID disagrees, high score" strata.
  - One new CONFLICT row was added, and one backfill row dropped.
  - The seed, the pair IDs and the er-split-v1 rule are unchanged, and all labels
    are empty.

  The bug. The one remaining CONFLICT is wrong. The rule
  SAME_WORK_DISTINCT_POSITIONS fires whenever two mentions are on the same work
  ID. It never checks their author position or whether they come from the same
  source. So an OpenAlex mention and a Crossref mention of the same paper are
  treated as different people. In this case both are first author and share an
  ORCID, so they're clearly the same person.
  - This could block cross-source linking in general, and inflate the
    deterministic-reject group: 7,031 pairs available, 15 of them in the queue.
  - The fix would require the same source and actually compare positions. That
    changes the deterministic rules, so strata may move again. 

  Policy version: MatchDecision still records er-v1 under the old rules and the
  new ones. Going to er-v2 needs domain-engineer to change the configured version
  in core first. Nothing has been labeled or left the module yet, so it's harmless
  today.

  Decisions for you:
  1. The rule bug: fix it now, before the queue is frozen? I recommend yes. It's a
     work order to entity-resolution-engineer: require the same dataset plus a
     real position comparison, regenerate the queue as v3 if any strata change,
     keep the split rule, then a full check.
  2. Version bump: have domain-engineer bump entity-resolution.policy-version to
     er-v2, then entity-resolution-engineer match it, also before the freeze? I
     recommend yes. Two small work orders, one after the other.
  3. Review: after those, I'd send work orders 17, 18 and the fix together to
     code-reviewer, so it reviews the final queue rather than one that's about to
     change. You'd start labeling only after it approves.

  The record is in docs/agent-runs/phase-05/work-order-18-report.md. No agents and
  no sbt are running, and nothing has been committed.

  STATUS: BLOCKED-ON (waiting for your ruling on the rule bug and the version bump
  before the combined review)
