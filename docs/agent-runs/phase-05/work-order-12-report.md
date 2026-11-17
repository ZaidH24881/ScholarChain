# Phase 5, work order 12: report record (orchestrator)

- **Agent:** `dataset-engineer`
- **Status:** `COMPLETE`. No source or build files were touched. `bash -n` passed (exit 0). The script was never run, sourced, or exercised.

## Files

| Status | Path | Notes |
|---|---|---|
| created | `datasets/scripts/prepare-dblp-slice.sh` | version 1.0.0; invoked with `bash` |
| created | `datasets/schemas/dblp-slice.md` | output format, provenance keys, truncation detection, bounds, human-run procedure |
| modified | `datasets/schemas/dblp.md` | one pointer line |
| unchanged | `datasets/dataset-manifest.yaml` | manifest change proposed only |

## Usage

`prepare-dblp-slice.sh --part FILE --dtd FILE --out FILE [--force] [--max-decompressed-bytes N]`

Human-run command (from the repository root):

```
SLICE_DIR=~/scholarchain-data/dblp/snapshot_date=2026-11-01
bash datasets/scripts/prepare-dblp-slice.sh \
  --part "$SLICE_DIR/dblp-2026-11-01.xml.gz.head-8388608.part" \
  --dtd  "$SLICE_DIR/dblp-2023-06-28.dtd" \
  --out  "$SLICE_DIR/dblp-2026-11-01.head-8388608.slice.xml"
```

Optional follow-up checks:

- `xmllint --noout --valid <output>`
- a second run with `--force`, then compare `output_sha256`

## Behavior (agent-reported)

**Inputs and checksums**

- Verifies the sha256 of the `.part` file and the DTD before doing anything else.

**Decompression and truncation**

- Accepts truncation only when gzip exits 1 and every stderr line says "unexpected end of file" or "truncated". Any other gzip failure fails the run.
- If Apple gzip words the message differently, the script fails safe, showing gzip's stderr.

**Bounds**

- The `.part` file may be at most 64 MiB.
- Decompressed output is capped at 256 MiB by default (1 GiB maximum), written to a temporary directory that is removed on exit.
- Processing is a single streaming awk pass with `LC_ALL=C`.

**Cut and output**

- Cuts after the last complete top-level record (10 record types, taken from the DTD) and appends `</dblp>`.
- Keeps the XML declaration and DOCTYPE. The DTD system identifier is rewritten only if it names a different DTD file name.
- Does not touch entities. Keeps the ISO-8859-1 encoding.

**Self-checks**

- No nested records.
- Start and end tags balance for each record type.
- The bytes just before the cut equal the expected closing tag.

**Output safety**

- Refuses an output inside the repository, a symbolic link, or a directory as output, overwriting an input, or replacing an existing output without `--force`.
- Writes files atomically.

**Provenance sidecar**

- Written to `<output>.provenance`.
- Records the checksums, `gzip_end`, decompressed bytes, cut offset, trailing bytes dropped, kept counts by type, the dropped partial record, the output sha256, the script version, and the UTC time. Only the UTC time varies between runs.

**Exit codes**

| Code | Meaning |
|---|---|
| 0 | success |
| 1 | verify or gzip failure |
| 2 | usage or path error |
| 4 | output exists and `--force` was not given |
| 5 | scan error |

## Proposed follow-up

After the human run, add a `local_slices` manifest entry with values copied from the provenance sidecar. That change needs a matching `test-validate-manifest.sh` case and a human re-run of the validation gate. It is not made yet.

## Note

This script has not been code-reviewed. The orchestrator recommends a `code-reviewer` pass before the human runs it.
