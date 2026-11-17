# Phase 5, work order 16 and the DBLP slice pipeline run (orchestrator)

## Work order 16 (`hadoop-engineer`): agent-reported

### Files

- Modified: `modules/hadoop/src/test/scala/scholarchain/hadoop/LocalBoundedPipeline.scala`
- Created: `modules/hadoop/src/test/scala/scholarchain/hadoop/LocalBoundedPipelineSuite.scala` (9 tests)
- Production code is unchanged: no changes under `src/main`, including `Settings.scala`.

### Usage

`--run-id <label> [--dblp-input <path>] [--config-file <path>]`

- External DBLP input is recorded as `external:dblp/<name>#sha256=<hex>`. The sha256 is streamed and bounded at 1 GiB.
- The input path must resolve, by real path, to a location outside the repository.
- The input's DOCTYPE must name `dblp-2023-06-28.dtd`.
- No home path enters the manifest or the run ID.

### Override mechanism

`--config-file` has the same effect as `SCHOLARCHAIN_CONFIG_FILE`. When both are set, `--config-file` wins.

- Format: HOCON.
- Precedence: environment variables first, then the file, then the packaged defaults.
- `hadoop.dblp.record-types` is part of the manifest parameters, so an override changes the run ID.

### Filters

The filter inventory is complete (16 items; full table in the agent report).

- There is no year filter and no venue filter in Hadoop.
- `RecordBuilders.work` can fail in two ways:
  - an invalid work ID gives `MALFORMED_KEY`;
  - a failed `RecordGate` core validation gives `SCHEMA_FAILURE`.

### Narrow tests

- `hadoop/test`: 118 passed, 0 failed.
- `scalafmtCheckAll`: success.

## Orchestrator full `sbt -batch check` (foreground, the only sbt process)

| Project | Passed | Failed |
|---|---|---|
| entityResolution | 101 | 0 |
| core | 391 | 0 |
| hadoop | 118 | 0 |
| adversarial | 47 | 0 |
| contracts | 4 | 0 |

- `markTestRun` updated the marker at 02:20:37.
- That is newer than `LocalBoundedPipeline.scala` (02:12:38) and `LocalBoundedPipelineSuite.scala` (02:15:00).
- Work order 16 is accepted on the test gate. Code review is pending.

## Default slice run (the only sbt process)

### Command

```
sbt -batch "hadoop/Test/runMain scholarchain.hadoop.LocalBoundedPipeline --run-id local-p5-dblp-slice-001 --dblp-input /Users/zaidhaidry/scholarchain-data/dblp/snapshot_date=2026-11-01/dblp-2026-11-01.head-8388608.slice.xml"
```

### Run identity

- `DBLP_INPUT=external:dblp/dblp-2026-11-01.head-8388608.slice.xml#sha256=dd7bdeba4d8e3a090aeeb2eb536e4de3411d14298e2fa7f2ad66157299ba3ec4`
- `RUN_ID=run-725dd1e580431baee4b60d47c123bb71`
- Run root: `target/local-pipeline/run_id=run-725dd1e580431baee4b60d47c123bb71/dataset_snapshot=crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13/`
- The run ended with `[success] Total time: 53 s, completed Nov 16, 2026, 2:21:45 AM`.

### J01 (DBLP)

- 85,636 input records.
- Records by type: article 3, inproceedings 5,415, incollection 44,798, data 30,631, book 4,718, proceedings 62, mastersthesis 6, phdthesis 3.
- Outcomes:

  | Outcome | Records | Reason |
  |---|---|---|
  | Accepted | 5,417 | |
  | Out of scope | 80,218 | `DBLP_FILTERED_BY_RECORD_TYPE` |
  | Rejected | 1 | `J01-DblpExtractJob.MISSING_TITLE` |

- 2 works have no authors.
- Outputs: 20,340 DBLP author mentions and 5,417 DBLP works.

### Export (J07)

| Source | Author mentions | Works |
|---|---|---|
| DBLP | 20,340 | 5,417 |
| OpenAlex | 36 | 4 |
| Crossref | 34 | 4 |

### Blocking (J04)

- Blocks: `BLOCKS_AUTHOR_MENTION = 94,673` and `BLOCKS_WORK = 20,576`.
- Pairs: `COMPARED_PAIRS = 178,702` and `UNCOMPARED_PAIRS_ACROSS_SUB_BLOCKS = 0`.

### Match candidates (J05)

| Candidate type | Count |
|---|---|
| Researcher (`MATCH_CANDIDATES_AUTHOR_MENTION`) | **102,900** |
| Work (`MATCH_CANDIDATES_WORK`) | **2,505** |
| Total | 105,405 |

`SAME_ENTITY_ID_PAIRS_SKIPPED = 12`

### Size limits

| Measure | Value | Item |
|---|---|---|
| Largest blocking group, before and after the split | 104 | AUTHOR_MENTION `rbk-v2:sfi:wang|y` |
| Max team size | 33 | `conf/dac/HattoriIIYKSYNYKTHAHTSMYHMYHTYIKMYITAAO06` |
| Largest pair expansion | 528 | same item |

- Oversize blocks and oversize teams: both 0.
- `MISSING_KEY` is 0 in every job.

### Filters

- No year filter and no venue filter reduced the counts; neither exists in Hadoop.
- The only large reduction was the record-type scope: 80,218 of 85,636 records are out of scope under `hadoop.dblp.record-types = ["article", "inproceedings"]`.

## Outcome against rulings-07 item 3

There are 102,900 researcher pairs, at least 250, so the record-type override run is **not needed** and was not run. Work order 01 is re-issued as work order 17.
