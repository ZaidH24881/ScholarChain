# Phase 5, work order 16: `--dblp-input` option for the local bounded pipeline (re-issue of work order 15)

- **Owner:** `hadoop-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-16
- **Territory:** test sources under `modules/hadoop/**` only. Do not change `modules/hadoop/src/main`.

## Read first

1. `docs/agent-runs/phase-05/work-order-15-hadoop-engineer.md`. Its "Required change" items 1 to 6 still apply in full.
2. `docs/agent-runs/phase-05/work-order-15-report.md`. It holds the previous agent's findings: the DTD and entity path, the planned design, and a partial filter inventory. Build on them; do not redo them.
3. `docs/agent-runs/phase-05/rulings-07.md`.

## Standing instructions (rulings-07 item 1)

- **Reading.** Use the Read tool. Read `modules/hadoop/src/main/scala/scholarchain/hadoop/normalize/Builders.scala` with the Read tool to finish filter-inventory item 16 (the failure points in `RecordBuilders.work`).
- **Shell commands.** The only shell commands allowed besides sbt are `ls`, `find`, and `rg -F` with simple patterns.
  - Search patterns must never contain `(`, `)`, `>`, or `==>`.
  - No pipes, no redirects, no `shasum`, no `ls -R`.
- **sbt.** Run only narrow tasks: `sbt -batch hadoop/test`, `sbt -batch "hadoop/testOnly ..."`, and `sbt -batch scalafmtCheckAll`.
  - Run each one bare, in the foreground, with timeout 600000.
  - No `sbt fmt`; fix formatting by hand with Edit.
  - **No full `sbt check` and no pipeline run on the slice.**
  - If the harness moves sbt to the background, do not poll it. Stop and report `BLOCKED-ON` with the task ID.
- **Refusals.** On any refusal, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal. Do not retry.
- **Classifier errors.** A transient "classifier gave no verdict" error is not a refusal. You may retry the same call once, unchanged.
- **Other limits.** Do not commit. Do not read credentials. Do not read the whole 44 MB slice.

## Additional requirements (rulings-07 items 2 and 3)

1. **Absolute path in reject records.** Accepted for local runs only.
   - Do not change `Settings.scala`.
   - Document the behavior in the `LocalBoundedPipeline` scaladoc: reject records carry the absolute path, and the output stays under `target/`.
2. **Configuration override for the evaluation rerun.** Rulings-07 item 3 may require the orchestrator to rerun with `hadoop.dblp.record-types` set to article, inproceedings, and incollection, using an override file outside the repository.
   - Determine how `ConfigLoader.loadHadoop(sys.env)` and `ConfigFileEnv` pick up a configuration file. Report:
     - the exact environment variable name;
     - the file format;
     - how the override merges with the defaults.
   - Determine whether that environment variable reaches the forked `hadoop/Test/runMain` JVM. If it does not, add the minimal test-scope wiring needed: for example, `LocalBoundedPipeline` accepts `--config-file <path>` and passes it to the loader in the same way. Validate the path in the same way as `--dblp-input`.
   - Confirm that the run manifest and run identity record the effective `hadoop.dblp.record-types`, so an override run gets a different run ID and its manifest shows the override. If they do not, record it in the test-scope recorded inputs (for example `config-override:<name>#sha256=<hex>`). Add a test for this.
   - In the report, give the exact orchestrator commands for both runs:
     - the default slice run;
     - the override slice run.

## Done criteria

- `sbt -batch hadoop/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON`, with `BLOCKED-ON OWNER: orchestrator (full sbt check and slice run pending)`.
- The report includes:
  - both run commands;
  - the complete filter inventory, including item 16;
  - the override mechanism;
  - test counts;
  - the files changed.
- `COMMANDS RUN` lists every tool call.
