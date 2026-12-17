package com.tripbora.config;

import com.tripbora.controller.admin.AdminDestinationCatalogController;
import com.tripbora.controller.admin.AdminDestinationMediaController;
import com.tripbora.controller.admin.AdminDestinationReferenceController;
import com.tripbora.controller.destination.PublicDestinationCatalogController;
import com.tripbora.service.amenity.AmenityValidationException;
import com.tripbora.service.category.CategoryInUseException;
import com.tripbora.service.category.CategoryValidationException;
import com.tripbora.service.category.CountryCategoryDeleteBlockedException;
import com.tripbora.service.category.CountryCategoryDuplicateNameException;
import com.tripbora.service.category.CountryCategoryValidationException;
import com.tripbora.service.category.DuplicateCategoryNameException;
import com.tripbora.service.destination.DestinationNotFoundException;
import com.tripbora.service.destination.InvalidMainCategoryException;
import com.tripbora.service.file.UnsupportedImageFormatException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.validation.BindException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** v1의 오류 본문을 입력·SQL·내부 파일 경로와 분리한다. */
@RestControllerAdvice(assignableTypes = { PublicDestinationCatalogController.class, AdminDestinationCatalogController.class,
        AdminDestinationMediaController.class, AdminDestinationReferenceController.class })
class DestinationCatalogApiErrors {
    record Problem(String type, String title, int status, String code, List<Violation> violations) {}
    record Violation(String field, String code) {}

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Problem> status(ResponseStatusException error) {
        return problem(HttpStatus.valueOf(error.getStatusCode().value()), List.of());
    }

    @ExceptionHandler(DestinationNotFoundException.class)
    ResponseEntity<Problem> notFound() {
        return problem(HttpStatus.NOT_FOUND, List.of());
    }

    @ExceptionHandler({ DuplicateKeyException.class, CategoryInUseException.class, DuplicateCategoryNameException.class,
            CountryCategoryDeleteBlockedException.class, CountryCategoryDuplicateNameException.class })
    ResponseEntity<Problem> conflict() {
        return problem(HttpStatus.CONFLICT, List.of());
    }

    @ExceptionHandler(BindException.class)
    ResponseEntity<Problem> binding(BindException error) {
        return problem(HttpStatus.BAD_REQUEST, error.getFieldErrors().stream()
                .map(field -> new Violation(field.getField(), "INVALID_VALUE")).distinct().toList());
    }

    @ExceptionHandler({ CategoryValidationException.class, CountryCategoryValidationException.class,
            AmenityValidationException.class, InvalidMainCategoryException.class })
    ResponseEntity<Problem> field(RuntimeException error) {
        String field = switchField(error);
        return problem(HttpStatus.BAD_REQUEST, List.of(new Violation(field, "INVALID_VALUE")));
    }

    private static String switchField(RuntimeException error) {
        if (error instanceof CategoryValidationException category) return category.getField();
        if (error instanceof CountryCategoryValidationException region) return region.getField();
        if (error instanceof AmenityValidationException amenity) return amenity.getField();
        return "mainCategoryId";
    }

    @ExceptionHandler({ IllegalArgumentException.class, UnsupportedImageFormatException.class,
            HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class, MissingServletRequestPartException.class })
    ResponseEntity<Problem> invalid() {
        return problem(HttpStatus.BAD_REQUEST, List.of());
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Problem> mediaType() {
        return problem(HttpStatus.UNSUPPORTED_MEDIA_TYPE, List.of());
    }

    private static ResponseEntity<Problem> problem(HttpStatus status, List<Violation> violations) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore().cachePrivate())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new Problem("about:blank", status.getReasonPhrase(), status.value(), status.name(), violations));
    }
}
