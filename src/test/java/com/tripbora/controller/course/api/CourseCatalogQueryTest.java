package com.tripbora.controller.course.api;

import com.tripbora.web.ApiRequest;
import org.junit.jupiter.api.Test;
import org.springframework.util.LinkedMultiValueMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CourseCatalogQueryTest {
    @Test
    void absentParametersUseTheCatalogDefaults() {
        assertThat(CourseCatalogQuery.parse(new LinkedMultiValueMap<>()))
                .isEqualTo(new CourseCatalogQuery("OFFICIAL", null, null, "latest", 1));
    }

    @Test
    void acceptsMaximumIdsWithoutNarrowingAndKeepsBothFilters() {
        var parameters = new LinkedMultiValueMap<String, String>();
        parameters.add("countryId", "9007199254740993");
        parameters.add("themeId", Long.toString(Long.MAX_VALUE));

        assertThat(CourseCatalogQuery.parse(parameters))
                .isEqualTo(new CourseCatalogQuery("OFFICIAL", 9007199254740993L, Long.MAX_VALUE, "latest", 1));
    }

    @Test
    void repeatedKnownParameterIsDistinguishedFromAnInvalidValue() {
        var parameters = new LinkedMultiValueMap<String, String>();
        parameters.add("sort", "latest");
        parameters.add("sort", "views");

        assertThatThrownBy(() -> CourseCatalogQuery.parse(parameters))
                .isInstanceOfSatisfying(ApiRequest.InvalidParameter.class, error -> {
                    assertThat(error.field()).isEqualTo("sort");
                    assertThat(error.code()).isEqualTo("DUPLICATE_PARAMETER");
                });
    }

    @Test
    void unknownParameterNameIsNotReflectedInTheViolation() {
        var parameters = new LinkedMultiValueMap<String, String>();
        parameters.add("untrusted-name", "value");

        assertThatThrownBy(() -> CourseCatalogQuery.parse(parameters))
                .isInstanceOfSatisfying(ApiRequest.InvalidParameter.class, error -> {
                    assertThat(error.field()).isEqualTo("query");
                    assertThat(error.code()).isEqualTo("UNKNOWN_PARAMETER");
                });
    }
}
