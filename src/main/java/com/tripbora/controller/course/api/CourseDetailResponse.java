package com.tripbora.controller.course.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/** 기존 상세 렌더링에 필요한 공개 정보와 일정 표시값을 명시한다. */
@JsonInclude(JsonInclude.Include.ALWAYS)
record CourseDetailResponse(String id, String title, String kind, String authorDisplayName,
                            String summary, String contentHtml, String representativeImageUrl,
                            List<String> countryNames, String regionSummary, List<CourseCatalogResponse.ThemeSummary> themes,
                            int dayCount, String durationLabel, int views, Instant createdAt, Instant updatedAt,
                            String detailUrl, String translationUrl, List<Day> days) {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Day(int dayNumber, String title, List<Stop> items) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Stop(String destinationId, String destinationUrl, String itemType, int visitOrder, String name,
                String startTime, String memo, String shortDescription, String locationLabel, String imageUrl,
                boolean imageNoDerivatives, String googleMapsUrl) {}
}
