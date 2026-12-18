package com.tripbora.controller.support.api;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.controller.course.api.CourseCatalogQuery;
import com.tripbora.controller.course.api.CourseWriteInput;
import com.tripbora.web.StrictApiJson;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.util.HashSet;
import java.util.Set;

import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

/** 화면 서비스에 전달하기 전에 REST 요청의 형식과 범위를 확인한다. */
@Component
class SupportApiRequest {
    private final ObjectMapper json;

    SupportApiRequest(ObjectMapper json) {
        this.json = StrictApiJson.from(json).enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS);
    }

    <T> T read(HttpServletRequest request, byte[] body, Class<T> type) {
        rejectWriteQuery(request);
        CourseWriteInput.requireType(request.getContentType(), MediaType.APPLICATION_JSON);
        try {
            T value = json.readValue(body, type);
            if (value != null) return value;
        } catch (IOException ignored) {
            // 문의 내용과 입력 원문은 파서 예외와 함께 응답에서 제외한다.
        }
        throw badRequest("JSON 요청 본문을 확인해 주세요.");
    }

    static void rejectWriteQuery(HttpServletRequest request) {
        if (request.getQueryString() != null && !request.getQueryString().isEmpty()) {
            throw badRequest("쓰기 요청은 쿼리 매개변수를 지원하지 않습니다.");
        }
    }

    static long id(String value, String field) {
        return CourseCatalogQuery.requiredPublicId(value, field);
    }

    static void validateQuery(MultiValueMap<String, String> query, Set<String> allowed) {
        query.forEach((key, values) -> {
            if (!allowed.contains(key) || values.size() != 1) {
                throw badRequest("지원하지 않거나 중복된 검색 조건입니다.");
            }
        });
    }

    static int requestedPage(MultiValueMap<String, String> query, String... extra) {
        var allowed = new HashSet<>(Set.of(extra));
        allowed.add("page");
        validateQuery(query, allowed);
        String page = query.getFirst("page");
        if (page == null) return 1;
        try {
            int number = Integer.parseInt(page);
            if (number > 0 && page.matches("[0-9]+")) return number;
        } catch (NumberFormatException ignored) {
            // 형식 또는 정수 범위가 잘못된 경우 동일한 입력 오류를 반환한다.
        }
        throw badRequest("페이지는 양의 정수여야 합니다.");
    }

    static Paging paging(int requestedPage, int size, long totalItems) {
        long totalPages = totalItems / size + (totalItems % size == 0 ? 0 : 1);
        return new Paging((int) Math.max(1, Math.min(requestedPage, totalPages)), size, totalItems, totalPages);
    }

    static SupportedLanguage language() {
        return SupportedLanguage.fromLocale(LocaleContextHolder.getLocale()).orElse(SupportedLanguage.KOREAN);
    }

    static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL).body(body);
    }

    static <T> ResponseEntity<T> localized(T body, SupportedLanguage language) {
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL)
                .header(HttpHeaders.CONTENT_LANGUAGE, language.getLanguageTag()).body(body);
    }

    static ResponseEntity<Created> created(String path, Long id) {
        return ResponseEntity.created(URI.create(path + "/" + id)).cacheControl(CACHE_CONTROL)
                .body(new Created(id.toString()));
    }

    static ResponseEntity<Void> noContent() {
        return ResponseEntity.noContent().cacheControl(CACHE_CONTROL).build();
    }

    static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    record Created(String id) {}

    record Paging(int page, int pageSize, long totalItems, long totalPages) {
        long offset() { return (long) (page - 1) * pageSize; }
    }
}
