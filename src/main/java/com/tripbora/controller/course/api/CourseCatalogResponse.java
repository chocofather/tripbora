package com.tripbora.controller.course.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tripbora.dto.CourseThemeDto;

import java.util.List;

/** 공개 목록 계약에 명시된 표시 필드만 반환한다. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record CourseCatalogResponse(List<CourseSummary> items, Paging paging, Filters filters) {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record CourseSummary(String id, String title, String kind, String authorDisplayName,
                                String representativeImageUrl, boolean imageNoDerivatives,
                                List<String> countryNames, String regionSummary, List<ThemeSummary> themes,
                                Integer dayCount, String durationLabel, int views, String detailUrl) {}

    public record ThemeSummary(String id, String code, String name) {
        public static ThemeSummary from(CourseThemeDto theme) {
            return new ThemeSummary(theme.getId() == null ? null : theme.getId().toString(), theme.getCode(), theme.getName());
        }
    }

    public record Paging(int requestedPage, int page, int pageSize, int totalItems, int totalPages) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Filters(String kind, String countryId, String themeId, String sort) {}
}
