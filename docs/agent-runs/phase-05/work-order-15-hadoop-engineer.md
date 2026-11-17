# Phase 5, work order 15: `--dblp-input` option for the local bounded pipeline

- Owner: `hadoop-engineer`
- Issued by: orchestrator, 2026-11-16
- Territory: `modules/hadoop/**`, test sources only. `LocalBoundedPipeline` and `LocalRepo` live in `modules/hadoop/src/test`.

## Standing instructions

**Reading and searching**
- Use the Read tool, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple patterns).
- No pipes and no redirects.
- No search patterns that contain `>`, `==>`, or `(`.

**sbt**
- Run only narrow tasks, bare, in the foreground, with timeout 600000. Never pipe, redirect, or background sbt.
- Allowed tasks: `sbt -batch hadoop/test`, `sbt -batch "hadoop/testOnly ..."`, `sbt -batch scalafmtCheckAll`.
- `sbt fmt` was refused by the classifier earlier in this phase. Fix formatting by hand with Edit. If formatting still cannot pass, stop and report.
- **Do not run the full `sbt check`, and do not run the pipeline on the slice.** The orchestrator does both.
- If the harness moves an sbt run to the background, do not poll it. Stop and report `STATUS: BLOCKED-ON` with the task ID.

**Refusals and errors**
- On any refusal, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal. Do not retry.
- A transient "classifier gave no verdict" error is not a refusal. You may retry the same call once, unchanged.

**Other rules**
- Do not commit. Do not read credentials.

## Background

The human prepared a well-formed DBLP slice outside the repository. Evidence:
- `docs/agent-runs/phase-05/human-prepare-dblp-slice.txt`
- `docs/agent-runs/phase-05/human-xmllint-slice.txt`
- the `.provenance` file saved under `docs/agent-runs/phase-05/`

Slice facts:
- Path: `~/scholarchain-data/dblp/snapshot_date=2026-11-01/dblp-2026-11-01.head-8388608.slice.xml`
- Size: 44,564,216 bytes. sha256: `dd7bdeba4d8e3a090aeeb2eb536e4de3411d14298e2fa7f2ad66157299ba3ec4`
- Encoding: ISO-8859-1, with DOCTYPE `dblp-2023-06-28.dtd`. The DTD sits next to the slice. `xmllint --valid` reported no errors.
- Records kept: 3 article, 4718 book, 30631 data, 44798 incollection, 5415 inproceedings, 6 mastersthesis, 3 phdthesis, 62 proceedings. Total 85,636.
- The partial record `conf/dac/YangPT01` was dropped at the cut.

Do not Read the whole slice; it is 44 MB. You may Read a bounded range, for example the first 60 lines, to check the header.

## Required change

1. **Add the option.** Add `--dblp-input <path>` to `LocalBoundedPipeline`. Make it optional; usage becomes `--run-id <label> [--dblp-input <path>]`.
   - When given, the DBLP inputs are that single file instead of the `datasets/samples/dblp/*.xml` files. The OpenAlex, Crossref, and ORCID sample inputs stay as they are.
   - Without the flag, behavior is byte-for-byte unchanged.
   - Validate the path. It must exist, be a regular file, and lie outside the repository. Refuse a path inside the repository: those inputs come from samples.
2. **Record provenance.**
   - Record the external path and its sha256 in the run's recorded inputs and manifest, so the run ID changes when the input changes.
   - Compute the sha256 in code; do not trust a sidecar. Bound the read and stream it.
   - Follow `PipelineRun.resolve` and `RunIdentity` conventions. Record the path in a stable form. If an absolute home path would leak into records, discuss this in your report and use the choice that matches existing conventions.
3. **DTD and entity handling.**
   - Confirm that the DBLP extractor handles the slice's DOCTYPE, the ISO-8859-1 encoding, and the named entities (for example `&auml;`) the same way it handles the committed excerpt. Read the code to confirm it.
   - If entity resolution needs the DTD at a location the job can reach (for example next to the input, or as a resource), state how it is resolved.
   - Do not fetch anything over the network.
   - If the extractor cannot handle the slice without a production change, stop and report the gap. Do not change `modules/hadoop/src/main`.
4. **Write the filter inventory into the report.** List every filter that can reduce DBLP records or candidates: record-type scope, year range, venue filters, missing-key handling, blocking limits, and similar. For each one, give the file:line, the config key, and its current value. The orchestrator will use this list to explain the counts.
5. **Feature tests** in `modules/hadoop/src/test`. They must fail without the change:
   - argument parsing: no flag, the flag with a path, a missing value, and an unknown argument;
   - refusal of a path inside the repository, and of a missing file;
   - with a small fixture XML written to a temporary directory outside the repository, a run produces DBLP author mentions from that file and none from `datasets/samples/dblp`;
   - the recorded inputs include the external path and its sha256, and the run ID differs from the default run's ID.

   Keep the tests bounded and fast. Use the 50 ms poll-interval configuration from `LocalRepo.localConf`.
6. **Scope limits.** Change nothing else. Do not touch `modules/hadoop/src/main`. Do not weaken any test.

## Done criteria

- `sbt -batch hadoop/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check and slice run pending)`.
- In the report, include:
  - the exact command the orchestrator should run, for example `sbt -batch "hadoop/Test/runMain scholarchain.hadoop.LocalBoundedPipeline --run-id local-p5-dblp-slice-001 --dblp-input <path>"`;
  - the filter inventory;
  - how entities and the DTD are resolved;
  - test counts;
  - files changed.
- `COMMANDS RUN` lists every tool call.
