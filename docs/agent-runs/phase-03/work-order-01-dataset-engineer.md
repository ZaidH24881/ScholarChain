# Phase 03 — Work order 01 — dataset-engineer: dataset manifest, bounded scripts, samples, schema notes

Source: `docs/agent-runs/phase-03/prompt.md` (dataset-engineer part). Spec: `docs/spec/project-spec.md`, sections "Dataset portfolio", "Required dataset scope", "Dataset manifest", "Entity linkage policy", and "Phase 3". Your writes must stay under `datasets/**`.

## Dataset selection (orchestrator default; flag it if you disagree)

- Required: **DBLP** (seed), **OpenAlex**, **ORCID**, and **Crossref**. Together they meet the spec's recommended minimum portfolio and its rule of at least three enrichment datasets.
- Optional: **Semantic Scholar** (Datasets API). Record its actual access terms, including whether an API key and a license agreement are required. If bulk access needs a key you cannot obtain, mark it `required: false` and `availability: unverified` and list it under unresolved questions. Do not fetch any of it with a key.
- Do not add other datasets.

## Deliverables

1. `datasets/dataset-manifest.yaml` with one entry per dataset. Each entry carries every field the spec lists: name and purpose, official source and documentation URLs, license or reuse terms (with a URL to the license text), snapshot or retrieval date, retrieval script, format and compression, expected size and observed size (observed may be `unknown` if not measured), S3 raw prefix, integrity record (SHA-256, published checksum, or ETag policy), schema version, subset rule, incremental update strategy, linkage fields, privacy considerations, known limitations and staleness, validation commands, and `owner: dataset-engineer`. Add a top-level `manifest_version`.
   - **No hardcoded buckets.** Write S3 prefixes with a placeholder, for example `s3://${SCHOLARCHAIN_RAW_BUCKET}/dblp/snapshot_date=<date>/`, and document the variable.
2. `datasets/scripts/`: bounded download and sample-generation scripts.
   - Use bash strict mode (`set -euo pipefail`). Scripts must be idempotent: skip if the target exists and its checksum verifies.
   - The **default** behavior downloads only a bounded sample or metadata, such as an API page of N records, a byte range, or a published checksum file. A full corpus requires an explicit flag (for example `--full`) and refuses unless the flag `--i-have-human-approval` is also given. Print the expected size before any full download.
   - Cap every network call (`curl --max-time`, `--max-filesize`, a record count). No S3 uploads and no AWS calls.
   - Put output in a caller-given directory, defaulting to a path under the system temp directory, never in the repository, except for the sample generator, which may write into `datasets/samples/`.
   - Add a manifest validation script that checks every required field for every dataset, and checks that sample files exist and match their recorded SHA-256 values.
3. `datasets/samples/`: small (target well under 1 MB in total), **legally redistributable**, representative samples for each required dataset. Each sample has a sidecar or manifest record of origin (URL or query, retrieval date, license) and its SHA-256. Where possible, use real records from CC0 or public-domain sources fetched through bounded API calls. If you hand-construct a sample (for example a DBLP XML fragment that follows the DTD), label it `synthetic: true` and do not present it as real data. The samples should, where possible, include cross-dataset links, such as the same DOI in DBLP, OpenAlex, and Crossref, plus an ORCID that appears in OpenAlex, so later phases can test linkage. They should also include at least one hard case: a work with many authors, a non-ASCII name, or a missing DOI.
4. `datasets/schemas/`: one schema note per dataset covering the fields used, their types and nullability, the identifier formats (DOI, ORCID checksum, OpenAlex ID, DBLP key), known quirks, and the mapping to ScholarChain linkage keys.

## Rules

- **Never invent** a license, URL, snapshot date, checksum, size, or identifier. Verify each against the official page with bounded, read-only `curl` (the aws-docs and aws-api MCP servers are down; that does not matter here). If you cannot verify a value, record `unknown` with a reason and list it as an unresolved question. If a blocker remains, report `BLOCKED-ON` with `BLOCKED-ON OWNER: human`.
- **Script execution.** The guard allows only scripts listed in the script-authority table to run, so it will likely refuse to run `datasets/scripts/*` (including `bash datasets/scripts/x.sh`). Do not work around the guard. Use what the guard allows: `bash -n` if permitted, inline commands visible in the command text (for example `python3 -c ...`, `shasum -a 256`, `gzip -t`, `xmllint`), and direct bounded `curl` for fetching samples. Report exactly which validations you could and could not run, and the guard message for each refusal. Fixing script authority is a constitutional matter for `factory-engineer` and the human. Do not attempt it.
- PyYAML may not be installed. Do not `pip install`. If you need a YAML parse check, use whatever is already available and say what you used.
- No secrets, no API keys, no `.env` reads.

## Report

Use your report contract. Include:

- the dataset list with license and verification URL for each;
- the snapshot date or retrieval policy for each;
- the sample inventory with size, SHA-256, and real or synthetic status;
- the validation commands you ran, with their real output;
- the validations you could not run, and why;
- the unresolved dataset questions.
