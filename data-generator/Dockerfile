# syntax=docker/dockerfile:1
#
# The data generator (a command-line client, not a server). docker compose builds and runs it on demand:
#   docker compose run --rm data-generator --count 10000

# ---- Build stage: compile with the Maven wrapper on a full JDK ----
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
# Maven reads every module listed in the root pom, so each module's pom must exist, even unbuilt ones.
COPY api-common/pom.xml api-common/pom.xml
COPY ingest-api/pom.xml ingest-api/pom.xml
COPY query-api/pom.xml query-api/pom.xml
COPY stream-processor/pom.xml stream-processor/pom.xml
COPY domain domain
COPY data-generator data-generator
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -B -q -pl data-generator -am package -DskipTests

# ---- Runtime stage: only a JRE and the jar ----
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 1001 --no-create-home app
WORKDIR /app
COPY --from=build /src/data-generator/target/data-generator.jar app.jar
USER app
# Options come after the image name: docker run mini-wsa-data-generator --count 500 --url http://host:8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
