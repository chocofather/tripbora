package com.tripbora.controller.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tripbora.dto.EventForm;
import com.tripbora.dto.EventTranslationForm;
import com.tripbora.dto.FestivalCreateForm;
import com.tripbora.web.StrictApiJson;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** v1 JSON의 문자열 ID와 파일 파트를 기존 관리자 입력 모델로 변환한다. */
@Component
public class AdminTravelInfoInput {
    private final ObjectMapper json;

    public AdminTravelInfoInput(ObjectMapper applicationMapper) {
        this.json = StrictApiJson.from(applicationMapper);
    }

    <T> T read(byte[] bytes, Class<T> type, String... idFields) {
        return bind(readObject(bytes), type, idFields);
    }

    FestivalCreateForm readExternalFestival(byte[] bytes) {
        var tree = readObject(bytes);
        var contentId = tree.path("ktoFestivalContentId");
        var thumbnail = tree.path("ktoThumbnailImageSelection");
        if (!contentId.isTextual() || contentId.textValue().isBlank()
                || (!thumbnail.isMissingNode() && !thumbnail.isNull() && !thumbnail.isTextual())) throw invalid();
        return bind(tree, FestivalCreateForm.class, "categoryId");
    }

    private ObjectNode readObject(byte[] bytes) {
        try {
            if (json.readTree(bytes) instanceof ObjectNode tree) return tree;
        } catch (IOException ex) {
            throw invalid();
        }
        throw invalid();
    }

    private <T> T bind(ObjectNode tree, Class<T> type, String... idFields) {
        try {
            for (String field : idFields) {
                var node = tree.get(field);
                if (node == null || node.isNull()) continue;
                if (!node.isTextual() || !node.textValue().matches("[1-9][0-9]{0,18}")) throw invalid();
                tree.put(field, Long.parseLong(node.textValue()));
            }
            return json.treeToValue(tree, type);
        } catch (IOException ex) {
            throw invalid();
        }
    }

    void eventPosters(EventForm form, Map<String, MultipartFile> files) {
        if (files.isEmpty()) return;
        var translations = form.getTranslations();
        Set<String> configured = translations == null ? Set.of() : translations.stream()
                .filter(java.util.Objects::nonNull).map(EventTranslationForm::getLanguageCode)
                .collect(Collectors.toSet());
        if (!configured.containsAll(files.keySet())) throw invalid();
        for (var translation : translations) {
            if (translation != null && files.containsKey(translation.getLanguageCode())) {
                translation.setPosterFile(files.get(translation.getLanguageCode()));
            }
        }
    }

    static IllegalArgumentException invalid() {
        return new IllegalArgumentException("여행정보 API 입력 형식이 올바르지 않습니다.");
    }
}
