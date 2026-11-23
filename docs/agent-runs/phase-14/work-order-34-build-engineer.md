# Work order 34: build-engineer, make /tmp writable for UID 10001 on Fargate (ruling F4)

Authority: docs/agent-runs/phase-14/human-rulings.md, "Ruling F4". Be quick: AWS resources are billing. Keep the diff minimal.

## Problem
The query task runs as `USER 10001:10001` (docker/services/Dockerfile) with `readonlyRootFilesystem = true` and an empty ECS task volume `tmp` mounted at `/tmp` (infra/terraform/modules/runtime/main.tf:184, 188, 349-351). The runtime must create `/tmp/scholarchain/audit`, which is the default `services.runtime.image-standin.audit-root`.

AWS bind-mount docs (https://docs.aws.amazon.com/AmazonECS/latest/developerguide/bind-mounts.html, "Considerations when using bind mounts"): the image's directory contents and ownership are copied into the volume only when a Dockerfile `VOLUME` path equals the `containerPath`; otherwise the volume is 0755, owned by root. The Dockerfile has no `VOLUME` and creates nothing under /tmp.

## Tasks
1. In docker/services/Dockerfile, before `USER`:
   - create `/tmp/scholarchain/audit`, owned by 10001:10001;
   - make `/tmp` mode 1777;
   - declare `VOLUME ["/tmp"]`, so ECS copies that content and ownership into the task volume.

   Confirm the volume semantics with the aws-docs MCP and cite them. Keep the data and prompts layers, the labels, the `JAVA_TOOL_OPTIONS` value, the user and the entrypoint unchanged. Make sure the named data build context and `dockerLocal` still work. Change nothing else.
2. Check any build or ledger guard that inspects the Dockerfile (`verifyLedger` mirrors the Dockerfile) and confirm it still passes. Use a narrow sbt task only (for example `sbt verifyLedger`), one sbt at a time. Do not build the image: `scripts/package.sh` and the docker build are the human's steps.
3. Write the exact local check the human must rerun, to replace the tmpfs one in docs/agent-runs/phase-14/local-container-check.md. It must reproduce the Fargate semantics: `--read-only`, `--user 10001:10001` (or the image user), and an anonymous Docker volume at `/tmp` (`-v /tmp` or `--mount type=volume,dst=/tmp`; Docker also copies the image's content and ownership into a new volume), with no `--tmpfs`. Use the real dev embedding values (provider voyage, model voyage-4-lite, version ems1-8904872500bf63ee) in place of the earlier dummies. Pass criteria: readyz 200; the audit directory exists, owned by 10001 (`docker exec ... ls -ld /tmp/scholarchain/audit`). Give it as text in your report. Do not edit docs/agent-runs.
4. Do not run package.sh, docker build or any AWS command, and do not commit. A refusal ends that line of work.
5. Report: STATUS, the diff, the docs cited, the commands with output, and the local check text.
