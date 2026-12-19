# syntax=docker/dockerfile:1
#
# The stream processor (Spark in local mode). Build from the repository root, which docker compose does:
#   docker build -f stream-processor/Dockerfile -t mini-wsa-stream-processor .

# ---- Build stage: compile and shade with the Maven wrapper on a full JDK ----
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
COPY data-generator/pom.xml data-generator/pom.xml
# The sources of the job and of the domain module it uses (the scoring rules)
COPY domain domain
COPY stream-processor stream-processor
# The cache mount keeps downloaded dependencies between builds (it's not part of the image).
# Tests run with ./mvnw verify on the host: they need Docker themselves (Testcontainers).
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -B -q -pl stream-processor -am package -DskipTests

# ---- Runtime stage: only a JRE and the shaded jar (Spark included) ----
# A new, smaller image: the JDK, the sources and Maven of the first stage aren't in it.
FROM eclipse-temurin:21-jre
# A named user: Spark and Hadoop look up the current user's name and fail without one.
RUN useradd --system --uid 1001 --no-create-home app \
    # Created here so a new named volume mounted on /checkpoints is owned by the app user.
    && mkdir /checkpoints && chown app /checkpoints
WORKDIR /app
# Only the finished jar comes over from the first stage.
COPY --from=build /src/stream-processor/target/stream-processor.jar app.jar
# From here on nothing runs as root.
USER app
# Where the job saves its progress; docker compose mounts a volume there, so it survives a restart.
ENV CHECKPOINT_DIR=/checkpoints
# Spark's web UI (jobs, stages, streaming query progress)
EXPOSE 4040
# The jar's manifest adds the --add-opens flags Spark needs, so plain java -jar works.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
