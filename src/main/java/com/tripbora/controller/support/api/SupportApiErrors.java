package com.tripbora.controller.support.api;

import com.tripbora.controller.course.api.CourseApiProblem;
import com.tripbora.controller.course.api.CourseCatalogQuery;
import com.tripbora.service.faq.FaqCategoryInUseException;
import com.tripbora.service.faq.FaqValidationException;
import com.tripbora.service.inquiry.InquiryEditConflictException;
import com.tripbora.service.inquiry.InquiryValidationException;
import com.tripbora.service.notice.NoticeValidationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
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

/** 개인 문의 원문이나 내부 예외를 노출하지 않고 기존 입력 오류와 상태 충돌을 전달한다. */
@Slf4j
@RestControllerAdvice(assignableTypes = {
        PublicSupportApiController.class, MemberInquiryApiController.class, AdminSupportApiController.class})
@RequiredArgsConstructor
class SupportApiErrors {
    private final MessageSource messages;

    @ExceptionHandler(CourseCatalogQuery.InvalidParameter.class)
    ResponseEntity<CourseApiProblem> parameter(CourseCatalogQuery.InvalidParameter error) {
        return validation(error.field(), "요청 값을 확인해 주세요.", error.code());
    }

    @ExceptionHandler(NoticeValidationException.class)
    ResponseEntity<CourseApiProblem> notice(NoticeValidationException error) {
        return validation(error.getField(), error.getMessage(), "INVALID_VALUE");
    }

    @ExceptionHandler(FaqValidationException.class)
    ResponseEntity<CourseApiProblem> faq(FaqValidationException error) {
        return validation(error.getField(), error.getMessage(), "INVALID_VALUE");
    }

    @ExceptionHandler(FaqCategoryInUseException.class)
    ResponseEntity<CourseApiProblem> categoryInUse() {
        return problem(HttpStatus.CONFLICT, "사용 중인 FAQ 카테고리입니다.", "FAQ_CATEGORY_IN_USE");
    }

    @ExceptionHandler(InquiryValidationException.class)
    ResponseEntity<CourseApiProblem> inquiry(InquiryValidationException error) {
        var title = message(error.getMessageCode(), error.getMessageArgs(), error.getMessage());
        if (error.getField() == null && error.getMessageCode() == null) {
            return problem(HttpStatus.CONFLICT, title, "INQUIRY_STATE_CONFLICT");
        }
        return validation(error.getField(), title, "INVALID_VALUE");
    }

    @ExceptionHandler(InquiryEditConflictException.class)
    ResponseEntity<CourseApiProblem> inquiryEdit(InquiryEditConflictException error) {
        return problem(HttpStatus.CONFLICT, message(error.getMessageCode(), null, error.getMessage()),
                "INQUIRY_STATE_CONFLICT");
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
        log.error("고객지원 API 실패 ({}).", error.getClass().getSimpleName());
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류", "INTERNAL_ERROR");
    }

    private String message(String code, Object[] arguments, String fallback) {
        return code == null ? fallback : messages.getMessage(code, arguments, fallback, LocaleContextHolder.getLocale());
    }

    private static ResponseEntity<CourseApiProblem> validation(String field, String title, String code) {
        var violations = field == null ? null : List.of(new CourseApiProblem.Violation(field, code));
        return CourseApiProblem.response(CACHE_CONTROL, HttpStatus.BAD_REQUEST, title, "INVALID_INPUT", violations);
    }

    private static ResponseEntity<CourseApiProblem> problem(HttpStatus status, String title, String code) {
        return CourseApiProblem.response(CACHE_CONTROL, status, title, code, null);
    }
}
