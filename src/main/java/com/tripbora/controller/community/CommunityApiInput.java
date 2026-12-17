package com.tripbora.controller.community;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.web.StrictApiJson;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
public class CommunityApiInput {
    private final ObjectMapper json;

    public CommunityApiInput(ObjectMapper applicationMapper) {
        json = StrictApiJson.from(applicationMapper).enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS);
    }

    public <T> T read(byte[] body, Class<T> type) {
        try {
            T input = json.readValue(body, type);
            if (input != null) return input;
        } catch (IOException ignored) {
            // 예외에 사용자 본문이 포함될 수 있으므로 정해진 오류 형식만 반환한다.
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
