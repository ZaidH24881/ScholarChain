# Phase 5, work order 17: entity-resolution subsystem and review queue (re-issue of work order 01)

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-16
- **Territory:** `modules/entity-resolution/**` only. Anything else is returned as `BLOCKED-ON` with the owner named.

## Read first

1. `docs/agent-runs/phase-05/work-order-01-entity-resolution-engineer.md`. Its "Required behavior" items 1 to 10 and its "Review queue" section still apply in full, except where this work order changes them below.
2. `docs/agent-runs/phase-05/work-order-01-report.md`. This is the earlier stop. Its carry-over answers were accepted.
3. `docs/agent-runs/phase-05/rulings-01.md` through `rulings-07.md`.
4. `docs/agent-runs/phase-05/work-order-16-report-and-slice-run.md`. It describes the data you will use.
5. The `core` contracts:
   - `modules/core/src/main/scala/scholarchain/core/config/ScholarChainConfig.scala`
   - `modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala`
   - `Records.scala`, `Enums.scala`, `Ids.scala`
   - the Hadoop contracts in `core`

## Standing instructions

- **Reading and searching**
  - Use the Read tool.
  - The only other shell commands allowed are `ls`, `find`, and `rg -F` with simple patterns.
  - Search patterns must never contain `(`, `)`, `>`, or `==>`.
  - No pipes, no redirects, no other shell commands.
- **sbt**
  - Narrow tasks only, run bare, in the foreground, with timeout 600000. Examples:
    - `sbt -batch entityResolution/test`
    - `sbt -batch "entityResolution/testOnly ..."`
    - `sbt -batch scalafmtCheckAll`
    - `sbt -batch "entityResolution/runMain ..."` (or `entityResolution/Test/runMain`) for the queue generator
  - No `sbt fmt`. It was refused by the classifier; fix formatting by hand with Edit.
  - **No full `sbt check`.** Only the orchestrator runs it.
  - If the harness moves sbt to the background, do not poll it. Stop and report `BLOCKED-ON` with the task ID.
- **Refusals**
  - On any refusal, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal. Do not retry.
  - A transient "classifier gave no verdict" error is not a refusal. You may retry the same call once, unchanged.
- **Data and scope**
  - Semantic Scholar is excluded.
  - Do not read credentials or `.env*` files.
  - Make no network calls.
  - Do not commit.
- **Labels**
  - **No agent writes gold labels.** Leave every label cell empty. Do not pre-fill, suggest, or infer labels.

## What has changed since work order 01

1. **Configuration contract is available** (work orders 02, 03, and 11; accepted and reviewed):
   - `entity-resolution.llm-max-calls`
     - default `0`, environment variable `SCHOLARCHAIN_ER_LLM_MAX_CALLS`
     - range [0, 10000], strict whole number
   - `entity-resolution.adjudication-model-id`
     - optional, environment variable `SCHOLARCHAIN_ER_ADJUDICATION_MODEL_ID`
     - required when `llm-max-calls > 0`
     - blank or `CHANGE_ME` is rejected when present
   - `ConfigLoader.loadEntityResolution(env)` and `(env, defaultsResource)` load the section without cloud keys.
   - `EntityResolutionConfig.scoreBand(score): Either[String, ScoreBand]` implements the ratified boundaries.
   - Use these. Do not re-implement threshold or band logic. Thresholds come only from configuration.
2. **Ratified carry-over behavior** (rulings-01 item 1):
   - A score of exactly 0.93 is accepted and never sent to the LLM.
   - The LLM band is [0.65, 0.93).
   - A score of exactly 0.35 is unresolved.
   - Missing ORCID/OpenAlex profile names are absent values: never a match, never a mismatch.
   - TRUNCATE stays unsupported, and split losses count against coverage.
3. **Prompt location** (rulings-01 item 2): the adjudication prompt template and its JSON schema live in `modules/entity-resolution` resources, versioned with the scoring policy.
4. **The Bedrock adapter shape is unchanged.**
   - Build the request and parse the response as pure code.
   - Take the model ID from configuration.
   - No credentials, no network calls, no SDK dependency. If an SDK is needed, put it under `MANUAL ACTION REQUIRED` for `build-engineer`.
5. **Input data for the review queue** (replaces the sample-count blocker):
   - Use the local slice run `run-725dd1e580431baee4b60d47c123bb71`, rooted at `target/local-pipeline/run_id=run-725dd1e580431baee4b60d47c123bb71/dataset_snapshot=crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13/`. It contains:

     | Content | Count |
     |---|---|
     | Researcher match candidates | 102,900 |
     | Work match candidates | 2,505 |
     | DBLP author mentions | 20,340 |
     | DBLP works | 5,417 |
     | OpenAlex mentions / works (repository samples) | 36 / 4 |
     | Crossref mentions / works (repository samples) | 34 / 4 |

   - Read the export layout under `j07-export/` and the run manifest `_run-manifest.json`, using the Read tool and `ls`/`find`. Do not Read whole large part files; read bounded ranges.
   - The queue generator reads these files through the `core` contracts. Read-only: never modify anything under `target/`.
   - Record the run ID and the run manifest's identity in the queue's provenance.
   - **OpenAlex is still pending.** Cross-source exact-ID cases will be scarce. Report the per-stratum counts you actually achieve.
6. **Stratification:**
   - At least 250 pairs in total.
   - Cover both researcher-identity pairs and work pairs, all match paths, and the score bands (accept, LLM band, unresolved, reject), plus conflict cases if any exist.
   - Name-collision blocks such as `rbk-v2:sfi:wang|y`, the largest block at 104 members, are valuable hard cases. Include some.
   - Sample deterministically, with a seed taken from configuration or a versioned constant, so regenerating the queue gives identical bytes.
   - Keep the queue small enough to label by hand. Target 250 to 320 pairs, and report the exact total.
7. **Split before labeling:**
   - Assign each row to `calibration` or `test` deterministically from a stable pair ID, roughly 50/50, stratified.
   - Record the split rule and its version.
   - Matching logic must never read the gold or queue files. Enforce this with the leakage-guard test.

## Done criteria

- `sbt -batch entityResolution/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- If you changed anything that `modules/hadoop` uses, also run `sbt -batch hadoop/test`.
- The queue has been generated, and its row count and per-stratum counts have been verified from the generated file with the Read tool.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending), then human (labeling)`. Use your role's report contract, and include:
  - policy version, feature definitions (range and missing-value handling), and provisional thresholds (from configuration);
  - prompt version, schema version, and cache-key definition;
  - the split rule;
  - the queue path, format, row count, and per-stratum counts;
  - the labeling guide path;
  - the three carry-over behaviors and their tests;
  - `EVALUATION METRICS BY MATCH PATH: not run (no human labels yet)`;
  - `COMMANDS RUN`, listing every tool call.
