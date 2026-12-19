-- Enriched security events, written by the stream processor and read by the stats and samples APIs.
-- Runs once, when the ClickHouse container starts with an empty data volume.

CREATE DATABASE IF NOT EXISTS mini_wsa;

CREATE TABLE IF NOT EXISTS mini_wsa.security_events
(
    -- Types used below: DateTime64(3) is a time with milliseconds. Nullable is for the optional fields.
    -- LowCardinality stores each distinct text once plus a small number per row: good for columns with few
    -- different values.
    -- the event as ingested
    event_id      String,
    timestamp     DateTime64(3, 'UTC'),            -- when it happened at the edge
    received_at   DateTime64(3, 'UTC'),            -- when the ingest API received it
    config_id     UInt64,
    policy_id     Nullable(String),
    client_ip     String,
    hostname      LowCardinality(String),
    path          String,
    method        LowCardinality(String),
    status_code   Nullable(UInt16),                -- the ingest API only accepts 100 to 599
    user_agent    Nullable(String),
    rule_id       LowCardinality(String),
    rule_name     LowCardinality(Nullable(String)),
    rule_message  Nullable(String),
    severity      LowCardinality(String),          -- CRITICAL, HIGH, MEDIUM, LOW
    category      LowCardinality(String),          -- INJECTION, XSS, ...
    action        LowCardinality(String),          -- DENY, ALERT, MONITOR
    country       LowCardinality(Nullable(String)),
    city          Nullable(String),
    request_size  Nullable(UInt64),
    response_size Nullable(UInt64),

    -- added by the stream processor
    attack_type   LowCardinality(String),          -- e.g. 'SQL/Command Injection'
    threat_score  UInt8                            -- 0 to 100
)
-- ReplacingMergeTree removes rows with the same sorting key (ORDER BY) when it merges data parts in the
-- background. A retried or reprocessed event has the same config_id, timestamp and event_id, so its copies
-- collapse into one. Merges happen at an unknown time, so queries that must not double-count read with
-- FINAL (or LIMIT 1 BY event_id), limited to the time range they need.
ENGINE = ReplacingMergeTree
-- One partition per day: time-range queries skip whole days, and old days can be dropped cheaply.
-- Copies of an event share its timestamp, so they're always in the same partition (merges never cross partitions).
PARTITION BY toYYYYMMDD(timestamp)
-- The primary index follows this order: queries filtering by config_id and a time range (stats, samples)
-- read only the matching ranges. event_id comes last only to make the key unique per event.
ORDER BY (config_id, timestamp, event_id);
