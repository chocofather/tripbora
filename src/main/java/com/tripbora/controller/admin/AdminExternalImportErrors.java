package com.tripbora.controller.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tripbora.controller.course.api.CourseCatalogQuery;
import com.tripbora.service.destination.DestinationNotFoundException;
import com.tripbora.service.destination.DuplicateDestinationException;
import com.tripbora.service.destination.DuplicateTourApiDestinationException;
import com.tripbora.service.destination.DuplicateWikidataDestinationException;
import com.tripbora.service.file.UnsupportedImageFormatException;
import com.tripbora.service.kto.InvalidKtoSelectedPhotosException;
import com.tripbora.service.kto.KtoPhotoApiException;
import com.tripbora.service.kto.KtoPhotoDownloadException;
import com.tripbora.service.kto.KtoPhotoImportException;
import com.tripbora.service.kto.KtoPhotoItemFailureException;
import com.tripbora.service.kto.KtoTourApiException;
import com.tripbora.service.kto.PhotoDownloadRateLimitedException;
import com.tripbora.service.pixabay.PixabayApiException;
import com.tripbora.service.pixabay.PixabayPhotoException;
import com.tripbora.service.travelinfo.FestivalValidationException;
import com.tripbora.service.wikidata.CommonsApiException;
import com.tripbora.service.wikidata.CommonsPhotoDownloadException;
import com.tripbora.service.wikidata.ExternalApiRateLimiter;
import com.tripbora.service.wikidata.WikidataApiException;
import com.tripbora.service.wikidata.WikipediaApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.NoSuchElementException;
import java.util.concurrent.TimeoutException;

import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

/** 공급자의 주소, 응답 본문, 인증정보와 예외 원문은 JSON 계약에 포함하지 않는다. */
@Slf4j
@RestControllerAdvice(assignableTypes = AdminExternalImportController.class)
class AdminExternalImportErrors {
    @ExceptionHandler(DuplicateDestinationException.class)
    ResponseEntity<Problem> duplicate(DuplicateDestinationException error) {
        var check = error.getCheck();
        String code = check.needsReview() ? "DUPLICATE_CONFIRMATION_REQUIRED" : "DUPLICATE_DESTINATION";
        var details = new Duplicate(check.destinationId() == null ? null : check.destinationId().toString(),
                check.reason() == null ? null : check.reason().name(), check.distanceMeters());
        return respond(HttpStatus.CONFLICT, code, "중복 여행지 판정을 확인해 주세요.", null, details, null, null);
    }

    @ExceptionHandler({DuplicateTourApiDestinationException.class, DuplicateWikidataDestinationException.class,
            DuplicateKeyException.class})
    ResponseEntity<Problem> duplicateSource() {
        return respond(HttpStatus.CONFLICT, "DUPLICATE_DESTINATION", "이미 등록된 외부 자료입니다.");
    }

    @ExceptionHandler(FestivalValidationException.class)
    ResponseEntity<Problem> festival(FestivalValidationException error) {
        return switch (error.reason()) {
            case DUPLICATE -> respond(HttpStatus.CONFLICT, "DUPLICATE_FESTIVAL", "해당 연도의 축제가 이미 등록됐습니다.",
                    error.getField(), null, null, null);
            case CONFIGURATION -> unavailable();
            case UPSTREAM -> upstream(HttpStatus.BAD_GATEWAY, null);
            case INPUT -> respond(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "축제 입력을 확인해 주세요.",
                    error.getField(), null, null, null);
        };
    }

    @ExceptionHandler(KtoPhotoItemFailureException.class)
    ResponseEntity<Problem> photo(KtoPhotoItemFailureException error) {
        var item = new Item(error.position(), error.stage().code());
        if (error.stage() == KtoPhotoItemFailureException.Stage.PERSIST) {
            return respond(HttpStatus.INTERNAL_SERVER_ERROR, "PHOTO_SAVE_FAILED", "선택 사진을 저장하지 못했습니다.",
                    null, null, item, null);
        }
        Duration wait = retryAfter(error);
        if (wait != null) return limited(wait, item);
        if (isTimeout(error)) return upstream(HttpStatus.GATEWAY_TIMEOUT, item);
        if (error.getCause() instanceof KtoTourApiException api) {
            return api.getKind() == KtoTourApiException.Kind.CONFIGURATION ? unavailable(item)
                    : upstream(HttpStatus.BAD_GATEWAY, item);
        }
        if (error.getCause() instanceof KtoPhotoApiException api) {
            return api.getKind() == KtoPhotoApiException.Kind.CONFIGURATION ? unavailable(item)
                    : upstream(HttpStatus.BAD_GATEWAY, item);
        }
        if (error.stage() == KtoPhotoItemFailureException.Stage.DOWNLOAD) {
            return upstream(HttpStatus.BAD_GATEWAY, item);
        }
        return respond(HttpStatus.UNPROCESSABLE_ENTITY, "PHOTO_REJECTED", "선택 사진의 주소 또는 이용 조건을 확인해 주세요.",
                null, null, item, null);
    }

    @ExceptionHandler(PixabayApiException.class)
    ResponseEntity<Problem> pixabay(PixabayApiException error) {
        return switch (error.reason()) {
            case NOT_CONFIGURED -> unavailable();
            case RATE_LIMITED -> limited(null, null);
            case TIMEOUT -> upstream(HttpStatus.GATEWAY_TIMEOUT, null);
            case UPSTREAM -> upstream(HttpStatus.BAD_GATEWAY, null);
        };
    }

    @ExceptionHandler(KtoTourApiException.class)
    ResponseEntity<Problem> tour(KtoTourApiException error) {
        return error.getKind() == KtoTourApiException.Kind.CONFIGURATION ? unavailable()
                : upstream(HttpStatus.BAD_GATEWAY, null);
    }

    @ExceptionHandler(KtoPhotoApiException.class)
    ResponseEntity<Problem> tourPhoto(KtoPhotoApiException error) {
        return error.getKind() == KtoPhotoApiException.Kind.CONFIGURATION ? unavailable()
                : upstream(HttpStatus.BAD_GATEWAY, null);
    }

    @ExceptionHandler({CommonsApiException.class, CommonsPhotoDownloadException.class, WikipediaApiException.class,
            WikidataApiException.class, KtoPhotoImportException.class, KtoPhotoDownloadException.class})
    ResponseEntity<Problem> provider(RuntimeException error) {
        Duration wait = retryAfter(error);
        if (wait != null) return limited(wait, null);
        return upstream(isTimeout(error) ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.BAD_GATEWAY, null);
    }

    @ExceptionHandler({NoSuchElementException.class, DestinationNotFoundException.class})
    ResponseEntity<Problem> missing() {
        return respond(HttpStatus.NOT_FOUND, "NOT_FOUND", "가져오기 대상을 찾을 수 없습니다.");
    }

    @ExceptionHandler({IllegalArgumentException.class, CourseCatalogQuery.InvalidParameter.class, InvalidKtoSelectedPhotosException.class,
            UnsupportedImageFormatException.class, PixabayPhotoException.class, HttpMessageNotReadableException.class})
    ResponseEntity<Problem> invalid() {
        return respond(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "가져오기 입력 또는 사진 선택을 확인해 주세요.");
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Problem> status(ResponseStatusException error) {
        return switch (error.getStatusCode().value()) {
            case 400 -> invalid();
            case 404 -> missing();
            default -> failed(error);
        };
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Problem> failed(RuntimeException error) {
        if (error instanceof AuthenticationException || error instanceof AccessDeniedException) throw error;
        log.error("관리자 외부 자료 가져오기 실패 ({}).", error.getClass().getSimpleName());
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "가져오기를 완료하지 못했습니다.");
    }

    private static boolean isTimeout(Throwable error) {
        for (Throwable cause = error; cause != null && cause != cause.getCause(); cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException
                    || cause instanceof TimeoutException) return true;
        }
        return false;
    }

    private static Duration retryAfter(Throwable error) {
        for (Throwable cause = error; cause != null && cause != cause.getCause(); cause = cause.getCause()) {
            if (cause instanceof ExternalApiRateLimiter.RateLimited limited) {
                Duration wait = limited.retryAfter();
                return wait == null ? Duration.ZERO : wait;
            }
            if (cause instanceof PhotoDownloadRateLimitedException limited) {
                Duration wait = ExternalApiRateLimiter.parseRetryAfter(limited.retryAfter());
                return wait == null ? Duration.ZERO : wait;
            }
        }
        return null;
    }

    private static ResponseEntity<Problem> limited(Duration wait, Item item) {
        return respond(HttpStatus.TOO_MANY_REQUESTS, "UPSTREAM_RATE_LIMITED", "공급자 요청 한도를 초과했습니다.",
                null, null, item, wait);
    }

    private static ResponseEntity<Problem> unavailable() {
        return unavailable(null);
    }

    private static ResponseEntity<Problem> unavailable(Item item) {
        return respond(HttpStatus.SERVICE_UNAVAILABLE, "PROVIDER_UNAVAILABLE", "공급자를 이용할 수 없습니다.",
                null, null, item, null);
    }

    private static ResponseEntity<Problem> upstream(HttpStatus status, Item item) {
        String code = status == HttpStatus.GATEWAY_TIMEOUT ? "UPSTREAM_TIMEOUT" : "UPSTREAM_ERROR";
        return respond(status, code, "공급자 요청을 완료하지 못했습니다.", null, null, item, null);
    }

    private static ResponseEntity<Problem> respond(HttpStatus status, String code, String title) {
        return respond(status, code, title, null, null, null, null);
    }

    private static ResponseEntity<Problem> respond(HttpStatus status, String code, String title, String field,
                                                    Duplicate duplicate, Item item, Duration wait) {
        var response = ResponseEntity.status(status).cacheControl(CACHE_CONTROL).contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (wait != null && !wait.isNegative() && !wait.isZero()) {
            long seconds = wait.getSeconds() + (wait.getNano() == 0 ? 0 : 1);
            response.header(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
        }
        return response.body(new Problem("about:blank", title, status.value(), code, field, duplicate, item));
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Problem(String type, String title, int status, String code, String field, Duplicate duplicate, Item item) {}

    record Duplicate(String destinationId, String reason, Integer distanceMeters) {}

    record Item(int position, String stage) {}
}
