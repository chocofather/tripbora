package com.tripbora.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.List;

/** v1 API의 공통 오류 응답과 필드별 검증 결과. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiProblem(String type, String title, int status, String code, List<Violation> violations) {
    public record Violation(String field, String code) {}

    public static ResponseEntity<ApiProblem> response(CacheControl cache, HttpStatus status, String title,
                                                      String code, List<Violation> violations) {
        return ResponseEntity.status(status).cacheControl(cache)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new ApiProblem("about:blank", title, status.value(), code, violations));
    }
}
