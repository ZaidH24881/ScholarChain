# Phase 5 rulings 05 (human, after work orders 09 and 10; recorded by orchestrator)

1. **Refusal ruling.** The work order 10 refusal (`rg -F -n "r.int(" .../modules`, "Executing 'modules' is denied") is accepted as a known false positive.
2. **Work order 10 re-issued.** Work order 10 is re-issued, as work order 11, to a fresh `domain-engineer`.
   - It receives the integer-setting inventory found in work order 10.
   - It reads `ConfigLoader.scala` with the Read tool and runs no searches.
   - It runs only narrow sbt tasks. The orchestrator then runs the full check.
3. **DBLP slice: option A.**
   - **Script (work order 12).** `dataset-engineer` writes a human-run script under `datasets/scripts/` that turns the bounded `.part` file into well-formed XML. The script must:
     - decompress the file;
     - cut at the last complete record;
     - close the root element;
     - keep the DOCTYPE, so DBLP's named entities resolve against the downloaded DTD;
     - write its output outside the repository;
     - print record counts by type.

     The agent only runs `bash -n` on it. The human runs the script.
   - **Pipeline option (later work order).** `hadoop-engineer` then adds a `--dblp-input` option to the local pipeline, with a test. This waits for the work order 11 full check and the human's script run, so only one sbt runs at a time.
4. **Carry-overs.** Both minor findings from the review of work orders 06 to 08 are carry-overs:
   - `build.sbt:503-507`, the `verifyJdkGuard` log line (`build-engineer`);
   - `AdversarialLocalConfSuite.scala:22-29`, the precedence of `extra` overrides (`test-engineer`).
5. **Standing rules.** One sbt at a time. Do not commit.
