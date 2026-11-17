# dblp bounded slice: format and human-run procedure

Owner: `dataset-engineer`. Script: `datasets/scripts/prepare-dblp-slice.sh` (version 1.0.0).
Authority: `docs/agent-runs/phase-05/rulings-05.md`, item 3 (option A). Parent note:
`datasets/schemas/dblp.md`.

## Purpose

`fetch-dblp.sh` bounded mode stores the first N bytes of the compressed snapshot as
`dblp-YYYY-MM-DD.xml.gz.head-N.part`. That file is a truncated gzip stream, so its
decompressed text ends in the middle of a record and has no `</dblp>`. The script turns it
into one well-formed XML document that a validating parser can read with the dblp DTD.
The slice is a local input outside the repository. It is not a repository sample, and it is
not representative of the whole dump: the dump begins with reference works (see
`datasets/schemas/dblp.md`).

## Inputs

| Input | Requirement |
|---|---|
| `--part FILE` | The bounded `.part` file, at most 64 MiB. `FILE.sha256` must exist; its first field is the SHA-256 of `FILE`. |
| `--dtd FILE` | The dblp DTD (`dblp-2023-06-28.dtd`), at most 1 MiB. `FILE.sha256` must exist. A SHA-256 that differs from the manifest value (`datasets.dblp.integrity.dtd_checksums.sha256_observed`) gives a warning. |
| `--out FILE` | Output path. The parent directory must exist and must be outside the repository. The file name may contain only letters, digits, `.`, `_`, and `-`. |
| `--force` | Replace an existing output or provenance file. Without it the script exits 4 before doing any work. |
| `--max-decompressed-bytes N` | Cap on the decompressed stream, default 268435456 (256 MiB), at most 1073741824. A larger stream is refused. |

Both checksums are verified before any decompression. A mismatch exits 1.

## Output format

`--out FILE` is the decompressed byte prefix `[0, cut_offset)`, followed by the 9 bytes
`\n</dblp>\n`.

- The XML declaration and the `<!DOCTYPE dblp SYSTEM "...">` are kept as they are in the
  source. The only allowed change is the DOCTYPE system identifier: it is set to the DTD's
  file name when the source names a different file. The provenance records whether this
  happened (`doctype_rewritten`).
- Record bytes are not changed. Character entities such as `&ouml;` are neither expanded
  nor rewritten. The encoding stays `ISO-8859-1`.
- `cut_offset` is the byte offset just after the last complete end tag of a top-level
  record. The record elements come from the DTD's `<!ELEMENT dblp (...)>` declaration:
  `article`, `inproceedings`, `proceedings`, `book`, `incollection`, `phdthesis`,
  `mastersthesis`, `www`, `person`, `data`.
- Everything after the cut is dropped: the partial last record and, if the stream happened
  to be complete, the original `</dblp>`.

**DTD placement.** The system identifier is relative, so a parser resolves it against the
output file's directory. The DTD must sit next to the output under the same name. If the
output is written into the slice directory, which already holds the DTD, nothing else is
needed. Otherwise copy the verified DTD next to the output. The script checks this at the
end and prints the `cp` command when the DTD is missing or differs.

### Provenance sidecar `FILE.provenance`

This is a plain `key: value` text file with these keys, in this order:

- `provenance_format` (`scholarchain-dblp-slice/1`), `script`, `script_version`
- `source_part_file`, `source_part_bytes`, `source_part_sha256`
- `dtd_file`, `dtd_bytes`, `dtd_sha256`
- `gzip_end` (`truncated` or `complete`), `max_decompressed_bytes`
- `decompressed_bytes`, `cut_offset`, `trailing_bytes_dropped` (equal to `decompressed_bytes` minus `cut_offset`)
- `doctype_system_id_original`, `doctype_system_id_output`, `doctype_rewritten`, `appended_after_cut`
- `records_kept_total` and one `records_kept.<type>` line for each of the ten record types
- `partial_record_dropped_type` and `partial_record_dropped_key` (`none` when there is none)
- `output_file`, `output_bytes`, `output_sha256`
- `generated_utc`

File names are recorded as base names, never as absolute paths.

### Determinism and idempotence

- The same inputs and cap give a byte-identical output file, the same `output_sha256`, and
  the same counts.
- `generated_utc` is the only field that varies between runs. It appears only in the sidecar
  and is never part of a hashed value.
- A rerun needs `--force`. The output and the sidecar are each written to a temporary file in
  the output directory and then renamed into place.

## How the truncated end is told apart from other gzip failures

gzip reads the `.part` file on standard input. The script then classifies the result:

- **Exit 0.** The stream is complete. `gzip_end` is `complete`.
- **Exit 1, where every non-empty stderr line contains `unexpected end of file` or
  `truncated`.** This is the expected truncated end. `gzip_end` is `truncated`. GNU gzip
  prints `gzip: stdin: unexpected end of file`.
- **Anything else** fails, and gzip's stderr is printed. That includes any other exit
  status and any other message, such as `invalid compressed data--format violated` or a CRC
  error.

Corruption earlier in the stream cannot pass as truncation, because the `.part` SHA-256 is
checked first and gzip reports other errors with other messages.

## Bounds

- **Input.** At most 64 MiB of `.part` and 1 MiB of DTD.
- **Disk.** The decompressed stream is written to a temporary directory under `$TMPDIR` and
  capped at `--max-decompressed-bytes`; the directory is removed on exit. The output is
  written once more next to `--out`.
- **Memory.** Every step streams: gzip, head, tail, and one awk pass that holds one line at
  a time plus fixed counters. Memory is bounded by the longest line in the dump, not by the
  file size.

## Checks the script performs

- The first line is an XML declaration.
- A `<!DOCTYPE dblp SYSTEM "...">` comes before the `<dblp>` start tag, and every record
  comes after that tag.
- Records never nest, and each record end tag closes the open record of the same type.
- For each type, the start-tag count of the kept records equals the end-tag count.
- The bytes just before `cut_offset` are exactly `</type>` for the last kept record. This
  cross-checks awk's byte offsets.

## Human-run procedure

Run this outside Claude Code. Agents never run dataset scripts.

```sh
SLICE_DIR=<slice directory, e.g. the snapshot_date=YYYY-MM-DD directory>
bash datasets/scripts/prepare-dblp-slice.sh \
  --part "$SLICE_DIR/<dblp-YYYY-MM-DD.xml.gz.head-N.part>" \
  --dtd  "$SLICE_DIR/<dblp-YYYY-MM-DD.dtd>" \
  --out  "$SLICE_DIR/<dblp-YYYY-MM-DD.head-N.slice.xml>"
```

Optional checks after the run:

- `xmllint --noout --valid <output>`, run from any directory, provided the DTD sits next to
  the output.
- A second run with `--force`, followed by a comparison of `output_sha256` in the sidecar,
  to check determinism.

The script prints `records kept by type`, the total, the partial record dropped (type and
key, if the key was on the start-tag line), the trailing bytes dropped, and the output
SHA-256. The kept counts should equal the start-tag counts of the decompressed prefix,
except that the partial record's type is one lower.
