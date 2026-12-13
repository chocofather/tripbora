package com.tripbora.controller.course.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;
import java.util.List;

/** 내 코스, 댓글 활동, 북마크에 쓰는 허용 목록 DTO. */
record MemberCourseActivityResponse<T>(List<T> items, Paging paging) {
    record Paging(int page, int pageSize, int totalItems, int totalPages) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Course(String id, String title, String createdAt, int views, int commentCount,
                  List<CourseCatalogResponse.ThemeSummary> themes, String detailUrl) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Bookmark(String courseId, String title, String authorDisplayName, LocalDateTime createdAt,
                    Long views, String detailUrl) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Comment(String id, String contentPreview, LocalDateTime createdAt, boolean reply,
                   String courseId, String courseTitle, String courseUrl) {}
}
