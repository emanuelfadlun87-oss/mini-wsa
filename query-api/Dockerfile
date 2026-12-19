# syntax=docker/dockerfile:1
#
# The query API (Spring Boot): stats and samples, read from ClickHouse. Build from the repository root, which docker compose does:
#   docker build -f query-api/Dockerfile -t mini-wsa-query-api .

# ---- Build stage: compile with the Maven wrapper on a full JDK ----
FROM eclipse-temurin:21-jdk AS build
# The folder the next commands work in (created if missing)
WORKDIR /src
# The Maven wrapper and the root pom
COPY .mvn .mvn
COPY mvnw pom.xml ./
# Maven reads every module listed in the root pom, so each module's pom must exist, even unbuilt ones.
COPY ingest-api/pom.xml ingest-api/pom.xml
COPY stream-processor/pom.xml stream-processor/pom.xml
COPY data-generator/pom.xml data-generator/pom.xml
# The sources of this app and of the two modules it uses
COPY domain domain
COPY api-common api-common
COPY query-api query-api
# The cache mount keeps downloaded dependencies between builds (it's not part of the image).
# Tests run with ./mvnw verify on the host: they need Docker themselves (Testcontainers).
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -B -q -pl query-api -am package -DskipTests

# ---- Runtime stage: only a JRE and the jar ----
# A new, smaller image: the JDK, the sources and Maven of the first stage aren't in it.
FROM eclipse-temurin:21-jre
# A user without root rights or a home folder, to run the app
RUN useradd --system --uid 1001 --no-create-home app
WORKDIR /app
# Only the finished jar comes over from the first stage.
COPY --from=build /src/query-api/target/query-api-*.jar app.jar
# From here on nothing runs as root.
USER app
# Only documentation; docker compose is what publishes the port.
EXPOSE 8081
# The JVM sizes its heap from the container's memory limit; 75% leaves room for the rest of the JVM.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
