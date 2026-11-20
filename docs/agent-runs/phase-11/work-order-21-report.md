# Phase 11, work order 21 report (rag-engineer): B20-1, B20-2, B20-3, round 3 on B04-1. Archived and summarized by the orchestrator, 2026-11-20. Results are as the agent reported them.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending)
OWNER: rag-engineer

Files:
- `RelationalTerms.scala` was rewritten. Its header now lists every known residual class.
- `Verification.scala`: comment change only.
- `RelationalPrecisionSuite.scala`: the Benign list moved, unchanged, into a companion object. No assertion changed.
- New `RelationalCoverageSuite.scala` (6 tests). The unit tests use bundle names "Ada Lovelace" and "Charles Babbage"; the workflow tests use the real bundle names.

## Matcher changes
**Bundle names.** Folded bundle names are now replaced by the token `xxpersonxx` instead of being removed. This keeps "worked with <name>" visible as a person reference.

**B20-1, possessives.** her, his, their, its, a folded name + "s" ("ada lovelaces"), or a name token + "s", followed by at most one non-topical modifier and then a role noun:
- role nouns: network, community, component, cluster, neighbour, bridge, centrality, coreness, k-core, rank, hub, connections, ties;
- not when a topical noun follows;
- a possessive "degree" counts unless an academic context follows;
- possessive people nouns ("Babbage's student") count.

**B20-1, bare nouns in frames:**
- "the" + noun, except "the network of" and "the X community" in the field sense;
- "center/core/periphery/edge of the" + graph noun;
- a location word (in, within, across) + graph noun;
- membership verbs (belongs to, member of, part of, joined) + graph noun;
- graph modifiers + community, and "giant component";
- a metric adjective + degree, centrality, betweenness, closeness, coreness or PageRank, but not "high degree of";
- "highly central", "is a hub/broker";
- rank used as a verb ("ranks highly", "ranks among").

**Round-1 stems re-checked:**
- collaborative + relationship or ties;
- relationship, ties, links or connections + with/to + a person;
- many or strong connections;
- path or edge to a person.
- Topical uses still pass: collaborative filtering, connected vehicles, shortest path algorithms, edge detection, nearest neighbor search.

**B20-2.** Shared work counts only before a person reference: a bundle name, him, them, each other, object "her", or a people noun within two words. "worked together" still counts. A raw-text check also catches "with" + a capitalized word, for names outside the bundle.

**B20-3.** advise, supervise or mentor + a person reference or a capitalized word; "studied under"; "trained under"; "under the supervision of"; a name-possessive "student" or "advisor".

Unchanged: the uncertainty text is still scanned; R5b reasons and abstention are as before.

## Tests
- Before the fix, `RelationalCoverageSuite` failed 6/6. Every B20 input failed, and so did the workflow tests.
- After the fix:
  - `rag/test`: Total 138, Failed 0 (run 3 times).
  - Rag adversarial: 33/33.
  - `services/test`: 80/80.
  - `scalafmtCheckAll`: success.
- The 16 benign corpus sentences still give no terms, with and without names.
- 17 more benign sentences using the same nouns with bundle names also give no terms. Examples: "Ada Lovelace's community detection methods", "her degree in physics", "a high degree of parallelism", "active in the database community".
- No refusals.

## Design limit (reported)
A fully bare graph noun ("She works on networks and …") cannot be told apart lexically from a topic. A pure bare-noun rule would bring back B16a-1 ("She works on neural networks and edge computing" would be removed). Graph nouns therefore count only inside the frames listed above, which cover every B20-1 input.

## Residual risk (reported; also in the RelationalTerms.scala header)
False negatives:
- a graph noun with no frame ("a community around her");
- an unlisted metric verb ("scores well on centrality");
- a possessive of a name not in the bundle;
- an uncapitalized unknown name;
- more than 3 words before "with";
- paraphrases ("shares a lab with").

False positives (these fail closed):
- "works with Spark";
- "top conferences";
- "industry partners";
- "member of the database community";
- "ran on the cluster";
- unlisted modifiers.

R7, R5a and idsOut still narrow pair leaks. Real error rates are unmeasured and are deferred to the groundedness evaluation.
