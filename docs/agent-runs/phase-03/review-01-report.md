# Phase 03 — Review 01 — code-reviewer report

**VERDICT: REQUEST_CHANGES**: 1 major finding, 9 minor findings. The reviewer will APPROVE, keeping the minor findings, if the human waives the major finding.

Orchestrator evidence added after the review: `find modules tests project build.sbt .scalafmt.conf -type f -newer .claude/.last-test-run -not -path '*/target/*'` returns nothing, so the last passing `sbt check` covers all source.

## Blocking (major)

**M1. The OpenAlex API licence is asserted without a source.**
- Location: `datasets/dataset-manifest.yaml:287-288` ("OpenAlex data is CC0 whether read through the API or the snapshot"); `datasets/schemas/openalex.md:5`.
- Problem: the only cited licence (`openalex.s3.amazonaws.com/LICENSE.txt`) sits in the snapshot bucket. The access path is API-only (ruling 3), and `license-verification.md` reports NO SOURCE CITED.
- Gate failed: "no dataset licence ... is invented". It also contradicts the manifest's own "nothing inferred from memory" header.
- Repair: cite an official OpenAlex page that states the API data licence, or mark the API licence scope `unknown` with a reason, or the human waives the finding.
- Owner: dataset-engineer, or a human waiver.

## Minor
1. **Malformed researcher-ID version.** `Ids.scala:176,209-210`, `Validation.scala:264`.
   - `sc:r:v99999999999:` throws NumberFormatException, although validation is documented never to throw.
   - `sc:r:v01:` is accepted as a second spelling of v1 and skips the formula check.
   - Owner: domain-engineer.
2. **Unknown JSON keys.** `Json.scala`: uPickle likely ignores unknown keys, so extra or v2 fields (for example a "reasoning" field) decode silently under v1. No test covers this. Owner: domain-engineer.
3. **WorkRecord content-hash preimage undefined.** `Validation.scala:229`, `Records.scala:68-82`: the text the hash covers is not defined, and any `sha256:` value passes. Owner: domain-engineer.
4. **AnswerResponse not hash-checked.** `Validation.scala:612`: its provenance is validated without `requireHash`, although `summary` is text. Owner: domain-engineer.
5. **Threshold boundary ambiguous.** `ScholarChainConfig.scala:67-70` and `scholarchain-reference.conf:81-84`: a score of exactly 0.93 is both auto-accepted and inside the inclusive LLM band. The semantics need stating. Owners: domain-engineer for the contract; entity-resolution-engineer for the policy.
6. **Role file conflicts with the human-run gate.** `.claude/agents/dataset-engineer.md:28` says "Run the manifest validation". Owner: factory-engineer (constitutional).
7. **Full-download gate untested.** Nothing tests that the full-download gate refuses without approval. In addition, `fetch-dblp.sh:72-85` makes three small network calls before it refuses. Owner: dataset-engineer.
8. **Time ceiling not enforced.** `common.sh:19-20`: `SC_CURL_MAX_TIME` can be raised from the environment, although a comment says doing so needs a manifest change. Size remains bounded. Owner: dataset-engineer.
9. **Records without frozen wire examples.** Seven records have none: CanonicalResearcher, AuthorshipRecord, PublicationTeam, Venue, Institution, Topic, and GraphNode. Owner: domain-engineer.

## Checked and compliant
- Semantic Scholar is fully excluded.
- OpenAlex has a secret placeholder only, and the key travels through stdin.
- Crossref abstracts are stripped, with no mailto and no personal email.
- The ORCID drop and kept lists match the rulings.
- Schemas remain at v1.
- `docs/agents.md` has no dataset-script rows, and control rule 12 and the human-run gate are present.
- Core depends only on uPickle and Typesafe Config, with no hardcoded configuration.
- Config precedence is tested.
- ID hashes are length-prefixed.
- Pair-ordering, self-pair, and window rejection are tested.
- Every record except RunManifest has provenance.

## Risks noted (not findings)
- DOI-first work IDs merge records that share a DOI.
- `sc:r:v1` researcher IDs can change when cluster membership changes.
- junit-interface 1.3.3 can still produce a phantom "1 failed".
- Typesafe Config is bundled into the job jars through core.
