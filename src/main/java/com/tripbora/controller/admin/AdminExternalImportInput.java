package com.tripbora.controller.admin;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.controller.course.api.CourseCatalogQuery;
import com.tripbora.dto.DestinationForm;
import com.tripbora.dto.kto.KtoSelectedPhotoRequest;
import com.tripbora.service.kto.KtoSelectedPhotoRequestParser;
import com.tripbora.web.StrictApiJson;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** JSON 자료형만 확인하고 공급자 선택과 저장 규칙은 기존 폼 및 선택 파서에 맡긴다. */
@Component
class AdminExternalImportInput {
    private static final Set<String> IMPORT_FIELDS = Set.of(
            "destination", "ktoContentId", "wikidataQid", "wikipediaRevisionIds",
            "ktoPhotos", "commonsSelection", "allowPossibleDuplicate");
    private static final Set<String> RESERVED_DESTINATION_FIELDS = Set.of(
            "destinationId", "images", "ktoContentId", "wikidataQid", "wikipediaRevisionIds",
            "ktoSelectedPhotosJson", "commonsSelectedPhotosJson", "allowPossibleDuplicate", "wikipediaUnlinkLanguages");
    private static final Set<String> KTO_PHOTO_FIELDS = Set.of(
            "externalContentId", "imageUrl", "title", "photographer", "isMain");

    private final ObjectMapper treeReader;
    private final ObjectMapper formReader;
    private final KtoSelectedPhotoRequestParser ktoPhotos;

    AdminExternalImportInput(ObjectMapper mapper, KtoSelectedPhotoRequestParser ktoPhotos) {
        this.treeReader = StrictApiJson.from(mapper);
        this.formReader = mapper.copy().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
        this.ktoPhotos = ktoPhotos;
    }

    DestinationImport destination(byte[] body) {
        var root = read(body);
        requireFields(root, IMPORT_FIELDS);
        var base = root.path("destination");
        if (!base.isObject() || RESERVED_DESTINATION_FIELDS.stream().anyMatch(base::has)) throw invalid();
        var form = AdminDestinationInput.destination(formReader, base);
        AdminDestinationInput.validateBase(form);
        form.setKtoContentId(text(root.get("ktoContentId")));
        form.setWikidataQid(text(root.get("wikidataQid")));
        form.setAllowPossibleDuplicate(AdminDestinationInput.confirmed(root.get("allowPossibleDuplicate")));
        var revisions = root.path("wikipediaRevisionIds");
        if (!revisions.isMissingNode() && !revisions.isNull()) {
            form.setWikipediaRevisionIds(revisions(revisions));
        }
        var commons = root.path("commonsSelection");
        if (!commons.isMissingNode() && !commons.isNull()) {
            form.setCommonsSelectedPhotosJson(commonsSelection(commons, false));
        }
        var photos = root.path("ktoPhotos");
        var selections = photos.isMissingNode() || photos.isNull() ? List.<KtoSelectedPhotoRequest>of() : ktoSelection(photos);
        if (!hasText(form.getKtoContentId()) && !hasText(form.getWikidataQid()) && selections.isEmpty()) throw invalid();
        return new DestinationImport(form, selections);
    }

    List<KtoSelectedPhotoRequest> ktoSelection(byte[] body) {
        var root = read(body);
        requireFields(root, Set.of("photos"));
        return ktoSelection(root.path("photos"));
    }

    String commonsSelection(byte[] body) {
        return commonsSelection(read(body), true);
    }

    List<Long> pixabaySelection(byte[] body) {
        var root = read(body);
        requireFields(root, Set.of("photoIds"));
        return AdminDestinationInput.ids(root.path("photoIds"));
    }

    private List<KtoSelectedPhotoRequest> ktoSelection(JsonNode photos) {
        if (!photos.isArray()) throw invalid();
        for (var photo : photos) {
            requireFields(photo, KTO_PHOTO_FIELDS);
            for (String field : List.of("externalContentId", "imageUrl", "title", "photographer")) {
                text(photo.get(field));
            }
            requireBooleanIfPresent(photo.get("isMain"));
        }
        return ktoPhotos.parse(photos.toString());
    }

    private static String commonsSelection(JsonNode value, boolean searchAllowed) {
        boolean search = searchAllowed && "SEARCH".equals(text(value.get("source")));
        requireFields(value, search ? Set.of("source", "photos") : Set.of("qid", "photos"));
        if ((!search && !hasText(text(value.get("qid")))) || !value.path("photos").isArray()) throw invalid();
        for (var photo : value.path("photos")) {
            requireFields(photo, Set.of("fileName", "main"));
            if (!photo.path("fileName").isTextual()) throw invalid();
            requireBooleanIfPresent(photo.get("main"));
        }
        return value.toString();
    }

    private static List<Long> revisions(JsonNode values) {
        if (!values.isArray() || values.size() != 5) throw invalid();
        List<Long> result = new ArrayList<>(values.size());
        for (var value : values) {
            result.add(value.isNull() ? null : CourseCatalogQuery.requiredPublicId(text(value), "wikipediaRevisionIds"));
        }
        return result;
    }

    private JsonNode read(byte[] body) {
        try {
            var value = treeReader.readTree(body);
            if (value != null && value.isObject()) return value;
        } catch (IOException ignored) {
            // JSON 예외에 공급자 주소나 입력 원문이 포함될 수 있다.
        }
        throw invalid();
    }

    static void rejectQuery(HttpServletRequest request) {
        if (request.getQueryString() != null && !request.getQueryString().isEmpty()) throw invalid();
    }

    private static void requireFields(JsonNode value, Set<String> allowed) {
        if (!value.isObject()) throw invalid();
        value.fieldNames().forEachRemaining(field -> {
            if (!allowed.contains(field)) throw invalid();
        });
    }

    private static String text(JsonNode value) {
        if (value == null || value.isNull()) return null;
        if (!value.isTextual()) throw invalid();
        return value.textValue();
    }

    private static void requireBooleanIfPresent(JsonNode value) {
        if (value != null && !value.isBoolean()) throw invalid();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("가져오기 요청의 입력 형식이 올바르지 않습니다.");
    }

    record DestinationImport(DestinationForm form, List<KtoSelectedPhotoRequest> ktoPhotos) {}
}
