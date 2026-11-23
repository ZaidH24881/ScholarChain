# Work orders 34 and 35 (build-engineer Dockerfile fix; code-reviewer APPROVE), recorded by the orchestrator

## Change (work order 34)
docker/services/Dockerfile:57-60, before `USER 10001:10001`:
```
RUN mkdir -p /tmp/scholarchain/audit && chmod 1777 /tmp && chown -R 10001:10001 /tmp/scholarchain
VOLUME ["/tmp"]
```
It comes with a comment. Nothing else changed. `sbt -batch verifyLedger` passed: 54 pins, mirrors consistent, scala-library 2.13.16.

The agent had no aws-docs tool, so the orchestrator confirmed the behaviour. https://docs.aws.amazon.com/AmazonECS/latest/developerguide/bind-mounts.html, "Considerations when using bind mounts", read on 2026-11-23:
- "If the absolute path that's specified in the VOLUME directive is the same as the containerPath that's specified in the task definition, the data in the VOLUME directive path is copied to the data volume."
- "By default, the volume permissions are set to 0755 and the owner as root. You can customize these permissions in the Dockerfile." The doc's example chowns the directory, then declares VOLUME.

## Review (work order 35)
APPROVE.
- containerPath is exactly "/tmp" in both task definitions (main.tf:188, 208).
- The order is right: RUN before VOLUME, and nothing later writes to /tmp.
- Nothing is weakened: readonlyRootFilesystem stays true, and 1777 is the standard /tmp mode.
- The local volume check is a faithful proxy, provided it uses a fresh anonymous volume.

Minor (not required): local runs without `--rm` leave anonymous volumes behind.

## Orchestrator check
`check.sh --skip-sbt`: all gates OK. The full `sbt check` was not rerun. No Scala, sbt or build-definition file changed since check-03; the Dockerfile is not in the stop hook's source set, and verifyLedger, its only sbt reader, passed. The image build is in the human's package step.

## New local check
local-container-check-f4.md: `--read-only --user 10001:10001 --mount type=volume,dst=/tmp`, with real embedding values and no tmpfs. It runs after the package at the new commit and before plan 08.
