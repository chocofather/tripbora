package com.tripbora.controller.community;

import com.tripbora.controller.admin.api.AdminCommunityModerationController;
import com.tripbora.controller.admin.api.AdminReviewImageApiController;
import com.tripbora.service.file.UnsupportedImageFormatException;
import com.tripbora.service.moderation.ModerationValidationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.server.ResponseStatusException;

import static com.tripbora.controller.community.CommunityView.PRIVATE;

/** 사용자 본문, 관리자 메모, 파일 경로를 응답 오류에 포함하지 않는다. */
@RestControllerAdvice(assignableTypes = {CommunityPostController.class, CommunityActivityController.class,
        AdminCommunityModerationController.class, AdminReviewImageApiController.class})
public class CommunityApiErrors {
    record Problem(String type, String title, int status, String code) {}

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Problem> status(ResponseStatusException error) {
        return problem(HttpStatus.valueOf(error.getStatusCode().value()));
    }

    @ExceptionHandler({IllegalArgumentException.class, ModerationValidationException.class,
            UnsupportedImageFormatException.class, HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class, MissingServletRequestPartException.class})
    ResponseEntity<Problem> invalidInput() {
        return problem(HttpStatus.BAD_REQUEST);
    }

    private ResponseEntity<Problem> problem(HttpStatus status) {
        String code = status == HttpStatus.BAD_REQUEST ? "INVALID_INPUT" : status.name();
        return ResponseEntity.status(status).cacheControl(PRIVATE).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new Problem("about:blank", status.getReasonPhrase(), status.value(), code));
    }
}
