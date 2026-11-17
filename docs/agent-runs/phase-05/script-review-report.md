code-reviewer approved prepare-dblp-slice.sh, so you can run it. It found no
  critical or major problems, and none of its findings can produce output that
  looks valid but is wrong.

  Confirmed by reading the code:
  - Safety: variables are quoted. There's no eval and no network access. Cleanup
    only removes the script's own temporary files and can never delete the
    finished output. Output paths are resolved before checking, and replacements
    are atomic renames.
  - Truncation: the size-cap check runs before the gzip result is judged. That
    means a pipe break caused by the cap can't be mistaken for a normal truncated
    end. Any gzip error other than the expected one fails the run.
  - Cut: the 10 record types match the DTD, and <booktitle> isn't mistaken for a
    <book> record. Byte offsets, Windows line endings and the cross-check just
    before the cut all work.
  - Determinism: the output depends only on the input bytes. The timestamp appears
    only in the provenance file and is never hashed.

  Four minor findings for dataset-engineer to fix after your run:
  1. Rare false refusal: if the cut lands exactly after <book inside a record, the
     script refuses to run (exit 5). Because the input never changes, it would
     refuse every time.
  2. Path checks: they compare text, so a path typed in different capitalization,
     or a symbolic link, could get past the "don't overwrite input" and "not
     inside the repo" checks. This only matters if you also pass --force.
  3. Leading zeros: a value like --max-decompressed-bytes 0100000000 is read as
     decimal in one check and octal in another, so the two disagree. The default
     isn't affected.
  4. Doc overstatement: dblp-slice.md overstates what the .sha256 check proves. It
     only shows the file hasn't changed since download, and a truncated gzip file
     has no built-in checksum.

  How to run it:
  - Type every path with its exact capitalization.
  - Don't use --force on the first run, and don't pass --max-decompressed-bytes.
  - Afterwards, run xmllint --noout --valid <output>. The reviewer recommends this
    because the snapshot is from 2026 but the DTD is from 2023.
  - Save stdout, stderr and the .provenance file under docs/agent-runs/phase-05/.
  - If the run stops with exit 5 and "record <book> starts inside record …",
    that's finding 1, not corrupt data.

  The command:
  SLICE_DIR=~/scholarchain-data/dblp/snapshot_date=2026-11-01
  bash datasets/scripts/prepare-dblp-slice.sh \
    --part "$SLICE_DIR/dblp-2026-11-01.xml.gz.head-8388608.part" \
    --dtd  "$SLICE_DIR/dblp-2023-06-28.dtd" \
    --out  "$SLICE_DIR/dblp-2026-11-01.head-8388608.slice.xml"

  Decisions for you:
  1. Script fixes: should the four findings go to dataset-engineer right after
     your run, followed by a fresh review? Or should they wait as a carry-over?
  2. Work order 11 review: may I send it to code-reviewer now? It runs no sbt, so
     it can go immediately.

  After your run I'll send hadoop-engineer the --dblp-input work order. Then I'll
  run the full check, run the pipeline on the slice, and report researcher and
  work candidate counts. The review record is in
  docs/agent-runs/phase-05/work-order-13-review-report.md. No agents and no sbt
  are running, and nothing has been committed.

  STATUS: BLOCKED-ON (waiting for your script run; decisions 1 and 2 are open)
