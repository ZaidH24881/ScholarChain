# Phase 11, work order 22 report (code-reviewer: final re-review of round 3 on B04-1). Archived by the orchestrator, 2026-11-20. The verdict, answers and findings are summarized faithfully; COMMANDS RUN (14 read-only calls) is not repeated.

STATUS: COMPLETE
OWNER: code-reviewer
VERDICT: **APPROVE**. No verified critical or major finding remains. There are 4 minor findings, all fail-closed or documentation.

ANSWERS:
1. **B20-1 is closed.** Every WO 20 input was traced through the regexes with bundle names and is caught (RelationalTerms.scala :355, :270-275, :293-296, :264, :283, :290). Both the unit and the workflow tests pass names and assert exactly [R5b] and ALL_CLAIMS_FAILED.
2. **No B16a-1 input returns.** Topic and profile phrases pass with and without names. Some new frames remove other grounded topic text, which fails closed (B22-1).
3. **B20-2 is acceptably narrowed. B20-3 is closed for the listed inputs.** One advisor phrasing is still missed (B22-3, a pair relation that R7 narrows).
4. **The residual-risk header is honest. Its false-negative list is complete** for the classes the reviewer found ("lies on many shortest paths", "isolated node", "connects the theory and systems groups", "scores well on centrality"). The false-positive list is incomplete (B22-1, B22-2), and two comments are stale (B22-4).
5. **The tests meet item 10.** Minor gap: no precision tests for the new frames or for short-token possessives.
6. **A lexical R5b is acceptable as a fail-closed backstop with this documented residual risk.** It sits behind R5a, the v3 prompt rule, and R7 plus idsOut.
   - **The remaining false negatives are inherent to the lexical approach.** Unframed single-researcher graph-role statements cannot be told apart lexically from research-area uses. Further lexical rounds only trade false negatives for false positives.
   - **Only a structural claim-contract rule can guarantee this class.** Examples: the text must be entailed by or quoted from the cited semantic item, or semantic claims must be restricted to a closed topic and profile form. That needs a human ruling, and the reviewer recommends telling the human explicitly.

FINDINGS (all minor, owner rag-engineer):
- **B22-1** (items 6, 8, 11). New frames remove grounded topic text:
  - "She detects intrusions in the network."
  - "load balancing in a cluster"
  - "how the components interact"
  - "polynomials of small degree"
  - "Scientific Advisory Board" (raw advisor rule)
  - "tools for researchers" (PersonNoun within 2 words)
  - "supervised learning to student data"

  Fails closed. These classes are missing from the header.
- **B22-2** (items 6, 11). Every name token of two or more letters gets an "s" possessive, so a bundle name "Thi" turns "this" into a possessive and "Ha" turns "has" into one. Surname-only mentions are not replaced. The result is fail-closed removal that depends on the names in the bundle, and it is not in the header.
- **B22-3** (item 6). "She did her PhD with Charles Babbage." verifies. It is a pair relation, so R7 and idsOut narrow it, and it falls under the header's generic "paraphrases" entry.
- **B22-4** (item 11). The comments at Verification.scala:240-242 and the RelationalTerms.scala header at :18-20 still say names are "removed first". They are now replaced by the person token.

TEST EVIDENCE CONSIDERED: check-14 as pasted. The regexes were traced by hand, not executed.
RISKS: real error rates are unmeasured (deferred to the groundedness evaluation). The residual false negatives need a structural rule, which is a human decision.
NEXT GATE: the orchestrator presents the residual risk to the human under R9. B22-1 to B22-4 may optionally be fixed as header and comment updates, with no re-review required.
