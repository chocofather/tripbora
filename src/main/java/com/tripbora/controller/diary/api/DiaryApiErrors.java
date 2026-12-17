package com.tripbora.controller.diary.api;

import com.tripbora.controller.admin.api.AdminDiaryApiController;
import com.tripbora.service.diary.*;
import com.tripbora.service.file.UnsupportedImageFormatException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.server.ResponseStatusException;

import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = {DiaryApiController.class, DiaryCoverDesignApiController.class,
        DiaryCoverLibraryApiController.class, AdminDiaryApiController.class})
public class DiaryApiErrors {
    record Problem(String type, String title, int status, String code) {}

    @ExceptionHandler(DiaryPinLockedException.class)
    ResponseEntity<Problem> locked() {
        return problem(HttpStatus.FORBIDDEN, "DIARY_PIN_LOCKED");
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Problem> status(ResponseStatusException error) {
        var status = HttpStatus.valueOf(error.getStatusCode().value());
        return problem(status, status == HttpStatus.BAD_REQUEST ? "INVALID_INPUT" : status.name());
    }

    @ExceptionHandler(DiaryCoverLibraryReportException.class)
    ResponseEntity<Problem> report(DiaryCoverLibraryReportException error) {
        return switch (error.getReason()) {
            case DUPLICATE -> problem(HttpStatus.CONFLICT, "ALREADY_REPORTED");
            case UNAVAILABLE, INVALID_PHOTO -> problem(HttpStatus.NOT_FOUND, "NOT_FOUND");
            case INVALID_REQUEST -> invalid();
        };
    }

    @ExceptionHandler({IllegalArgumentException.class, UnsupportedImageFormatException.class,
            DiaryCoverLibraryModerationException.class, DiaryStickerValidationException.class,
            HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestPartException.class, MissingServletRequestParameterException.class})
    ResponseEntity<Problem> invalid() {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_INPUT");
    }

    private static ResponseEntity<Problem> problem(HttpStatus status, String code) {
        return ResponseEntity.status(status).cacheControl(CACHE_CONTROL).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new Problem("about:blank", status.getReasonPhrase(), status.value(), code));
    }
}
