# ─────────────────────────────────────────────────────────────────────────────
#  FluxGuard — Multi-stage Dockerfile
#  Stage 1: Maven build
#  Stage 2: Minimal JRE runtime image
# ─────────────────────────────────────────────────────────────────────────────

# ── Stage 1: Build ────────────────────────────────────────────────────────────
FROM eclipse-temurin:17-jdk-jammy AS builder

WORKDIR /build

# Cache dependencies separately from source code
COPY pom.xml .
RUN apt-get update -qq && apt-get install -y --no-install-recommends maven \
    && mvn dependency:go-offline -q

# Build the application
COPY src ./src
RUN mvn package -DskipTests -q

# ── Stage 2: Runtime ──────────────────────────────────────────────────────────
FROM eclipse-temurin:17-jre-jammy AS runtime

LABEL maintainer="FluxGuard"
LABEL description="Distributed Rate Limiter — Spring Boot + Redis"
LABEL version="1.0.0"

WORKDIR /app

# Non-root user for security
RUN groupadd --system fluxguard && \
    useradd --system --gid fluxguard --no-create-home fluxguard

# Copy built jar
COPY --from=builder /build/target/fluxguard-*.jar app.jar

# JVM tuning for containerised environments
ENV JAVA_OPTS="\
  -XX:+UseContainerSupport \
  -XX:MaxRAMPercentage=75.0 \
  -XX:+UseG1GC \
  -XX:+UseStringDeduplication \
  -Djava.security.egd=file:/dev/./urandom \
  -Dspring.profiles.active=docker"

USER fluxguard

EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=3 \
  CMD wget -qO- http://localhost:8080/actuator/health || exit 1

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
