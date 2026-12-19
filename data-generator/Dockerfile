# syntax=docker/dockerfile:1
#
# The data generator (a command-line client, not a server). docker compose builds and runs it on demand:
#   docker compose run --rm data-generator --count 10000

# ---- Build stage: compile with the Maven wrapper on a full JDK ----
FROM eclipse-temurin:21-jdk AS build
# The folder the next commands work in (created if missing)
WORKDIR /src
# The Maven wrapper and the root pom
COPY .mvn .mvn
COPY mvnw pom.xml ./
# Maven reads every module listed in the root pom, so each module's pom must exist, even unbuilt ones.
COPY api-common/pom.xml api-common/pom.xml
COPY ingest-api/pom.xml ingest-api/pom.xml
COPY query-api/pom.xml query-api/pom.xml
COPY stream-processor/pom.xml stream-processor/pom.xml
# The sources of the generator and of the domain module it uses
COPY domain domain
COPY data-generator data-generator
# The cache mount keeps downloaded dependencies between builds (it's not part of the image).
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -B -q -pl data-generator -am package -DskipTests

# ---- Runtime stage: only a JRE and the jar ----
# A new, smaller image: the JDK, the sources and Maven of the first stage aren't in it.
FROM eclipse-temurin:21-jre
# A user without root rights or a home folder, to run the app
RUN useradd --system --uid 1001 --no-create-home app
WORKDIR /app
# Only the finished jar comes over from the first stage.
COPY --from=build /src/data-generator/target/data-generator.jar app.jar
# From here on nothing runs as root.
USER app
# Options come after the image name: docker run mini-wsa-data-generator --count 500 --url http://host:8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
