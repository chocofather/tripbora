package com.tripbora.controller.user.api;

import com.tripbora.identity.contract.TooManyAccountRequestsException;
import com.tripbora.service.user.AccountValidationException;
import com.tripbora.service.user.ProfileValidationException;
import com.tripbora.service.user.RegistrationValidationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

/** 비밀번호·이메일·파일 경로와 검증 예외 원문을 오류 응답에서 제외한다. */
@RestControllerAdvice(assignableTypes = {AccountAccessApiController.class, MemberProfileApiController.class,
        MemberAccountApiController.class})
public class AccountApiErrors {
    record Problem(String type, String title, int status, String code, List<Violation> violations) {}
    record Violation(String field, String code) {}

    static class FormInvalid extends RuntimeException {
        private final List<String> fields;

        FormInvalid(List<String> fields) {
            this.fields = fields;
        }
    }

    static class ReauthenticationRequired extends RuntimeException {
        private final String code;

        ReauthenticationRequired(String code) {
            this.code = code;
        }
    }

    @ExceptionHandler(FormInvalid.class)
    ResponseEntity<Problem> form(FormInvalid error) {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_INPUT",
                error.fields.stream().map(field -> new Violation(field, "INVALID_VALUE")).toList());
    }

    @ExceptionHandler(RegistrationValidationException.class)
    ResponseEntity<Problem> registration(RegistrationValidationException error) {
        return field(error.getField(), error.getMessageCode());
    }

    @ExceptionHandler(ProfileValidationException.class)
    ResponseEntity<Problem> profile(ProfileValidationException error) {
        return field(error.getField(), error.getMessageCode());
    }

    @ExceptionHandler(AccountValidationException.class)
    ResponseEntity<Problem> account(AccountValidationException error) {
        return field(error.getField(), error.getMessageCode());
    }

    @ExceptionHandler(ReauthenticationRequired.class)
    ResponseEntity<Problem> reauthentication(ReauthenticationRequired error) {
        return problem(HttpStatus.FORBIDDEN, error.code, List.of());
    }

    @ExceptionHandler(TooManyAccountRequestsException.class)
    ResponseEntity<Problem> throttled(TooManyAccountRequestsException error) {
        var status = HttpStatus.TOO_MANY_REQUESTS;
        return ResponseEntity.status(status).cacheControl(CACHE_CONTROL).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(error.getRetryAfterSeconds()))
                .body(new Problem("about:blank", status.getReasonPhrase(), status.value(), status.name(), List.of()));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Problem> status(ResponseStatusException error) {
        var status = HttpStatus.valueOf(error.getStatusCode().value());
        return problem(status, status.name(), List.of());
    }

    @ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class, MissingServletRequestPartException.class})
    ResponseEntity<Problem> invalid() {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_INPUT", List.of());
    }

    private static ResponseEntity<Problem> field(String field, String messageCode) {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_INPUT", List.of(new Violation(
                field == null ? "request" : field, messageCode == null ? "INVALID_VALUE" : messageCode)));
    }

    private static ResponseEntity<Problem> problem(HttpStatus status, String code, List<Violation> violations) {
        return ResponseEntity.status(status).cacheControl(CACHE_CONTROL).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new Problem("about:blank", status.getReasonPhrase(), status.value(), code, violations));
    }
}
