# ── Build stage ──────────────────────────────────────────────────────────────
# Multi-module Gradle build (build-logic composite + feature modules). Only :app is bootable and
# bundles the module jars as nested jars in its bootJar.
# Pinned to $BUILDPLATFORM: the jar is architecture-independent, so a multi-arch build (amd64 + arm64)
# runs Gradle natively once instead of under QEMU emulation. Only the runtime stage follows the target.
FROM --platform=$BUILDPLATFORM eclipse-temurin:21-jdk-alpine AS builder

WORKDIR /build

# Wrapper + root build scripts + the composite build-logic first (best layer caching).
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle/ gradle/
COPY build-logic/ build-logic/
RUN chmod +x gradlew

# Feature modules + the bootable app module.
COPY common/ common/
COPY user/ user/
COPY auth/ auth/
COPY room/ room/
COPY chat/ chat/
COPY websocket/ websocket/
COPY ai/ ai/
COPY app/ app/

# Only :app produces the runnable bootJar. Skip tests in the image build (CI already gates them).
RUN ./gradlew :app:bootJar --no-daemon -x test

# ── Runtime stage ────────────────────────────────────────────────────────────
FROM eclipse-temurin:21-jre-alpine

WORKDIR /app

COPY --from=builder /build/app/build/libs/*.jar app.jar

# Heap sized as a percentage of the CONTAINER memory limit so it adapts to the host:
# Render free = 512MB (→ ~330MB heap), and larger VMs get proportionally more. Override JAVA_OPTS
# via env (e.g. Render dashboard / render.yaml) to tune per environment.
ENV JAVA_OPTS="-XX:+UseG1GC \
  -XX:MaxRAMPercentage=65.0 \
  -XX:MaxMetaspaceSize=160m \
  -Djava.security.egd=file:/dev/./urandom \
  -Dspring.jmx.enabled=false"

# Render injects PORT; the app reads ${PORT:8080}. EXPOSE is documentation only.
EXPOSE 8080

# Run as an unprivileged user. Numeric (nobody:nogroup) so the runtime stage needs no RUN step, which would run
# under QEMU in the multi-arch build. The app only reads app.jar (root-owned, world-readable), writes temp files
# to /tmp, and listens on an unprivileged port. The prod compose mounts one file, SSA's public key (read-only, 644).
USER 65534:65534

# java must be PID 1 so `docker stop` (SIGTERM) reaches the JVM. Alpine's busybox sh already execs a lone `-c`
# command (measured: PID 1 was java and stop exited 143 even without `exec`); `exec` makes that explicit instead of
# relying on the shell. The shell is still needed to expand $JAVA_OPTS.
CMD ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
