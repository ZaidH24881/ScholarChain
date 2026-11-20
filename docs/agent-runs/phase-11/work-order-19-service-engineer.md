# Phase 11, work order 19: frozen API examples for answer-synthesis-v3 (B16a-1, prompt part), services side

Owner: `service-engineer`, in a fresh context.
Issued by: orchestrator, 2026-11-20. Authority: `work-order-18-report.md`.
Territory: `modules/services/src/test/resources/api-examples/**`. Test resources only; no other file.

Read `docs/agent-runs/phase-11/common-rules.md` first; it is binding. One command per Bash call. No pipes, no redirects. Use only `rg -F` with fixed strings, and none containing `(`, `)`, `\`, `$`, `>`, `|` or `;`. Run sbt from the repository root.

## Background
WO 18 switched the configured synthesis prompt from `answer-synthesis-v2` to `answer-synthesis-v3`; the output schema is unchanged. The frozen examples embed the prompt name and hash, so 4 ApiExamplesSuite tests now fail (see `work-order-18-report.md`).

## Required: these values, and nothing else
- `explain-response.json:78`: `"synthesisPrompt": "answer-synthesis-v3"`
- `explain-response.json:79`: `"synthesisPromptHash": "sha256:d1748be8d4c77832a4e655ac82ab85bc3c231705514a970887ecd6bb008427c8"`
- `query-response-sync.json:54` and `:70`: `"policyVersion": "answer-synthesis-v3"`
- `job-result-response.json:54` and `:70`: `"policyVersion": "answer-synthesis-v3"`
- `"synthesisSchema"` stays `scholarchain/answer-synthesis-output-v2`.

Change exactly these values. If the live diff shows any other difference, stop and report it; do not adjust it. Do not change `ApiExamplesSuite.scala` or its normalization.

## Commands
- `sbt -batch services/test`. All tests must pass, ApiExamplesSuite included.
- `sbt -batch scalafmtCheckAll`

## Report
Use your role's report contract, with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
