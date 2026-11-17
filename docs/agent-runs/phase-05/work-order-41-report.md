# Phase 5, work order 41: diagnosis of the all-abstain result and `er-adj-prompt-v2` (orchestrator record)

- **Agent:** `entity-resolution-engineer`
- **Agent status:** `BLOCKED-ON` (owner: orchestrator). No refusals and no API calls.
- **Narrow checks:** `entityResolution/test` 259/259 and `scalafmtCheckAll` passed.
- **Orchestrator full `sbt -batch check`** (run alone): core 420/0, entityResolution 259/0, hadoop 118/0, adversarial 47/0, contracts 4/0. `markTestRun` updated. Accepted on the test gate.
- **Deviation:** the first sbt call in the run was `cd … && sbt "…"`. That breaks the command rules, but it was not refused and is recorded here.

## Diagnosis (agent, ranked)

All 10 calibration pairs examined are DBLP–DBLP author mentions with these properties:

- identical names (name similarity 1.0);
- the same venue (`conf/dac`);
- 0 shared coauthors in 9 of the 10;
- no identifier shared across the two sides;
- scores between 0.73 and 0.92.

Ranked causes:

1. **Main cause: the decision rule sets abstain as the default with a bar that cannot be met.**
   - v1 rule 3 says: "accept only when the evidence clearly shows … abstain in every other case. Abstaining is always safe."
   - Every eligible pair is, by construction, one the policy found uncertain. So "clearly shows" can never be met, and abstaining is presented as risk-free.
2. **No guidance on what the evidence means.** v1 explains none of the following:
   - the DBLP four-digit disambiguation suffix;
   - that missing coauthor overlap is weak evidence;
   - what the features, the score, or the venue IDs mean.
3. **Minor: the untrusted-data wording could be read as "do not decide".**
4. **Not causes:**
   - **Missing or truncated evidence.** All fields are rendered. Positions appear through the `order.*` features. Nothing is truncated. Affiliations and identifiers are empty because the source records lack them.
   - **Schema.** All 61 replies were valid.
   - **`max_tokens` or thinking.** There were 0 incomplete replies. About 280 tokens per call were probably adaptive thinking.

## Pairs examined (leakage control)

- **Calibration, labels read one at a time** (10 lookups):

  | Pair | Researcher | Label |
  |---|---|---|
  | `erp:5ab41eeb` | Kahng | same |
  | `erp:799aae36` | Jerraya | same |
  | `erp:72b431cd` | Chakrabarty | same |
  | `erp:789511de` | Herkersdorf | same |
  | `erp:9beaddd9` | Huang | same |
  | `erp:7bad4dc7` | Du | same |
  | `erp:d8b47b37` | — | unlabelled |
  | `erp:9e005654` | — | unlabelled |
  | `erp:c342e682` | — | unlabelled |
  | `erp:e60fc3f2` | — | unlabelled |

- **Unlabelled queue rows seen, with no labels read:** 6 calibration and 12 test.
- **No test-split label was read.**
- **One test pair noticed after the v2 text was written.** Test row `mc:1b7c3032` ("Fan Zhang 0069" vs "Fan Zhang") shows the DBLP suffix pattern. The DBLP sentence in v2 is DBLP's general convention, not tuned to that pair. A test asserts that the template contains no `mc:`, `am:`, `erp:`, or `conf/dac/` text.

## v2 change

### Unchanged

- Evidence rendering. `canonicalJson` is byte-identical between v1 and v2.
- The `<` / `>` escaping.
- The response schema (`er-adjudication-response-v1`: accept / reject / abstain, at most 16 `citedIds` from the allowed set).
- The USER turn.

### Prompt resource

- New file: `modules/entity-resolution/src/main/resources/scholarchain/entityresolution/adjudication/prompt-er-adj-prompt-v2.txt`, with sha256 `0d38a92e…556c`.
- The v1 resource is unchanged, sha256 `d296aa8b…f178b`.

### System-text diff

| Section | Change |
|---|---|
| Rule 1 | Adds: "the field values themselves are the evidence to weigh". |
| Rule 2 | Allows "the source conventions below". |
| v1 rule 3 | **Removed** (the "clearly shows … Abstaining is always safe" rule). |
| Rule 3 (citing) | Adds: "Cite the IDs of the records your outcome rests on". |
| New sections | "What the candidate data contains", "Source conventions" (DBLP suffix; ORCID meaning), "How to weigh an AUTHOR_MENTION pair", "How to weigh a WORK pair" (the human's "same work" definition), and "Outcomes" (balanced definitions plus the cost of each). |

### Code

- `AdjudicationPrompt` gains `PromptTemplate`, `V1`, `V2`, `All`, `byVersion`, and `Current = V2`.
- The cache key, `promptVersion`, run ID, and summary now carry `er-adj-prompt-v2`.
- `EvaluateGoldMain` gains `--adjudication-prompt-version`. The default is the current version; re-scoring v1 needs `er-adj-prompt-v1`.

### Tests

- Pinned hashes for both versions.
- v2 renders every field inside the markers.
- No abstain default and no pair IDs in the template.
- Escaping.
- v1 renders exactly as before.
- The schema and allowed IDs are enforced for v2.
- A v1 cache entry is never served to a v2 run.
- The overlay refuses a v1 run unless that version is named.

## Calibration-only assessment (agent, qualitative)

- **The 6 `same`-labelled calibration pairs:**
  - v2 plausibly allows accepts.
  - The most likely remaining abstains are the long year gaps: Huang (8 years) and Chakrabarty (8 years, ORCID on one side only).
- **The 4 unlabelled pairs:** no claim made.
- **Homonyms:** the sample has no `different`-labelled pair, so v2's behaviour on homonyms cannot be assessed.

## Cost and settings

- **Estimated input:** about 3,400 tokens per call (v1: 1,638), because the system text is about 3.3 times longer.
- **Worst-case cost:** about $0.00085 per call, about $0.05 for 61 calls, within `max-run-usd` 1.00. The dry run will give the exact figure.
- **`max-output-tokens` 1024:** probably still enough, since v1 averaged about 353 with 0 incomplete replies. An overrun shows up as `LLM_INCOMPLETE_REPLY`.
- **`llm-max-calls`:** rulings-18 set it to 61, and the v1 run used 61. The agent's note about 60 refers to rulings-17, which rulings-18 superseded.

## Agent-raised risks for human review

1. **Possible false accepts on homonyms.** v2 may produce more false accepts on same-name, different-person DBLP pairs. The sample had no `different` label to test this.
2. **Two sentences to check against "must not push toward an outcome":**
   - "the absence of one kind of overlap is weak evidence on its own";
   - "how common or distinctive the name is".
3. **Thinking stays enabled by default and is not auditable.**
