# Phase 11, work order 29 report (dataset-engineer): B02-4, B02-6, B02b-3. Archived and summarized by the orchestrator, 2026-11-20.

STATUS: COMPLETE (no source or build files changed; `datasets/**` only)
OWNER: dataset-engineer

Changes:
- **B02-4** (`test-validate-manifest.sh`): the test ARN now uses `us-east-2`. No other `us-east-1` exists in `datasets/**`.
- **B02-6** (`fetch-openalex.sh`): `oa_check_author` accepts only `A` followed by digits from an explicit list. Every value is checked with globbing off, before the API-key check, before any directory is created, and before any network call. The check repeats before each request.
- **B02b-3** (`fetch-crossref.sh`):
  - DOIs are held in a bash array, so they are never split or globbed.
  - Filenames are `doi-` plus a reversible percent-escape. Lower-case alphanumerics, `.` and `-` are kept; every other byte becomes `%XX`. The mapping is injective even on case-insensitive filesystems, and traversal is impossible. Names longer than 200 bytes are refused.
  - The URL is the DOI percent-encoded as one segment (`/` becomes `%2F`), and curl is given `--globoff`.
  - Every DOI is checked before any directory or request.
- `datasets/schemas/crossref.md`: added a note on the raw-zone naming and URL encoding.
- New negative cases in `test-validate-manifest.sh` section 2b:
  - 10 bad author IDs plus a control;
  - 14 colliding, glob, traversal, space and non-ASCII DOIs, asserted distinct and encoded, with `--globoff`;
  - an over-long DOI.
  These cases have never been run.

Results: `bash -n` exit 0 for all three scripts. No script was run or sourced. No refusals.

**Manual action for the human:**
- Re-run `datasets/scripts/validate-manifest.sh` and `datasets/scripts/test-validate-manifest.sh` outside Claude Code, and record the output under `docs/agent-runs/phase-11/`.
- On the next approved bounded Crossref run, confirm that the `%2F` URL form returns 200, for example for `10.1201/9781420011296.ch29`.

**Risks reported:**
- The same bug class remains in `fetch-openalex.sh` work-file naming and DOI URLs, and in `make-samples.sh` lines 98-99. This is carried forward (`carry-forward.md`, WO29-R1).
- Crossref files from earlier runs no longer match the new names, so they are fetched again.
- The test parses the stub-curl log on spaces, which assumes the temporary path contains none.
