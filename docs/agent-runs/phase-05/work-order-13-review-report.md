# Phase 5, work order 13: review report record (orchestrator)

- **Agent:** `code-reviewer`
- **Status:** `COMPLETE`
- **Verdict:** **APPROVE** for `datasets/scripts/prepare-dblp-slice.sh`, `datasets/schemas/dblp-slice.md`, and the pointer line in `datasets/schemas/dblp.md`.
- **Severity:** no critical or major findings. No finding can produce wrong output that looks valid.

## Minor findings (owner: dataset-engineer; repair after the human run)

1. **Line 259 (with 245-247): false nesting refusal.**
   - Trigger: the truncated stream ends exactly after `<book` (the first five bytes of a `<booktitle>` tag) inside an open record. The empty next character is then accepted as a start tag.
   - Effect: the run fails with exit 5, "record <book> starts inside record ...". This is a false refusal, not corrupt output. Because the input is fixed, it would happen on every rerun.
2. **Lines 118-127: string-based path comparisons.**
   - Trigger: paths that differ only in letter case on case-insensitive APFS, or an input given through a symbolic link.
   - Effect: these can slip past the input-overwrite and inside-repo checks. It only matters together with `--force`; without `--force`, the existence check refuses (exit 4).
   - Fix: compare with `-ef` or by inode.
3. **Line 68 / 175 / 182 (and `common.sh:235-242`): leading zeros in `--max-decompressed-bytes`.**
   - Trigger: a value such as `0100000000`. The validator accepts it, the range check reads it as decimal, but `$((...))` reads it as octal. The cap and the size check then disagree.
   - Effect: the default value is unaffected. The validator should refuse leading zeros.
4. **`dblp-slice.md:91-92`: overstated claim.**
   - The doc says the `.sha256` check prevents corruption from passing as truncation. In fact, `.sha256` only proves the file has not changed since download, and a truncated gzip stream has no CRC check.

## Reviewer's run guidance for the human

- Type paths with their exact letter case.
- No `--force` on the first run.
- No leading zeros in `--max-decompressed-bytes`.
- An exit 5 that says "record <book> starts inside ..." is finding 1, not data corruption.
- Then run `xmllint --noout --valid` on the output. This is recommended because the snapshot is 2026-11-01 and the DTD is 2023-06-28.
- Save `.provenance` under `docs/agent-runs/phase-05/`.

## Reviewer risks

- **DTD and snapshot dates differ.** An unknown top-level element would stay in the output uncounted; xmllint catches this.
- **File mode.** The output and provenance files get mode 0600.
- **Non-atomic `--force` rerun.** With `--force`, the output and its provenance file are replaced one after the other, not together.
