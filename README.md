# Mini WSA

A mini security analytics pipeline: it ingests security events (DLRs), classifies and scores them,
stores them, and exposes analytics through a REST API.

> Work in progress. This README grows with each milestone.

## Tech stack

- Java 21, Spring Boot 3.5 (REST API)
- Apache Kafka (ingestion buffer)
- Apache Spark Structured Streaming (enrichment and scoring), coming in v0.2
- ClickHouse (analytics storage), coming in v0.2

## Project layout

| Module   | What it holds |
|----------|---------------|
| `domain` | Plain Java domain model and logic, with no framework dependencies, so the API and the Spark job can share it |
| `api`    | Spring Boot REST API |

## Prerequisites

- Java 21 or newer (the code targets Java 21)
- Docker (with Docker Compose)

You don't need Maven installed: the project includes the Maven wrapper (see below).

## Maven wrapper

The build uses the [Maven wrapper](https://maven.apache.org/wrapper/), so everyone builds with the same Maven version.

- `mvnw` (macOS/Linux) and `mvnw.cmd` (Windows) are used in place of `mvn`, and take the same arguments.
- `.mvn/wrapper/maven-wrapper.properties` pins the Maven version (currently 3.10.3).
- On the first run, the wrapper downloads that version into `~/.m2/wrapper/` and reuses it afterwards.

To move to another Maven version, change `distributionUrl` in that file, or run
`./mvnw wrapper:wrapper -Dmaven=<version>`.

## Build and run

```bash
# start the dependencies
docker compose up -d

# build and run the tests
./mvnw verify

# run the API
./mvnw -pl api spring-boot:run
```

Health check: `curl http://localhost:8080/actuator/health`
