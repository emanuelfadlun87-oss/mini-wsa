package com.miniwsa.domain.enrichment;

import com.miniwsa.domain.Category;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

/** The table that turns a category into a readable attack type. */
class AttackClassifierTest {

    /** The table from the assignment, word for word. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            INJECTION          | SQL/Command Injection
            XSS                | Cross-Site Scripting
            PROTOCOL_VIOLATION | Protocol Anomaly
            DATA_LEAKAGE       | Data Exfiltration
            BOT                | Bot Activity
            DOS                | Denial of Service
            RATE_LIMIT         | Rate Limiting
            """)
    void mapsEachCategoryToItsAttackType(Category category, String attackType) {
        assertThat(AttackClassifier.attackType(category)).isEqualTo(attackType);
    }

    /** Runs once per enum value, so a category added later is covered without changing the test. */
    @ParameterizedTest
    @EnumSource(Category.class)
    void everyCategoryHasAnAttackType(Category category) {
        assertThat(AttackClassifier.attackType(category)).isNotBlank();
    }

    @Test
    void rejectsNullCategory() {
        assertThatNullPointerException()
                .isThrownBy(() -> AttackClassifier.attackType(null))
                .withMessage("category is required");
    }
}
