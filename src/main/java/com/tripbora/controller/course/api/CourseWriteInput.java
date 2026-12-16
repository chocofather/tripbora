package com.tripbora.controller.course.api;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.tripbora.dto.CourseCreateRequest;
import com.tripbora.dto.CourseDayForm;
import com.tripbora.dto.CourseItemForm;
import com.tripbora.dto.CourseUpdateRequest;
import com.tripbora.dto.OfficialCourseForm;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.Part;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.WebUtils;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** multipart 전송과 문자열 ID를 기존 여행자·공식 코스 입력 모델로 변환한다. */
public final class CourseWriteInput {
    private static final String COURSE_PART = "course";
    private static final String COVER_PART = "coverImage";
    private static final Set<String> PART_NAMES = Set.of(COURSE_PART, COVER_PART);
    private final ObjectMapper json;

    public CourseWriteInput(ObjectMapper applicationMapper) {
        this.json = strictJson(applicationMapper);
    }

    public static ObjectMapper strictJson(ObjectMapper applicationMapper) {
        var json = applicationMapper.copy()
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
        json.coercionConfigFor(LogicalType.Textual)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        for (var type : List.of(LogicalType.Integer, LogicalType.Float, LogicalType.Boolean)) {
            json.coercionConfigFor(type)
                    .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail);
        }
        json.coercionConfigFor(LogicalType.Boolean)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
        return json;
    }

    Payload read(HttpServletRequest request, boolean creating) {
        Multipart<Data> input = multipart(request, creating, Data.class);
        return new Payload(input.data(), input.cover(), fingerprint(input.data(), input.cover()));
    }

    public OfficialCourseForm readOfficial(HttpServletRequest request, boolean creating) {
        Multipart<OfficialData> input = multipart(request, creating, OfficialData.class);
        var data = input.data();
        var form = new OfficialCourseForm();
        form.setTitle(data.title());
        form.setSummary(data.summary());
        if (data.status() != null || !creating) form.setStatus(data.status());
        form.setThemeIds(themes(data.themeIds()));
        form.setDays(schedule(data.days(), creating));
        form.setCoverImage(input.cover());
        form.setRemoveCoverImage(Boolean.TRUE.equals(data.removeCoverImage()));
        return form;
    }

    private <T> Multipart<T> multipart(HttpServletRequest request, boolean creating, Class<T> type) {
        requireType(request.getContentType(), MediaType.MULTIPART_FORM_DATA);
        Map<String, Part> parts = parts(request);
        Part coursePart = parts.get(COURSE_PART);
        if (coursePart == null) throw invalid("course JSON 파트가 필요합니다.");
        requireType(coursePart.getContentType(), MediaType.APPLICATION_JSON);
        T data;
        try (var stream = coursePart.getInputStream()) {
            var tree = json.readTree(stream);
            if (tree == null || !tree.isObject()) throw invalid("course JSON 객체가 필요합니다.");
            if (creating && tree.has("removeCoverImage")) throw invalid("등록에는 removeCoverImage를 지정할 수 없습니다.");
            if (tree.path("removeCoverImage").isNull() || tree.path("themeIds").isNull()) {
                throw invalid("표지 제거 또는 테마 값에는 null을 사용할 수 없습니다.");
            }
            if (type == OfficialData.class && tree.path("status").isNull()) {
                throw invalid("공개 상태에는 null을 사용할 수 없습니다.");
            }
            data = json.treeToValue(tree, type);
        } catch (IOException error) {
            throw invalid("course JSON의 필드 또는 형식이 올바르지 않습니다.");
        }

        return new Multipart<>(data, cover(request, parts.containsKey(COVER_PART)));
    }

    private Map<String, Part> parts(HttpServletRequest request) {
        Map<String, Part> parts = new HashMap<>();
        try {
            for (Part part : request.getParts()) {
                if (!PART_NAMES.contains(part.getName()) || parts.putIfAbsent(part.getName(), part) != null) {
                    throw invalid("지정되지 않았거나 중복된 multipart 파트입니다.");
                }
            }
        } catch (IOException | ServletException error) {
            throw invalid("multipart 요청을 읽을 수 없습니다.");
        }
        return parts;
    }

    private MultipartFile cover(HttpServletRequest request, boolean present) {
        if (!present) return null;
        var multipart = WebUtils.getNativeRequest(request, MultipartHttpServletRequest.class);
        MultipartFile file = multipart == null ? null : multipart.getFile(COVER_PART);
        if (file == null) throw invalid("coverImage는 파일로 보내 주세요.");
        return file.isEmpty() ? null : file;
    }

    public static void requireType(String contentType, MediaType expected) {
        try {
            if (contentType != null && expected.includes(MediaType.parseMediaType(contentType))) return;
        } catch (InvalidMediaTypeException ignored) {
            // 잘못된 헤더와 지원하지 않는 형식은 같은 응답으로 처리한다.
        }
        throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "지원하지 않는 요청 형식입니다.");
    }

    private String fingerprint(Data data, MultipartFile file) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(json.writeValueAsBytes(data));
            digest.update((byte) 0);
            if (file != null) {
                try (var stream = new DigestInputStream(file.getInputStream(), digest)) {
                    stream.transferTo(OutputStream.nullOutputStream());
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException error) {
            throw new IllegalStateException("코스 쓰기 요청을 확인하지 못했습니다.", error);
        }
    }

    record Payload(Data data, MultipartFile cover, String hash) {
        CourseCreateRequest create() {
            var result = new CourseCreateRequest();
            result.setTitle(data.title());
            result.setContent(data.content());
            result.setThemeIds(themes(data.themeIds()));
            result.setDays(schedule(data.days(), true));
            result.setCoverImage(cover);
            return result;
        }

        CourseUpdateRequest update() {
            var result = new CourseUpdateRequest();
            result.setTitle(data.title());
            result.setContent(data.content());
            result.setThemeIds(themes(data.themeIds()));
            result.setDays(schedule(data.days(), false));
            result.setCoverImage(cover);
            result.setRemoveCoverImage(Boolean.TRUE.equals(data.removeCoverImage()));
            return result;
        }
    }

    private record Multipart<T>(T data, MultipartFile cover) {}

    private record Data(String title, String content, List<String> themeIds, List<Day> days, Boolean removeCoverImage) {}

    private record OfficialData(String title, String summary, String status, List<String> themeIds,
                                List<Day> days, Boolean removeCoverImage) {}

    private static List<Long> themes(List<String> themeIds) {
        return themeIds == null ? List.of() : themeIds.stream().map(value -> {
            if (value == null) throw invalid("테마 ID를 확인해 주세요.");
            return CourseCatalogQuery.requiredPublicId(value, "themeIds");
        }).toList();
    }

    private static List<CourseDayForm> schedule(List<Day> days, boolean creating) {
        return days == null ? null : days.stream().map(day -> day == null ? null : day.form(creating)).toList();
    }

    private record Day(String id, Integer dayNumber, String title, List<Item> items) {
        CourseDayForm form(boolean creating) {
            if (creating && id != null) throw invalid("새 Day에 기존 ID를 지정할 수 없습니다.");
            var form = new CourseDayForm();
            form.setId(optionalId(id, "days.id"));
            form.setDayNumber(dayNumber);
            form.setTitle(title);
            form.setItems(items == null ? null : items.stream().map(item -> item == null ? null : item.form()).toList());
            return form;
        }
    }

    private record Item(String destinationId, String countryId, String itemType, String placeName, String address,
                        BigDecimal latitude, BigDecimal longitude, Integer displayOrder, String startTime, String memo) {
        CourseItemForm form() {
            var form = new CourseItemForm();
            form.setDestinationId(optionalId(destinationId, "days.items.destinationId"));
            form.setCountryId(optionalId(countryId, "days.items.countryId"));
            form.setItemType(itemType);
            form.setPlaceName(placeName);
            form.setAddress(address);
            form.setLatitude(latitude);
            form.setLongitude(longitude);
            form.setDisplayOrder(displayOrder);
            form.setStartTime(startTime);
            form.setMemo(memo);
            return form;
        }
    }

    private static Long optionalId(String value, String field) {
        return value == null ? null : CourseCatalogQuery.requiredPublicId(value, field);
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
