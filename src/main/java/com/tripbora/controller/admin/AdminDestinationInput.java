package com.tripbora.controller.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.dto.CountryCategoryForm;
import com.tripbora.dto.DestinationForm;
import com.tripbora.service.destination.DestinationService;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.stream.StreamSupport;

/** 저장 폼으로 변환하기 전에 v1 식별자와 확인값의 JSON 자료형을 확인한다. */
final class AdminDestinationInput {
    private static final List<String> DESTINATION_ID_LISTS = List.of("categoryIds", "attractionAmenityIds",
            "accommodationAmenityIds", "restaurantAmenityIds", "activityAmenityIds", "shopAmenityIds");

    private AdminDestinationInput() {}

    static DestinationForm destination(ObjectMapper mapper, JsonNode body) {
        requireObject(body);
        positiveId(body.get("regionId"));
        optionalId(body.get("mainCategoryId"));
        for (String field : DESTINATION_ID_LISTS) {
            var value = body.get(field);
            if (value == null || value.isNull()) continue;
            if (!value.isArray()) throw invalidInput();
            value.forEach(AdminDestinationInput::positiveId);
        }
        return form(mapper, body, DestinationForm.class);
    }

    static CountryCategoryForm region(ObjectMapper mapper, JsonNode body) {
        requireObject(body);
        optionalId(body.get("parentId"));
        return form(mapper, body, CountryCategoryForm.class);
    }

    static List<Long> ids(JsonNode value) {
        if (value == null || !value.isArray()) throw invalidInput();
        return StreamSupport.stream(value.spliterator(), false).map(AdminDestinationInput::positiveId).toList();
    }

    static boolean confirmed(JsonNode value) {
        if (value == null || value.isNull()) return false;
        if (!value.isBoolean()) throw invalidInput();
        return value.booleanValue();
    }

    static void validateBase(DestinationForm form) {
        if (form.getType() == null || form.getSeason() == null || form.getRegionId() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        DestinationService.resolveMainCategoryId(form.getCategoryIds(), form.getMainCategoryId());
    }

    private static void requireObject(JsonNode body) {
        if (body == null || !body.isObject()) throw invalidInput();
    }

    private static void optionalId(JsonNode value) {
        if (value != null && !value.isNull()) positiveId(value);
    }

    private static long positiveId(JsonNode value) {
        if (value == null || !value.isTextual() || !value.textValue().matches("[1-9][0-9]{0,18}")) {
            throw invalidInput();
        }
        return Long.parseLong(value.textValue());
    }

    private static <T> T form(ObjectMapper mapper, JsonNode body, Class<T> type) {
        try {
            return mapper.treeToValue(body, type);
        } catch (JsonProcessingException invalid) {
            throw invalidInput();
        }
    }

    private static IllegalArgumentException invalidInput() {
        return new IllegalArgumentException("관리자 카탈로그의 입력 형식이 올바르지 않습니다.");
    }
}
