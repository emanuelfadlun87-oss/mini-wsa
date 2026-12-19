package com.miniwsa.generator;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes each batch to its own file, {@code batch-0001.json}, {@code batch-0002.json}, ...: one JSON array per file,
 * exactly the body of one ingest request, so a file can be sent as it is:
 * {@code curl -H 'Content-Type: application/json' --data @batch-0001.json localhost:8080/v1/events/ingest}.
 */
public final class BatchFileWriter {

    private BatchFileWriter() {
    }

    /** Creates the directory if it doesn't exist, and returns the files written, in batch order. */
    public static List<Path> write(Path directory, List<List<GeneratedEvent>> batches) {
        try {
            Files.createDirectories(directory);
            List<Path> files = new ArrayList<>(batches.size());
            for (int i = 0; i < batches.size(); i++) {
                // Four digits with leading zeros, so the files sort by name in the order they were generated.
                Path file = directory.resolve("batch-%04d.json".formatted(i + 1));
                Files.writeString(file, Json.array(batches.get(i)));
                files.add(file);
            }
            return files;
        } catch (IOException e) {
            // An unchecked exception, so callers don't need a throws clause; the main class turns it into a message.
            throw new UncheckedIOException("could not write the batch files to " + directory, e);
        }
    }
}
