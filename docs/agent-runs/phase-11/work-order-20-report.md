# Phase 11, work order 20 report (code-reviewer, re-review of the B16a-1 repair, round 2). Archived and summarized by the orchestrator, 2026-11-20. The verdict and findings are verbatim in substance. COMMANDS RUN: 24 read-only calls, all listed by the reviewer.

STATUS: COMPLETE
OWNER: code-reviewer
VERDICT: REQUEST_CHANGES. 1 major (B20-1) and 2 minor (B20-2, B20-3).

FINDINGS:
- **B20-1 (major; items 6 and 8): a regression against round 1.**
  - Where: `RelationalTerms.scala`.
    - :80 and :124: the possessive pattern accepts only her, his, their and its.
    - :130-136: community, component and cluster count only after "same" or before "as".
    - :118-121: rank counts only before a fixed word list.
    - :149: degree counts only in "degrees of separation".
    - :169-171: names are removed only as whole tokens.
  - Inputs that verify (cited semantic item about Ada Lovelace):
    - "Ada Lovelace's network is dense." NameFold drops the apostrophe, giving "ada lovelaces network", so the name is not removed and no pattern matches.
    - "Ada Lovelace's community spans several groups."
    - "She sits at the center of the network."
    - "She has a high degree."
    - "She ranks highly among database researchers."
    - "She belongs to the giant component."
  - Impact: each of these matched a round-1 stem (network, communit, rank, degree, component, cluster). They are single-researcher graph-role and metric statements, so R7 and idsOut do not narrow them. Prompt rule 10 tells the model to use names, which makes the name-possessive form the expected phrasing.
  - Neither the residual-risk list nor any test covers this class. All R5b tests use pronouns with names = Nil.
  - Suggested repair:
    - Treat a folded name possessive (bundle name + "s") like her and his.
    - Restore bare graph-role and metric nouns (degree, centrality, component, community, network, cluster, rank as a verb) where no topical noun follows.
    - Add tests that pass the bundle names.
  - Owner: rag-engineer.
- **B20-2 (minor): over-removal remains.**
  - Where: RelationalTerms.scala:103, the shared-work pattern.
  - Inputs removed although they are topical: "Her work deals with query optimization." "She works on databases, with a focus on indexing." "Her papers on compilers with formal semantics…".
  - Impact: grounded topic text is removed, which fails safe. Only "works with relational data" is recorded. v3 does not warn about the pattern.
  - Owner: rag-engineer.
- **B20-3 (minor): pair relations not caught.**
  - Where: RelationalTerms.scala:158-162.
  - Inputs that pass: active advisor verbs ("Charles Babbage advised Ada Lovelace", "studied under"); "Charles Babbage's student".
  - Impact: these are pair relations, so R7 and idsOut narrow them, and this is not a regression. The residual list should name them, along with the B20-1 class.
  - Owner: rag-engineer.

ANSWERS:
1. B16a-1 is fixed for prefix over-matching, but fail-closed coverage regressed (B20-1). "work … with" phrasing is still removed (B20-2).
2. B16a-2 is narrowed acceptably. The residual list is honest but incomplete.
3. Yes: relational claims caught in round 1 now verify (B20-1). Other round-1 stems ("collaborative relationship", "many connections") are a plausible but unverified further regression.
4. v3 is consistent with the verifier. Version references, conf, audit, tests and examples are consistent. Gap: the prompt names "counts", but the verifier catches only digits and listed terms.
5. Mostly meets item 10. The gap is that no test uses bundle names or possessives.

TEST EVIDENCE CONSIDERED: check-13 as pasted.
RISKS: R5b is lexical, and its real error rates are unmeasured (deferred to the groundedness evaluation).
NEXT GATE: owner repair of B20-1 (round 3 on B04-1, the last round under R9), then re-review.
