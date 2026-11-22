# collect-evidence output pointer (P13-R8 (a))

## Run 4 (final; after the human's dry runs and plan-03/04): THE ONLY RUN TO COMMIT (ruling 6)

- Command (orchestrator, 2026-11-22T00:59:35Z): `scripts/collect-evidence.sh --phase 13 > docs/agent-runs/phase-13/collect-evidence-04-output.txt 2>&1`. Exit 0, with no FAIL, EVIDENCE, or WARN lines.
- Directory: `evidence/20261122T005935Z-7fcb210ff858/`. 152 collected files plus `index.json` and `SHA256SUMS`; 1,079,233 bytes; dirty=true (pre-commit).
- Collected sources:
  - 145 JUnit test reports;
  - `plan-summary-03.txt` and `-04.txt`, `plan-normalized-03.txt` and `-04.txt`;
  - `check-evidence.txt`;
  - the package manifest;
  - the example experiment manifest.
  
  The dry-run outputs stay under `docs/agent-runs/phase-13/` and are committed there.
- `index.json` sha256 9ff3335aa64ef9476c1119293e796fc4ea9173dcfeecedb5227bb4a26fb94430; `SHA256SUMS` sha256 d7d337d4748bbbd8c5dc098d2c9071ffffc27390e198c150914ea6e9655b141c.
- Orchestrator checks: `shasum -a 256 -c SHA256SUMS --quiet` exit 0. `git status --porcelain --ignored` lists ignored paths only under run 1.
- **Delete before the commit:** runs 1 to 3 (listed in `phase-close-report.md`).

## Run 3 (after the WO 14 false-FAIL fix): superseded

- Command (orchestrator, 2026-11-21T11:41:30Z, after check-04): `scripts/collect-evidence.sh --phase 13 > docs/agent-runs/phase-13/collect-evidence-03-output.txt 2>&1`. Exit 0. All 9 STEP lines are OK, and there is no FAIL, EVIDENCE, or WARN line (P13-2-1 verified fixed).
- Directory: `evidence/20261121T114130Z-7fcb210ff858/`. 148 collected files plus `index.json` and `SHA256SUMS` (150 on disk); 1,023,796 bytes; dirty=true.
- `index.json` sha256 a5efae114b2f64ae47e546e57f82b4d464c0ddb5403460d1f634915a309edef3; `SHA256SUMS` sha256 8731b26df2d4328a2cf48b8bcc94d9af505c9fc16325b6005d8f9fff822a6812.
- Orchestrator checks: `shasum -a 256 -c SHA256SUMS --quiet` exit 0; `git status --porcelain --ignored` shows `??` (untracked, not ignored).
- Runs 1 and 2 are superseded. Run 1 must be deleted by the human (its files are hidden by `.gitignore`). Run 2 is valid but shows false FAIL markers. The human decides which directory to commit (orchestrator recommendation: delete runs 1 and 2, keep run 3, and collect again after plan-03 and the dry runs).

## Run 2 (after the WO 09 path fix): superseded

- Command (orchestrator, 2026-11-21T11:01:37Z, after check-03): `scripts/collect-evidence.sh --phase 13 > docs/agent-runs/phase-13/collect-evidence-02-output.txt 2>&1`. Exit 0.
- Directory: `evidence/20261121T110137Z-7fcb210ff858/`. 148 collected files, 146 of them remapped from `target` to `_target`, plus `index.json` and `SHA256SUMS` (150 files on disk); 1,023,184 bytes; dirty=true.
- `index.json` sha256 185db3725cd2c54664a0da37c94c21e8d7f77f1ae66d8491b4975c7d2db52bd6; `SHA256SUMS` sha256 68b929c75f476fa9f6011de3a32ba0f11b83f0b9617ecbd7ff80bdbaa18ac460.
- Independent checks by the orchestrator: `shasum -a 256 -c SHA256SUMS --quiet` exit 0. `git status --porcelain --ignored` shows the directory as untracked (`??`), not ignored.
- **Defect found (P13-2-ORCH-1, round 2):** the output shows `EVIDENCE unexpected failure at collect-evidence line 93 (exit 1): tr '\000' '\n'` and `STEP destinations FAIL unexpected error (exit 1)`, then `STEP destinations OK`. The same pair appears for `ignore-check`. The ERR trap fires on the expected exit 1 of `git check-ignore` ("nothing ignored") inside the pipeline at line 93, so it prints a false FAIL marker even though the step passes. The greppable markers are unreliable until this is fixed.
- The first run's directory, `evidence/20261121T095648Z-7fcb210ff858/`, predates the fix. The human deletes it before committing.

## First run (superseded)

- Command (orchestrator, 2026-11-21T09:56:48Z): `cd /Users/zaidhaidry/ScholarChain && scripts/collect-evidence.sh --phase 13 > docs/agent-runs/phase-13/collect-evidence-output.txt 2>&1`. Exit 0. STEP args, tools, discover, screen, write, and checksums were all OK.
- Directory: `evidence/20261121T095648Z-7fcb210ff858/`. 148 files, 1,022,734 bytes; git_sha 7fcb210ff858564520c7d88bad7c9bb0a4a37c50; dirty=true (Phase 13 uncommitted).
- `index.json` sha256 b46c3d8e32fab39fbdcf77c720cd304e42dbf638ede7d3ad41e1300a2df27f7e.
- `SHA256SUMS` sha256 9b31228d250ae139d8d2078484479f6a4e63fcad85444c11de917f0f619cadd9.
- Independent check: `shasum -a 256 -c SHA256SUMS --quiet` exit 0.
- Contents by type:
  - 145 `.xml`: the JUnit test reports from the check-02 sbt run;
  - 3 `.json`: `target/package/7fcb210ff858-dirty/package-manifest.json`, `experiments/manifests/example-query-load.json`, `index.json`;
  - 1 `.txt`: `docs/agent-runs/phase-13/check-evidence.txt`;
  - `SHA256SUMS`.
  
  No binaries, `.tfplan`, tfstate, `.env`, or key files. No plan summaries are included yet: plan-summary-03 does not exist until the human runs plan-03. Re-run collect-evidence after the human's plan-03 and dry runs, so that a new directory captures them.
- Decision (P13-R8): `evidence/` is committed (small text only) and is not gitignored. The human decides at the commit whether to commit this pre-commit directory (dirty=true) or only the one collected after the commit.
