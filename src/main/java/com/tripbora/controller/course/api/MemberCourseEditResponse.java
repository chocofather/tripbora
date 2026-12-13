package com.tripbora.controller.course.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.util.List;

/** 소유자 편집 화면에 필요한 계약. 계정과 파일 저장소 내부 값은 제외한다. */
@JsonInclude(JsonInclude.Include.ALWAYS)
record MemberCourseEditResponse(String id, String title, String status, String contentHtml,
                                String countryId, String countryName, String coverImageUrl, List<String> themeIds,
                                List<Day> days, List<Country> countryOptions) {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Day(String id, int dayNumber, String title, List<Item> items) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Item(String destinationId, String itemType, String name, String address, BigDecimal latitude,
                BigDecimal longitude, String regionName, String locationLabel, String countryId, String countryCode,
                String countryName, String thumbnailUrl, boolean imageNoDerivatives, String startTime, String memo) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Country(String id, String name, String code, boolean domestic) {}
}
