package com.tripbora.controller.diary.api;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.web.StrictApiJson;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
public class DiaryApiInput {
    private final ObjectMapper json;

    public DiaryApiInput(ObjectMapper applicationMapper) {
        json = StrictApiJson.from(applicationMapper).enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS);
    }

    public <T> T read(byte[] body, Class<T> type) {
        try {
            T input = json.readValue(body, type);
            if (input != null) return input;
        } catch (IOException ignored) {
            // 일기 본문이나 공유 사유가 JSON 예외에 포함될 수 있다.
        }
        throw new IllegalArgumentException("요청 JSON 객체를 확인해 주세요.");
    }

    public static long id(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}")) {
            throw new IllegalArgumentException("식별자 형식이 올바르지 않습니다.");
        }
        return Long.parseLong(value);
    }
}
