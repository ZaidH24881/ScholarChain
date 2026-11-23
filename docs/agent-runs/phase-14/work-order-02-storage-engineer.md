# Work order 02: storage-engineer (Phase 14 readiness investigation, read-only)

Owner: storage-engineer. Phase 14, Stage A. Orchestrator, 2026-11-21.

Read first: `docs/agent-runs/phase-14/common-rules.md`, `prompt.md` (P14-R0 to P14-R9), and
`standing-instructions.md`; then `docs/agent-runs/phase-12/carry-forward.md`,
`docs/agent-runs/phase-13/carry-forward.md`, the storage contract docs, `modules/storage/**`, and
the phase-close reports and status files of Phases 6 to 9 under `docs/agent-runs/phase-0{6,7,8,9}/`
(especially Phase 8's embedding run and cost ledger and Phase 9's execute and benchmark runs).

**This work order is read-only. Change no file.** Do not read `.env*`, keys, or anything under
`~/.aws`. Do not open data files larger than needed: use `ls -la`, `du -sh`, `wc -l`, and `Read`
with a small `limit`. Return your findings as your final report; the orchestrator assembles
`docs/agent-runs/phase-14/readiness-plan.md`. Parallel work orders: 01 infra-engineer (loader
runner infrastructure, Terraform, cost), 03 service-engineer (runtime stores, readiness).

## Questions (answer each with evidence `path:line`, effort in hours, risk, and the minimal option)

1. **Loader entry points (P14-R2 a).** Which main classes load Neptune (bulk load trigger and
   status poll), DynamoDB, and S3 Vectors, and the run manifest / COMPLETE gate (Phase 11 rulings 3
   and 4)? What arguments and config keys does each take (input S3 prefixes, run id, manifest)?
   Are they packaged in the service image or only in a job jar? What must already be in S3 before
   they run (the export Parquet or CSV, Neptune bulk-load CSVs, vectors), and who uploads it (an
   existing script, or nothing yet)? What IAM actions and network endpoints does each need at
   runtime (for infra-engineer to compare with the loader role)? Is the Neptune bulk loader call
   made with an `iamRoleArn` for Neptune to read S3?
2. **Which data to load (P14-R2 b).** Where do the validated outputs of the DBLP slice run
   (Phases 6 to 9) live on disk (absolute paths), with their load manifest and run summary? Their
   run id(s), total size, and record counts (works, researchers, edges, metrics, chunks). Do they
   satisfy the export and manifest contracts (v3.1) and the COMPLETE gate, or what is missing? Do
   embeddings exist (Phase 8 Voyage run), for which model, dimension 1024, and are they in the
   format the S3 Vectors loader reads? If they must be recomputed, estimate the Voyage cost from the
   chunk count and token totals. If the outputs are unusable, propose the bounded fixture
   alternative and its size.
3. **Gold-pair researcher for the smoke test (P14-R7).** Where are the gold pairs? Name two or
   three candidate researchers present in the data from question 2, each with canonical id, a
   coauthor known from the gold pairs, and their joint-publication count if you can read it.
4. **DynamoDB jobs, idempotency, and query-record stores (P14-R2 c, Phase 11 ruling 5).** Do
   DynamoDB adapters for these exist in `modules/storage`? If not, the effort to implement them
   with conditional writes and contract tests, and the config keys they need. Compare with the
   default: keep the in-memory stores and pin the query service to desired=1, max=1.
5. **Carry-forward wording (P14-R2 e).** Are the `storage-contract.md` `by-target` and
   "project KMS key" items fixed? Does `dynamodb.index-prefix` still lack a config key or env
   binding, and does it matter for the deploy (does the Terraform GSI naming match the code)?
6. **Expected counts for P14-R4.** For the run in question 2, the per-store expected counts the
   deployment report must compare against (Neptune vertices and edges, DynamoDB items per table,
   S3 Vectors vectors per index), and where the loaders print the loaded counts.

## Report
Your role file's report contract, plus one table per question. No file changes.
