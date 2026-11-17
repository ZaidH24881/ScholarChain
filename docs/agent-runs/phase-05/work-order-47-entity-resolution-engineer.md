# Phase 5, work order 47: er-v3 evaluation (headline) and er-v2 leakage comparison (runs only)

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-22, item 1
- **Territory:** no source changes. Outputs go only to stdout, for the report.

## Read first

- `docs/agent-runs/phase-05/rulings-22.md` (with the orchestrator note)
- `docs/agent-runs/phase-05/work-order-45-46-report.md`
- `docs/agent-runs/phase-05/work-order-44-report.md` (the v2 and ablation results to compare against)
- `docs/agent-runs/phase-05/cost-ledger.md`

## Command rules

**Allowed:**

- Read, with offset and limit.
- Plain `find`/`ls`.
- `rg -F -n` with patterns made only of letters, digits, and `: / - _ .`, on one file or directory.
- `sbt -batch "entityResolution/runMain scholarchain.entityresolution.evaluation.EvaluateGoldMain ..."`, run bare, in the foreground, with timeout 600000.

**Not allowed:**

- Parentheses, spaces, `>`, `|`, or quotes in `rg` patterns.
- `head`, `tail`, `cat`, `sed`, `awk`, `diff`, pipes, redirects, `;`, `&&`, `cd`, or globs.
- Code changes, `sbt fmt`, sbt test or check, or `AdjudicationMain`.

**Read-only inputs:** all `target/` inputs and `gold/`.

**API key:** never look for, read, or print an API key.

## Paths

| Name | Path |
|---|---|
| gold | `/Users/zaidhaidry/ScholarChain/target/er-eval-v4-corrected/review-queue-v4.joined.tsv` |
| provenance | `/Users/zaidhaidry/ScholarChain/modules/entity-resolution/gold/review-queue-v4.provenance.json` |
| run root | `/Users/zaidhaidry/ScholarChain/target/local-pipeline/run_id=run-725dd1e580431baee4b60d47c123bb71/dataset_snapshot=crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13` |
| v2 decisions | `/Users/zaidhaidry/ScholarChain/target/er-adjudication-v4-run2/adjudication-decisions.jsonl` |
| v2 summary | `/Users/zaidhaidry/ScholarChain/target/er-adjudication-v4-run2/adjudication-summary.json` |

## Runs

Use the exact flags documented in `EvaluateGoldMain`. Run each command separately.

1. **er-v3 re-decided, with reused v2 adjudication. This is the headline.**
   ```
   --gold <gold> --provenance <provenance> --predictions redecide --run-root <run root> --adjudication <v2 decisions> --adjudication-summary <v2 summary> --adjudication-model claude-haiku-5-5 --adjudication-scope queue:review-queue-v4.tsv --adjudication-prompt-version er-adj-prompt-v2 --adjudication-reuse-policy er-v2
   ```
2. **er-v3 re-decided, without adjudication.** The same run without the adjudication flags.
3. **er-v2 re-decided, for the leakage comparison.** Run `--predictions redecide --run-root <run root> --policy-variant er-v2`. Confirm that it equals the frozen er-v2 baseline from work orders 33 and 44.
4. **er-v2 frozen plus v2 overlay, for comparison.** Do not re-run it. Use the work order 44 figures.

If any run refuses, stop and report the exact message.

## Report

1. **Headline (test split, researcher identity): er-v3 plus adjudication v2.**
   - `ADJUDICATION_REUSE_COUNTS` for all rows, labelled rows, and unlabelled rows, verbatim.
   - State how many of the 61 v2 decisions were reused, and how many fell into each category: `evidence_mismatch`, `key_mismatch`, `no_decision` (the 3 newly eligible pairs should appear here), and `ineligible_ignored`.
   - By path and overall (`ENTITY_TOTALS`), weighted and unweighted: precision, recall, F1, the confusion matrix, coverage, and the unresolved rate. Report precision and recall separately.
   - The `LLM_ADJUDICATED` path separately.
   - Every test-split error, with pair ID and source record IDs.
   - Work resolution, noted as effectively unevaluated.
2. **er-v3 without adjudication**, by path and overall. This shows the adjudication contribution under er-v3.
3. **Leakage comparison table**, test split, overall and by path, weighted and unweighted:

   | | without adjudication | with adjudication v2 |
   |---|---|---|
   | er-v2 | | |
   | er-v3 | | |

   Name the deterministic-path change explicitly. Add the caveat that the human's labels partly relied on DBLP disambiguation, so neither policy's metrics are fully independent.
4. **Calibration sensitivity under er-v3**, if printed. Analysis only; thresholds stay as they are.
5. **Documented findings** (rulings-22 item 2):
   - the 2 calibration false negatives;
   - the injection-review evidence gap: 2 of 31 accepts were checked against the raw records;
   - the 3 pairs that have no v2 decision.
6. **Caveats:**
   - 175 decided pairs against a spec of 200; the 170 threshold comes from public channel guidance;
   - missing at random (MAR);
   - small strata;
   - label-correction bias;
   - one model, one run, default temperature;
   - the LLM never saw labels;
   - the reused decisions were made with evidence labelled `policyVersion: er-v2` (the interpretation in work order 46);
   - costs $0.0188 (v1) and $0.0293 (v2), with no new API calls.
7. **Verbatim output** of the headline overlay sections and the `ENTITY_TOTALS` lines.

## Done criteria

- `STATUS: COMPLETE`. No source changes.
- `COMMANDS RUN` lists every tool call.
- On any refusal, stop and report `BLOCKED-ON` with the verbatim message. A transient "no verdict" is not a refusal; retry once.
- No API calls. Do not commit.
