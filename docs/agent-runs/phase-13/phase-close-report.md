# Phase 13 close report: reproducible build, deployment, and experiment automation

Date: 2026-11-22 (UTC). Status: **READY-FOR-HUMAN-GATE**. Nothing was committed, tagged, pushed, planned, or applied by any agent.

## 0. Update after the human's dry runs and plans (2026-11-22)

**Dry runs** (P13-R2; files `dryrun-*.txt`, read by the orchestrator):

| Script | Exit | Note |
|---|---|---|
| deploy | 4 | `STEP git-tree FAIL the Git tree is dirty` |
| rollback | 4 | same refusal |
| run-experiment | 4 | `STEP manifest-approval FAIL refused: approval.status is 'not-approved'` |
| run-bounded-pipeline | 0 | `RESULT dry-run complete; no AWS, network, or terraform call was made` |
| archive-evidence | 0 | run 3 matches its SHA256SUMS; nothing exported or uploaded |
| cleanup | 0 | `no AWS call was made` |
| smoke-test | 0 | `RESULT smoke=dry-run`; the key appears only as `<redacted>`; the placeholder value is absent (orchestrator `rg`) |

**Plan reproducibility** (P13-R4; `plan-summary-03.txt`, `plan-summary-04.txt`):
- Both plans: add=173 change=0 destroy=0; 0 stateful deletes or replacements; account 653749717498; us-east-2; Terraform 1.17.2, AWS provider 6.70.0.
- plan_file_sha256: c8c9b64ba7599e24e92fa42c343b9b9a6f315b21aa3325eec6c5ab51f3f10a05 (03) and c71ac072269d6b88779fcad87565558e8ff4d3b4315cfbe5555f41b76d55201d (04). They differ, as expected.
- plan_normalized_digest: equal, 6d28bd9a93377393cdc6352438afb18c4d3300a1d0cdb3842bc24d4be6bd3fc1.
- Orchestrator observation: `cmp plan-normalized-03.txt plan-normalized-04.txt` reported the files identical (189 lines each). An attempt to archive a fresh cmp output was refused by the guard (refusal 17, limitation 3) and not retried.
- `source_git_clean=false`: both plans are review-only (uncommitted tree).

**Final evidence (ruling 6):** run 4, `evidence/20261122T005935Z-7fcb210ff858/`.
- exit 0, no FAIL lines; 152 files plus `index.json` and `SHA256SUMS`;
- SHA256SUMS verified; not ignored by git;
- includes plan-summary-03 and -04 and plan-normalized-03 and -04 (`collect-evidence-pointer.md`).

**Docs:** `docs/reproduce.md` now records the observed results and the gate rulings (WO 19).

**Rulings:** the gate rulings 1 to 8 are recorded verbatim in `human-rulings.md`, with ruling 3 expanded. Carry-forwards are updated (`carry-forward.md`).

### Evidence directories to delete before the commit (exact list)
```
evidence/20261121T095648Z-7fcb210ff858/
evidence/20261121T110137Z-7fcb210ff858/
evidence/20261121T114130Z-7fcb210ff858/
```
Keep only `evidence/20261122T005935Z-7fcb210ff858/`.

### Points raised by WO 19 for your gate review
1. **The deploy and rollback dry runs stopped at the first refusal** (`git-tree`). The plan-checksum, approval-record, release-tree, and package and image checks after it were not reached in a dry run. They are covered by code review only, and are first exercised when you dry-run from a clean committed tree in Phase 14.
2. **The archive-evidence dry run verified run 3, not run 4.** Run 4's SHA256SUMS was verified by the orchestrator (`shasum -c`, exit 0).
3. **The account ID 653749717498 appears in committed Phase 13 evidence:** the plan summaries, `dryrun-cleanup.txt`, and the commands in this report. As in Phase 12, where the plan summaries were committed and accepted at the gate. It is an identifier, not a secret. Your decision.
4. **Cosmetic:** the pipeline dry-run placeholder WARN wraps, so two variable names print without the WARN prefix. Carried to Phase 14 (infra-engineer).

### Clean-checkout proof (P13-R7)
Still yours, after the commit: section 3d below. Then write `human-gate.md`.

Spend: **AWS $0.00, external $0.00** (`cost-ledger.md`). No agent held AWS credentials.

## 1. What was built

The scripts are the reproducibility interface. GitHub Actions is not used or configured (P13-R12). Per-script detail is in `scripts-inventory.md`; the operator page is `docs/reproduce.md`.

**Agent-runnable:**
- `check.sh`
- `package.sh`
- `collect-evidence.sh` (new)
- `verify-release-tree.sh` (new)
- `smoke-test.sh` (read-only steps; the paid query is human-only)

**Human-only** (CLAUDECODE refusal and settings denies; each has a pure `--dry-run`):
- `deploy.sh`
- `rollback.sh`
- `run-bounded-pipeline.sh`
- `run-experiment.sh` (new)
- `archive-evidence.sh` (new)
- `cleanup.sh`

**`plan.sh`:** human-run (it needs credentials). It now records a normalized plan digest, takes `--plan-number`, and its ECR bootstrap target also creates the 3 secret containers.

**Approval mechanism (P13-R3, Q1):**
- a clean-tree plan;
- `--approved-plan-sha256` equal to the plan file's sha256;
- a human-committed `releases/approvals/<env>-<plan-sha12>.md`;
- the release-tree rule: descendant commits may touch only `docs/agent-runs/` and that one approval file;
- account and region equal to the expected ones;
- a releasable package manifest, verified against the image's own labels.

**Local Terraform state for dev (Q3):** backed up to `~/scholarchain-tfstate-backups/` after every apply and before the destroy.

**Experiments (P13-R9):** `experiments/schema/experiment-manifest.schema.json`, plus one example (`experiments/manifests/example-query-load.json`, not approved; the runner refuses it).

**Other work orders:**
- storage-contract.md wording fixed (P13-R11).
- B16-1 and B16-3 fixed (Q4). B16-2 is documented in known limitation 18.

## 2. Validation evidence

| Run | Result |
|---|---|
| check-01 to check-04 (`scripts/check.sh`, orchestrator, one at a time) | All exit 0. check-04 (after the last source-relevant change): 471 s; 1809 tests, 1808 passed, 0 failed, 1 skipped; 145 reports; 95 JSON files; 7 schemas (meta-check); 12 executable scripts. `check-evidence.txt` |
| WO 18 follow-up (human ruling Q5) | `bash -n` and `shellcheck -x` clean on `common.sh`, `deploy.sh`, `rollback.sh`, `cleanup.sh`. Validator exit 0: 555 passes and 0 failures; hooktest 334 passed and 0 failed (`validate-final-output.txt`). No source or build file is newer than `.claude/.last-test-run` (05:41 local) (rule 11) |
| package.sh (WO 05) | exit 0. Tag `7fcb210ff858…-dirty`, `releasable=false`. `package-manifest.json` sha256 3fc65db7… |
| collect-evidence run 3 | exit 0, with no FAIL, EVIDENCE, or WARN lines. `evidence/20261121T114130Z-7fcb210ff858/`: 150 files; SHA256SUMS verified; not ignored by git. `collect-evidence-pointer.md` |
| Review (P13-R14) | Round 1 REQUEST_CHANGES (4 major, 10 minor). Round 2 REQUEST_CHANGES (8 minor). Round 3 **APPROVE** (5 new minors: 2 fixed in WO 18, 3 carried to Phase 14 under Q5). `review-report.md`, `repair-log.md` |

## 3. Your steps now, in order

Run these in a terminal **outside Claude Code**, from `/Users/zaidhaidry/ScholarChain`, in **bash**: start with `bash`; `PIPESTATUS` is bash syntax. Docker Desktop should be running, because deploy.sh checks the local image even in a dry run.

### 3a. Dry runs (P13-R2)

Each writes `docs/agent-runs/phase-13/dryrun-<script>.txt`. Placeholder inputs are fine; dry runs make no AWS or network call.

```bash
set -o pipefail
cd /Users/zaidhaidry/ScholarChain
D=docs/agent-runs/phase-13

# 1. deploy.sh. EXPECTED REFUSAL, exit 4 (dirty tree; the dirty package and missing approval record are refused as well)
scripts/deploy.sh --env dev --dry-run --plan-file infra/terraform/plans/dev-02-2c88ced4ec89.tfplan --approved-plan-sha256 824e9ec7bcab22d26290718ad6501a0148bba477a6dad7813f75001195a7e307 --package-manifest target/package/7fcb210ff858-dirty/package-manifest.json --expect-account 653749717498 2>&1 | tee $D/dryrun-deploy.txt; echo "exit=${PIPESTATUS[0]}" | tee -a $D/dryrun-deploy.txt

# 2. rollback.sh. EXPECTED REFUSAL, exit 4 (dirty tree / no approval record)
scripts/rollback.sh --env dev --dry-run --to-sha 7fcb210ff858564520c7d88bad7c9bb0a4a37c50 --plan-file infra/terraform/plans/dev-02-2c88ced4ec89.tfplan --approved-plan-sha256 824e9ec7bcab22d26290718ad6501a0148bba477a6dad7813f75001195a7e307 --expect-account 653749717498 2>&1 | tee $D/dryrun-rollback.txt; echo "exit=${PIPESTATUS[0]}" | tee -a $D/dryrun-rollback.txt

# 3. run-bounded-pipeline.sh. Expected exit 0 (prints the ordered steps; WARNs for placeholders and the dirty tree)
scripts/run-bounded-pipeline.sh --env dev --dry-run --cost-ledger $D/cost-ledger.md --config scripts/config/bounded-pipeline.dev.example.conf --terraform-outputs scripts/config/terraform-outputs.dev.example.json 2>&1 | tee $D/dryrun-run-bounded-pipeline.txt; echo "exit=${PIPESTATUS[0]}" | tee -a $D/dryrun-run-bounded-pipeline.txt

# 4. run-experiment.sh. EXPECTED REFUSAL, exit 4 (example manifest is not-approved)
scripts/run-experiment.sh --env dev --dry-run --manifest experiments/manifests/example-query-load.json --cost-ledger $D/cost-ledger.md --terraform-outputs scripts/config/terraform-outputs.dev.example.json 2>&1 | tee $D/dryrun-run-experiment.txt; echo "exit=${PIPESTATUS[0]}" | tee -a $D/dryrun-run-experiment.txt

# 5. archive-evidence.sh. Expected exit 0 (verifies SHA256SUMS of run 3, prints the upload steps)
scripts/archive-evidence.sh --env dev --dry-run --evidence-dir evidence/20261121T114130Z-7fcb210ff858 --terraform-outputs scripts/config/terraform-outputs.dev.example.json 2>&1 | tee $D/dryrun-archive-evidence.txt; echo "exit=${PIPESTATUS[0]}" | tee -a $D/dryrun-archive-evidence.txt

# 6. cleanup.sh. Expected exit 0 (prints inventory, preserve, destroy, and verify steps; nothing is deleted)
scripts/cleanup.sh --env dev --confirm-account 653749717498 --dry-run 2>&1 | tee $D/dryrun-cleanup.txt; echo "exit=${PIPESTATUS[0]}" | tee -a $D/dryrun-cleanup.txt

# 7. smoke-test.sh. Expected exit 0 (prints the requests it would send, key shown as <redacted>; ends RESULT smoke=dry-run)
SC_SMOKE_API_KEY=placeholder-not-a-key scripts/smoke-test.sh --env dev --dry-run --terraform-outputs scripts/config/terraform-outputs.dev.example.json --researcher "Ada Lovelace" --require-query 2>&1 | tee $D/dryrun-smoke-test.txt; echo "exit=${PIPESTATUS[0]}" | tee -a $D/dryrun-smoke-test.txt
```

The expected exit codes come from the scripts and the reviews. These dry runs have never been executed. If any result differs from its expectation, record it; do not edit the scripts. The orchestrator then reads the files and routes any defect.

### 3b. plan-03 (P13-R4)

Run in a separate terminal with temporary credentials. It is non-destructive.

```bash
cd /Users/zaidhaidry/ScholarChain
eval "$(aws configure export-credentials --profile scholarchain --format env)"
scripts/plan.sh --env dev --phase 13 --plan-number 03 --expect-account 653749717498
# optional, proves the normalized digest is reproducible (same HEAD, env, account):
scripts/plan.sh --env dev --phase 13 --plan-number 04 --expect-account 653749717498
grep -E '^(plan_file_sha256|plan_normalized_digest)=' docs/agent-runs/phase-13/plan-summary-0[34].txt
```

Expected:
- add=173 change=0 destroy=0 (no Terraform file changed since plan-02).
- The summary has both `plan_file_sha256=` and `plan_normalized_digest=`.
- The plan_file_sha256 values differ between plan-03 and plan-04, and the normalized digests are equal.
- `source_git_clean=false` on today's uncommitted tree. That is expected; this plan is for review only.

### 3c. After the dry runs and the plan

Tell the orchestrator. It will:
- read every `dryrun-*.txt` and `plan-summary-03.txt`;
- run `collect-evidence.sh` once more, so the plan summaries and dry-run outputs are archived;
- update `docs/reproduce.md` (through documentation-engineer) with the observed results.

### 3d. Commit, then the clean-checkout proof (P13-R7)

First:
- delete `evidence/20261121T095648Z-7fcb210ff858/` (its files are hidden by `.gitignore`);
- delete `evidence/20261121T110137Z-7fcb210ff858/` (it shows false FAIL markers);
- keep run 3 and any later run.

Then commit Phase 13. Before tagging, run:

```bash
# prerequisites (versions observed in Phase 13 in brackets)
echo "$JAVA_HOME"; "$JAVA_HOME/bin/java" -version   # must be 17 [17.0.21+9]
sbt --script-version                                 # [project pins 1.13.1]
terraform version                                    # [1.17.2]
shellcheck --version                                 # [0.11.0]
python3 --version                                    # [3.13.1]
jq --version                                         # [1.7.1]
git --version
docker version                                       # package.sh only [29.4.0]

# clean clone into a fresh temp directory and run the non-cloud validation
T="$(mktemp -d)"
git clone /Users/zaidhaidry/ScholarChain "$T/ScholarChain"
cd "$T/ScholarChain"
git log -1 --format=%H; git status --porcelain      # expect the Phase 13 commit and no output
bash -c 'set -o pipefail; scripts/check.sh 2>&1 | tee "$0/check-clean-clone.txt"; echo "exit=${PIPESTATUS[0]}" | tee -a "$0/check-clean-clone.txt"' "$T"
cp "$T/check-clean-clone.txt" /Users/zaidhaidry/ScholarChain/docs/agent-runs/phase-13/check-clean-clone.txt
```

Expected: exit 0 with `RESULT all gates passed`. The first run may take longer, because sbt and the Terraform providers are downloaded. No AWS credentials are needed.

## 4. Gate status

| Gate item | Status |
|---|---|
| A clean checkout can run all non-cloud validation through the documented script | Met in the working tree (check-04). The clean-clone run is the human's (3d). |
| Terraform planning is reproducible and the plan checksum is archived | Implemented (normalized digest, both checksums in the summary). Needs plan-03 (and optionally plan-04) from the human, then collect-evidence (3c). |
| Deployment cannot proceed without the documented human approval | Met by code and review (round 3). The dry run in 3a shows the refusal. |
| Smoke tests exercise a real bounded collaboration query | Implemented: query, evidence, idempotency, and a 401 error path; `--require-query` for the release gate. First real run in Phase 14. |
| The same scripts are used in the README reproduction instructions and final demonstration | `docs/reproduce.md` uses exactly these scripts. The Phase 17 README links it. |

## 5. Decisions for you at the gate

1. **Ratify the constitutional diffs**, then start a fresh session:
   - WO 01: script rows, ownership, the release-tree rule, B16-1, B16-3, the B16-2 documentation (`work-order-01-report-and-diff.txt`);
   - WO 10: text fixes and the smoke-test arguments (`work-order-10-diff.txt`);
   - WO 15: text fixes (`work-order-15-report.md`).
   
   The validator passes (555/0).
2. **Confirm the orchestrator defaults in `human-rulings.md` Q3:** the rollback state backup, and the cleanup backup before the destroy.
3. **Accept the P13-2-7 design residual:** no upper bound after SIGTERM on apply and destroy. The operator procedure is in `docs/reproduce.md` section 4.
4. **WO 04 open questions** (the reviewer advised accepting each):
   - the package dirty rule ignores `docs/agent-runs/`;
   - the two exit-code changes (unapproved environment 2 → 4; unimplemented pipeline stage 3 → 4);
   - `partial` query-load runs exit 0;
   - the unauthenticated 401 smoke step runs under agents;
   - the smoke bounds come from server configuration;
   - no Voyage key prefix in the secret screen.
5. **Reviewer advice beyond scope** (constitutional; not done):
   - a `*.tfplan` read deny;
   - `generated` entries for `releases/deployments/**` and `releases/pipeline-runs/**`;
   - binding the pipeline `--approval-ref` to a committed record.
6. **For Phase 14/15 real runs:** have the dry-run and run `tee` targets write outside the repository? run-experiment.sh and run-bounded-pipeline.sh `--execute` require a fully clean tree.
7. **Hook false positives in Phase 13:** 16 entries in `refusals.md`, all known limitations. None was retried in a forbidden form, except the self-reported WO 04 R4. Your judgment on WO 10 is recorded there.
8. **Which evidence directory to commit** (recommendation in 3d).

## 6. Carry-forwards

See `carry-forward.md`:
- P13-3-2 to P13-3-4 (Q5);
- runtime verification of the signal, digest, outputs-file, and label paths at the first Phase 14 deploy;
- the remaining Phase 12 list.

`docs/reproduce.md` does not yet describe the WO 18 change (outputs file retired on a failed apply; the TERM-with-exit-0 WARN). The script headers and `scripts/README.md` do. It is added in the 3c documentation update.

## 7. Deliverables in `docs/agent-runs/phase-13/`

- **Inputs:** prompt.md, standing-instructions.md, common-rules.md, human-rulings.md
- **Inventory:** scripts-inventory.md
- **Checks:** check-evidence.txt (and check-01 to check-04 output), validate-final-output.txt
- **Package:** package-manifest.json
- **Evidence collection:** collect-evidence-pointer.md (and collect-evidence outputs 01 to 03)
- **Review and repair:** review-report.md, repair-log.md, refusals.md, carry-forward.md, the work orders 01 to 18 with their reports and diffs
- **Cost and status:** cost-ledger.md, phase-13-status.md, this report
- **Pending, yours:** dryrun-*.txt, plan-summary-03.txt, check-clean-clone.txt, human-gate.md
