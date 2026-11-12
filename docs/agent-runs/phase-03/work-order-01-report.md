# Phase 03 — Work order 01 — dataset-engineer report

Agent status: BLOCKED-ON, owner human. The deliverables are complete. Two items are blocked: the mechanical validation gate, and seven dataset decisions.

Orchestrator verification (2026-11-12):
- All 8 sample SHA-256 values recomputed with `shasum -a 256` match the report.
- `datasets/samples` totals 208K on disk; the agent reports 199,067 bytes.
- The ORCID samples contain no email addresses. The only email-related content is namespace declarations, verified-email flags, and empty `<email:emails path=.../>` elements.
- No source or build files were changed. `git status` shows writes only under `datasets/**`.

## Deliverables
- `datasets/dataset-manifest.yaml`: dblp, OpenAlex, ORCID, and Crossref (required), plus Semantic Scholar (`required: false`, `availability: unverified`).
- `datasets/scripts/`:
  - lib/common.sh
  - fetch-{dblp,openalex,crossref,orcid,semantic-scholar}.sh
  - make-samples.sh
  - validate-manifest.sh
  - test-validate-manifest.sh

  All pass `bash -n`.
- `datasets/samples/`: 8 files.
  - dblp: an excerpt from the 2026-11-01 snapshot, the DTD dated 2023-06-28, and one labelled synthetic file.
  - OpenAlex: 4 works and 2 authors.
  - Crossref: 4 works.
  - ORCID: 2 records.

  Abstracts were removed from all samples.
- `datasets/schemas/`: dblp.md, openalex.md, crossref.md, orcid.md, semantic-scholar.md.

## Licences and snapshots (verified by the agent against the official pages)
- **dblp:** CC0-1.0. Snapshot 2026-11-01, 1,116,142,729 bytes, MD5 18ad5db59592406ec74289975c4b44cb.
- **OpenAlex:** CC0-1.0. Release 2026-10-14. About 755 GB of JSONL. No per-file checksums are published, so integrity relies on ETag and length plus a local SHA-256.
- **ORCID:** CC0-1.0, with community norms. File dated 2026-10-13. Summaries are 57.3 GB, MD5 a55a16fe….
- **Crossref:** facts are not copyrightable and Crossref-generated data is CC0. Abstracts remain under publisher copyright. March 2026 file, about 208 GB. The exact byte count is unknown.
- **Semantic Scholar:** ODC-BY plus the API License Agreement. The dataset endpoint needs an API key (it returned 401), so no sample was taken.

## Validation
- An inline replica of `validate-manifest.sh` passed: 3 required enrichment datasets, 10 sample links, 8 samples OK.
- The mutation self-check passed.
- `xmllint --valid` passed on both dblp XML files.
- jq checks passed.
- The guard refused both `bash datasets/scripts/validate-manifest.sh` and `bash datasets/scripts/test-validate-manifest.sh` with: "Executing 'datasets/scripts/validate-manifest.sh' is denied: it is not an approved script location."
- No fetch-*.sh or make-samples.sh script was run.

## Unresolved dataset questions (for a human ruling)
1. **Subset defaults.**
   - Proposed smoke subset: pvldb and sigmod.
   - Proposed functional subset: article and inproceedings, 2015 to 2024.
   - Counts are unknown.
2. **OpenAlex.** The keyless API budget is $0.1 per day. Choose between a free API key held in Secrets Manager and an approved snapshot of about 750 GB.
3. **Crossref.** The bulk file is available only by torrent or Requester Pays S3, so it would be a manual procedure. Is the REST API sufficient?
4. **ORCID.** Ingest the activities file (about 233 GB) or only the summaries? Dropping email and address elements also needs a privacy sign-off.
5. **Semantic Scholar.** It stays optional unless the human obtains an API key and accepts the API License Agreement.
6. **dblp.** The search and record APIs are behind a bot challenge, so only the static dumps are usable.
7. **Abstracts.** Should the raw zone keep OpenAlex and Crossref abstracts? This is a licence decision.

Additional decision: should the dataset validator and its test be added to the script-authority table (factory-engineer, with human ratification), or run by the human outside Claude Code?

## Risks
- The validator scripts have never actually run.
- Regenerating the samples will drift as the APIs change.
- The samples contain real people's public names and ORCID iDs, under CC0. A human should confirm this is acceptable.
- The tripwire-suite output line looks inconsistent (also noted in work orders 02 and 03; owner test-engineer).
