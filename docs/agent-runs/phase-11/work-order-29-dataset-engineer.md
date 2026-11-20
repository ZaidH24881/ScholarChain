# Phase 11, work order 29: dataset script minors (ruling 9)

Owner: `dataset-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `human-rulings.md` ruling 9 (a), (b).
Territory: `datasets/**`.

Read first: `docs/agent-runs/phase-11/common-rules.md` (binding), `work-order-02-report.md` (B02-4, B02-6), and `work-order-02b-report.md` (B02b-3).

Remember the standing rule: no tool call may run any script under `datasets/scripts/**`. Validate with `bash -n` only. The human runs the validator.

## Required
1. **B02-4 (region).** In `datasets/scripts/test-validate-manifest.sh:240`, replace `us-east-1` in the test ARN with `us-east-2`. Search `datasets/**` for any other `us-east-1` and replace it as well.
2. **B02-6 (security).** In `fetch-openalex.sh:95-99`, accept only `A` followed by one or more digits and nothing else. Reject `/`, `..` and any other suffix before the value reaches a URL or a path.
3. **B02b-3 (security, correctness).** In `fetch-crossref.sh`:
   - make the DOI-to-filename mapping injective and collision-free, for example a hash- or escape-based name;
   - quote the DOI list so it is never globbed;
   - percent-encode the DOI in the URL, or pass `--globoff` and encode the reserved characters.
   - Collisions must be impossible, not merely detected.
4. Update any affected schema or notes, and add negative cases to `test-validate-manifest.sh` or a sibling test script if your test pattern supports them. Do not run them.

## Commands
`bash -n` on each changed script. No sbt.

## Report
Use your role's report contract. Include the exact `bash -n` results and a note that the human must re-run `validate-manifest.sh` and `test-validate-manifest.sh` (human-run gate).
