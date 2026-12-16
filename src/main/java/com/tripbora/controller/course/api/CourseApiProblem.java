package com.tripbora.controller.course.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.List;

/** 코스 API에서 사용하는 공통 오류 형식. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CourseApiProblem(String type, String title, int status, String code, List<Violation> violations) {
    public record Violation(String field, String code) {}

    public static ResponseEntity<CourseApiProblem> response(CacheControl cache, HttpStatus status, String title,
                                                     String code, List<Violation> violations) {
        return ResponseEntity.status(status).cacheControl(cache)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new CourseApiProblem("about:blank", title, status.value(), code, violations));
    }
}
