# Mini WSA

A mini security analytics pipeline: it ingests security events (DLRs), classifies and scores them,
stores them, and exposes analytics through a REST API.

> Work in progress. This README grows with each milestone.

## Tech stack

- Java 21, Spring Boot 3.5 (REST API)
- Apache Kafka (ingestion buffer: the API publishes accepted events to the `raw-events` topic)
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
- `.mvn/wrapper/maven-wrapper.properties` pins the Maven version (currently 3.9.16). It stays on the 3.9 line
  because the Maven import in IntelliJ IDEA 2026.2 fails with Maven 3.10.
- On the first run, the wrapper downloads that version into `~/.m2/wrapper/` and reuses it afterwards.

To move to another Maven version, change `distributionUrl` in that file, or run
`./mvnw wrapper:wrapper -Dmaven=<version>`.

## Build and run

```bash
# start Kafka (wait until `docker compose ps` shows it as healthy)
docker compose up -d

# build and run the tests (Docker must be running: the integration test starts its own Kafka)
./mvnw verify

# run the API
java -jar api/target/api-0.1.0-SNAPSHOT.jar
```

Or run `MiniWsaApplication` from your IDE. Start Kafka first: the API creates the `raw-events` topic
(6 partitions) when it starts.

Health check: `curl http://localhost:8080/actuator/health`

To see what the API published:

```bash
docker exec mini-wsa-kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic raw-events --from-beginning --property print.key=true
```

## Tests

`./mvnw verify` runs all of them.

| Test | What it covers |
|------|----------------|
| `SecurityEventTest` | Domain records refuse missing required fields |
| `EnumValueTest`, `IsoTimestampTest`, `IpAddressTest` | The custom validation annotations and their edge cases |
| `EventValidatorTest` | Per-event errors with index, UTC timestamps, the 5-minute clock-skew rule |
| `IngestControllerTest`, `IngestControllerPartialTest` | HTTP behaviour (201/400/413/415/503) with a mocked publisher |
| `KafkaEventPublisherTest` | Message key, topic and JSON format; Kafka failures and timeouts |
| `IngestKafkaIntegrationTest` | **End to end:** the whole app on a real port, publishing to a real Kafka started by [Testcontainers](https://testcontainers.com/). Checks key = clientIp, payload and `receivedAt`, 6 partitions, per-IP order, and that rejected requests publish nothing |

The integration test uses the same Kafka image as `docker-compose.yml`. Testcontainers is pinned to 1.21.4
in the root `pom.xml`, because the 1.21.3 that Spring Boot manages can't talk to Docker Engine 29.

## API

### `POST /v1/events/ingest`

Accepts one event (a JSON object) or a batch (a JSON array, at most 1,000 events).

```bash
curl -i http://localhost:8080/v1/events/ingest \
  -H 'Content-Type: application/json' \
  -d '{
    "eventId": "evt-00132",
    "timestamp": "2026-05-20T14:32:10Z",
    "configId": 14227,
    "clientIp": "203.0.113.42",
    "hostname": "www.example.com",
    "path": "/api/v1/login",
    "method": "POST",
    "rule": { "id": "950001", "severity": "CRITICAL", "category": "INJECTION" },
    "action": "DENY"
  }'
```

**201 Created:** each accepted event with its server-side `receivedAt`. A 201 means every event
is stored in Kafka: the API waits for Kafka's acknowledgement before answering.

```json
{ "accepted": 1, "events": [ { "eventId": "evt-00132", "receivedAt": "2026-05-20T14:32:11.204Z" } ] }
```

**400 Bad Request:** every problem, per event and per field.

```json
{ "errors": [
  { "index": 0, "eventId": "evt-00132", "field": "clientIp", "message": "must be a valid IPv4 or IPv6 address" },
  { "index": 0, "eventId": "evt-00132", "field": "rule.severity", "message": "must be one of CRITICAL, HIGH, MEDIUM, LOW" }
] }
```

Errors are sorted by event, then by field.

| Status | When |
|--------|------|
| 201 | All events are valid (or, with the `PARTIAL` policy, at least one is) |
| 400 | A validation error, an empty array, or a body that isn't valid JSON |
| 413 | More than 1,000 events in one request |
| 415 | `Content-Type` isn't `application/json` |
| 503 | Kafka didn't store the events in time; retry after the `Retry-After` header (5 s) |

**Validation rules**

- Required: `eventId`, `timestamp`, `configId`, `clientIp`, `hostname`, `path`, `method`,
  `rule.id`, `rule.severity`, `rule.category`, `action`. The other fields are optional.
- `timestamp`: ISO-8601 with `Z` or an offset (stored in UTC), at most 5 minutes in the future.
- `rule.severity`, `rule.category`, `action`: exact enum values, case-sensitive (`deny` is rejected).
- `clientIp`: an IPv4 or IPv6 address.
- `statusCode`, `requestSize`, `responseSize`: zero or more.

**Batch policy** (`mini-wsa.ingest.batch-policy` in `application.yml`)

- `ALL_OR_NOTHING` (default): one invalid event rejects the whole batch, and nothing is accepted.
- `PARTIAL`: valid events are accepted (201), and the invalid ones are listed under `errors` in the same response.

**Publishing to Kafka**

- Each event becomes one message on `raw-events`, with **key = `clientIp`** and the event as JSON
  (times as ISO-8601 UTC strings). Equal keys go to the same partition, so each IP's events stay in order.
- The producer is **idempotent** with `acks=all`: a retried send is still written only once, and a send
  counts only when every in-sync replica has it.
- A batch isn't atomic. If Kafka fails midway, some events may already be stored and the client gets 503;
  retrying the batch is safe because duplicates are removed downstream by `eventId`.
