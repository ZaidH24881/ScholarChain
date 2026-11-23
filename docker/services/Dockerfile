# ScholarChain services image (local build only; see `sbt dockerLocal`).
#
# Requires BuildKit (the default builder of current Docker releases): the
# COPY --chmod and named build context features below are BuildKit-only.

# Baked data stage (Phase 14, E1 ruling option C; prep-interfaces.md sections 2
# and 6). Empty by default, so a build without data (including `sbt
# dockerLocal`) produces an empty /opt/scholarchain/data/. scripts/package.sh
# replaces this stage with the staged, indexed run by passing
#   docker build --build-context scholarchain-data=target/package-data/<run-id> ...
# A named build context overrides a stage of the same name. The stage name is
# an interface: do not rename it.
FROM scratch AS scholarchain-data

# Runtime stage. It must stay the last stage (the default build target) and
# stay unnamed: `sbt verifyLedger` reads the first plain `FROM <image>` line.
#
# Base image: pinned Java runtime by tag and manifest-list digest. Mirror of
# Versions.javaRuntimeImage in project/Versions.scala; `sbt verifyLedger` fails
# on drift.
FROM eclipse-temurin:17.0.20_8-jre-noble@sha256:39d618b8fda3408cfe792db2b666c0e3db8ea4ae263ab4d0c3805933e5355f45

# Platform: `sbt dockerLocal` builds with `--platform linux/arm64`.

# Non-root runtime identity with a fixed numeric UID/GID. The application
# directory stays root-owned (0755) so the runtime user cannot replace app.jar.
RUN groupadd --system --gid 10001 scholarchain \
 && useradd --system --uid 10001 --gid scholarchain --no-create-home \
      --home-dir /opt/scholarchain --shell /usr/sbin/nologin scholarchain \
 && mkdir -p /opt/scholarchain \
 && chmod 0755 /opt/scholarchain

WORKDIR /opt/scholarchain

# Baked data (read-only at runtime): data-index.json, run/, store/, er/ when
# packaged with data; an empty directory otherwise. Mode 0555 on every file
# and directory: readable and traversable, never writable. Placed before the
# prompts and the jar so that a code-only change reuses the data layer.
COPY --from=scholarchain-data --chown=10001:10001 --chmod=0555 / /opt/scholarchain/data/

# Prompts and JSON schemas: a copy of the repository prompts/ directory, staged
# into the build context as prompts/ by dockerLocal and scripts/package.sh.
# Read-only (0555), owned by the runtime user.
COPY --chown=10001:10001 --chmod=0555 prompts/ /opt/scholarchain/prompts/

# The staged assembly jar (built by sbt services/assembly, staged by dockerLocal).
# Root-owned and read-only; the runtime user can read it but not modify it.
COPY --chown=root:root --chmod=0444 app.jar /opt/scholarchain/app.jar

# Writable scratch under a read-only root filesystem (Phase 14, ruling F4).
# /tmp is 1777 and holds the audit root /tmp/scholarchain/audit (default of
# services.runtime.image-standin.audit-root), owned by the runtime user. The
# VOLUME path equals the ECS task volume's containerPath, so ECS (and Docker,
# for a new anonymous volume) copies this content and ownership into the
# volume instead of creating it root-owned 0755. The RUN must precede VOLUME:
# build-time changes to a declared volume path are discarded.
RUN mkdir -p /tmp/scholarchain/audit \
 && chmod 1777 /tmp \
 && chown -R 10001:10001 /tmp/scholarchain
VOLUME ["/tmp"]

USER 10001:10001

# Percentage-based heap sizing so the JVM follows the container memory limit
# set by the task definition, never a fixed -Xmx.
ENV JAVA_TOOL_OPTIONS="-XX:InitialRAMPercentage=50.0 -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError"

# One image for every service. The service role (query, jobs, evidence, graph,
# explain, all) is chosen at runtime by SCHOLARCHAIN_SERVICE_ROLE (configuration
# key services.role), set by the task definition. No HEALTHCHECK here: the base
# image is not guaranteed to ship curl; health is probed by the orchestrator
# (ECS / load balancer) against /healthz and /readyz.
EXPOSE 8080

# Main-Class in the jar manifest: scholarchain.services.Main (build.sbt).
ENTRYPOINT ["java", "-jar", "/opt/scholarchain/app.jar"]
