# Work order 10: build-engineer (image carries prompts and the baked data stage)

Phase 14, Stage A prep, wave 1. Orchestrator, 2026-11-21.
Read first: `common-rules.md`, `prep-interfaces.md` (sections 2 and 6 bind you), `human-rulings.md` (E1 ruling 1a, 1d).

## Task
1. `docker/services/Dockerfile`:
   - declare `FROM scratch AS scholarchain-data` as an empty default stage, and `COPY --from=scholarchain-data / /opt/scholarchain/data/` in the runtime stage, so that `docker build --build-context scholarchain-data=<dir>` bakes the data, and a build without it (including `sbt dockerLocal`) still succeeds with an empty data root;
   - copy the repository `prompts/` directory to `/opt/scholarchain/prompts/` (read-only, owned by the runtime user);
   - keep the ENTRYPOINT, the non-root user, the read-only root filesystem assumptions, the JVM flags, and `--platform linux/arm64`.
   Confirm with the Docker documentation that a named build context overrides a stage of the same name, and that copying `/` from an empty `scratch` stage succeeds; if it fails, choose the smallest working form and say so.
2. If `dockerLocal` in `build.sbt` needs a change for the prompts copy (build context), make it.
3. The `markTestRun` marker text carry-forward (limitation 17: the marker says "sbt check" when `markTestRun` runs alone): fix it if small.

## Limits
Only your owned paths (`docker/**`, `build.sbt`, `project/**`). Do not edit `scripts/package.sh` (infra-engineer uses your stage name). Do not run `docker build` or `sbt dockerLocal` while any sbt runs; report the exact verification command instead and the orchestrator runs it once, after the Scala work orders. `sbt -batch reload` or a narrow compile only if you changed `build.sbt`. Report `STATUS: BLOCKED-ON`, `BLOCKED-ON OWNER: orchestrator` for the full check if you changed build files.
