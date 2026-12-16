package com.tripbora.controller.admin.api;

import com.tripbora.controller.course.api.CourseApiProblem;
import com.tripbora.controller.course.api.CourseCatalogQuery;
import com.tripbora.service.moderation.ModerationValidationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

@Slf4j
@RestControllerAdvice(assignableTypes = {AdminOfficialCourseController.class, AdminCourseModerationController.class})
class AdminCourseApiErrors {
    @ExceptionHandler(CourseCatalogQuery.InvalidParameter.class)
    ResponseEntity<CourseApiProblem> invalidParameter(CourseCatalogQuery.InvalidParameter error) {
        return CourseApiProblem.response(CACHE_CONTROL, HttpStatus.BAD_REQUEST, "잘못된 요청입니다.", "INVALID_INPUT",
                List.of(new CourseApiProblem.Violation(error.field(), error.code())));
    }

    @ExceptionHandler(ModerationValidationException.class)
    ResponseEntity<CourseApiProblem> invalidModeration(ModerationValidationException error) {
        return problem(HttpStatus.BAD_REQUEST, error.getMessage(), "INVALID_INPUT");
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<CourseApiProblem> rejected(ResponseStatusException error) {
        return switch (error.getStatusCode().value()) {
            case 400 -> problem(HttpStatus.BAD_REQUEST, error.getReason(), "INVALID_INPUT");
            case 403 -> problem(HttpStatus.FORBIDDEN, "접근 권한이 없습니다.", "FORBIDDEN");
            case 404 -> problem(HttpStatus.NOT_FOUND, "공식 코스를 찾을 수 없습니다.", "NOT_FOUND");
            case 415 -> unsupportedMedia();
            default -> failed(error);
        };
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<CourseApiProblem> invalidBody() {
        return problem(HttpStatus.BAD_REQUEST, "JSON 요청 본문을 확인해 주세요.", "INVALID_INPUT");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<CourseApiProblem> unsupportedMedia() {
        return problem(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "지원하지 않는 요청 형식입니다.", "UNSUPPORTED_MEDIA_TYPE");
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<CourseApiProblem> failed(RuntimeException error) {
        if (error instanceof AuthenticationException || error instanceof AccessDeniedException) throw error;
        log.error("관리자 코스 API 실패 ({}).", error.getClass().getSimpleName());
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류", "INTERNAL_ERROR");
    }

    private static ResponseEntity<CourseApiProblem> problem(HttpStatus status, String title, String code) {
        return CourseApiProblem.response(CACHE_CONTROL, status, title, code, null);
    }
}
