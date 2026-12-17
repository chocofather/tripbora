package com.tripbora.config;

import com.tripbora.controller.admin.AdminEventApiController;
import com.tripbora.controller.admin.AdminTravelInfoApiController;
import com.tripbora.controller.event.PublicEventApiController;
import com.tripbora.controller.travelinfo.PublicTravelInfoApiController;
import com.tripbora.service.category.DuplicateInfoCategoryNameException;
import com.tripbora.service.category.InfoCategoryInUseException;
import com.tripbora.service.event.EventValidationException;
import com.tripbora.service.travelinfo.FestivalValidationException;
import com.tripbora.service.travelinfo.TravelInfoValidationException;
import org.springframework.http.CacheControl;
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

@RestControllerAdvice(assignableTypes = { PublicTravelInfoApiController.class, PublicEventApiController.class,
        AdminTravelInfoApiController.class, AdminEventApiController.class })
class TravelInfoApiErrors {
    record Problem(String type, String title, int status, String code, List<Violation> violations) {}
    record Violation(String field, String code) {}

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Problem> status(ResponseStatusException error) {
        return problem(HttpStatus.valueOf(error.getStatusCode().value()), null);
    }

    @ExceptionHandler({DuplicateInfoCategoryNameException.class, InfoCategoryInUseException.class})
    ResponseEntity<Problem> conflict() {
        return problem(HttpStatus.CONFLICT, null);
    }

    @ExceptionHandler(TravelInfoValidationException.class)
    ResponseEntity<Problem> article(TravelInfoValidationException error) {
        return problem(HttpStatus.BAD_REQUEST, error.getField());
    }

    @ExceptionHandler(FestivalValidationException.class)
    ResponseEntity<Problem> festival(FestivalValidationException error) {
        return problem(HttpStatus.BAD_REQUEST, error.getField());
    }

    @ExceptionHandler(EventValidationException.class)
    ResponseEntity<Problem> event(EventValidationException error) {
        return problem(HttpStatus.BAD_REQUEST, error.getField());
    }

    @ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class, MissingServletRequestPartException.class})
    ResponseEntity<Problem> invalid() {
        return problem(HttpStatus.BAD_REQUEST, null);
    }

    private static ResponseEntity<Problem> problem(HttpStatus status, String field) {
        var violations = field == null ? List.<Violation>of() : List.of(new Violation(field, "INVALID_VALUE"));
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore().cachePrivate())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new Problem("about:blank", status.getReasonPhrase(), status.value(), status.name(), violations));
    }
}
