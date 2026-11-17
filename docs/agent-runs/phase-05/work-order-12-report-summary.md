The DBLP slice script is written and passes a syntax check (bash -n). It hasn't
  been run or code-reviewed yet. Work order 11 is still waiting on how you want
  the formatting done.

  Work order 12 (dataset-engineer):
  - The script is datasets/scripts/prepare-dblp-slice.sh, version 1.0.0. The agent
    didn't run, source or test it, and no source or build files changed.
  - Checks: it verifies the sha256 of the .part file and the DTD before doing
    anything else.
  - Truncated gzip: it accepts a cut-off stream only when gzip exits 1 with
    "unexpected end of file" or "truncated". Any other gzip failure stops the run.
    If your Mac's gzip words that message differently, the script stops and shows
    gzip's message rather than guessing.
  - Output:
    - It cuts at the last complete record and closes the root element.
    - It keeps the XML declaration and DOCTYPE, so DBLP's named entities resolve
      against the DTD.
    - It writes the result plus a .provenance file with checksums, the byte offset
      of the cut, kept counts by type, the dropped partial record and the output
      hash.
    - Running it again gives byte-identical output; only the timestamp differs.
  - Safety: it refuses to write inside the repo, through a symbolic link, or over
    an input, and it won't replace an existing output unless you pass --force.
    Decompressed size is capped at 256 MiB by default.
  - Docs: a new note datasets/schemas/dblp-slice.md covers the output format and
    the run procedure. The manifest is unchanged.

  The command for you to run, from the repository root, outside Claude Code:
  SLICE_DIR=~/scholarchain-data/dblp/snapshot_date=2026-11-01
  bash datasets/scripts/prepare-dblp-slice.sh \
    --part "$SLICE_DIR/dblp-2026-11-01.xml.gz.head-8388608.part" \
    --dtd  "$SLICE_DIR/dblp-2023-06-28.dtd" \
    --out  "$SLICE_DIR/dblp-2026-11-01.head-8388608.slice.xml"
  Optional checks afterwards: xmllint --noout --valid <output>, and a second run
  with --force to confirm output_sha256 matches. Please save the stdout, stderr
  and the .provenance contents under docs/agent-runs/phase-05/ as evidence.

  Decisions for you:
  1. Work order 11 formatting: the classifier refused sbt -batch fmt. Will you run
     ! sbt -batch fmt yourself, or add a permission rule to allow it? After that
     I'll check formatting, run core/test, then run the full check.
  2. Script review: I'd like code-reviewer to read the script before you run it,
     since it runs on your machine and hasn't been reviewed. Review runs no sbt.
     Send it, or run the script as is? 
  3. Manifest entry: the agent suggests adding a local_slices entry using values
     from your .provenance file. That would need a matching validator test case
     and a fresh run of the human validation gate. Should it be done after your
     run, or carried over?

  The record is in docs/agent-runs/phase-05/work-order-12-report.md. No agents or
  sbt are running, and nothing has been committed.

  STATUS: BLOCKED-ON (work order 11 is waiting on your formatting decision; the
  DBLP slice is waiting on the review decision and your script run)
