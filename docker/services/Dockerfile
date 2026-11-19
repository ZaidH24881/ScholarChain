# ScholarChain services image (local build only; see `sbt dockerLocal`).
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

# The staged assembly jar (built by sbt services/assembly, staged by dockerLocal).
# Root-owned and read-only; the runtime user can read it but not modify it.
COPY --chown=root:root --chmod=0444 app.jar /opt/scholarchain/app.jar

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
