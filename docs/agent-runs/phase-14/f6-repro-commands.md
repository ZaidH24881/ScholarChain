# F6 morning reproduction: raw capture (human-run, outside Claude Code)

Prepared by rag-engineer (work orders 42 and 44). Reviewed by code-reviewer (work orders 43 and 45: APPROVE). Full check passed (check-05-output.txt: 1890 tests, 0 failed; marker 01:42:14 is newer than both files at 01:29:16). Saved by the orchestrator, who added `max-transport-attempts = 1`.

Bounds: at most 3 provider calls and at most $0.05, enforced three ways: the flags, repro.conf, and the tool's hard ceiling. Expected spend is about $0.003-0.005. Voyage is not called.

## Step A: commit the tool first, so the capture is tied to a known commit
```
cd /Users/zaidhaidry/ScholarChain && git add modules/rag/src/main/scala/scholarchain/rag/runtime/dev/RawCapture.scala modules/rag/src/test/scala/scholarchain/rag/RawCaptureSuite.scala docs/agent-runs/phase-14/ && git commit -m "Phase 14: dev-only raw-capture tool for the F6 diagnosis" && git status --porcelain --untracked-files=all && git rev-parse HEAD
```

## Step 0: inputs (no call)
Never create audit-dry, audit, capture-dry.json or capture.json yourself; the tool refuses existing paths.
```
cd /Users/zaidhaidry/ScholarChain
[ -z "${CLAUDECODE+x}" ] && echo OK-not-claude-code
R="$HOME/scholarchain-runs/phase-14/raw-capture"
D="$PWD/target/package-data/run-038f46c4fec96549c8eff2ff2e90d2d7"
shasum -a 256 "$D/data-index.json"      # expect 6af8c59dcb2e0537f9724b2093d01fe0fc166a8e23c91b3bfdb80e30196bcec0
git diff --stat 76ed36e785f94f276a5e0e201f035d1d429b90bc -- prompts modules/rag/src/main/resources      # expect empty (same prompts and config as deploy 09)
mkdir -p "$R"
printf '%s\n' 'Who are the five most frequent direct coauthors of Mengying Zhao, and how many joint publications does each share with them?' > "$R/question.txt"
printf '%s\n' 'scholarchain-rag.runtime.llm.max-output-attempts = 1' 'scholarchain-rag.runtime.llm.max-transport-attempts = 1' 'scholarchain-rag.runtime.llm.max-calls-per-run = 3' 'scholarchain-rag.runtime.llm.budget-usd-per-run = "0.05"' > "$R/repro.conf"
printf '%s\n' 'scholarchain-rag.runtime.prompts.synthesis = "runtime/answer-synthesis-v2.md"' > "$R/synthesis-v2.conf"
```

## Step 1: dry run (no key, no provider call; no other sbt running)
```
sbt -J-Xmx3g -batch "rag/runMain scholarchain.rag.runtime.dev.RawCaptureMain --run-root $D/run --store $D/store --er-decisions $D/er --audit $R/audit-dry --question-file $R/question.txt --capture $R/capture-dry.json --max-calls 3 --budget-usd 0.05 --config $R/repro.conf --fallback-config $R/synthesis-v2.conf --dry-run"; echo "exit=$?"
```
Expect: `RAW-CAPTURE mode=dry-run provider_calls=<0 or 1> spent_usd=0 abstention=MODEL_UNAVAILABLE fallback=none exception=none capture=.../capture-dry.json`, then `exit=0`. Any other abstention or a refusal: stop and report.

## Step 2: paid run (once)
```
read -s K
ANTHROPIC_API_KEY="$K" sbt -J-Xmx3g -batch "rag/runMain scholarchain.rag.runtime.dev.RawCaptureMain --run-root $D/run --store $D/store --er-decisions $D/er --audit $R/audit --question-file $R/question.txt --capture $R/capture.json --max-calls 3 --budget-usd 0.05 --config $R/repro.conf --fallback-config $R/synthesis-v2.conf"; echo "exit=$?"
unset K
```
Outcomes:
- **Normal:** `RAW-CAPTURE mode=raw-capture provider_calls=3 spent_usd=<~0.003-0.005> abstention=<MALFORMED_MODEL_OUTPUT or none> fallback=<ACCEPTED or a code> exception=none capture=.../capture.json`, `[success]`, `exit=0`.
- **Exception:** `exception=<stage>:<Class>`, and stderr says the capture holds every raw reply recorded. sbt shows a non-zero exit (3). The capture is still written. Do not rerun.
- **Refusal:** `raw capture refused or failed: <reason>`, exit 1, no call made.

Stop on any refusal, on provider_calls > 3 or spent_usd > 0.05 (both should be impossible), or on any sign of the key.

## Step 3: inspect (no call)
```
jq '.exception, .workflow, .fallback' "$R/capture.json"
jq '.calls[] | {index, phase, stage, stopReason, outputTokens, strict: .diagnosis.strict.verdict, error: .diagnosis.strict.error, ifExtracted: .diagnosis.ifExtracted.verdict, fence: .diagnosis.shape.containsFence}' "$R/capture.json"
grep -c 'sk-ant' "$R/capture.json"      # must print 0
```
Paste the Step 2 line and the Step 3 output into docs/agent-runs/phase-14/f6-capture-summary.txt. The capture file itself stays outside the repository until the fix work order copies the synthesis raw text in as a test fixture; that text is public data.

Then send the orchestrator: the Step 2 line, the Step 3 output, and the console cost. The fix (F6 item 3) is chosen from the capture: parser fence tolerance, a prompt template change, or both. If the primary fails and the v2 fallback is ACCEPTED or not, that is the input to the F6 item 4 fallback proposal.
