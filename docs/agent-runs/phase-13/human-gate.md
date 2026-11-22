# Phase 13 human gate: reproducible build, deployment, and experiment automation

Date: 2026-11-21
Decision: ACCEPTED

## Evidence reviewed
- phase-close-report.md, phase-13-status.md, scripts-inventory.md, review-report.md, repair-log.md, human-rulings.md, carry-forward.md, refusals.md, docs/reproduce.md.
- Full scripts/check.sh: passed four times; check-04 1,809 tests, 0 failed, 1 skipped, 471 s. After the final script fixes (P13-3-1, P13-3-5): bash -n and shellcheck clean, validator 555/0, hook tests 334/0, no Scala or build file newer than the test marker.
- Code review: APPROVE in round 3; P13-3-2 to P13-3-4 carried to Phase 14.
- package.sh built once: image tagged <sha>-dirty, manifest marked not releasable (as designed on an uncommitted tree).
- Dry runs (human-run, no AWS credentials in the shell, no AWS or network call):
  - deploy.sh: exit 4 (dirty-tree refusal; expected)
  - rollback.sh: exit 4 (dirty-tree refusal; expected)
  - run-experiment.sh: exit 4 (not-approved manifest refusal; expected)
  - run-bounded-pipeline.sh, archive-evidence.sh, cleanup.sh, smoke-test.sh: exit 0
  The smoke-test API key is shown as <redacted>; the placeholder value appears in no output.
- Plan reproducibility (human-run, temporary credentials): plan-03 and plan-04 both add=173 change=0 destroy=0 (same resource set as plan-02); plan_file_sha256 differ (c8c9b64b... vs c71ac072...); plan_normalized_digest identical (6d28bd9a93377393cdc6352438afb18c4d3300a1d0cdb3842bc24d4be6bd3fc1); the normalized lists are byte-identical.
- Evidence: evidence/20261122T005935Z-7fcb210ff858 (run 4) kept; checksums verify. Superseded runs deleted.
- Clean-checkout proof: <exit=0, RESULT all gates passed, duration> (check-clean-clone.txt).
- Phase 13 spend: AWS $0.00, external APIs $0.00.

## Gate checklist
- A clean checkout runs all non-cloud validation through the documented script: MET (check-clean-clone.txt).
- Terraform planning is reproducible and the plan checksum is archived: MET (plan-03/04 normalized digests equal; both checksums in the summaries and in evidence run 4).
- Deployment cannot proceed without the documented human approval: MET. deploy.sh requires a clean tree at the plan's source commit (or a descendant touching only docs/agent-runs/ and the approval record), --approved-plan-sha256 matching the plan file, and a committed human-owned approval record releases/approvals/<env>-<plan-sha12>.md. Agents are blocked by the CLAUDECODE refusal and settings denies. The dirty-tree refusal was observed; the later checks are covered by code review and get a clean-tree dry run in Phase 14.
- Smoke tests exercise a real bounded collaboration query: MET in design (the top direct coauthors and joint-publication counts, evidence fetch, idempotency replay, 401 error path; shown in the dry run). First real run Phase 14, with a researcher present in the loaded data.
- The same scripts are used in the README reproduction instructions and final demonstration: MET for docs/reproduce.md; the Phase 17 README links to it and uses the same commands.

## Ratifications
- Constitutional diffs from WO 01, 10 and 15, reviewed by diff:
  - the release-tree rule amended to allow a descendant commit touching only docs/agent-runs/ and the exact approval record;
  - script-authority rows for collect-evidence.sh (any agent, local only) and verify-release-tree.sh (deploy-engineer and infra-engineer; shared with deploy.sh, fixing carry-forward B16-1);
  - ownership: releases/approvals/** human, evidence/** generated;
  - smoke-test, exit-code and evidence-writer wording fixes; the lib-policy.sh message fix.
  Settings: the six human-only scripts remain denied in all invocation forms (allow 0, ask 0, deny 36). A fresh session is started after this commit.
- Rulings made during the phase are recorded verbatim in human-rulings.md:
  - the approval-file descendant rule;
  - the four constitutional additions;
  - local Terraform state for dev, with backups outside the repo, and no remote-state bootstrap;
  - B16-1 and B16-3 fixed; B16-2 (CLAUDECODE quoting gap) a documented known limitation;
  - P13-3-1 and P13-3-5 fixed, P13-3-2 to P13-3-4 carried;
  - the eight gate rulings (state-backup defaults; no apply time limit after SIGTERM as the one timeout exception; infra-engineer answers as advised; the reviewer's three additions to Phase 14; run logs outside the repo; evidence run 4 only; the search-retry note; smoke-test researcher and pipeline inputs).
- Account ID 653749717498 in committed evidence: accepted (an identifier, not a secret; the environment is torn down in Phase 15).
- refusals.md: 17 guard refusals, all known false positives or recorded self-reports; none retried to advantage.

## Carry-forwards to Phase 14/15
- First Phase 14 work order: the reviewer's three additions (a read deny on plan files, generated ownership for deployment records, a committed approval record for pipeline runs); P13-3-2 to P13-3-4; run logs outside the repo.
- A deploy.sh/rollback.sh dry run from the clean committed tree before the first real apply.
- Bootstrap order: the ECR bootstrap with the 3 secret containers, then deploy.sh --bootstrap-ecr (with the EMR service-linked role), then I put the secret values, then the full plan, approval record and apply.
- Neptune and NAT us-east-2 prices and free-trial eligibility verified before the first apply.
- The smoke test uses a researcher from the gold pairs; the Phase 15 pipeline needs a DBLP-slice inputs config.
- The Phase 12 carry-forwards not yet closed (worker/SQS decision, loader runner and PassRole, DynamoDB runtime stores).

## Sign-off
Signed: Zaid Haidry, human operator, 2026-11-21
