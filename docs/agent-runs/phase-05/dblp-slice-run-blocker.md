# Phase 5: blocker on the DBLP slice pipeline run (orchestrator)

**Request:** rulings-04 item 5. After work order 10 passes the full check, run the local pipeline on `~/scholarchain-data/dblp/snapshot_date=2026-11-01/`.

## Finding 1: the local entry point cannot read the slice

`modules/hadoop/src/test/scala/scholarchain/hadoop/LocalBoundedPipeline.scala`:

- It accepts only `--run-id <label>`.
- Its inputs are fixed: `LocalRepo.sampleInputs(root)`.
- Its scaladoc says it "reads only files below `datasets/samples/`".

There is no input-path option, so the orchestrator cannot point it at the slice without a source change. A source change to it belongs to `hadoop-engineer`.

## Finding 2: the slice is a truncated gzip stream, not XML

Contents of the slice directory (`ls -la`):

- `dblp-2026-11-01.xml.gz.head-8388608.part` (8,388,608 bytes) and its `.sha256`
- `dblp-2026-11-01.xml.gz.md5` and its `.sha256`
- `dblp-2023-06-28.dtd` and its `.sha256`

The data file is the first 8 MiB of the compressed `dblp.xml.gz`. If the pipeline reads it as is:

- Decompression ends with an unexpected end-of-stream.
- The decompressed XML ends mid-record, with no closing `</dblp>`.

The record-type counts in `human-dblp-slice-types.txt` (2,443 inproceedings, 1 article, 8,993 incollection) come from the decompressed prefix. The last record is likely partial.

## Options (human decision)

**A. Recommended.**

1. `dataset-engineer` authors a bounded slice-preparation script under `datasets/scripts/`. The script:
   - decompresses the partial gzip and tolerates the truncated end;
   - cuts the output at the last complete top-level record and appends `</dblp>`;
   - writes a well-formed XML file outside the repository, next to the slice;
   - records checksums and provenance: source part sha256, byte offset, records kept, and records dropped.
2. The human runs it. Dataset scripts are a human-run gate.
3. `hadoop-engineer` adds an optional `--dblp-input <path>` to `LocalBoundedPipeline`, in test sources only. Requirements:
   - provenance and the run manifest record the external path and its checksum;
   - the output stays under `target/local-pipeline/`;
   - the default behavior is unchanged.
4. The orchestrator runs the pipeline as the only sbt process.

**B.** As A, but the human prepares the well-formed XML by hand outside Claude Code. Only step 3 is agent work.

**C.** `hadoop-engineer` makes the DBLP reader accept a truncated `.gz` directly. This is not recommended, because it changes production parsing semantics for a local convenience.

Under every option, the DBLP inputs from `datasets/samples/` still flow together with OpenAlex, Crossref, and ORCID. OpenAlex is still pending.
