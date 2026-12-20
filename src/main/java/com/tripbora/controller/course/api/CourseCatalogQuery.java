package com.tripbora.controller.course.api;

import com.tripbora.web.ApiRequest.InvalidParameter;
import org.springframework.util.MultiValueMap;

import java.util.List;
import java.util.Set;

import static com.tripbora.web.ApiRequest.positiveDecimal;
import static com.tripbora.web.ApiRequest.requiredPublicId;

/** v1 조회의 입력 형식을 검증하고 기존 목록 서비스가 받는 값으로 변환한다. */
public record CourseCatalogQuery(String kind, Long countryId, Long themeId, String sort, int page) {
    private static final String KIND = "kind";
    private static final String COUNTRY_ID = "countryId";
    private static final String THEME_ID = "themeId";
    private static final String SORT = "sort";
    private static final String PAGE = "page";
    private static final Set<String> PARAMETERS = Set.of(KIND, COUNTRY_ID, THEME_ID, SORT, PAGE);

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

    private static Long optionalPublicId(String value, String field) {
        return value == null ? null : requiredPublicId(value, field);
    }
}
