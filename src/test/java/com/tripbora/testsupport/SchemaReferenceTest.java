package com.tripbora.testsupport;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SchemaReferenceTest {

    private static final String REFERENCE = """
            CREATE TABLE `notes` (
              `code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
              `name` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
              `other` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
              `body` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,
              `required` text NOT NULL,
              PRIMARY KEY (`code`)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

            CREATE TABLE `notes_archive` (
              `name` varchar(99) NOT NULL
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;
            """;

    /** 테이블 기본값과 다른 문자셋·정렬은 차이로 남아야 한다. */
    @Test
    void onlyNotationThatRepeatsTheTableDefaultIsShortened() {
        assertThat(SchemaReference.normalize(REFERENCE, "notes"))
                .contains("`code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL")
                .contains("`name` varchar(20) DEFAULT NULL")
                .contains("`other` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL")
                .contains("`body` text DEFAULT NULL")
                .contains("`required` text NOT NULL,")
                .endsWith(") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;")
                .doesNotContain("varchar(99)");
    }

    @Test
    void aMissingTableIsAnError() {
        assertThatThrownBy(() -> SchemaReference.normalize(REFERENCE, "missing"))
                .isInstanceOf(AssertionError.class);
    }
}
