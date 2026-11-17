# Phase 5, rulings-24 (human, 2026-11-17; recorded by the orchestrator)

These rulings answer the human-decision items in the work order 49 review.

1. **H1 and H7: one follow-up `factory-engineer` work order (work order 50).**
   - **Deny-only.** No rule may become more permissive.
   - **Refuse:**
     - command words that begin with `=`;
     - zsh glob qualifiers in unquoted words, for example `*(e:...:)` and `*(+...)`;
     - glob or wildcard characters in command words;
     - `rg --pre`, and any option of the grep replacement that runs a program.
   - **Probes.** Add block probes for each refusal. Add allow probes showing that ordinary commands are unaffected.
   - **Check.** Confirm that no existing block probe weakens.
2. **H6 and the text fixes, in the same work order.**
   - Role files say that agents run narrow sbt tasks and that the orchestrator runs the full `sbt check`.
   - Correct control rule 6: `sbt markTestRun` alone also writes the marker.
   - Correct or remove the unsupported claim in limitation 10.
3. **H2, H3, H5, H8: accepted.**
4. **H4: limitation 16 accepted.**
   - **Carry-overs:**
     - the lock-takeover race;
     - crash-versus-deny distinguishability in the tests;
     - the missing crash trap in the Stop hook.
5. **H9: yes.**
   - Regenerate the work order 47 outputs. No API calls.
   - Archive them under `docs/agent-runs/phase-05/`.
6. **Sequence.**
   1. Validator and hook tests.
   2. A narrow `code-reviewer` pass. It only confirms that the follow-up is deny-only and that the text is accurate.
   3. Update `phase-05-status.md`.
   4. Stop for human ratification of work orders 45 to 49 and the follow-up together.

   Do not commit.

**Orchestrator note on H9.** Only the orchestrator may write under `docs/agent-runs/**`. The orchestrator therefore re-runs the three work order 47 `EvaluateGoldMain` invocations itself:
- with the exact flags from work order 47;
- redirecting output to files under `docs/agent-runs/phase-05/`;
- with no API calls;
- before work order 50 starts editing the live guard;
- with one sbt at a time.
