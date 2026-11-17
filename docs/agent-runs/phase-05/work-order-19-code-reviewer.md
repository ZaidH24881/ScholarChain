# Phase 5, work order 19: review of work order 16 (`--dblp-input` and `--config-file` for the local bounded pipeline)

- **Owner:** `code-reviewer` (read-only; no writes, no Bash)
- **Issued by:** orchestrator, 2026-11-16

## Scope

- `modules/hadoop/src/test/scala/scholarchain/hadoop/LocalBoundedPipeline.scala` (modified)
- `modules/hadoop/src/test/scala/scholarchain/hadoop/LocalBoundedPipelineSuite.scala` (new, 9 tests)

Context:

- `docs/agent-runs/phase-05/work-order-15-hadoop-engineer.md`
- `docs/agent-runs/phase-05/work-order-15-report.md`
- `docs/agent-runs/phase-05/work-order-16-hadoop-engineer.md`
- `docs/agent-runs/phase-05/work-order-16-report-and-slice-run.md`
- `docs/agent-runs/phase-05/rulings-07.md`
- `docs/agent-runs/phase-05/rulings-08.md`
- The production code it calls (read-only): `HadoopPipeline.scala`, `Settings.scala:135-159`, `NormalizeJobs.scala`, `DblpRecordParser.scala`, and `ConfigLoader.scala` (`ConfigFileEnv`, merge order).

## Test evidence (orchestrator-run)

Narrow tests (agent-reported):

```
sbt -batch hadoop/test   ->  Passed: Total 118, Failed 0
sbt -batch scalafmtCheckAll -> success
```

Full check, latest run 2026-11-16 02:54:22:

```
sbt -batch check (orchestrator, sole sbt, 2026-11-16 02:54:22):
  core 391/0, entityResolution 160/0, hadoop 118/0, adversarialTests 47/0, contractTests 4/0
  markTestRun updated .claude/.last-test-run; [success] Total time: 127 s
```

The full check at 02:20:37 passed with hadoop 118/0. The marker it wrote is newer than both files in scope (02:12:38 and 02:15:00).

Slice run evidence: `run-725dd1e580431baee4b60d47c123bb71`. It recorded `external:dblp/dblp-2026-11-01.head-8388608.slice.xml#sha256=dd7bdeba…3ec4`. It reported 102,900 researcher candidates and 2,505 work candidates, and ended with `[success]` in 53 s.

## Review focus

1. **Default behaviour is unchanged without the new flags.** Recorded inputs, run ID, and outputs must match the earlier behaviour.
2. **Path handling.**
   - The real path must be outside the repository: check symlinks and case on case-insensitive APFS.
   - The path must be a regular file.
   - The sha256 must be streamed and bounded.
   - No absolute or home path may enter the manifest or the run ID.
   - Rejects carry the absolute path. Rulings-07 item 2 accepts this for local runs only, and it must be documented.
3. **DOCTYPE check.** It requires `dblp-2023-06-28.dtd`. The committed DTD is used for entities. Confirm that the slice's own DOCTYPE is never parsed and that nothing is fetched from the network.
4. **`--config-file` precedence.** The order should be `--config-file`, then `SCHOLARCHAIN_CONFIG_FILE`, then environment bindings, then the packaged defaults.
   - Validation must be the same as `ConfigLoader`.
   - The override must be visible in the manifest parameters, so a different `record-types` gives a different run ID.
   - Note the risk the agent raised: stray `SCHOLARCHAIN_HADOOP_*` environment variables.
5. **Determinism and identity.** The same content gives the same run ID. Changed content gives a new run ID. A copy of the same content in a different directory gives the same run ID.
6. **Tests.**
   - Each test is a real check that would fail without the change.
   - Fixtures live in the system temporary directory.
   - The suite is bounded, and it uses the 50 ms poll configuration.
   - No existing test was weakened.
7. **Ownership and scope.**
   - Only `modules/hadoop/src/test` changed. `src/main` and `Settings.scala` are unchanged.
   - No secrets.
   - The output stays under `target/`.

Return `APPROVE` or `REQUEST_CHANGES` with verified findings. Give each finding a severity, a file:line, the triggering input, and the owning agent. Use your role's report contract.
