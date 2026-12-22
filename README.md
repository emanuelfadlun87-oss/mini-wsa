# Mini WSA

A mini security analytics pipeline: it ingests security events (DLRs), classifies and scores them,
stores them, and exposes analytics through REST APIs.

> **Status:** every part of the assignment runs end to end: ingestion, enrichment, storage, the stats and
> samples APIs, a data generator with attack waves, and the time-series bonus.

## Quick start

You only need Docker (with Docker Compose), and about 4 GB of memory free for it. The commands work in any macOS or Linux
terminal; on Windows, use Git Bash or WSL.

**1. Get the code and start everything.** The first build takes a few minutes, because it downloads the dependencies.
The command returns when the services are ready.

```bash
git clone https://github.com/emanuelfadlun87-oss/mini-wsa.git
cd mini-wsa
docker compose up -d --build --wait
```

**2. Send 10,000 realistic events**, attack waves included:

```bash
docker compose run --rm data-generator --count 10000
```

The last line is `Sent 10,000 events in 20 batches in ... s (0 retries)`.

**3. Read the statistics.** Processing is asynchronous: normally 1–2 seconds behind, but up to about 20 seconds the first
time, while Spark starts. `totalEvents` ends at 10000.

```bash
curl -s "http://localhost:8081/v1/stats/summary?from=2026-01-01T00:00:00Z&to=2030-01-01T00:00:00Z"
```

**4. Look at single events and at the time series** (today's events, per hour):

```bash
curl -s "http://localhost:8081/v1/events/samples?category=INJECTION&action=DENY&limit=2"
```

```bash
curl -s "http://localhost:8081/v1/stats/timeseries?from=$(date -u +%Y-%m-%d)T00:00:00Z&to=$(date -u +%Y-%m-%d)T23:59:59Z&interval=1h"
```

If you have [`jq`](https://jqlang.org), add `| jq` to any of these to format the JSON.

**5. Check the threat score by hand.** Send 7 events from one IP, for a configuration of their own (555):

```bash
for i in 1 2 3 4 5 6 7; do
  curl -s http://localhost:8080/v1/events/ingest -H 'Content-Type: application/json' -d '{
    "eventId": "demo-'$i'", "timestamp": "'$(date -u +%Y-%m-%dT%H:%M:%SZ)'", "configId": 555,
    "clientIp": "192.168.1.50", "hostname": "www.example.com", "path": "/api/v1/login", "method": "POST",
    "rule": { "id": "950001", "severity": "CRITICAL", "category": "INJECTION" }, "action": "DENY" }'
  echo
done
```

A few seconds later, list their scores, newest first:

```bash
curl -s "http://localhost:8081/v1/events/samples?configId=555" | grep -oE '"(eventId|threatScore)":[^,}]*'
```

`demo-7` has 90 and the other six have 75: CRITICAL 40 + DENY 20 + `/login` 15 = 75, and the 7th event also gets the
repeat-offender bonus of 15, because more than 5 events came before it. Run the loop again right away: the same
`eventId`s are recognised as duplicates, so there are still 7 events.

**6. See a validation error** (400, with every problem listed):

```bash
curl -i http://localhost:8080/v1/events/ingest -H 'Content-Type: application/json' -d '{ "eventId": "bad-1", "action": "deny" }'
```

**7. Run the automated tests** (this one also needs Java 21 or newer): `./mvnw verify`. See [Tests](#tests).

**8. Stop and delete everything**, stored data included: `docker compose down -v`.

If something doesn't work, see [Troubleshooting](#troubleshooting).

**More in this README:** [Architecture](#architecture) · [Build and run](#build-and-run) · [API](#api) ·
[Data generator](#data-generator) · [Threat scoring](#classification-and-threat-scoring) ·
[Storage choice](#storage-clickhouse) · [Tests](#tests) · [Assumptions](#assumptions) ·
[Known limitations](#known-limitations) · [Improvements](#what-i-would-improve-with-more-time) ·
[Challenges](#what-was-challenging-and-how-i-solved-it) · [One thing I learned](#one-thing-i-learned)

## Architecture

```mermaid
flowchart LR
    clients["Clients<br/>(edge, data generator)"] -->|"POST /v1/events/ingest"| api["Ingest API<br/>Spring Boot :8080"]
    api -->|"key = clientIp<br/>acks=all"| kafka[("Kafka<br/>raw-events<br/>6 partitions")]
    kafka --> stream["Stream processor<br/>Spark Structured Streaming"]
    stream -->|"one INSERT per<br/>micro-batch"| clickhouse[("ClickHouse<br/>security_events")]
    clickhouse -.->|"SQL"| query["Query API<br/>Spring Boot :8081<br/>stats, samples,<br/>time series"]
    dashboards["Dashboards, analysts"] -->|"GET /v1/stats/summary<br/>GET /v1/stats/timeseries<br/>GET /v1/events/samples"| query
```

1. **Ingest API** (`ingest-api`, Spring Boot, port 8080): validates each event, adds `receivedAt`, and publishes it to Kafka. It
   answers 201 only after Kafka has stored every event of the request. It keeps no state, so it can run as
   several instances behind a load balancer.
2. **Kafka** (`raw-events`): the buffer between ingestion and processing. The API keeps accepting events when
   the processing side is slow or down, and the events can be read again after a failure.
3. **Stream processor** (`stream-processor`, Spark): reads Kafka in micro-batches of one second, drops
   duplicates, classifies each event, computes its threat score with a per-IP repeat-offender window kept as
   Spark state, and writes the enriched rows to ClickHouse.
4. **ClickHouse**: stores the enriched events for fast time-range aggregations.
5. **Query API** (`query-api`, Spring Boot, port 8081): the read side. `GET /v1/stats/summary` aggregates the
   events with SQL, `GET /v1/stats/timeseries` counts them over time, and `GET /v1/events/samples` lists them. It only knows ClickHouse, not Kafka.

An event is typically in ClickHouse 1–2 seconds after the API's 201.

**Key decisions**

- **Asynchronous processing.** The API doesn't score events itself: scoring needs each IP's recent history,
  and the API has several stateless instances. Spark keeps that history per IP, partitioned by key.
- **Kafka key = `clientIp`.** Each IP's events stay in order in one partition, and the load spreads over the
  partitions. The repeat-offender rule is per IP, so Spark groups by the same key.
- **The rules are plain Java** (`domain`: `AttackClassifier`, `ThreatScorer`, `RepeatOffenderWindow`), tested
  without Spark. The Spark job only feeds them events and stores their state.
- **Writes and reads are separate apps** (`ingest-api` and `query-api`), connected only through Kafka, Spark
  and ClickHouse. Their loads differ: ingestion follows attack traffic (huge, bursty), queries follow
  dashboards (few, but each aggregates many rows). So each scales on its own (many ingest instances, few query
  instances, with ClickHouse doing the heavy reading), deploys on its own, and fails on its own: ClickHouse
  down makes stats answer 503 while ingestion keeps accepting events.
- **Spark runs as its own program**, not inside Spring Boot: the two need different versions of the same
  libraries, and they scale and fail independently.
- **At-least-once, made harmless by `eventId`.** Events can be sent twice (client retries, replayed
  micro-batches); Spark drops copies within its watermark, and ClickHouse's `ReplacingMergeTree` keeps one copy
  of any that get through. See *Retries and duplicates* in [API](#api).
- **Event time, not arrival time.** The 10-minute repeat-offender window uses the event's `timestamp`.
  Spark's watermark decides how long to wait for late events (10 minutes).

## Tech stack

- Java 21, Spring Boot 3.5 (the two REST APIs)
- Apache Kafka (ingestion buffer: the API publishes accepted events to the `raw-events` topic)
- Apache Spark 4.3 Structured Streaming (the stream processor: dedup, classification and threat scoring)
- ClickHouse 26.8 (analytics storage)
- Docker Compose (the whole system with one command)

## Project layout

| Module   | What it holds |
|----------|---------------|
| `domain` | Plain Java domain model and logic, with no framework dependencies, so the APIs and the Spark job can share it |
| `api-common` | What both APIs share: the error format (`ErrorResponse`, `ValidationError`) and the ISO timestamp rule |
| `ingest-api` | Spring Boot app: `POST /v1/events/ingest`, publishes to Kafka |
| `query-api` | Spring Boot app: `GET /v1/stats/summary`, `GET /v1/stats/timeseries` and `GET /v1/events/samples`, reads ClickHouse |
| `stream-processor` | Spark Structured Streaming job, run as its own program (not inside Spring) |
| `data-generator` | Command-line client that generates realistic events (plain Java, no Spring) |

## Prerequisites

- Docker (with Docker Compose). That's all you need to run the whole system with `docker compose up`.
- Java 21 or newer, to build and run the tests or the apps on your machine (the code targets Java 21)

You don't need Maven installed: the project includes the Maven wrapper (see below).

## Build and run

### The whole system with Docker Compose

```bash
docker compose up -d --build
```

This builds the two API images and the stream processor image (the first build takes a few minutes: Maven downloads the
dependencies inside the build) and starts everything, each service waiting until the ones it needs are healthy:

| Service | Port on your machine | What it is |
|---------|----------------------|------------|
| `kafka` | 9092 | Kafka (KRaft, one node) |
| `clickhouse` | 8123 | ClickHouse (HTTP and JDBC) |
| `ingest-api` | 8080 | The ingest API: publishes to Kafka, and creates the `raw-events` topic at startup |
| `query-api` | 8081 | The query API: stats, time series and samples from ClickHouse |
| `stream-processor` | 4040 (Spark UI) | Reads Kafka, enriches, writes to ClickHouse |

The data generator is in compose too, but `up` doesn't start it (it's a client that runs once, under the `tools`
profile). To fill the system with 10,000 realistic events, without Java installed (see
[Data generator](#data-generator)):

```bash
docker compose run --rm data-generator --count 10000
```

Then send events to `http://localhost:8080/v1/events/ingest` (see [API](#api)), read the stats from
`http://localhost:8081/v1/stats/summary`, or query ClickHouse directly (see
[Stream processor](#stream-processor)). `docker compose ps` shows the state of each service,
`docker compose logs -f stream-processor` follows one service's logs.

- **The images are built from source**, each with a two-stage Dockerfile (`ingest-api/Dockerfile`,
  `query-api/Dockerfile`, `stream-processor/Dockerfile`, `data-generator/Dockerfile`): the Maven wrapper on a JDK 21 image compiles and
  packages, and the final image holds only a Java 21 JRE and the jar, run by a non-root user. The tests aren't
  run in the image build (they need Docker themselves); `./mvnw verify` runs them.
- **Inside the compose network**, services reach each other by name: Kafka is `kafka:29092`, ClickHouse is
  `clickhouse:8123`. The containers get these through environment variables; the defaults in the code
  (`localhost`) are for running on your machine.
- **The stream processor's checkpoint** is on the `stream-checkpoints` volume, so it survives restarts and
  recreated containers. If the job fails (for example, ClickHouse is down), it exits and Docker restarts it; it
  resumes from the checkpoint, and the events wait in Kafka meanwhile. The ingest API keeps accepting events,
  and the query API answers 503 until ClickHouse is back.
- **To pause the system, use `docker compose stop`** (and `docker compose up -d` to continue): everything is kept.

### Deleting all the data

To start again from empty, delete the containers **and their volumes**:

```bash
docker compose down -v
```

```bash
docker compose up -d
```

This deletes the stored events, the messages in Kafka, and the stream processor's checkpoint (its position in Kafka
and each IP's recent events). It can't be undone.

To delete only the stored events, while the system keeps running:

```bash
docker compose exec clickhouse clickhouse-client --user mini_wsa --password mini_wsa --query "TRUNCATE TABLE mini_wsa.security_events"
```

The stream processor still remembers each IP's events of the last 10 minutes, so an IP seen just before can get the
repeat-offender bonus right away.

| Command | Stored events | Kafka messages | Checkpoint |
|---------|---------------|----------------|------------|
| `docker compose stop` | kept | kept | kept |
| `docker compose down -v` | deleted | deleted | deleted |
| `TRUNCATE TABLE` | deleted | kept | kept |

**Don't use `docker compose down` without `-v`.** Kafka has no volume, so its messages are deleted while the checkpoint
still points to them. The stream processor then refuses to start ("Some data may have been lost") and restarts in a
loop: the ingest API still answers 201, but new events don't reach ClickHouse. `docker compose down -v` repairs it.

If you ran the stream processor from your machine, its checkpoint is in the `checkpoints/` folder: delete that folder too.

### Developing: run the apps from your machine

```bash
# start only Kafka and ClickHouse (wait until `docker compose ps` shows both as healthy)
docker compose up -d kafka clickhouse

# build and run the tests (Docker must be running: the integration tests start their own Kafka and ClickHouse)
./mvnw verify

# run the ingest API (port 8080) and the query API (port 8081), each in its own terminal
java -jar ingest-api/target/ingest-api-0.1.0-SNAPSHOT.jar
java -jar query-api/target/query-api-0.1.0-SNAPSHOT.jar

# run the stream processor (in another terminal); it writes the enriched events to ClickHouse
java -jar stream-processor/target/stream-processor.jar

# send 10,000 generated events to the ingest API
java -jar data-generator/target/data-generator.jar --count 10000
```

Or run `IngestApiApplication`, `QueryApiApplication` and `StreamProcessorApp` from your IDE. Start Kafka first:
the ingest API creates the `raw-events` topic (6 partitions) when it starts. If the app containers are running,
stop them first (`docker compose stop ingest-api query-api stream-processor`): they use the same ports and the
same topic.

Health checks:

- Ingest API: `curl http://localhost:8080/actuator/health`.
- Query API: `curl http://localhost:8081/actuator/health/liveness` (is the app running? Docker Compose uses
  this one) and `curl http://localhost:8081/actuator/health` (every component, including `db`, which is
  ClickHouse). With ClickHouse down the full health reports `DOWN`, but the app keeps running and answers 503:
  restarting it wouldn't bring ClickHouse back, and the connection pool doesn't stop it from starting.

To see what the API published:

```bash
docker exec mini-wsa-kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic raw-events --from-beginning --property print.key=true
```

### Troubleshooting

| What you see | Why, and what to do |
|--------------|---------------------|
| `port is already allocated` | Another program uses 8080, 8081, 8123, 9092 or 4040. Stop it, or change the first number of that port in `docker-compose.yml` (`"18080:8080"` makes the ingest API answer on 18080) |
| The stats stay at 0 | The stream processor is still starting, or it can't run: `docker compose ps` should show it as `Up`, and `docker compose logs --tail 50 stream-processor` says what's wrong |
| `Some data may have been lost` in its logs | The containers were deleted without their volumes. `docker compose down -v`, then start again (see [Deleting all the data](#deleting-all-the-data)) |
| The API answered 201 but the event never appears | Its `timestamp` is more than 10 minutes older than the newest event processed, so it was dropped as too late. Use the current time |
| A container stops with exit code 137 | Docker ran out of memory: give it at least 4 GB (Docker Desktop: Settings → Resources) |
| `./mvnw verify` fails with `Could not find a valid Docker environment` | Docker isn't running: the integration tests need it |
| `./mvnw` fails with `release version 21 not supported` | `JAVA_HOME` points to an older Java. `./mvnw --version` shows which one it uses |

## Maven wrapper

The build uses the [Maven wrapper](https://maven.apache.org/wrapper/), so everyone builds with the same Maven version.

- `mvnw` (macOS/Linux) and `mvnw.cmd` (Windows) are used in place of `mvn`, and take the same arguments.
- `.mvn/wrapper/maven-wrapper.properties` pins the Maven version (currently 3.9.16). It stays on the 3.9 line
  because the Maven import in IntelliJ IDEA 2026.2 fails with Maven 3.10.
- On the first run, the wrapper downloads that version into `~/.m2/wrapper/` and reuses it afterwards.

To move to another Maven version, change `distributionUrl` in that file, or run
`./mvnw wrapper:wrapper -Dmaven=<version>`.

## API

Two apps, each with its own port: the **ingest API** on `8080` (writes) and the **query API** on `8081` (reads).
Both answer errors in the same shape: `{ "errors": [ { "index", "eventId", "field", "message" } ] }`, with only the
parts that apply.

| Endpoint | App | What it does |
|----------|-----|--------------|
| [`POST /v1/events/ingest`](#post-v1eventsingest) | ingest API, `:8080` | Validates events and publishes them to Kafka |
| [`GET /v1/stats/summary`](#get-v1statssummary) | query API, `:8081` | Aggregated statistics for a configuration and time range |
| [`GET /v1/stats/timeseries`](#get-v1statstimeseries) | query API, `:8081` | Event counts per minute, 5 minutes or hour, for a line chart |
| [`GET /v1/events/samples`](#get-v1eventssamples) | query API, `:8081` | Individual enriched events, filtered and paged, newest first |

### `POST /v1/events/ingest`

Accepts one event (a JSON object) or a batch (a JSON array, at most 1,000 events).

```bash
curl -i http://localhost:8080/v1/events/ingest \
  -H 'Content-Type: application/json' \
  -d '{
    "eventId": "evt-00132",
    "timestamp": "'$(date -u +%Y-%m-%dT%H:%M:%SZ)'",
    "configId": 14227,
    "clientIp": "203.0.113.42",
    "hostname": "www.example.com",
    "path": "/api/v1/login",
    "method": "POST",
    "rule": { "id": "950001", "severity": "CRITICAL", "category": "INJECTION" },
    "action": "DENY"
  }'
```

The example uses the current time on purpose. An event more than 10 minutes older than the newest one already processed
(for example, after running the data generator) is accepted with a 201, but the stream processor drops it as too late,
so it never appears in the stats (see [Stream processor](#stream-processor)).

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
- `timestamp`: ISO-8601 with `Z` or an offset (stored in UTC) and a four-digit year, at most 5 minutes in the future.
- `rule.severity`, `rule.category`, `action`: exact enum values, case-sensitive (`deny` is rejected).
- `clientIp`: an IPv4 or IPv6 address.
- `statusCode`: from 100 to 599. `requestSize`, `responseSize`: zero or more.
- Text length: at most 8,192 characters for `path`, `userAgent` and `rule.message`, and 256 for the other free texts.
  Kafka refuses messages over 1 MB; with these limits, an accepted event always fits.

**Batch policy** (`mini-wsa.ingest.batch-policy` in `application.yml`)

- `ALL_OR_NOTHING` (default): one invalid event rejects the whole batch, and nothing is accepted.
- `PARTIAL`: valid events are accepted (201), and the invalid ones are listed under `errors` in the same response.

**Publishing to Kafka**

- Each event becomes one message on `raw-events`, with **key = `clientIp`** and the event as JSON
  (times as ISO-8601 UTC strings). Equal keys go to the same partition, so each IP's events stay in order.
- The producer is **idempotent** with `acks=all`: a retried send is still written only once, and a send
  counts only when every in-sync replica has it.
- A batch isn't atomic: see below.

**Retries and duplicates**

If Kafka fails partway through a batch, some events may already be stored, and the client still gets 503
(it isn't told which ones). Nothing is lost, but a retry stores those events a second time. The pipeline is
**at-least-once**, and duplicates are removed later by `eventId`, so each event is counted once:

1. **In the stream processor:** `dropDuplicatesWithinWatermark(eventId)` drops the copies sent by clients, *before*
   threat scoring, so they don't inflate the repeat-offender count. A copy that arrives after the watermark is dropped
   too, as a late event, because it has the same old `timestamp`.
2. **In ClickHouse:** a `ReplacingMergeTree`, whose sorting key ends with `event_id`, removes the copies the stream
   processor itself can write: if it stops after writing a batch but before saving its checkpoint, it writes that batch
   again. Queries read with `FINAL` (or `LIMIT 1 BY event_id`) so they don't double-count before background merges run.

Rules for clients:

- **On 503, retry the whole batch with the same `eventId`s.** Dedup relies on them: an event resent
  with a new id is a new event.
- Wait at least `Retry-After` seconds before retrying.
- A 400 or 413 is not worth retrying unchanged: fix the request first. Nothing was published.

Why not make batches atomic? Kafka transactions could do it, but they add latency and complexity, and every
consumer must read in `read_committed` mode. Dedup in the API wouldn't work either: with several API
instances, a retry can reach a different instance. Making retries harmless is simpler and works at any scale.

### `GET /v1/stats/summary`

Aggregated statistics over the enriched events, for one configuration or all of them, in a time range.

```bash
curl -s 'http://localhost:8081/v1/stats/summary?configId=14227&from=2026-05-20T14:00:00Z&to=2026-05-20T15:00:00Z'
```

**200 OK**, from a live run: 7 SQL injections from one IP (the 7th with the repeat-offender bonus), 3 bot requests
and 1 XSS. The times are shifted to match the request; use a range around your own events' timestamps.

```json
{
  "configId": 14227,
  "timeRange": { "from": "2026-05-20T14:00:00Z", "to": "2026-05-20T15:00:00Z" },
  "totalEvents": 11,
  "byCategory": {
    "INJECTION": { "count": 7, "avgThreatScore": 77.1 },
    "BOT": { "count": 3, "avgThreatScore": 10.0 },
    "XSS": { "count": 1, "avgThreatScore": 55.0 }
  },
  "byAction": { "DENY": 7, "MONITOR": 3, "ALERT": 1 },
  "topAttackers": [
    { "clientIp": "203.0.113.42", "count": 7, "avgThreatScore": 77.1 },
    { "clientIp": "198.51.100.7", "count": 3, "avgThreatScore": 10.0 },
    { "clientIp": "192.0.2.9", "count": 1, "avgThreatScore": 55.0 }
  ],
  "topTargetedPaths": [
    { "path": "/api/v1/login", "count": 7 },
    { "path": "/products", "count": 3 },
    { "path": "/admin/users", "count": 1 }
  ]
}
```

**Parameters**

| Parameter | Required | Meaning |
|-----------|----------|---------|
| `from` | yes | Start of the range, **inclusive**. ISO-8601 with `Z` or an offset |
| `to` | yes | End of the range, **exclusive**; must be after `from` |
| `configId` | no | A positive configuration id. Without it, the stats cover **all configurations** and the response has `"configId": null` |

- **The range is `[from, to)`**, so back-to-back ranges (14:00–15:00, 15:00–16:00) never count an event twice.
  It filters on the event's `timestamp`, not on when it was received.
- **`from` and `to` are required**: without a range, a query would read the whole history, the expensive case at
  scale.
- **Offsets are converted to UTC**, and `timeRange` is always in UTC. In a URL, encode the offset's `+` as `%2B`
  (`from=2026-05-20T16:00:00%2B02:00`), or it arrives as a space.

**What the fields mean**

- `totalEvents`: the events in the range, each counted once (see *Duplicates* below).
- `byCategory`: count and average threat score per `rule.category`; `byAction`: count per `action`. Only values
  that occur are listed, largest count first.
- `topAttackers`, `topTargetedPaths`: the 10 client IPs and the 10 paths with the most events, largest first.
  Ties are ordered by IP or path, so the same request always gives the same answer.
- `avgThreatScore`: rounded to one decimal, half-up (72.25 → 72.3).

**Errors**

```bash
curl -s 'http://localhost:8081/v1/stats/summary?configId=abc&to=2026-05-20T14:00:00Z'
```

```json
{ "errors": [
  { "field": "configId", "message": "must be a positive number" },
  { "field": "from", "message": "is required" }
] }
```

| Status | When |
|--------|------|
| 200 | The statistics (an empty range gives `totalEvents: 0` and empty lists) |
| 400 | A missing or malformed parameter, or `to` not after `from`. Every problem is reported at once |
| 503 | ClickHouse is unreachable (no connection within 3 s); retry after the `Retry-After` header (5 s). The ingest API isn't affected |

**How it works**

- Five SQL queries on ClickHouse (total, by category, by action, top attackers, top paths), aggregated at query
  time over the stored events: any range or configuration works without preparing anything in advance.
- Every query reads `FROM security_events FINAL WHERE [config_id = ? AND] timestamp >= ? AND timestamp < ?`:
  - **Duplicates:** `FINAL` collapses copies of an event that ClickHouse hasn't merged yet (from a micro-batch that
    was written again after a failure), so nothing is counted twice.
  - **Cost:** the filter is on the start of the table's sorting key (`config_id, timestamp`) and its daily
    partitions, so ClickHouse reads only the data in range, and `FINAL`'s extra work stays limited to it.
- **Freshness:** processing is asynchronous, so an event appears in the stats about 1–2 seconds after the ingest
  API's 201.

**Alternatives considered**

- **One query with `GROUPING SETS`** instead of five: one round trip, and all numbers from the same snapshot, but
  much harder SQL. The five queries are simple and each takes milliseconds.
- **Pre-aggregation** (a `SummingMergeTree` per minute, fed by a materialized view): far cheaper at very large
  scale, but every new kind of statistic needs its own table. Querying the raw events is fast enough here.
- **`argMax` / `LIMIT 1 BY event_id` instead of `FINAL`**: other ways to skip duplicates. `FINAL` is the clearest,
  and is cheap once limited to the range.

### `GET /v1/stats/timeseries`

Event counts per 1 minute, 5 minutes or 1 hour, ready to draw as a line chart (the bonus challenge). The summary says
how many events a range holds; this says when they happened.

```bash
curl -s 'http://localhost:8081/v1/stats/timeseries?configId=14227&from=2026-05-20T14:00:00Z&to=2026-05-20T14:15:00Z&interval=5m'
```

**200 OK** (the counts are illustrative):

```json
{
  "configId": 14227,
  "timeRange": { "from": "2026-05-20T14:00:00Z", "to": "2026-05-20T14:15:00Z" },
  "interval": "5m",
  "buckets": [
    { "timestamp": "2026-05-20T14:00:00Z", "count": 120 },
    { "timestamp": "2026-05-20T14:05:00Z", "count": 0 },
    { "timestamp": "2026-05-20T14:10:00Z", "count": 87 }
  ]
}
```

**Parameters**

| Parameter | Required | Meaning |
|-----------|----------|---------|
| `configId` | no | A positive configuration id; without it, all configurations are counted (`"configId": null`) |
| `from` | yes | Start of the range, **inclusive**. ISO-8601 with `Z` or an offset (`+` encoded as `%2B`) |
| `to` | yes | End of the range, **exclusive**; after `from` |
| `interval` | yes | The bucket size: `1m`, `5m` or `1h` |

- **Every bucket is there, in time order, empty ones with `count` 0.** Without them a chart would draw a straight line
  over a quiet period.
- **Buckets follow the UTC clock** (14:00, 14:05, ...), not `from`, so a chart that refreshes keeps the same points.
  `timestamp` is the bucket's start.
- **The first and last bucket can be partial**: only events inside `[from, to)` count. So the buckets add up to the
  summary's `totalEvents` for the same range.
- **At most 1,500 buckets**: about 25 hours at `1m`, 5 days at `5m`, 62 days at `1h`. A year at `1m` would be 525,600
  points, more than any chart can show.

**Errors**

```bash
curl -s 'http://localhost:8081/v1/stats/timeseries?from=2026-01-01T00:00:00Z&to=2027-01-01T00:00:00Z&interval=1m'
```

```json
{ "errors": [
  { "field": "interval", "message": "gives more than 1,500 points for this range; use a larger interval or a shorter range" }
] }
```

| Status | When |
|--------|------|
| 200 | The series (a range without events gives buckets with `count` 0) |
| 400 | A missing or malformed parameter, `to` not after `from`, or too many buckets. Every problem is reported at once, except the bucket limit, which is checked once the range and interval are valid |
| 503 | ClickHouse is unreachable; retry after the `Retry-After` header (5 s) |

**How it works**

- One SQL query: `toStartOfInterval(timestamp, ...)` rounds each event's time down to the start of its bucket, and
  `GROUP BY` counts per bucket. The filter and `FINAL` are the same as in the summary, so duplicates count once.
- `GROUP BY` returns only buckets that have events. The query API adds the empty ones.

**Alternatives considered**

- **ClickHouse's `ORDER BY ... WITH FILL`** can add the empty buckets in SQL. In Java it's a small function, tested
  without a database.
- **Counts prepared in advance** (a materialized view per minute) would make long ranges much cheaper at very large
  scale. The catch is duplicates: the view counts an event each time it's inserted, before ClickHouse merges the copies.
- **A time zone parameter:** hourly buckets start on the UTC hour, which is half past the hour in a zone like India
  (+05:30). `toStartOfInterval` accepts a time zone, so a parameter such as `timezone=Asia/Kolkata` would solve it.

### `GET /v1/events/samples`

Individual enriched events, newest first, one page at a time. **Every parameter is optional**: without any, it
lists the latest events of all configurations.

```bash
curl -s 'http://localhost:8081/v1/events/samples?configId=14227&category=INJECTION&action=DENY&limit=2'
```

**200 OK**, with the assignment's sample event after enrichment (the shape and the score are from a live run; the
`total`, ids and times are illustrative, and the second event is cut short here):

```json
{
  "total": 57,
  "limit": 2,
  "offset": 0,
  "events": [
    {
      "eventId": "evt-00132",
      "timestamp": "2026-05-20T14:32:10Z",
      "receivedAt": "2026-05-20T14:32:11.204Z",
      "configId": 14227,
      "policyId": "pol_web1",
      "clientIp": "203.0.113.42",
      "hostname": "www.example.com",
      "path": "/api/v1/login",
      "method": "POST",
      "statusCode": 403,
      "userAgent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64)",
      "rule": {
        "id": "950001",
        "name": "SQL_INJECTION",
        "message": "SQL Injection Attack Detected",
        "severity": "CRITICAL",
        "category": "INJECTION"
      },
      "action": "DENY",
      "geoLocation": { "country": "CN", "city": "Beijing" },
      "requestSize": 1024,
      "responseSize": 256,
      "attackType": "SQL/Command Injection",
      "threatScore": 75
    },
    { "eventId": "evt-00131", "timestamp": "2026-05-20T14:32:08Z", "...": "..." }
  ]
}
```

- **Each event has the same shape as the JSON sent to the ingest API**, plus what the pipeline added:
  `receivedAt`, `attackType` and `threatScore`. Optional fields that were empty are left out, as in the input.
- **`total`** is how many events match the filters in all; `limit` and `offset` are the ones used (the defaults
  if not given). The next page is `offset + limit`; there are no more pages once `offset + limit >= total`.

**Parameters**

| Parameter | Default | Meaning |
|-----------|---------|---------|
| `configId` | all | A positive configuration id |
| `from` | no lower bound | Start of the range, **inclusive**. ISO-8601 with `Z` or an offset (`+` encoded as `%2B`) |
| `to` | no upper bound | End of the range, **exclusive**; after `from` if both are given |
| `category` | all | A `rule.category`, exact and case-sensitive: `INJECTION`, `XSS`, `PROTOCOL_VIOLATION`, `DATA_LEAKAGE`, `BOT`, `DOS`, `RATE_LIMIT` |
| `action` | all | `DENY`, `ALERT` or `MONITOR`, exact and case-sensitive |
| `limit` | 20 | Events per page, 1 to 100 |
| `offset` | 0 | Matching events to skip, 0 to 10,000 |

- **Order:** `timestamp` descending, then `eventId` descending. The tie-break keeps the order the same on every
  request, so consecutive pages never repeat or skip an event with the same timestamp.
- **A `limit` or `offset` out of range is a 400**, not silently corrected: a client asking for 500 events learns
  the rule instead of wondering where the rest went.
- **The offset cap (10,000)** protects ClickHouse: to answer a deep offset it must find and discard every earlier
  row. To go further back, narrow the range with `to` instead.

**Errors**

```bash
curl -s 'http://localhost:8081/v1/events/samples?action=deny&limit=500'
```

```json
{ "errors": [
  { "field": "action", "message": "must be one of DENY, ALERT, MONITOR" },
  { "field": "limit", "message": "must be a whole number from 1 to 100" }
] }
```

| Status | When |
|--------|------|
| 200 | One page (an empty page if nothing matches, or if `offset` is past the end: `total` still says how many match) |
| 400 | A malformed parameter, a value out of range, or `to` not after `from`. Every problem is reported at once |
| 503 | ClickHouse is unreachable; retry after the `Retry-After` header (5 s). The ingest API isn't affected |

**How it works**

- Two queries on ClickHouse, both with `FINAL` so an event written twice is listed and counted once: `count()` for
  `total`, then the page with `ORDER BY timestamp DESC, event_id DESC LIMIT … OFFSET …`. When nothing matches,
  the page query is skipped.
- The `WHERE` clause holds only the filters that were given. With a `configId`, ClickHouse reads only that
  configuration's part of the sorting key `(config_id, timestamp, event_id)`.
- The rows are read back into the same domain record (`EnrichedEvent`) the stream processor wrote them from, and
  the response maps it to its own JSON records, so the public JSON doesn't change if the internal model does.

**Alternatives considered**

- **Keyset (cursor) pagination:** the client sends the last `(timestamp, eventId)` it saw, and the query asks for
  `WHERE (timestamp, event_id) < (?, ?)`. Every page then costs the same however deep it is, and new events don't
  shift the pages while someone is reading them. It's the better design at scale; the assignment asks for
  `limit` and `offset`, so it's the next step.
- **A default time range** (say, the last 24 hours) would bound the cost of a request without filters, but the
  assignment says every filter is optional, so none is imposed.
- **An approximate `total`** ("10,000+"): the exact `count()` over a large range is the most expensive part of the
  request, and large systems often stop counting at a cap.

## Data generator

A command-line client (`data-generator`, plain Java, no Spring) that generates realistic random security events
with **attack waves**, and sends them to the ingest API in batches or writes them to files. It's a client like
the edge servers would be: it starts, sends, and exits.

```bash
# with the stack running (docker compose up -d), without Java installed:
docker compose run --rm data-generator --count 10000

# or from the jar (after ./mvnw verify, or ./mvnw -pl data-generator -am package):
java -jar data-generator/target/data-generator.jar --count 10000
```

```
Sending 10,000 events in 20 batches to http://localhost:8080
  batch 1/20: 500 events accepted
  ...
  batch 20/20: 10,000 events accepted
Sent 10,000 events in 20 batches in 0.8 s (0 retries)
```

A few seconds later the stats show them, with the attack waves' IPs at the top:

```bash
curl -s "http://localhost:8081/v1/stats/summary?from=2026-01-01T00:00:00Z&to=2030-01-01T00:00:00Z"
```

**Options**

| Option | Default | Meaning |
|--------|---------|---------|
| `--count N` | 10000 | How many events |
| `--span DURATION` | `10m` | The timestamps are spread over this long, ending now: `30s`, `10m`, `1h` |
| `--configs IDS` | `14227,14228,20001` | Configuration ids, comma-separated |
| `--wave-share X` | 0.4 | The share of the events that come in attack waves, 0 to 1 |
| `--seed N` | random | The same seed gives the same events (ids included), for a repeatable data set |
| `--batch-size N` | 500 | Events per request or file, 1 to 1,000 (the API's limit) |
| `--url URL` | `http://localhost:8080` | The ingest API (in compose: `http://ingest-api:8080`, already set) |
| `--out DIR` | | Write `batch-0001.json`, `batch-0002.json`, ... to `DIR` instead of sending |
| `--help` | | Show the options |

It exits with 0 when every event was accepted, 1 when a batch couldn't be ingested or written, and 2 for bad
options.

**What it generates**

- **Background noise** (60% by default): single events from many IPs, each with a random rule and a request that
  rule fires on.
- **Attack waves** (40%): bursts of 20 to 150 events from **one attacker IP**, with **one rule on one path of one
  site**, and the same WAF response, within 30 to 120 seconds. That's the assignment's "bursts of events from the
  same IP hitting the same path". A wave has more than 5 events within 10 minutes, so from its 7th event it gets
  the repeat-offender bonus, and wave IPs lead `topAttackers`.
- **Realistic values**: 13 rules in the style of the OWASP Core Rule Set, each with its own severity and the
  requests it fires on (SQL injection on `/api/v1/login` and `/search`, data leakage on `/admin/export`, ...);
  DENY 50%, ALERT 30%, MONITOR 20%; status 403 for a block (429 for a rate limit), else 200; browser user agents,
  and tools (`curl`, `sqlmap`, `python-requests`, ...) for bots; countries with cities; request and response
  sizes. Some optional fields are left out, as in real logs.
- **Only reserved IP addresses**, never a real person's: attackers come from the documentation ranges
  (`192.0.2.0/24`, `198.51.100.0/24`, `203.0.113.0/24`), like the assignment's `203.0.113.42`; background noise
  from the large benchmarking range `198.18.0.0/15` and the IPv6 documentation prefix `2001:db8::/32`. The split
  matters: 6,000 background events over the 762 documentation addresses would be about 8 per IP in 10 minutes,
  and 28% of them would get the repeat-offender bonus too. With the split, 0% of background events get it, against
  about 92% of wave events (measured), so the bonus marks the waves.

**Time order and the 10-minute span**

The events are sent **in timestamp order**, and by default their timestamps cover **the last 10 minutes**. Both
come from the stream processor: it drops events more than its watermark delay (10 minutes) behind the newest event
it has seen. With a span no longer than that, running the generator again never sends events old enough to be
dropped. A longer `--span` (say `1h`, for more spread-out charts) works on an empty system, but a second run
right after it would have its oldest events dropped. No timestamp is in the future, which the API rejects beyond
5 minutes.

**Sending and retries**

One batch at a time, each a JSON array posted to `/v1/events/ingest`:

| The API answers | The generator |
|-----------------|---------------|
| 201 | Sends the next batch |
| 503, another 5xx, or no connection | Retries, waiting as long as `Retry-After` says (else 1, 2, 4, 8 s), up to 5 attempts |
| 400, 413, another 4xx | Stops with the API's errors: the same request would fail again, and it means the generator built a bad event |

Retrying is safe because ingestion is idempotent on `eventId`: if part of a batch was published before a
failure, sending it again only makes duplicates, which the stream processor drops.

**Files**

With `--out`, each batch goes to its own file, which is exactly one request body:

```bash
java -jar data-generator/target/data-generator.jar --count 2000 --out generated/
curl -s -H 'Content-Type: application/json' --data @generated/batch-0001.json http://localhost:8080/v1/events/ingest
```

**Design choices**

- **The generator has its own JSON records** (`GeneratedEvent`), not the ingest API's request DTO or the domain
  `SecurityEvent`: a client depends on the JSON contract, not on the server's classes (the DTO lives in a Spring
  Boot module and has String fields for validation; the domain record has `receivedAt`, which only the server
  sets). It reuses only the domain enums, the contract's value lists, and names every value it uses, so a value
  added to an enum for the server's own use can't leak into what clients send. A test checks the exact JSON.
- **Generating and sending are separate**, and the generator takes its `Random` and `Clock` as arguments: with a
  seed and a fixed clock the events are always the same, so the tests check exact results.

**Alternatives considered**

- **A Spring Boot `CommandLineRunner` app:** consistent with the APIs, but a client serves nothing, and Spring would
  add startup time and dependencies for a `main` method and an HTTP client.
- **A script (Python, shell):** shorter, but it would be the only non-Java part, and couldn't reuse the enums or
  be tested with the rest by `./mvnw verify`.
- **Publishing straight to Kafka:** faster, but it would skip the API's validation, `receivedAt` and the key, the
  very path the assignment asks to exercise.
- **A continuous mode** (`--rate 200/s`, timestamps equal to now, running until stopped) would feed a live
  dashboard, and would remove the 10-minute concern; it's the natural next option.

## Classification and threat scoring

The stream processor enriches every event with an `attackType` and a `threatScore`. The rules are plain Java in
`domain/src/main/java/com/miniwsa/domain/enrichment/`, and Spark calls them for each event.

**Attack type** (`AttackClassifier`), from `rule.category`:

| `rule.category` | `attackType` |
|-----------------|--------------|
| `INJECTION` | SQL/Command Injection |
| `XSS` | Cross-Site Scripting |
| `PROTOCOL_VIOLATION` | Protocol Anomaly |
| `DATA_LEAKAGE` | Data Exfiltration |
| `BOT` | Bot Activity |
| `DOS` | Denial of Service |
| `RATE_LIMIT` | Rate Limiting |

**Threat score** (`ThreatScorer`), an integer from 0 to 100, the sum of:

| Part | Points |
|------|--------|
| `rule.severity` | `CRITICAL` 40, `HIGH` 30, `MEDIUM` 20, `LOW` 10 |
| `action` | `DENY` +20, `ALERT` +10, `MONITOR` +0 |
| Sensitive path: `path` contains `/admin` or `/login` | +15 (once, even if it has both) |
| Repeat offender: more than 5 earlier events from the same `clientIp` in the last 10 minutes | +15 |

capped at 100. For example, `CRITICAL` + `DENY` + `/login` + repeat offender = 40 + 20 + 15 + 15 = **90**,
which is also the highest possible score today, so the cap never applies yet.

How the rules are read:

- **Path match:** a literal, case-sensitive substring, anywhere in the path: `/api/v1/login` and
  `/administrator` count, `/Admin` doesn't.
- **Repeat offender** (`RepeatOffenderWindow`): an event at time *t* counts the events from the same IP already
  seen with a timestamp in **[*t* − 10 min, *t*]**. Exactly 10 minutes older still counts, and so do events
  with the same timestamp. The event doesn't count itself, so "more than 5 events exist" means the **7th**
  event in 10 minutes is the first to get the bonus.
- **Per `clientIp`, across all configurations:** an IP attacking several customers is one repeat offender.
- **Event time:** the window uses the events' `timestamp`, not when they arrived. A late event (within the
  watermark) is scored with the events older than it; it doesn't change the scores already given to newer
  events. See [Known limitations](#known-limitations).
- `statusCode`, `geoLocation` and the other fields don't affect the score.

## Stream processor

`stream-processor` is a Spark Structured Streaming job. It reads the `raw-events` topic in micro-batches (one
per second), enriches the events and writes them to the ClickHouse table `security_events`.

The code is grouped by pipeline stage, so dependencies only point one way (source → enrichment → sink), and
`StreamProcessorApp` wires the stages together:

| Package (`com.miniwsa.stream.`) | Classes |
|---------------------------------|---------|
| *(root)* | `StreamProcessorApp` (`main()`, builds and starts the query), `StreamProcessorConfig`, `ProgressLogger` |
| `source` | `RawEventSchema`, `RawEventParser`: Kafka records → event rows |
| `enrichment` | `EnrichmentPipeline`, `ScoringFunction`, `EnrichedEventSchema`: dedup, per-IP state, scoring |
| `sink` | `ClickHouseWriter`: enriched rows → ClickHouse |

```
Kafka raw-events
  → parse JSON with an explicit schema                       RawEventParser, RawEventSchema
  → watermark on the event timestamp (10 min)                EnrichmentPipeline
  → drop duplicates by eventId, within the watermark
  → group by clientIp (a shuffle) → score each IP's events   ScoringFunction, with a RepeatOffenderWindow
                                                             per IP as Spark state
  → one flat row per event, in the ClickHouse table's columns  EnrichedEventSchema
  → INSERT into ClickHouse, once per micro-batch (foreachBatch + JDBC)   ClickHouseWriter
```

**Watermark.** Spark tracks the highest event timestamp it has seen; the watermark is that minus
`WATERMARK_DELAY` (10 minutes). It decides how long Spark waits for late events:

- An event **older than the watermark is dropped**. It isn't scored or stored. Events up to 10 minutes late
  (compared to the newest event seen) are fine.
- **Dedup** remembers each eventId for a limited time, so a retry is dropped. A copy that arrives after that is older
  than the watermark, so it's dropped as a late event.
- **State cleanup** follows the watermark too, so memory stays bounded.

**Scoring per IP.** `ScoringFunction` is called once per clientIp per micro-batch, with that IP's events and its
saved `RepeatOffenderWindow`. It sorts the events by timestamp (the shuffle doesn't keep Kafka's order), asks the
window whether each one is a repeat offender, and scores it with `ThreatScorer`. Then it evicts timestamps older
than `watermark − 10 min` (no event that can still arrive would count them) and sets a timeout at
`newest timestamp + 10 min`: once the watermark passes it, the IP's state is removed. A message that isn't a
valid event is logged and skipped, so it can't stop the pipeline.

**Checkpoint.** Spark saves each batch's Kafka offsets and the per-IP state in `CHECKPOINT_DIR`
(`checkpoints/stream-processor`, gitignored). After a restart the job continues where it stopped: it doesn't
reread the topic, and the repeat-offender windows are kept. To start from scratch, stop the job and delete the
folder.

**Writing to ClickHouse: at-least-once.** Spark commits a batch to the checkpoint only after the insert
succeeds. If the job dies in between, it runs the same batch again after the restart, so its rows are inserted
twice. They're identical (same offsets, same state, so the same scores), and ReplacingMergeTree keeps one copy.
Each micro-batch inserts one block per partition (`SHUFFLE_PARTITIONS`); ClickHouse prefers fewer, larger
inserts, so a longer `TRIGGER_INTERVAL` or ClickHouse's `async_insert` would help at higher rates.

The job logs one line per batch with input (`Batch 3: 120 events from Kafka in 850 ms, watermark ...`).
To see what it stored:

```bash
curl -u mini_wsa:mini_wsa 'http://localhost:8123/?database=mini_wsa' --data-binary \
  'SELECT event_id, client_ip, path, attack_type, threat_score FROM security_events FINAL ORDER BY timestamp DESC LIMIT 10'
```

- **A separate program, not part of the Spring Boot app.** Spark and Spring Boot depend on different versions
  of the same libraries, so the module also has no `<parent>`: it doesn't inherit Spring Boot's dependency
  versions (see the comment in `stream-processor/pom.xml`). The root pom still builds it.
- **Spark runs in local mode (`local[*]`)** inside this one JVM, using all cores. The same code would run on a
  cluster by changing `SPARK_MASTER` and submitting the jar with `spark-submit`.
- **One runnable jar** (`stream-processor.jar`, ~300 MB, Spark included). Its manifest opens the JDK internals
  Spark needs, so plain `java -jar` works on Java 21 and newer, with no extra flags.

Settings are environment variables:

| Variable | Default | Meaning |
|----------|---------|---------|
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka address |
| `KAFKA_TOPIC` | `raw-events` | Topic to read |
| `KAFKA_STARTING_OFFSETS` | `earliest` | Where to start without a checkpoint: `earliest` or `latest` |
| `TRIGGER_INTERVAL` | `PT1S` | How often a micro-batch starts (ISO-8601 duration) |
| `WATERMARK_DELAY` | `PT10M` | How long to wait for late events; older ones are dropped |
| `SHUFFLE_PARTITIONS` | `6` | Partitions after the shuffle by clientIp; each holds its share of the state. Fixed once a checkpoint exists |
| `CHECKPOINT_DIR` | `checkpoints/stream-processor` | Kafka offsets and per-IP state, kept across restarts |
| `CLICKHOUSE_URL` | `jdbc:clickhouse://localhost:8123/mini_wsa` | ClickHouse database (JDBC) |
| `CLICKHOUSE_USER` / `CLICKHOUSE_PASSWORD` | `mini_wsa` / `mini_wsa` | ClickHouse credentials (the password is never logged) |
| `SPARK_MASTER` | `local[*]` | Where Spark runs |

From an IDE, run `StreamProcessorApp` with the `--add-opens` flags listed in `stream-processor/pom.xml`
(property `spark.add-opens`) as VM options. On Java 24 and newer, the JVM prints warnings about
`sun.misc.Unsafe`, which Spark's libraries still use; they're harmless.

## Storage: ClickHouse

**Choice: ClickHouse**, a columnar database built for analytics on large, append-only event data.

The workload fits it closely:

- **Events are only appended**, never updated: ClickHouse's strength.
- **Every query is an aggregation over a time range**: counts by category and action, average scores,
  top 10 attackers and paths, counts per time bucket (`toStartOfInterval`). A column store reads only the
  columns a query needs, compressed, and processes them in vectorized batches: aggregating millions of rows
  takes milliseconds to seconds.
- **The sorting key matches the queries**: `ORDER BY (config_id, timestamp, event_id)` lets the primary
  index skip everything outside the requested configuration and time range.
- **Dedup is built in**: `ReplacingMergeTree` collapses rows with the same key, the safety net for
  at-least-once delivery.
- **It scales out**: shards and replicas, with `Distributed` tables over them, for the "big data" version.
- **It's simple to run here**: one container, SQL, a JDBC driver.

**Alternatives considered**

| Option | Why not here |
|--------|--------------|
| **Spark + Delta Lake** (a lakehouse) | Akamai's real WSA works this way, according to a public Databricks case study (Kafka, about 10 GB/s, petabytes). Excellent as the system of record, but a REST API needs a low-latency query engine in front of it; too heavy for this project |
| **Apache Druid / Pinot** | Real-time OLAP, close to ClickHouse in what they do, but several services to run (brokers, historicals, controllers, ZooKeeper or similar) |
| **Elasticsearch / OpenSearch** | Great for search; heavy aggregations cost more memory and hardware, and top-N (terms) aggregations are approximate across shards |
| **Cassandra** | Fast writes, but no ad-hoc `GROUP BY`: each query shape needs its own pre-aggregated table |
| **PostgreSQL / TimescaleDB** | Easiest to start with, but scans and writes are limited to a single node at this scale |

**In production**, I'd combine the two worlds: a lakehouse (Delta Lake or Iceberg) as the system of record,
holding all history cheaply, and ClickHouse as the serving layer for recent data (with a `TTL`), behind the
APIs.

**Trade-offs to know:** ClickHouse has no transactions or unique constraints, so dedup is eventual (`FINAL`
costs some query time); it prefers few large inserts to many small ones; updates and deletes are expensive
(fine for immutable events).

**Table design** (`clickhouse/init/01-security-events.sql`)

Compose runs ClickHouse 26.8 (LTS). On its first start it runs
`clickhouse/init/01-security-events.sql`, which creates the database `mini_wsa` and the table
`security_events`: the enriched events, one row per event.

- **Engine `ReplacingMergeTree`, `ORDER BY (config_id, timestamp, event_id)`.** Rows with the same sorting key
  collapse into one when ClickHouse merges data in the background. An event that is written again has the same key,
  so duplicates disappear. Until the merge runs, queries read with `FINAL` (or `LIMIT 1 BY event_id`).
- **`PARTITION BY toYYYYMMDD(timestamp)`**: one partition per day, so time-range queries skip whole days and
  old data can be dropped cheaply. Copies of an event share its timestamp, so they're in the same partition.
- **The sorting key starts with `config_id, timestamp`**, which matches how the stats and samples APIs filter.
- **Column types:** `DateTime64(3, 'UTC')` for times (milliseconds, explicit time zone); `LowCardinality(String)`
  for columns with few distinct values (severity, category, action, attack type, hostname), stored as a
  dictionary: compact and fast to group by. They're plain strings rather than `Enum8`, so a new category needs
  no `ALTER TABLE`. Column names are `snake_case`; the stream processor maps the JSON's camelCase to them.

Query it over HTTP (local credentials `mini_wsa` / `mini_wsa`):

```bash
curl -u mini_wsa:mini_wsa 'http://localhost:8123/?database=mini_wsa' \
  --data-binary 'SELECT attack_type, count() FROM security_events FINAL GROUP BY attack_type'
```

The init script runs only when the data volume is empty. After changing it, recreate the data with
`docker compose down -v` (this deletes the stored events).

## Tests

`./mvnw verify` runs all of them (Docker must be running: the integration tests start their own Kafka and
ClickHouse with [Testcontainers](https://testcontainers.com/), using the same images as `docker-compose.yml`).

To run a part of them:

```bash
# the rules, the shared code and the generator: a few seconds, without Docker
./mvnw -pl domain,api-common,data-generator test
```

```bash
# one module and the modules it needs (here the ingest API; also query-api or stream-processor)
./mvnw -pl ingest-api -am verify
```

```bash
# one test class
./mvnw -pl domain test -Dtest=ThreatScorerTest
```

**`domain`: the rules, plain Java**

| Test | What it covers |
|------|----------------|
| `SecurityEventTest` | Domain records refuse missing required fields |
| `AttackClassifierTest` | Every category maps to its attack type; a missing category is refused |
| `ThreatScorerTest` | Every severity and action, sensitive paths (`/admin`, `/login`, both, neither, other case), the repeat-offender bonus, the lowest (10) and highest (90) scores, the cap at 100 |
| `RepeatOffenderWindowTest` | The 7th event in 10 minutes is the first repeat offender; exactly 10 minutes old counts, 10 minutes + 1 ms doesn't; same timestamps; late events; eviction; serialization; a 10,000-event burst |
| `EnrichedEventTest` | Attack type and score together; scores outside 0–100 are refused |

**`api-common`**

| Test | What it covers |
|------|----------------|
| `IsoTimestampsTest` | ISO-8601 with `Z` or an offset, converted to UTC; no zone, or a year outside 0000–9999, is refused |

**`ingest-api`: ingestion**

| Test | What it covers |
|------|----------------|
| `EnumValueTest`, `IsoTimestampTest`, `IpAddressTest` | The custom validation annotations and their edge cases |
| `EventValidatorTest` | Per-event errors with index, UTC timestamps, the 5-minute clock-skew rule, status codes, text length limits |
| `IngestControllerTest`, `IngestControllerPartialTest` | HTTP behaviour (201/400/413/415/503) with a mocked publisher |
| `KafkaEventPublisherTest` | Message key, topic and JSON format; Kafka failures and timeouts |
| `IngestKafkaIntegrationTest` | **The whole API** on a real port, publishing to a real Kafka. Checks key = clientIp, payload and `receivedAt`, 6 partitions, per-IP order, and that rejected requests publish nothing |

**`query-api`: stats, samples and time series**

| Test | What it covers |
|------|----------------|
| `EventFilterTest` | The WHERE clause every query shares: only the filters given, each value a `?` parameter in the right order, nothing without filters |
| `QueryParametersTest` | The shared parameter rules: a positive `configId`, ISO-8601 timestamps with a zone, required versus optional, `to` after `from`, exact enum names (the error lists the allowed values), whole numbers in a range with a default, every problem reported at once |
| `StatsQueryTest` | A stats query needs `from` and `to`, with `from` before `to` |
| `StatsRepositoryTest` | The stats SQL against a real ClickHouse (same init script as compose): counts and averages by category, action, attacker and path; an event stored twice counts once (`FINAL`, with merges stopped so the copy really exists); `[from, to)` edges; one configuration or all; top 10 with ties in name order; an empty range |
| `StatsControllerTest` | HTTP behaviour of `GET /v1/stats/summary` with a mocked repository: the assignment's JSON shape, rounding, `configId` omitted, offsets converted to UTC, every 400 case, 503 when ClickHouse is unreachable, and that a SQL bug isn't disguised as 503 |
| `StatsSummaryResponseTest` | Averages rounded to one decimal, half-up |
| `QueryApiWithoutClickHouseTest` | The whole query API with ClickHouse unreachable: it starts, answers 503 with `Retry-After`, liveness is `UP` and the full health shows `db` `DOWN` |
| `StatsIntegrationTest` | **The whole query API** on a real port, reading a real ClickHouse (same image and init script as compose). Checks the full JSON for one configuration (a duplicate row counted once, another configuration and an event at `to` left out, ties ordered by name), all configurations, a `+02:00` offset, the top-10 limit, an empty range and a 400 |
| `SamplesQueryTest` | Every filter is optional; `limit` 1–100, `offset` 0–10,000, `from` before `to` |
| `SamplesRepositoryTest` | The samples SQL against a real ClickHouse: every column read back into the domain `EnrichedEvent` (empty optional fields as `null`), newest first with `eventId` breaking ties, each filter and their combination, `[from, to)` with either end optional, consecutive pages covering every event once with the same total, an offset past the end, an event stored twice listed once |
| `SamplesControllerTest` | HTTP behaviour of `GET /v1/events/samples` with a mocked repository: every field in the ingest shape plus `receivedAt`, `attackType`, `threatScore`; empty optional fields left out; defaults (`limit` 20, `offset` 0); every filter passed on; each end of the range optional; every bad parameter in one 400; the bounds of `limit` and `offset`; 503 |
| `SamplesIntegrationTest` | **The whole query API** on a real port, reading a real ClickHouse: a stored event with every field over HTTP, all five filters together, paging through every event once newest first (a duplicate listed once), a `+02:00` offset, a 400 |
| `TimeSeriesQueryTest` | The bucket arithmetic without a database: rounding down on the UTC clock, how many buckets a range touches, empty buckets filled with 0, at most 1,500 buckets |
| `TimeSeriesRepositoryTest` | The time-series SQL against a real ClickHouse: counts per bucket with 0 for a quiet one, partial first and last buckets, the configuration filter, an event stored twice counted once, buckets adding up to the summary's `totalEvents` for every interval |
| `TimeSeriesControllerTest` | HTTP behaviour of `GET /v1/stats/timeseries` with a mocked repository: the exact JSON, all configurations without `configId`, required parameters, every bad parameter in one 400, too many points for the interval, 503 |
| `TimeSeriesIntegrationTest` | **The whole query API** on a real port, reading a real ClickHouse: the exact JSON with an empty bucket and a duplicate counted once, buckets on the UTC clock for a `+05:30` request, the series adding up to the summary over HTTP, a 400 |

**`stream-processor`: enrichment and storage**

| Test | What it covers |
|------|----------------|
| `RawEventParserTest` | JSON parsing on a local Spark: every field, null and missing optional fields, microsecond timestamps, messages that aren't events |
| `ScoringFunctionTest` | The per-IP function with Spark's `TestGroupState`: the 7th event gets the bonus, events sorted by time, state carried to the next batch, eviction, timeout, invalid events skipped |
| `EnrichmentPipelineTest` | The real streaming pipeline in micro-batches (JSON files as the source, an in-memory sink): per-IP state across batches, duplicates in the same and in later batches, events older than the watermark dropped |
| `EnrichedEventSchemaTest` | Every value lands in its ClickHouse column |
| `ClickHouseWriterTest` | Writes batches to a real ClickHouse (same init script as compose) and reads them back: every column, exact timestamps, nulls, a replayed batch stored once |
| `StreamProcessorConfigTest` | Defaults, environment variables, password not in `toString` |
| `EndToEndTest` | **The whole stream processor** against real Kafka and ClickHouse, with the app's real streaming query. Messages published like the API does; a retried event is stored once, the 7th event from an IP is the first with the bonus, another IP keeps its own window, and after a restart with the same checkpoint nothing is reprocessed and the window is kept |

**`data-generator`: test data**

| Test | What it covers |
|------|----------------|
| `EventGeneratorTest` | The requested count with unique ids; timestamps in order, spread over the span and never in the future; the same seed gives the same events; required fields filled; IPs valid and from reserved ranges; every category and action; DENY most common; status code from the action; some optional fields empty |
| `AttackWaveTest` | The requested share of events in waves; a wave is one IP with one rule on one path of one site, 20–150 events within 2 minutes; run through the real `RepeatOffenderWindow`, over 80% of wave events get the bonus and under 1% of background events do; wave IPs are the top 10 attackers; shares 0 and 1; a span shorter than a wave |
| `GeneratorOptionsTest` | The command line: defaults, every option, durations (`30s`, `10m`, `1h`), a clear message for each bad value, `--batch-size` at most 1,000, `--help` |
| `IngestClientTest` | Against a fake ingest API (the JDK's HTTP server): the POST itself, a 503 retried after `Retry-After`, growing waits without it, giving up after 5 attempts when nothing listens, a 400 not retried and its errors reported, a `Retry-After` capped or ignored |
| `DataGeneratorAppTest` | The whole command line in-process: 1,200 events sent once each in batches of 500/500/200 in timestamp order, batch files that are request bodies, the same seed sending the same events, exit code 1 on a rejected batch, 2 on bad options |
| `JsonTest` | The exact JSON the ingest API receives: the assignment's field names and nesting, ISO-8601 times, exact enum names, empty fields left out, no `receivedAt` |

Testcontainers is pinned to 1.21.4, because the 1.21.3 that Spring Boot manages can't talk to Docker Engine 29.

## Assumptions

Where the assignment leaves room, these are the choices made (the defaults can be changed in configuration):

- **Batches are all-or-nothing** by default: one invalid event rejects the request (400). The `PARTIAL` policy
  accepts the valid events instead.
- **The repeat-offender window uses the event `timestamp`**, not `receivedAt`, with a 10-minute grace period
  for late events (the watermark).
- **Required and optional fields** are as listed under [Validation rules](#api).
- **Ingestion is idempotent on `eventId`**: a client may resend an event, and it's counted once.
- **Processing is asynchronous**: a 201 means the events are stored in Kafka; they're enriched and visible in
  ClickHouse, and in the stats, about 1–2 seconds later.
- **Stats need a time range**: `from` and `to` are required, with `to` exclusive. `configId` is optional, and
  without it the stats cover all configurations, as the assignment says.
- **The stats range filters on the event `timestamp`**, the time of the attack, not on `receivedAt`. So do the
  samples.
- **Generated events cover the last 10 minutes by default**, the stream processor's watermark delay, and are
  sent in time order, so repeated runs are never dropped as late.
- **Time-series buckets include the empty ones** and follow the UTC clock; `interval` is required.
- **Samples filters are all optional**, as the assignment says; `limit` above 100 or `offset` above 10,000 is a
  400 rather than being lowered.

## Known limitations

- **Batches aren't atomic.** A 503 can mean "partly stored"; clients must retry (see above).
- **A failed batch may wait up to ~10 s for its 503** when Kafka is down (`delivery.timeout.ms`). Shorter
  timeouts would fail faster, but would also turn short Kafka hiccups into errors.
- **The batch size limit is checked after parsing**, so a very large body is read into memory before it's
  rejected with 413. In production, a byte limit at the server or gateway would stop it earlier.
- **Events more than 10 minutes older than the newest event seen are dropped** by the stream processor
  (the watermark). They're accepted by the API (201) but never stored. A bigger `WATERMARK_DELAY` accepts later
  events at the cost of more state. A data generator must therefore send events roughly in time order.
- **The repeat-offender bonus isn't recalculated.** It's decided when the event is processed, from the events
  of that IP seen so far. A late event counts the older ones, but doesn't change the scores already given to
  newer ones.
- **The watermark is global**, not per IP: one client sending timestamps from the future (the API allows up to
  5 minutes) moves it forward for everyone.
- **While ClickHouse is down, the stream processor restarts in a loop** (Docker's restart policy, with a growing
  delay). Nothing is lost, but a retry with backoff inside the writer would be quieter.
- **The five stats queries don't share one snapshot**: an event stored between two of them can make
  `totalEvents` and the lists differ by a few events. Fine for a dashboard that refreshes every few seconds; one
  `GROUPING SETS` query would avoid it.
- **The stats API has no caching or rate limiting.** Every request aggregates in ClickHouse; at many dashboards,
  a short cache (the same question is asked again and again) or a per-client rate limit would protect it.
- **Samples use offset pagination**, as the assignment asks: pages can shift by a few events when new ones
  arrive between two requests, and deep offsets are capped at 10,000. Keyset pagination would fix both.
- **Hourly time-series buckets start on the UTC hour**, which looks shifted in time zones with a half-hour offset. A time
  zone parameter would fix it.
- **The samples `total` and its page come from two queries**, so with events arriving they can differ slightly.
- **The data generator sends one batch at a time** (10,000 events take about a second locally); for load tests,
  parallel senders and a continuous mode with a fixed rate would be needed.
- **No authentication** on either API: every caller sees every configuration's data.
- **If Kafka is down when the ingest API starts and `raw-events` doesn't exist yet**, the topic isn't created, and
  every ingest gets 503 until the ingest API is restarted with Kafka up (auto-creation is off in Kafka).

## What I would improve with more time

1. **Authentication and authorization.** Today anyone who can reach the APIs can send events or read every
   configuration's data. Users would log in through an identity provider (such as Keycloak), and the query API would
   receive a signed token with their role and their configurations. It would only return data of those configurations,
   also when `configId` is omitted. The edge servers that send events would identify themselves with a certificate (mTLS).
2. **Monitoring.** If the stream processor stops, both APIs still answer normally, but the statistics silently get
   old. I would measure first how many events are waiting in Kafka (the lag) and how long an event takes to become
   visible in ClickHouse, with Prometheus and Grafana, and send a warning when either keeps growing.
3. **Running on several machines.** Spark, Kafka and ClickHouse each run as a single node, so losing one stops part
   of the system. I would start with Spark: the scoring is already split by `clientIp`, so its code wouldn't change,
   but the job would run on a cluster, with its checkpoint on shared storage (such as S3) and more partitions. Kafka
   and ClickHouse would keep copies of the data on several nodes.
4. **Avro instead of JSON on Kafka.** Today the domain record `SecurityEvent` is sent as JSON, and the stream processor
   repeats its fields in a hand-written Spark schema. I would make a schema-first Avro file the message contract, with a
   schema registry that rejects incompatible changes, and keep the domain model separate behind a mapper. Messages would
   be smaller, and the producer and the consumer could change on their own schedules.

## What was challenging, and how I solved it

1. **Counting each event only once.** The same event can arrive twice: a client retries after an error, or Spark repeats
   a batch after a failure. Checking for duplicates in the API wouldn't work with several instances, because a retry can
   reach a different one. So Spark drops repeated `eventId`s, ClickHouse's `ReplacingMergeTree` removes those that still
   get through, and the queries use `FINAL`, because ClickHouse removes them only later, in the background.
2. **The repeat-offender rule on a stream.** The score of an event depends on the earlier events of the same IP. Asking
   ClickHouse each time would mean one query per event, and the latest events might not be stored yet. Instead, Spark
   remembers the recent event times of each IP, sorts each IP's new events by time before scoring them, and forgets the
   old ones. A checkpoint keeps this memory across restarts.
3. **Late events.** Events don't always arrive in order, and a stream can't wait for them forever: waiting longer accepts
   more late events, but needs more memory. I chose a limit of 10 minutes (Spark's watermark), which can be configured.
   Events later than that are dropped, and a late event doesn't change the scores already given.

## One thing I learned

**ClickHouse removes duplicates later, not when they are inserted.** I expected a table that removes duplicates to work
like a unique key in a relational database, which refuses the second copy immediately. `ReplacingMergeTree` doesn't:
each insert writes a new part on disk, without searching the existing rows, and that's one of the reasons inserts are so
fast. The copies are only removed when ClickHouse merges the parts in the background, at a moment I don't control.

So a simple `count()` can be wrong for a while. That's why every query uses `FINAL`, which skips the copies while
reading, and why the tests stop the background merges: otherwise they could pass just because a merge had already run.
