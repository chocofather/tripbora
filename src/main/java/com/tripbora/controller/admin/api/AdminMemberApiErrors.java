package com.tripbora.controller.admin.api;

import com.tripbora.controller.course.api.CourseApiProblem;
import com.tripbora.controller.course.api.CourseCatalogQuery;
import com.tripbora.service.user.AppealValidationException;
import com.tripbora.service.user.SanctionValidationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

/** 입력값이나 내부 예외가 관리자 JSON 오류에 노출되지 않도록 한다. */
@Slf4j
@RestControllerAdvice(assignableTypes = AdminMemberOperationsApiController.class)
class AdminMemberApiErrors {
    @ExceptionHandler(SanctionValidationException.class)
    ResponseEntity<CourseApiProblem> sanction(SanctionValidationException error) {
        return validation(error.getField(), error.getMessage(), "SANCTION_STATE_CONFLICT");
    }

    @ExceptionHandler(AppealValidationException.class)
    ResponseEntity<CourseApiProblem> appeal(AppealValidationException error) {
        return validation(error.getField(), error.getMessage(), "APPEAL_STATE_CONFLICT");
    }

    @ExceptionHandler(CourseCatalogQuery.InvalidParameter.class)
    ResponseEntity<CourseApiProblem> parameter(CourseCatalogQuery.InvalidParameter error) {
        return validation(error.field(), "식별자를 확인해 주세요.", "INVALID_INPUT");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<CourseApiProblem> body() {
        return problem(HttpStatus.BAD_REQUEST, "JSON 요청 본문을 확인해 주세요.", "INVALID_INPUT");
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<CourseApiProblem> status(ResponseStatusException error) {
        return switch (error.getStatusCode().value()) {
            case 400 -> problem(HttpStatus.BAD_REQUEST, error.getReason(), "INVALID_INPUT");
            case 404 -> problem(HttpStatus.NOT_FOUND, "대상을 찾을 수 없습니다.", "NOT_FOUND");
            case 415 -> problem(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "지원하지 않는 요청 형식입니다.",
                    "UNSUPPORTED_MEDIA_TYPE");
            default -> failure(error);
        };
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<CourseApiProblem> failure(RuntimeException error) {
        if (error instanceof AuthenticationException || error instanceof AccessDeniedException) throw error;
        log.error("관리자 회원 운영 API 실패 ({}).", error.getClass().getSimpleName());
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류", "INTERNAL_ERROR");
    }

    private static ResponseEntity<CourseApiProblem> validation(String field, String title, String conflictCode) {
        if (field == null) return problem(HttpStatus.CONFLICT, title, conflictCode);
        return CourseApiProblem.response(CACHE_CONTROL, HttpStatus.BAD_REQUEST, title, "INVALID_INPUT",
                List.of(new CourseApiProblem.Violation(field, "INVALID_VALUE")));
    }

    private static ResponseEntity<CourseApiProblem> problem(HttpStatus status, String title, String code) {
        return CourseApiProblem.response(CACHE_CONTROL, status, title, code, null);
    }
}
