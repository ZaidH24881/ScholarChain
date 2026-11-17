# Phase 5, work order 13: review of the human-run DBLP slice preparation script

- **Owner:** `code-reviewer` (read-only; no writes, no Bash)
- **Issued by:** orchestrator, 2026-11-16

## Scope

Files to review:

- `datasets/scripts/prepare-dblp-slice.sh` (new; version 1.0.0)
- `datasets/schemas/dblp-slice.md` (new)
- `datasets/schemas/dblp.md` (one pointer line added)

Context:

- `docs/agent-runs/phase-05/work-order-12-dataset-engineer.md` (the requirements)
- `docs/agent-runs/phase-05/work-order-12-report.md`
- `docs/agent-runs/phase-05/rulings-05.md` (item 3)
- `docs/agent-runs/phase-05/rulings-06.md`
- `docs/agent-runs/phase-05/dblp-slice-run-blocker.md`
- `docs/agent-runs/phase-05/human-dblp-slice-types.txt`
- `datasets/scripts/lib/common.sh`
- `datasets/dataset-manifest.yaml`
- `datasets/samples/dblp/dblp-2023-06-28.dtd`

The human will run this script on their own machine, and only after you APPROVE. Nobody has run it yet. `bash -n` passed (agent-reported).

## Review focus

1. **Safety on the human's machine**
   - Path handling, quoting, and `set -euo pipefail` behavior.
   - The refusal of output inside the repository (physical resolution, symbolic links).
   - The refusal to overwrite inputs or sidecars.
   - `--force` semantics.
   - `mktemp` and trap cleanup: confirm the cleanup can never delete anything outside its own temporary directory.
   - Atomic writes.
   - No network calls, no `eval`, no sourcing of untrusted paths, no use of data content as code.
2. **Correct handling of truncation**
   - Truncation is accepted only for the expected gzip end-of-stream condition (exit status plus stderr pattern). Every other gzip failure fails the run.
   - Check the interaction with `pipefail`, with `head -c` capping, and with SIGPIPE: could a cap or pipe error be misread as truncation, or could truncation be misread as success?
   - Check the macOS/BSD gzip versus GNU gzip differences.
3. **Correct cut**
   - Cut at the last complete top-level record. The 10 record types come from the DTD.
   - Start tags are matched with a next-character check.
   - Records do not nest.
   - Start and end counts balance per type.
   - The awk byte offsets under `LC_ALL=C` agree with the actual bytes (the cross-check before the cut).
   - Output is well-formed: the XML declaration and the DOCTYPE are kept, `</dblp>` is appended, and entities and encoding (ISO-8859-1) are untouched.
   - Edge cases:
     - a record end tag split across lines;
     - an end tag on the same line as the next start tag;
     - the last line partial;
     - CRLF line endings;
     - no complete record at all.
4. **Determinism and provenance**
   - Byte-identical output on a re-run.
   - The timestamp is never hashed.
   - Sidecar fields are complete and correct: part and DTD sha256, cut offset, trailing bytes dropped, kept counts, dropped partial record, output sha256, script version.
   - The checksum verification reads both sidecar formats and fails on a mismatch.
5. **Bounds**
   - Input size cap, decompressed cap, memory behavior.
6. **Policy**
   - The script lives only under `datasets/scripts/`.
   - It needs no repository-relative execution permissions beyond what the human runs.
   - No hardcoded user paths, no secrets.
   - The documentation matches the script's behavior.

Return `APPROVE` or `REQUEST_CHANGES` with verified findings. Give each finding a severity, a file:line reference, the concrete input that triggers it, and the owning agent. Use your role's report contract.
