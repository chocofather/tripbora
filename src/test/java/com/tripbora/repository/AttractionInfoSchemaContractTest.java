package com.tripbora.repository;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static com.tripbora.testsupport.SchemaReference.table;
import static org.assertj.core.api.Assertions.assertThat;

class AttractionInfoSchemaContractTest {

    @Test
    void attractionNaturalLanguageColumnsMatchTheTourApiStorageContract() throws IOException {
        String attractionInfo = table("attraction_info");

        assertThat(attractionInfo)
                .contains("`closed_days` varchar(500) DEFAULT NULL")
                .contains("`opening_hours` varchar(1000) DEFAULT NULL")
                .contains("`admission_fee` text DEFAULT NULL")
                .contains("`contact_number` varchar(255) DEFAULT NULL")
                .contains("`homepage_url` varchar(255) DEFAULT NULL")
                .contains("`guide` text DEFAULT NULL");
    }

    @Test
    void activityAndShopAutofillColumnsUseTheSameNaturalLanguageCapacity() throws IOException {
        String activityInfo = table("activity_info");
        String shopInfo = table("shop_info");

        assertThat(activityInfo)
                .contains("`opening_hours` varchar(1000) DEFAULT NULL")
                .contains("`admission_fee` text DEFAULT NULL")
                .contains("`contact_number` varchar(255) DEFAULT NULL")
                .contains("`homepage_url` varchar(255) DEFAULT NULL")
                .contains("`guide` text DEFAULT NULL");
        assertThat(shopInfo)
                .contains("`closed_days` varchar(500) DEFAULT NULL")
                .contains("`opening_hours` varchar(1000) DEFAULT NULL")
                .contains("`contact_number` varchar(255) DEFAULT NULL")
                .contains("`homepage_url` varchar(255) DEFAULT NULL")
                .contains("`guide` text DEFAULT NULL");
    }

    @Test
    void attractionTranslationsMatchTheLiveDatabaseContract() throws IOException {
        String translations = table("attraction_info_translations");

        assertThat(translations)
                .contains("`id` bigint NOT NULL AUTO_INCREMENT")
                .contains("`destination_id` bigint NOT NULL")
                .contains("`language_code` varchar(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL")
                .contains("`closed_days` varchar(500) DEFAULT NULL")
                .contains("`opening_hours` varchar(1000) DEFAULT NULL")
                .contains("`admission_fee` text DEFAULT NULL")
                .contains("`guide` text DEFAULT NULL")
                // 키 이름은 실제 DB 덤프의 것이다. 묶는 컬럼과 순서는 그대로다.
                .contains("UNIQUE KEY `uk_attraction_info_translation` (`destination_id`,`language_code`)")
                .contains("KEY `idx_attraction_info_translation_locale` (`language_code`,`destination_id`)")
                .contains("FOREIGN KEY (`destination_id`) REFERENCES `attraction_info` (`destination_id`) ON DELETE CASCADE")
                .contains(
                ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;");
    }
}
