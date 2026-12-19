package com.miniwsa.stream.sink;

import org.apache.spark.api.java.function.VoidFunction2;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SaveMode;

/**
 * Writes each micro-batch of enriched events to the ClickHouse table {@code security_events}.
 *
 * <p>Used with {@code foreachBatch}: Spark calls it on the driver once per micro-batch, with that batch's rows as
 * an ordinary (non-streaming) Dataset, so any batch writer can be used. Here it's Spark's JDBC writer: each
 * partition of the batch opens a connection and inserts its rows in one INSERT per {@code batchsize} rows.
 *
 * <p><b>At-least-once.</b> Spark commits a batch's Kafka offsets and state to the checkpoint only after this
 * method returns. If the job dies in between, it runs the same batch again after the restart, and the rows are
 * inserted twice. That's safe: the batch is recomputed from the same offsets and state, so the rows are identical
 * (same sorting key), and ClickHouse's ReplacingMergeTree keeps one copy. Exactly-once would need a transactional
 * sink, which ClickHouse doesn't offer for this.
 */
public final class ClickHouseWriter implements VoidFunction2<Dataset<Row>, Long> {

    private static final String TABLE = "security_events";
    private static final String DRIVER = "com.clickhouse.jdbc.Driver";

    // Only strings: Spark may need to serialize this object, and an open connection can't be.
    private final String url;
    private final String user;
    private final String password;

    public ClickHouseWriter(String url, String user, String password) {
        this.url = url;
        this.user = user;
        this.password = password;
    }

    @Override
    public void call(Dataset<Row> batch, Long batchId) {
        batch.write()
                .format("jdbc")
                .option("url", url)
                .option("driver", DRIVER)
                .option("dbtable", TABLE)
                .option("user", user)
                .option("password", password)
                // ClickHouse has no transactions: don't let Spark try to use them.
                .option("isolationLevel", "NONE")
                // Rows per INSERT. ClickHouse prefers few large inserts to many small ones.
                .option("batchsize", 10_000)
                // The table exists (created by clickhouse/init); Append only inserts, it never creates or drops.
                .mode(SaveMode.Append)
                .save();
    }
}
