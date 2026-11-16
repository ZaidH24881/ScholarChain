# Phase 4 work order 14c: hadoop-engineer (fresh rerun of 14b: continue and verify)

Owner: hadoop-engineer. Territory: `modules/hadoop/**` only.

## Tool and sbt route (rulings-08 item 1, rulings-09 item 2; read first)
- Use the **Read, Grep, and Glob tools** for all reading and searching. If Grep or Glob is unavailable, use Read. Never use shell grep, sed, awk, find, cat, head, tail, ls, xargs, or pipelines. Edit only with Write and Edit.
- Use **Bash only for sbt**, in the foreground, with the Bash timeout set to **600000 ms**. Never pipe sbt output, never redirect it, never run sbt in the background, never wait on a background process.
- Run narrow tasks first: `sbt -batch "hadoop/testOnly scholarchain.hadoop.DblpCommentSuite scholarchain.hadoop.OutcomeAccountingSuite scholarchain.hadoop.PipelineIntegrationSuite"`, then `sbt -batch hadoop/test`, then `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.DblpXmlAdversarialSuite scholarchain.tests.adversarial.DuplicateIdsAdversarialSuite"`.
- Then the full `sbt -batch check`. **Known risk:** the full check took 627 s in the orchestrator's run, longer than the 600 s limit. If the harness moves it to the background, do not wait on it and do not read its output file: stop and report `STATUS: FAILED` with the reason "sbt check exceeded the foreground limit"; the orchestrator verifies under control rule 11.
- On any refusal by a hook, permission rule, or classifier: stop immediately and report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner. Do not retry in any form.

## Context
- Work order: `work-order-14b-hadoop-engineer.md` (requirements unchanged) and `work-order-14-hadoop-engineer.md`; rulings `rulings-07.md`, `rulings-08.md`, `rulings-09.md`.
- The previous rerun stalled after writing code (`work-order-14b-report.md`). Its changes are in the tree: main — Counters, HadoopPipelineMain, Rejects, HadoopPipeline, dblp/DblpRecordScanner, dblp/DblpInputFormat, jobs/NormalizeJobs, jobs/DownstreamJobs; test — PipelineIntegrationSuite, DblpCommentSuite (new), OutcomeAccountingSuite (new). Continue from them; read and verify them against every requirement in 14b.
- Orchestrator `sbt check` on that tree (2026-11-15 20:08): format and ledger checks pass; entity resolution 85/85, core 322/322, hadoop 87/87, contracts 4/4; adversarial 39/40, the only failure being `UnicodeAdversarialSuite` zero-width (entity-resolution-engineer, work order 15). So the three hadoop adversarial tests now pass.

## Tasks
1. Verify each 14b requirement is implemented and covered by a test that fails without it; fill any gap (in particular: an outcome-sum test for every job J01 to J07; OUT_OF_SCOPE for unapproved and person records; the look-back window setting with a documented default and task failure when no boundary is found; unchanged meaning of the existing `scholarchain.pipeline` counters).
2. Run the sbt sequence above.
3. Run `sbt -batch "hadoop/Test/runMain scholarchain.hadoop.LocalBoundedPipeline --run-id local-p4-001"` in the foreground and report its summary, including the new outcome counters per job, as returned.
4. Do not commit.

## Report
Your report contract, plus: root cause and fix for each bug, the per-job input unit and outcome identity, the look-back window setting name and default, the note that gzip input is not splittable so the look-back applies only to uncompressed input, and the pipeline summary.
