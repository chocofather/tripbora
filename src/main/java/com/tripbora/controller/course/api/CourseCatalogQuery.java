package com.tripbora.controller.course.api;

import org.springframework.util.MultiValueMap;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** v1 조회의 입력 형식을 검증하고 기존 목록 서비스가 받는 값으로 변환한다. */
public record CourseCatalogQuery(String kind, Long countryId, Long themeId, String sort, int page) {
    private static final String KIND = "kind";
    private static final String COUNTRY_ID = "countryId";
    private static final String THEME_ID = "themeId";
    private static final String SORT = "sort";
    private static final String PAGE = "page";
    private static final Set<String> PARAMETERS = Set.of(KIND, COUNTRY_ID, THEME_ID, SORT, PAGE);
    private static final Pattern DECIMAL = Pattern.compile("[0-9]+");

    /** 공개 코스 목록 요청의 필터와 페이지를 파싱한다. */
    public static CourseCatalogQuery parse(MultiValueMap<String, String> parameters) {
        parameters.forEach((name, values) -> validateParameter(PARAMETERS, name, values));
        String kind = parameters.getOrDefault(KIND, List.of("OFFICIAL")).get(0);
        if (!"OFFICIAL".equals(kind) && !"TRAVELER".equals(kind)) {
            throw new InvalidParameter(KIND, "INVALID_VALUE");
        }
        String sort = parameters.getOrDefault(SORT, List.of("latest")).get(0);
        if (!"latest".equals(sort) && !"views".equals(sort)) {
            throw new InvalidParameter(SORT, "INVALID_VALUE");
        }
        String page = parameters.getOrDefault(PAGE, List.of("1")).get(0);
        return new CourseCatalogQuery(kind, optionalPublicId(parameters.getFirst(COUNTRY_ID), COUNTRY_ID),
                optionalPublicId(parameters.getFirst(THEME_ID), THEME_ID), sort,
                (int) positiveDecimal(page, Integer.MAX_VALUE, PAGE));
    }

    private static void validateParameter(Set<String> allowed, String name, List<String> values) {
        if (!allowed.contains(name)) {
            throw new InvalidParameter("query", "UNKNOWN_PARAMETER");
        }
        if (values.size() != 1) {
            throw new InvalidParameter(name, "DUPLICATE_PARAMETER");
        }
        if (values.get(0).isBlank()) {
            throw new InvalidParameter(name, "INVALID_VALUE");
        }
    }

    static int memberPage(MultiValueMap<String, String> parameters) {
        parameters.forEach((name, values) -> validateParameter(Set.of(PAGE), name, values));
        return (int) positiveDecimal(parameters.getOrDefault(PAGE, List.of("1")).get(0), Integer.MAX_VALUE, PAGE);
    }

    public static void rejectQueryParameters(MultiValueMap<String, String> parameters) {
        if (!parameters.isEmpty()) {
            throw new InvalidParameter("query", "UNKNOWN_PARAMETER");
        }
    }

    private static Long optionalPublicId(String value, String field) {
        return value == null ? null : requiredPublicId(value, field);
    }

    public static long requiredPublicId(String value, String field) {
        if (value.startsWith("0")) {
            throw new InvalidParameter(field, "INVALID_VALUE");
        }
        return positiveDecimal(value, Long.MAX_VALUE, field);
    }

    private static long positiveDecimal(String value, long maximum, String field) {
        if (DECIMAL.matcher(value).matches()) {
            try {
                long number = Long.parseLong(value);
                if (number > 0 && number <= maximum) {
                    return number;
                }
            } catch (NumberFormatException ignored) {
                // Long 범위를 넘는 값도 다른 입력 오류와 같은 형식으로 응답한다.
            }
        }
        throw new InvalidParameter(field, "INVALID_VALUE");
    }

    public static final class InvalidParameter extends RuntimeException {
        final String field;
        final String code;

        private InvalidParameter(String field, String code) {
            this.field = field;
            this.code = code;
        }

        public String field() { return field; }

        public String code() { return code; }
    }
}
