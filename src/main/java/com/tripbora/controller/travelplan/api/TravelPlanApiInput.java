package com.tripbora.controller.travelplan.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.model.TravelPlanItemDetails;
import com.tripbora.service.travelplan.TravelPlanValidationException;
import com.tripbora.web.StrictApiJson;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

final class TravelPlanApiInput {
    private final ObjectMapper json;

    TravelPlanApiInput(ObjectMapper mapper) {
        json = StrictApiJson.from(mapper);
    }

    <T> T read(HttpServletRequest request, String content, Class<T> type) {
        requireJson(request.getContentType());
        try {
            T parsed = json.readValue(content, type);
            if (parsed != null) return parsed;
        } catch (JsonProcessingException ignored) {
            // 일정이나 초대 요청의 개별 입력값을 오류에 포함하지 않는다.
        }
        throw invalid("body", "정의된 JSON 객체를 입력해 주세요.");
    }

    private static void requireJson(String contentType) {
        try {
            if (contentType != null && MediaType.APPLICATION_JSON.includes(MediaType.parseMediaType(contentType))) return;
        } catch (InvalidMediaTypeException ignored) {
            // 지원하지 않는 미디어 타입과 같은 응답을 사용한다.
        }
        throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "JSON 요청이 필요합니다.");
    }

    static long id(String raw, String field) {
        if (raw != null && raw.matches("[1-9][0-9]{0,18}")) {
            try {
                return Long.parseLong(raw);
            } catch (NumberFormatException ignored) {
                // signed BIGINT 범위를 넘는 ID도 같은 입력 오류로 처리한다.
            }
        }
        throw invalid(field, "유효한 식별자를 입력해 주세요.");
    }

    static LocalDate date(String raw, String field) {
        if (raw == null) return null;
        if (raw.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            try {
                return LocalDate.parse(raw);
            } catch (DateTimeParseException ignored) {
                // 달력에 없는 날짜는 입력 오류로 처리한다.
            }
        }
        throw invalid(field, "날짜를 YYYY-MM-DD 형식으로 입력해 주세요.");
    }

    static TravelPlanValidationException invalid(String field, String message) {
        return new TravelPlanValidationException(field, message);
    }

    record Create(String title, String startDate, String endDate, String displayName) {}
    record Join(String displayName) {}
    record DayTitle(String title, Integer titleVersion) {}
    record AddItem(String content, String itemType, String startTime, TravelPlanItemDetails details,
                   boolean emptyCard, String beforeItemId) {}
    record UpdateItem(String content, String itemType, String startTime, TravelPlanItemDetails details, Integer version) {}
    record AddAlternative(String conditionLabel, String content) {}
    record UpdateAlternative(String conditionLabel, String content, Integer version) {}
    record Version(Integer version) {}
    record Move(String targetDayId, Integer version) {}
}
