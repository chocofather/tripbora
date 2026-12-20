package com.tripbora.course.api;

import com.tripbora.controller.course.api.CourseCatalogResponse;

import java.util.List;

/** 기존 목록에서 선택 가능한 국가와 활성 테마의 공개 표시값이다. */
record CourseFilterOptionsResponse(List<Country> countries, List<CourseCatalogResponse.ThemeSummary> themes) {
    record Country(String id, String name) {}
}
