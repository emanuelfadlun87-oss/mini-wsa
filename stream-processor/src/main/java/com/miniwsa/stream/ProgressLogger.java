package com.miniwsa.stream;

import org.apache.spark.sql.streaming.StreamingQueryListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Logs one line per micro-batch that had input: how many rows it read and how long it took.
 * Spark calls a listener on the driver after each batch; counting the rows ourselves would compute the batch twice.
 */
final class ProgressLogger extends StreamingQueryListener {

    private static final Logger log = LoggerFactory.getLogger(ProgressLogger.class);

    @Override
    public void onQueryStarted(QueryStartedEvent event) {
        log.info("Query started (id {})", event.id());
    }

    @Override
    public void onQueryProgress(QueryProgressEvent event) {
        var progress = event.progress();
        // Spark also reports idle moments. Logging them would hide the useful lines.
        if (progress.numInputRows() > 0) {
            log.info("Batch {}: {} events from Kafka in {} ms, watermark {}", progress.batchId(),
                    progress.numInputRows(), progress.batchDuration(), progress.eventTime().get("watermark"));
        }
    }

    @Override
    public void onQueryTerminated(QueryTerminatedEvent event) {
        if (event.exception().isDefined()) {
            log.error("Query failed: {}", event.exception().get());
        } else {
            log.info("Query stopped");
        }
    }
}
