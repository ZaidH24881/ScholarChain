# Phase 5, work order 12: human-run script that turns the bounded DBLP .part file into well-formed XML

- Owner: `dataset-engineer`
- Issued by: orchestrator, 2026-11-16
- Territory: `datasets/**` only. The script goes under `datasets/scripts/`.

## Standing instructions

- **Reading and searching:** use the Read tool, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple patterns). No pipes and no redirects. Do not use search patterns that contain `>`, `==>`, or `(`.
- **Allowed shell commands:** only `bash -n <your script>` for a syntax check.
  - **Never run, `source`, or exercise the script** or any other script under `datasets/scripts/`. Dataset scripts are a human-run gate (`docs/agents.md`, "Dataset validation is a human-run gate").
  - Do not reproduce the script's logic inline (control rule 12).
- **No sbt in this work order.**
- **Refusals:** on any refusal, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal. Do not retry.
- **Transient classifier errors:** a "classifier gave no verdict" error is not a refusal. You may retry the same call once, unchanged. If it fails again, stop and report.
- **Data and secrets:** do not read the data files themselves. You may list `~/scholarchain-data/dblp/snapshot_date=2026-11-01/`. Do not read credentials.
- Do not commit.

## Input (human-provided, outside the repository)

Directory: `~/scholarchain-data/dblp/snapshot_date=2026-11-01/`

| File | Size | Notes |
|---|---|---|
| `dblp-2026-11-01.xml.gz.head-8388608.part` | 8,388,608 bytes | the first 8 MiB of the compressed `dblp.xml.gz`; it has a `.sha256` file |
| `dblp-2023-06-28.dtd` | | has a `.sha256` file |
| `dblp-2026-11-01.xml.gz.md5` | | has a `.sha256` file |

The human's type counts of the decompressed prefix are in `docs/agent-runs/phase-05/human-dblp-slice-types.txt`: 1 article, 1375 book, 8993 incollection, 2443 inproceedings, 5 mastersthesis, 2 phdthesis, 20 proceedings. The last record is probably partial.

Read `datasets/dataset-manifest.yaml` and the existing scripts under `datasets/scripts/`. Follow their conventions for arguments, `set -euo pipefail`, bounded behavior, and checksum handling.

## Required script (rulings-05 item 3)

Name it, for example, `datasets/scripts/prepare-dblp-slice.sh`. The script:

1. **Takes explicit arguments.** Use flag forms that the guard and the repository already accept:
   - the `.part` input path;
   - the DTD path;
   - an output path, which must be outside the repository.

   Refuse an output path inside the repository, or an existing output file, unless an explicit `--force` is given. Hardcode no user paths.
2. **Verifies inputs before processing.** Check the `.part` file and the DTD against their `.sha256` files. Fail clearly on a mismatch.
3. **Decompresses the truncated gzip.** The stream ends early, so the script must tolerate the expected unexpected-end-of-stream on the final block. Use standard tools only (for example `gzip -dc`) and do not mask any other error. Document how the truncated end is distinguished from other failures.
4. **Cuts at the last complete top-level record.**
   - DBLP top-level record elements are children of `<dblp>`: `article`, `inproceedings`, `proceedings`, `book`, `incollection`, `phdthesis`, `mastersthesis`, `www`, and `data` if present. Check the DTD for the full list.
   - Drop everything after the last complete closing tag of a top-level record, then append `</dblp>`.
   - Bound memory, and state the bound. For example, stream the data, or note that the decompressed prefix is bounded by the 8 MiB input.
5. **Keeps the XML declaration and the `<!DOCTYPE dblp SYSTEM "...">`,** so DBLP's named entities resolve. Point the system identifier at the downloaded DTD file name, and document how the DTD must sit next to the output (or be copied there) for resolution. Do not expand or rewrite entities.
6. **Writes the output file and a provenance sidecar,** for example `<output>.provenance`, containing:
   - the source `.part` sha256;
   - the DTD sha256;
   - the decompressed byte length;
   - the byte offset of the cut;
   - the number of trailing bytes dropped;
   - the output sha256;
   - the script name and version;
   - the UTC timestamp.
7. **Prints record counts by type** for the output file. These are records kept; also report the partial record dropped.
8. **Is idempotent and deterministic.** The same inputs give a byte-identical output and identical counts. Exclude the timestamp from anything that is hashed.
9. **Uses only standard macOS and Linux tools** (bash, gzip, awk or sed, shasum or sha256sum). Handle the macOS/Linux checksum tool difference. Make no network calls.

## Also

- Add a short schema or usage note under `datasets/schemas/` or next to the script, following the repository's conventions. It should explain the output format and the human-run procedure.
- If `datasets/dataset-manifest.yaml` should record the slice (snapshot, bounded prefix, checksums), propose the manifest change in your report. Only edit the manifest if that is clearly within this work order. If it is not, list it under `MANUAL ACTION REQUIRED`.

## Done criteria

- `bash -n` passes on the script.
- Report in your role's contract:
  - the script path;
  - its usage line;
  - exactly what the human should run, with placeholders, not real paths;
  - the expected outputs;
  - the `bash -n` result.
- `COMMANDS RUN` lists every tool call.
- No source or build files are touched, so `STATUS: COMPLETE` is allowed once `bash -n` passes.
