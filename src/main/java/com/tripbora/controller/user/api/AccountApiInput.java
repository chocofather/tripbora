package com.tripbora.controller.user.api;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.web.StrictApiJson;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
class AccountApiInput {
    private final ObjectMapper json;

    AccountApiInput(ObjectMapper applicationMapper) {
        json = StrictApiJson.from(applicationMapper).enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS);
    }

    <T> T read(byte[] body, Class<T> type) {
        try {
            T input = json.readValue(body, type);
            if (input != null) return input;
        } catch (IOException ignored) {
            // 회원 입력을 포함할 수 있는 JSON 예외 메시지는 응답하지 않는다.
        }
        throw new IllegalArgumentException("요청 JSON 객체를 확인해 주세요.");
    }

    static long id(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException();
        return Long.parseLong(value);
    }
}
