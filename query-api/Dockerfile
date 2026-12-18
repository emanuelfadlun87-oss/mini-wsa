# syntax=docker/dockerfile:1
#
# The query API (Spring Boot): stats and samples, read from ClickHouse. Build from the repository root, which docker compose does:
#   docker build -f query-api/Dockerfile -t mini-wsa-query-api .

# ---- Build stage: compile with the Maven wrapper on a full JDK ----
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
# Maven reads every module listed in the root pom, so each module's pom must exist, even unbuilt ones.
COPY ingest-api/pom.xml ingest-api/pom.xml
COPY stream-processor/pom.xml stream-processor/pom.xml
COPY data-generator/pom.xml data-generator/pom.xml
COPY domain domain
COPY api-common api-common
COPY query-api query-api
# The cache mount keeps downloaded dependencies between builds (it's not part of the image).
# Tests run with ./mvnw verify on the host: they need Docker themselves (Testcontainers).
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -B -q -pl query-api -am package -DskipTests

# ---- Runtime stage: only a JRE and the jar ----
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 1001 --no-create-home app
WORKDIR /app
COPY --from=build /src/query-api/target/query-api-*.jar app.jar
USER app
EXPOSE 8081
# The JVM sizes its heap from the container's memory limit; 75% leaves room for the rest of the JVM.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
