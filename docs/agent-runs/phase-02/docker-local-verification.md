# Phase 02 — dockerLocal verification (orchestrator, 2026-11-11 23:02)

Docker 29.4.0, daemon arch aarch64. Command: `sbt -batch dockerLocal` → `[info] dockerLocal: built local image scholarchain-services:local (not pushed)`, `[success]`.

- Image ID / local manifest-list digest: `sha256:d342c40b6b280e66ebbed4c9fbb44382101973280e009182ce0658ef89888e29` (platform manifest `sha256:00845103…2fca`, config `sha256:9d593427…dd27`, attestation `sha256:1c92fc91…881d`). Size 417 MB. Local only; no RepoDigest from a registry.
- Platform: linux/arm64 (single platform, the host's).
- User: `Config.User=10001:10001`; `whoami` in container → `scholarchain`.
- Entrypoint: `java -jar /opt/scholarchain/app.jar`.
- JVM: `Picked up JAVA_TOOL_OPTIONS: -XX:InitialRAMPercentage=50.0 -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError`; UseContainerSupport=true; MaxHeapSize 3082813440 with no limit (Docker VM memory), 805306368 (768 MiB = 75%) under `-m 1g`.
- Base `eclipse-temurin:17.0.20_8-jre-noble@sha256:39d618b8…5f45`: OCI image index (`application/vnd.oci.image.index.v1+json`), platforms linux/amd64, linux/arm/v7, linux/arm64/v8, linux/ppc64le, linux/riscv64, linux/s390x, each with an attestation manifest.
- Incidental: `docker buildx imagetools inspect scholarchain-services:local` attempted a registry read of docker.io/library/scholarchain-services and failed (pull access denied). Read only; nothing pushed.
