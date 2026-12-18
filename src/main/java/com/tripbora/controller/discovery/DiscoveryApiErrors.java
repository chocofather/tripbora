package com.tripbora.controller.discovery;

import com.tripbora.controller.course.api.CourseApiProblem;
import com.tripbora.controller.course.api.CourseCatalogQuery;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

/** 검색어 원문과 내부 예외를 오류 응답에 포함하지 않는다. */
@Slf4j
@RestControllerAdvice(assignableTypes = DiscoveryApiController.class)
class DiscoveryApiErrors {
    @ExceptionHandler({CourseCatalogQuery.InvalidParameter.class, ResponseStatusException.class})
    ResponseEntity<CourseApiProblem> invalidRequest(RuntimeException error) {
        if (error instanceof ResponseStatusException status && status.getStatusCode().value() != 400) {
            return failed(error);
        }
        return CourseApiProblem.response(CACHE_CONTROL, HttpStatus.BAD_REQUEST,
                "지원하지 않거나 중복된 검색 조건입니다.", "INVALID_INPUT", null);
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<CourseApiProblem> failed(RuntimeException error) {
        if (error instanceof AuthenticationException || error instanceof AccessDeniedException) throw error;
        log.error("공개 탐색 API 실패 ({}).", error.getClass().getSimpleName());
        return CourseApiProblem.response(CACHE_CONTROL, HttpStatus.INTERNAL_SERVER_ERROR,
                "서버 오류", "INTERNAL_ERROR", null);
    }
}
