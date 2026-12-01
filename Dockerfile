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
    && useradd --uid 10001 --gid app --shell /usr/sbin/nologin --create-home app

WORKDIR /app

COPY --from=build /workspace/target/business-ledger-server-*.jar /app/app.jar

USER app

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]