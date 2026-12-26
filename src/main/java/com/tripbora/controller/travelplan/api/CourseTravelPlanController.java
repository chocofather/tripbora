package com.tripbora.controller.travelplan.api;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.tripbora.controller.travelplan.CoursePlanSubmission;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.travelplan.TravelPlanService;
import com.tripbora.service.travelplan.TravelPlanValidationException;
import com.tripbora.web.ApiProblem;
import com.tripbora.web.ApiRequest;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;

import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;
import static com.tripbora.security.CourseMemberApiSecurity.COURSE_TRAVEL_PLANS;

/** 코스 가져오기에서 발급한 토큰으로 기존 여행계획 저장 서비스를 호출한다. */
@Slf4j
@RestController
public class CourseTravelPlanController {
    private final TravelPlanService plans;
    private final ObjectReader json;

    public CourseTravelPlanController(TravelPlanService plans, ObjectMapper mapper) {
        this.plans = plans;
        this.json = mapper.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @PostMapping(COURSE_TRAVEL_PLANS)
    ResponseEntity<?> create(@PathVariable String courseId, HttpServletRequest request,
                             @AuthenticationPrincipal CustomUserDetails member) {
        long sourceId = ApiRequest.requiredPublicId(courseId, "courseId");
        if (request.getQueryString() != null && !request.getQueryString().isEmpty()) {
            return invalid("query", "UNKNOWN_PARAMETER", "쿼리 매개변수를 사용할 수 없습니다.");
        }
        if (!isJson(request.getContentType())) {
            return ApiProblem.response(CACHE_CONTROL, HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "JSON 요청이 필요합니다.", "UNSUPPORTED_MEDIA_TYPE", null);
        }

        JsonNode body = readObject(request);
        String token = text(body, "creationToken");
        String title = text(body, "title");
        LocalDate start = date(body, "startDate");
        LocalDate end = date(body, "endDate");
        String displayName = text(body, "displayName");
        if (body.size() != 5) {
            return invalid("body", "UNKNOWN_PROPERTY", "정의된 JSON 필드만 사용할 수 있습니다.");
        }

        Long userId = member.getId();
        Long id = CoursePlanSubmission.create(request.getSession(false), userId, sourceId, token,
                () -> plans.createPlan(userId, title, start, end, displayName, sourceId));
        return ResponseEntity.created(URI.create("/travel-plans/" + id)).cacheControl(CACHE_CONTROL)
                .contentType(MediaType.APPLICATION_JSON).body(new Created(id.toString()));
    }

    private JsonNode readObject(HttpServletRequest request) {
        try {
            JsonNode body = json.readTree(request.getInputStream());
            if (body != null && body.isObject()) {
                return body;
            }
        } catch (IOException ignored) {
            // 파서 오류에는 요청 값이 담길 수 있으므로 공통 입력 오류로 응답한다.
        }
        throw new TravelPlanValidationException("body", "JSON 객체를 확인해 주세요.");
    }

    private static boolean isJson(String contentType) {
        if (contentType == null) {
            return false;
        }
        try {
            return MediaType.APPLICATION_JSON.includes(MediaType.parseMediaType(contentType));
        } catch (InvalidMediaTypeException ignored) {
            return false;
        }
    }

    private static String text(JsonNode body, String field) {
        JsonNode value = body.path(field);
        if (!value.isTextual()) {
            throw new TravelPlanValidationException(field, "문자열 값을 입력해 주세요.");
        }
        return value.textValue();
    }

    private static LocalDate date(JsonNode body, String field) {
        String value = text(body, field);
        if (value.length() == 10) {
            try {
                return LocalDate.parse(value);
            } catch (DateTimeParseException ignored) {
                // 형식이 맞아도 달력에 없는 날짜는 허용하지 않는다.
            }
        }
        throw new TravelPlanValidationException(field, "날짜를 YYYY-MM-DD 형식으로 입력해 주세요.");
    }

    @ExceptionHandler(ApiRequest.InvalidParameter.class)
    ResponseEntity<ApiProblem> invalidId(ApiRequest.InvalidParameter error) {
        return invalid(error.field(), error.code(), "잘못된 요청입니다.");
    }

    @ExceptionHandler(TravelPlanValidationException.class)
    ResponseEntity<ApiProblem> validation(TravelPlanValidationException error) {
        return invalid(error.getField(), "INVALID_VALUE", error.getMessage());
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<ApiProblem> failed(RuntimeException error) {
        if (error instanceof AuthenticationException || error instanceof AccessDeniedException) {
            throw error;
        }
        log.error("코스에서 여행계획 생성 실패 ({}).", error.getClass().getSimpleName());
        return ApiProblem.response(CACHE_CONTROL, HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류", "INTERNAL_ERROR", null);
    }

    private static ResponseEntity<ApiProblem> invalid(String field, String code, String title) {
        return ApiProblem.response(CACHE_CONTROL, HttpStatus.BAD_REQUEST, title, "INVALID_INPUT",
                List.of(new ApiProblem.Violation(field, code)));
    }

    private record Created(String id) {}
}
