# syntax=docker/dockerfile:1

# Build stage — pinned JDK matches CI and local Maven (Java 17 LTS)
FROM eclipse-temurin:17.0.21.1_2-jdk-jammy AS build
WORKDIR /workspace

COPY mvnw .
COPY .mvn .mvn
COPY pom.xml .
RUN chmod +x mvnw

COPY src src

RUN ./mvnw -B -ntp -Dmaven.test.skip=true clean package

# Runtime stage
FROM eclipse-temurin:17.0.21.1_2-jre-jammy AS runtime

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 app \
    && useradd --uid 10001 --gid app --shell /usr/sbin/nologin --create-home app \
    && mkdir -p /var/lib/business-ledger/report-exports \
    && chown -R 10001:10001 /var/lib/business-ledger

WORKDIR /app

COPY --from=build /workspace/target/business-ledger-server-*.jar /app/app.jar
COPY docker/api-entrypoint.sh /usr/local/bin/api-entrypoint.sh
RUN chmod 755 /usr/local/bin/api-entrypoint.sh

# The entrypoint starts as root, fixes export-volume ownership, then execs Java as UID 10001.
USER root

EXPOSE 8080

ENTRYPOINT ["/usr/local/bin/api-entrypoint.sh"]