Human rulings on the Phase 14 readiness plan (record verbatim in human-rulings.md):

D1, AWS runtime: TWO-TRACK.
 Track 1 (Phase 14, required for the gate): "S3-hosted stand-in" serving mode. The query service uses the existing, tested stand-in read path, but at task startup downloads the approved run's v3.1 export (and the prompts directory, G1) from the artifacts bucket into task-local storage, verifies it against the load manifest's checksums, then serves. /readyz is 200 only when the downloaded run passes the COMPLETE/manifest checks; otherwise 503. Selected by config key (serving backend = s3-standin | aws), default s3-standin for dev. Scope: startup fetch, checksum verification, config, image includes prompts, tests. If you estimate this above ~8 agent-hours, stop and escalate before building.
 Track 2 (Phase 15, time-boxed): the AWS-backed read path for exactly what the smoke query and /readyz read, behind serving backend = aws. It is proven with the storageAwsLive tests against the loaded stores, then switched by config only if it passes the smoke test by Monday 2026-11-23 12:00 Central. Otherwise Track 1 remains, and the README and evaluation disclose that the cloud stores are loaded and live-tested but the serving path reads the S3-hosted export.
 Record Track 2 as the first Phase 15 work item.

D2: approved. Regenerate the DBLP-slice run as v3.1 locally with expectedCounts (spark-engineer prepares the command; I run it). Reuse the embedding cache. Expected Voyage spend $0; if anything would call Voyage, stop and tell me first. Confirm whether the run ID matches run-038f..., and record either way.

D3: approved. A loader subcommand on Main.

D4: approved. One human-only scripts/load-stores.sh (CLAUDECODE refusal, settings denies in all forms, --dry-run, STEP markers, timeouts, exit codes in docs/reproduce.md). It (1) uploads the approved export run to the artifacts bucket (needed by Track 1), and (2) runs the loaders as one-off run-task on the existing query task definition with command and task-role overrides (Track 2 data). Make (1) and (2) separately invocable (--upload-only, --load-only), so Track 1 does not wait on the loaders.

D5/D7: approved. In-memory request-state stores, query max=1 (T3), with the brief deploy overlap disclosed.

D6: approved. Drop the tag condition on the EMR auto-termination permission (scoped to this account and region's clusters), with an IAM-review note in iam-review.md. Skip the other optional Terraform changes.

T1, T2, T3: approved.

D8: confirmed. Bootstrap plan approved in Stage B; full plan and approval in Stage C after the bootstrap commit.

D9: approved. *.json release records generated; the *.md deployment report owned by deploy-engineer.

D10: approved. releases/approvals/dev-load-<run-id>.md (human-owned) and releases/load-runs/dev-<run-id>.json (generated).

D11: approved. Wire the Terraform synthesis model ID into the service's model setting (default claude-haiku-5-5).

D12: approved. No full apply until the prep is reviewed and committed. The bootstrap may run once T1 is committed.

Smoke researcher: Mengying Zhao (gold q04; expected top coauthor Zhenge Jia, 2 joint publications). The smoke must cite evidence IDs that the evidence endpoint returns.

Proceed with Stage A prep under P14-R3. Print the effort estimate for D1 Track 1 before building it.