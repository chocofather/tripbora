package com.tripbora.controller.travelplan.api;

import com.tripbora.service.travelplan.TravelPlanConflictException;
import com.tripbora.service.travelplan.TravelPlanValidationException;
import com.tripbora.web.ApiProblem;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

/** 링크 토큰이나 원본 입력값을 오류 응답에 노출하지 않는다. */
@RestControllerAdvice(assignableTypes = {TravelPlanApiController.class, TravelPlanPeopleApiController.class,
        TravelPlanScheduleApiController.class})
@Slf4j
public class TravelPlanApiErrors {
    @ExceptionHandler(TravelPlanValidationException.class)
    ResponseEntity<ApiProblem> invalid(TravelPlanValidationException error) {
        return invalidField(error.getField());
    }

    @ExceptionHandler(TravelPlanConflictException.class)
    ResponseEntity<ApiProblem> conflict() {
        return problem(HttpStatus.CONFLICT, "VERSION_CONFLICT");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiProblem> unreadable() {
        return invalidField("body");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiProblem> argument(MethodArgumentTypeMismatchException error) {
        return invalidField(error.getName());
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiProblem> status(ResponseStatusException error) {
        HttpStatus status = HttpStatus.valueOf(error.getStatusCode().value());
        return problem(status, switch (status) {
            case BAD_REQUEST -> "INVALID_INPUT";
            case FORBIDDEN -> "FORBIDDEN";
            case NOT_FOUND -> "NOT_FOUND";
            case CONFLICT -> "VERSION_CONFLICT";
            case UNSUPPORTED_MEDIA_TYPE -> "UNSUPPORTED_MEDIA_TYPE";
            case INTERNAL_SERVER_ERROR -> "INTERNAL_ERROR";
            default -> "REQUEST_FAILED";
        });
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<ApiProblem> failed(RuntimeException error) {
        if (error instanceof AuthenticationException || error instanceof AccessDeniedException) {
            throw error;
        }
        log.error("여행계획 API 처리 실패 ({}).", error.getClass().getSimpleName());
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR");
    }

    private ResponseEntity<ApiProblem> invalidField(String field) {
        var errors = field == null ? List.<ApiProblem.Violation>of()
                : List.of(new ApiProblem.Violation(field, "INVALID_INPUT"));
        return ApiProblem.response(CACHE_CONTROL, HttpStatus.BAD_REQUEST, "Bad Request", "INVALID_INPUT", errors);
    }

    private ResponseEntity<ApiProblem> problem(HttpStatus status, String code) {
        return ApiProblem.response(CACHE_CONTROL, status, status.getReasonPhrase(), code, List.of());
    }
}
