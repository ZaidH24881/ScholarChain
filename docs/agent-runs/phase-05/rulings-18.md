# Phase 5 rulings 18 (human security review; recorded by orchestrator)

1. **Who runs the real calls.** The human runs `--execute` in their own terminal, so the key never enters the Claude Code session. `ANTHROPIC_LOG` and `ANTHROPIC_BASE_URL` will be unset in that terminal.
2. **Call limit.** `llm-max-calls = 61`, which covers all 61 in-scope eligible pairs.
3. **What the orchestrator provides.** The exact command, with absolute `--run-root`, `--out-dir`, and `--queue` paths, plus the name of the key variable.
4. **No sbt until the run is done.** The orchestrator runs no sbt until the human reports that the run has finished. Do not commit.

## Values given to the human (orchestrator-verified, 2026-11-17)

**Key variable: `ANTHROPIC_API_KEY`.** This is the packaged default of `entity-resolution.anthropic.api-key-env`, set in `scholarchain-reference.conf:120`. It is used as long as `SCHOLARCHAIN_ER_ANTHROPIC_API_KEY_ENV` is not set.

**Paths:**

| Option | Path | Notes |
|---|---|---|
| `--run-root` | `/Users/zaidhaidry/ScholarChain/target/local-pipeline/run_id=run-725dd1e580431baee4b60d47c123bb71/dataset_snapshot=crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13` | |
| `--out-dir` | `/Users/zaidhaidry/ScholarChain/target/er-adjudication-v4-run1` | Does not exist yet (checked with `ls target`). The runner creates it at `AdjudicateMain.scala:183`, after `checkWritable`. |
| `--queue` | `/Users/zaidhaidry/ScholarChain/modules/entity-resolution/gold/review-queue-v4.tsv` | The unlabelled full queue. |

**Cost:** settings as in rulings-17, with `llm-max-calls = 61`. The worst case is about $0.041, within the $1.00 run budget.
