package com.tripbora.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.util.MultiValueMap;
import org.springframework.web.server.ResponseStatusException;

import java.util.Set;
import java.util.regex.Pattern;

/** API에서 공통으로 쓰는 요청 형식 검증. 허용 조건과 오류 응답은 각 진입점이 정한다. */
public final class ApiRequest {
    private static final Pattern DECIMAL = Pattern.compile("[0-9]+");

    private ApiRequest() {}

    public static void rejectQueryParameters(MultiValueMap<String, String> parameters) {
        if (!parameters.isEmpty()) {
            throw new InvalidParameter("query", "UNKNOWN_PARAMETER");
        }
    }

    /** 허용한 이름만, 비어 있지 않은 값 하나씩 받는다. */
    public static void requireSingleValues(MultiValueMap<String, String> parameters, Set<String> allowed) {
        parameters.forEach((name, values) -> {
            if (!allowed.contains(name)) {
                throw new InvalidParameter("query", "UNKNOWN_PARAMETER");
            }
            if (values.size() != 1) {
                throw new InvalidParameter(name, "DUPLICATE_PARAMETER");
            }
            if (values.get(0).isBlank()) {
                throw new InvalidParameter(name, "INVALID_VALUE");
            }
        });
    }

    public static long requiredPublicId(String value, String field) {
        if (value.startsWith("0")) {
            throw new InvalidParameter(field, "INVALID_VALUE");
        }
        return positiveDecimal(value, Long.MAX_VALUE, field);
    }

    public static long positiveDecimal(String value, long maximum, String field) {
        if (DECIMAL.matcher(value).matches()) {
            try {
                long number = Long.parseLong(value);
                if (number > 0 && number <= maximum) {
                    return number;
                }
            } catch (NumberFormatException ignored) {
                // Long 범위를 넘는 값도 다른 입력 오류와 같은 형식으로 응답한다.
            }
        }
        throw new InvalidParameter(field, "INVALID_VALUE");
    }

    public static void requireType(String contentType, MediaType expected) {
        try {
            if (contentType != null && expected.includes(MediaType.parseMediaType(contentType))) return;
        } catch (InvalidMediaTypeException ignored) {
            // 잘못된 헤더와 지원하지 않는 형식은 같은 응답으로 처리한다.
        }
        throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "지원하지 않는 요청 형식입니다.");
    }

    public static final class InvalidParameter extends RuntimeException {
        private final String field;
        private final String code;

        public InvalidParameter(String field, String code) {
            this.field = field;
            this.code = code;
        }

        public String field() { return field; }

        public String code() { return code; }
    }
}
