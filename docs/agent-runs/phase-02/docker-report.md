The image builds, and nothing was pushed. sbt dockerLocal finished with built 
  local image scholarchain-services:local (not pushed).
     
  - Digest: sha256:d342c40b6b280e66ebbed4c9fbb44382101973280e009182ce0658ef89888e29.
    That is the image ID and also the digest of the local manifest list. The
    platform image inside it is
    sha256:00845103da7d63a183c3dc43ac8a4927c53f82e6933ac40a1ef9f9ce12162fca, and the
    image is 417 MB. It exists only on this machine, so no registry digest exists.
  - User: the image config says User=10001:10001, and running whoami inside the
    container returns scholarchain. The entrypoint is java -jar
    /opt/scholarchain/app.jar.
  - JVM memory flags: the JVM prints Picked up JAVA_TOOL_OPTIONS:
    -XX:InitialRAMPercentage=50.0 -XX:MaxRAMPercentage=75.0
    -XX:+ExitOnOutOfMemoryError, and container support is on. To check that the
    percentages work, I ran it with a 1 GiB memory limit: the maximum heap came out
    at 768 MiB, which is 75%. There's no fixed -Xmx.
  - Architecture: the image was built for linux/arm64 only, because the Docker host
    is an Apple Silicon Mac. It contains no amd64 variant.
  - Base image: yes, the pinned digest sha256:39d618b8…5f45 is a multi-architecture
    index (application/vnd.oci.image.index.v1+json). It covers linux/amd64, arm/v7,
    arm64/v8, ppc64le, riscv64 and s390x, and each platform comes with an
    attestation manifest.

  Risk: an arm64-only image won't run on ECS Fargate's default x86_64 platform.
  Either the Fargate task definition must request ARM64, or the image must also be
  built for linux/amd64. If it's built in CI on an amd64 runner, it will come out
  amd64. Choosing the target is your decision. The fix would go to infra-engineer
  for the task definition, or to build-engineer to add a platform option to
  dockerLocal.

  The build printed one warning: useradd noted that UID 10001 is above the usual
  system-user range. That's harmless.

  While inspecting, I ran docker buildx imagetools inspect on the local tag, and it
  tried to read the image from Docker Hub. The read failed with "pull access
  denied"; nothing was sent. The details are saved in
  docs/agent-runs/phase-02/docker-local-verification.md.
