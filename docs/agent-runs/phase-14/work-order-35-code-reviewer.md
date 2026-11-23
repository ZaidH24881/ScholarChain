# Work order 35: code-reviewer, quick review of the ruling F4 Dockerfile diff only

Scope: docker/services/Dockerfile. A new block before `USER 10001:10001`:
```
RUN mkdir -p /tmp/scholarchain/audit \
 && chmod 1777 /tmp \
 && chown -R 10001:10001 /tmp/scholarchain
VOLUME ["/tmp"]
```
It comes with a comment. Context: docs/agent-runs/phase-14/human-rulings.md, "Ruling F4"; infra/terraform/modules/runtime/main.tf, about lines 180-190 and 345-352 (readonlyRootFilesystem, the `tmp` volume and its mount point); and the services audit-root default (`services.runtime.image-standin.audit-root` = /tmp/scholarchain/audit in modules/core/src/main/resources/scholarchain-reference.conf).

Orchestrator evidence: the AWS doc https://docs.aws.amazon.com/AmazonECS/latest/developerguide/bind-mounts.html, "Considerations when using bind mounts", read through aws-docs on 2026-11-23, says verbatim:
- "If the absolute path that's specified in the VOLUME directive is the same as the containerPath that's specified in the task definition, the data in the VOLUME directive path is copied to the data volume."
- "By default, the volume permissions are set to 0755 and the owner as root. You can customize these permissions in the Dockerfile." Its example chowns the directory, then declares VOLUME.

Owner: `sbt verifyLedger` passes. It reads only the FROM line, which is unchanged.

Questions:
1. Does the block give UID 10001 a writable /tmp/scholarchain/audit on Fargate, given the doc text? Does the task definition's containerPath equal exactly "/tmp"?
2. Is the order right? The RUN must come before VOLUME, because build-time changes after a VOLUME declaration are discarded. Does any later instruction write to /tmp?
3. Does it weaken anything? Check readonlyRootFilesystem, world-writable /tmp with the sticky bit, and anything else in the image or build context. Does it change the data or prompts layers, the labels, the user or the entrypoint?
4. Is the proposed local check (`--read-only --user 10001:10001 --mount type=volume,dst=/tmp`, no tmpfs) a faithful proxy for the Fargate semantics?

Return APPROVE or REQUEST_CHANGES with findings (file:line, severity, owner). Be quick. Grep only named file types; never read terraform.tfstate*.
