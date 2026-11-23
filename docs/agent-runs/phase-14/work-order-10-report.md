# Work order 10 report: build-engineer (final report, saved by the orchestrator)

STATUS: BLOCKED-ON (orchestrator: full check, dockerLocal and named-context verification pending; no sbt or docker run by instruction)
OWNER: build-engineer

FILES MODIFIED:
- `docker/services/Dockerfile`: new first stage `FROM scratch AS scholarchain-data` (empty default; interface name). The runtime stage stays last and unnamed, so `verifyLedger`'s regex `^FROM\s+(\S+)\s*$` (build.sbt:576-579) still checks the pinned Temurin line. New `COPY --from=scholarchain-data --chown=10001:10001 --chmod=0555 / /opt/scholarchain/data/` and `COPY --chown=10001:10001 --chmod=0555 prompts/ /opt/scholarchain/prompts/` (prompts from a `prompts/` directory in the build context). Layer order data, prompts, app.jar. Unchanged: ENTRYPOINT, `USER 10001:10001`, root-owned 0444 app.jar, JAVA_TOOL_OPTIONS, EXPOSE 8080, no HEALTHCHECK.
- `build.sbt`: `dockerLocalBuild` (about lines 640-650) copies `<repo>/prompts` into `target/docker/services/prompts` and fails if missing; no `--build-context`, so the data stage is empty; `--platform linux/arm64` unchanged. `markTestRun` (line 544) now writes `<instant> markTestRun: all aggregated tests passed` (limitation 17 marker item); nothing parses the text.

COMMANDS RUN: 19, all exit 0 (Read, rg -F, find, Write, Edit). No sbt, no docker.
VALIDATION: none run. Docker facts from memory, unconfirmed: a named build context overrides a stage of the same name; `COPY --from=<empty scratch> /` gives an empty directory. Fallback if step 3 below fails: drop `--chmod` from the data COPY and add `RUN mkdir -p /opt/scholarchain/data` before it.

Verification commands for the orchestrator (no other sbt running):
1. `sbt -batch reload`
2. `sbt -batch scalafmtSbtCheck verifyLedger`
3. `sbt -batch dockerLocal`
4. `docker run --rm --platform linux/arm64 --entrypoint ls scholarchain-services:local -laR /opt/scholarchain`
5. `docker build --platform linux/arm64 -f docker/services/Dockerfile --build-context scholarchain-data=/tmp/sc-data-probe --tag scholarchain-probe:data target/docker/services`, then `docker run --rm --platform linux/arm64 --entrypoint ls scholarchain-probe:data -la /opt/scholarchain/data`
6. full `sbt check`

VERSION LEDGER DELTA: none. MODULE GRAPH: unchanged. ENV INPUT SURFACE: unchanged.

RISKS: `scripts/package.sh` (`sc_build_image`, scripts/lib/common.sh:1655-1660) stages only app.jar; it must also copy `prompts/` into its context and add `--build-context scholarchain-data=...`, or package.sh cannot build. Prompts and data owned by UID 10001 (writable-filesystem chmod possible; ECS read-only root prevents it; stricter alternative root ownership). Mode 0555 sets an execute bit on files (harmless).
