# Work order 04: D1 Track 1 effort estimate (read-only; storage-engineer and service-engineer, each for its own part)

Phase 14, Stage A. Orchestrator, 2026-11-21. Read `docs/agent-runs/phase-14/human-rulings.md` (D1 Track 1, binding) and `common-rules.md`. **Read-only: change no file, no sbt.** Search only with `rg -F -n "<plain word>" <path>`.

D1 Track 1: the query service keeps the existing stand-in read path (`LocalRuntime.open` and the rag adapters), but at task startup, when `serving backend = s3-standin`, it downloads the approved run's v3.1 export (and the prompts directory) from the artifacts bucket into task-local storage (`/tmp`, the only writable mount), verifies every file against the load manifest's checksums, then opens the stand-in. `/readyz` is 200 only when the downloaded run passes the COMPLETE / manifest checks; otherwise 503. Selected by a config key (`s3-standin | aws`; default `s3-standin` for dev). Scope: startup fetch, checksum verification, config, image includes prompts, tests. The human cap: above about 8 agent-hours, the orchestrator escalates before building.

Answer for your own module, with evidence `path:line`:
1. Exactly which local inputs `LocalRuntime.open` (and `Main`'s `--run-root --store --audit`) need: the export subtrees, the vector stand-in (`target/rag-store-p8`), the ER decisions (`target/er-decisions/...`, 315 MB), the audit path. Which are writable at runtime (the store, the audit)? Total download size.
2. Which checksums the v3.1 manifests carry per file (sha256 per part file?), and whether the vector stand-in and ER decisions are covered by any manifest checksum. If not, what Track 1 verifies them against.
3. Memory: can `LocalRuntime.open` over this run fit in the query task (256 CPU / 1024 MiB, MaxRAMPercentage 75, so about 768 MiB heap)? If not, the minimal task size (a tfvars change). Startup time estimate.
4. The minimal design for your part (new classes, config keys and their owner, the S3 download using the existing `S3ObjectStore`, the readiness hook), and the tests.
5. Effort in agent-hours for your part, plus your estimate of the other owners' parts (domain config key, rag prompts or build image, infra IAM GetObject on the artifacts prefix and task size), and the risks.

Report with your role contract. Keep it short: one table per question.
