package com.miniwsa.generator;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/** Reading the command line: defaults, every option, and a clear message for each mistake. */
class GeneratorOptionsTest {

    @Test
    void withoutOptionsUsesTheDefaults() {
        GeneratorOptions options = GeneratorOptions.parse();

        assertThat(options.settings()).isEqualTo(GeneratorSettings.defaults());
        assertThat(options.seed()).isNull();
        assertThat(options.batchSize()).isEqualTo(500);
        assertThat(options.url()).isEqualTo(URI.create("http://localhost:8080"));
        assertThat(options.out()).isNull();
    }

    /** Every option with a value that isn't the default. Spaces after the commas are fine. */
    @Test
    void readsEveryOption() {
        GeneratorOptions options = GeneratorOptions.parse("--count", "2500", "--span", "90s", "--configs", "1, 2,3",
                "--wave-share", "0.25", "--seed", "-7", "--batch-size", "1000", "--url", "http://ingest-api:8080",
                "--out", "generated");

        assertThat(options.settings()).isEqualTo(
                new GeneratorSettings(2500, Duration.ofSeconds(90), List.of(1L, 2L, 3L), 0.25));
        assertThat(options.seed()).isEqualTo(-7);
        assertThat(options.batchSize()).isEqualTo(1000);
        assertThat(options.url()).isEqualTo(URI.create("http://ingest-api:8080"));
        assertThat(options.out()).isEqualTo(Path.of("generated"));
    }

    @ParameterizedTest
    @CsvSource({"30s, PT30S", "10m, PT10M", "2h, PT2H"})
    void readsDurationsInSecondsMinutesOrHours(String value, Duration expected) {
        assertThat(GeneratorOptions.parse("--span", value).settings().span()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "--colour|red|unknown option --colour",
            "--count|0|--count must be a whole number of at least 1, got 0",
            "--count|lots|--count must be a whole number of at least 1, got lots",
            "--span|10|--span must be like 30s, 10m or 1h, got 10",
            "--span|0m|--span must be like 30s, 10m or 1h, got 0m",
            "--configs|1,x|--configs must be positive numbers separated by commas, got 1,x",
            "--wave-share|1.5|--wave-share must be a number from 0 to 1, got 1.5",
            "--batch-size|1001|--batch-size must be at most 1000 (the ingest API's limit per request)",
            "--url|ftp://host|--url must be an http(s) URL like http://localhost:8080, got ftp://host",
            "--seed|1.5|--seed must be a whole number, got 1.5"})
    void rejectsBadOptionsWithAClearMessage(String name, String value, String message) {
        assertThatIllegalArgumentException().isThrownBy(() -> GeneratorOptions.parse(name, value))
                .withMessage(message);
    }

    /** docker compose passes --url first and the user's options after it, so a user's --url must win. */
    @Test
    void whenAnOptionIsGivenTwiceTheLastOneWins() {
        GeneratorOptions options = GeneratorOptions.parse("--url", "http://ingest-api:8080", "--count", "5",
                "--url", "http://other:9090");

        assertThat(options.url()).isEqualTo(URI.create("http://other:9090"));
    }

    @Test
    void anOptionWithoutAValueIsAnError() {
        assertThatIllegalArgumentException().isThrownBy(() -> GeneratorOptions.parse("--count", "5", "--seed"))
                .withMessage("--seed needs a value");
    }

    /** Help wins over any other option. */
    @Test
    void recognisesAskingForHelp() {
        assertThat(GeneratorOptions.wantsHelp("--count", "5", "--help")).isTrue();
        assertThat(GeneratorOptions.wantsHelp("-h")).isTrue();
        assertThat(GeneratorOptions.wantsHelp("--count", "5")).isFalse();
    }
}
