# Build verification 01 (orchestrator, 2026-11-21 23:46-23:48)

Work order 10 verification commands, run once after the Scala work orders, with no other sbt running.

1. `sbt -batch scalafmtSbtCheck verifyLedger`: success. "verifyLedger: 54 dependency declarations pinned; ledger mirrors consistent"; "resolved scala-library 2.13.16 (ceiling 2.13.16)". (Also proves the edited build.sbt loads.)
2. `docker info` server 29.4.0. `sbt -batch dockerLocal`: success, "dockerLocal: built local image scholarchain-services:local (not pushed)", 15 s. The empty `scratch` data stage copy works.
3. `docker run --rm --platform linux/arm64 --entrypoint ls scholarchain-services:local -la /opt/scholarchain /opt/scholarchain/data /opt/scholarchain/prompts`:
   - `app.jar` root:root `-r--r--r--`, 39,596,602 bytes;
   - `data/` empty, owner scholarchain, `dr-xr-xr-x`;
   - `prompts/` owner scholarchain, `dr-xr-xr-x`, subdirectories benchmark, chunking, embedding, runtime, schemas, smoke, templates.
4. Named-context override: probe directory in the session scratchpad holding one file `data-index.json` (15 bytes, `{"probe":true}` plus LF). `docker build --platform linux/arm64 -f docker/services/Dockerfile --build-context scholarchain-data=<probe> --tag scholarchain-probe:data target/docker/services`: success; the image lists `/opt/scholarchain/data/data-index.json` (15 bytes, owner scholarchain, `-r-xr-xr-x`). A named build context overrides the stage of the same name: CONFIRMED.

Both Docker facts that build-engineer could not check (WO 10) are confirmed. The local images `scholarchain-services:local` and `scholarchain-probe:data` remain in the local Docker store (not pushed).
Note for review: data and prompts are owned by the runtime user (UID 10001) with mode 0555 (files carry an execute bit); app.jar is root-owned 0444. The ECS root filesystem is read-only.
