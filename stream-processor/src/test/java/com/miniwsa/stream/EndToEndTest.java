package com.miniwsa.stream;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.streaming.StreamingQuery;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The whole stream processor against real Kafka and ClickHouse (Testcontainers, the same images as compose).
 *
 * <p>The test publishes messages to {@code raw-events} the way the ingest API does (key = clientIp, value = the
 * event's JSON), starts the app's real streaming query ({@link StreamProcessorApp#start}), and checks the rows in
 * ClickHouse. {@code processAllAvailable()} waits until Spark has processed everything in Kafka.
 */
@Testcontainers
class EndToEndTest {

    private static final String TOPIC = "raw-events";
    private static final String IP = "203.0.113.42";
    private static final Instant T0 = Instant.parse("2026-05-20T14:00:00Z");

    @Container
    static final KafkaContainer kafka = new KafkaContainer("apache/kafka:3.8.0");

    @Container
    static final GenericContainer<?> clickHouse = ClickHouseTestSupport.container();

    /** A temporary folder that JUnit deletes at the end. Both runs of the query use it, like a restarted container. */
    @TempDir
    static Path checkpointDir;

    private static StreamProcessorConfig config;
    private static SparkSession spark;
    private static KafkaProducer<String, String> producer;

    /** Prepares what the job needs: the topic, a producer that plays the ingest API, and a Spark session. */
    @BeforeAll
    static void start() throws Exception {
        try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()))) {
            // Like the API's topic: 6 partitions, so the test also covers the shuffle of several partitions.
            admin.createTopics(List.of(new NewTopic(TOPIC, 6, (short) 1))).all().get();
        }
        Properties producerConfig = new Properties();
        producerConfig.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        producerConfig.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        producerConfig.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        producer = new KafkaProducer<>(producerConfig);

        config = StreamProcessorConfig.fromEnvironment(Map.of(
                "SPARK_MASTER", "local[2]",
                "KAFKA_BOOTSTRAP_SERVERS", kafka.getBootstrapServers(),
                "SHUFFLE_PARTITIONS", "3",
                "TRIGGER_INTERVAL", "PT0.5S",
                "CHECKPOINT_DIR", checkpointDir.resolve("checkpoint").toString(),
                "CLICKHOUSE_URL", ClickHouseTestSupport.jdbcUrl(clickHouse)));
        spark = StreamProcessorApp.createSession(config);
    }

    @AfterAll
    static void stop() {
        producer.close();
        spark.stop();
    }

    @Test
    void enrichesEventsFromKafkaIntoClickHouseAndSurvivesARestart() throws Exception {
        // 7 events from one IP, one per minute, plus a retry of the 3rd (as a client would after a 503).
        for (int i = 1; i <= 7; i++) {
            publish("evt-" + i, IP, T0.plus(Duration.ofMinutes(i)), i == 1 ? "/login" : "/search");
        }
        publish("evt-3", IP, T0.plus(Duration.ofMinutes(3)), "/search");
        publish("other-1", "198.51.100.7", T0.plus(Duration.ofMinutes(1)), "/search");

        StreamingQuery query = StreamProcessorApp.start(spark, config);
        query.processAllAvailable();
        query.stop();

        // The duplicate is stored once; the 7th event is the first with the repeat-offender bonus;
        // the other IP has its own window. HIGH + ALERT = 40, /login +15, repeat offender +15.
        assertThat(scores()).containsExactlyEntriesOf(ordered(
                "evt-1", 55, "evt-2", 40, "evt-3", 40, "evt-4", 40, "evt-5", 40, "evt-6", 40, "evt-7", 55,
                "other-1", 40));
        assertThat(ClickHouseTestSupport.queryLong(clickHouse, "SELECT count() FROM security_events"))
                .as("no duplicate row at all, even before ClickHouse merges")
                .isEqualTo(8);

        // Restart with the same checkpoint: Spark continues after the last processed offsets, with the IP's
        // window restored from the state, so the 8th event is a repeat offender too.
        publish("evt-8", IP, T0.plus(Duration.ofMinutes(8)), "/search");
        StreamingQuery restarted = StreamProcessorApp.start(spark, config);
        restarted.processAllAvailable();
        restarted.stop();

        assertThat(scores()).containsEntry("evt-8", 55).hasSize(9);
        assertThat(ClickHouseTestSupport.queryLong(clickHouse, "SELECT count() FROM security_events"))
                .as("the first 8 events were not processed again")
                .isEqualTo(9);
    }

    /** The message the API publishes: key = clientIp, value = the event as JSON. */
    private static void publish(String eventId, String clientIp, Instant timestamp, String path) throws Exception {
        String json = TestEvents.json(eventId, clientIp, timestamp, "HIGH", "ALERT", path);
        producer.send(new ProducerRecord<>(TOPIC, clientIp, json)).get();
    }

    /** Event id to score, for every event in ClickHouse. */
    private static Map<String, Integer> scores() throws Exception {
        Map<String, Integer> scores = new LinkedHashMap<>();
        try (Connection connection = ClickHouseTestSupport.connect(clickHouse);
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(
                     "SELECT event_id, threat_score FROM security_events FINAL ORDER BY event_id")) {
            while (rows.next()) {
                scores.put(rows.getString(1), rows.getInt(2));
            }
        }
        return scores;
    }

    /** A map that keeps its order, from a list of key, value, key, value (Map.of doesn't keep it). */
    private static Map<String, Integer> ordered(Object... keysAndValues) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], (Integer) keysAndValues[i + 1]);
        }
        return map;
    }
}
