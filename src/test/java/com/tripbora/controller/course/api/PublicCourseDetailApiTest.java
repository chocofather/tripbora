package com.tripbora.controller.course.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.SecurityConfig;
import com.tripbora.config.i18n.I18nConfig;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.config.i18n.TripBoraLocaleResolver;
import com.tripbora.course.api.PublicCourseCatalogController;
import com.tripbora.course.application.CourseCatalogService;
import com.tripbora.dto.CourseDayDto;
import com.tripbora.dto.CourseDetailDto;
import com.tripbora.dto.CourseStopDto;
import com.tripbora.dto.CourseThemeDto;
import com.tripbora.model.CountryCategory;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.service.course.CourseService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static com.tripbora.course.api.PublicCourseCatalogController.DETAIL_PATH;
import static com.tripbora.course.api.PublicCourseCatalogController.FILTERS_PATH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 공개 코스 읽기 계약과 실제 보안 필터를 DB 없는 웹 슬라이스로 검증한다. */
@WebMvcTest(controllers = PublicCourseCatalogController.class,
        properties = "seo.site-base-url=https://catalog.example.test")
@Import({SecurityConfig.class, I18nConfig.class})
class PublicCourseDetailApiTest {
    private static final long COURSE_ID = 9_007_199_254_740_993L;
    private static final long DESTINATION_ID = 9_007_199_254_740_995L;
    private static final long THEME_ID = 9_007_199_254_740_997L;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MessageSource messages;
    @MockitoBean CourseService courses;
    @MockitoBean CourseCatalogService catalog;
    @MockitoBean CustomLoginSuccessHandler login;
    @MockitoBean CustomLogoutSuccessHandler logout;
    @MockitoBean UserMapper users;

    @Test
    void travelerScheduleUsesThePublicContractAndIgnoresMemberSpecificState() throws Exception {
        var course = detail("TRAVELER");
        course.setMyCourse(true);
        course.setBookmarked(true);
        course.setTranslationAvailable(true);
        course.setRepresentativeImageUrl("/uploads/diary-pages/cover.jpg");
        course.setContent("""
                <p>원문 <img src="/uploads/editor/photo.jpg"><img src="/uploads/diary-pages/photo.jpg">
                <a href="/diaries/13/cover-image">첨부</a><a href="https://example.test/place">여행지</a></p>
                """);
        when(courses.findPublicCourseDetail(COURSE_ID, SupportedLanguage.KOREAN)).thenReturn(Optional.of(course));

        var result = mvc.perform(get(DETAIL_PATH, COURSE_ID))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string(HttpHeaders.CONTENT_LANGUAGE, "ko"))
                .andExpect(jsonPath("$.id").value(Long.toString(COURSE_ID)))
                .andExpect(jsonPath("$.title").value("원문 코스"))
                .andExpect(jsonPath("$.authorDisplayName").value("공개 닉네임"))
                .andExpect(jsonPath("$.views").value(12))
                .andExpect(jsonPath("$.createdAt").value("2026-12-14T00:01:02Z"))
                .andExpect(jsonPath("$.translationUrl").value("/courses/" + COURSE_ID + "/translation"))
                .andExpect(jsonPath("$.days[0].items[0].destinationId").value(Long.toString(DESTINATION_ID)))
                .andExpect(jsonPath("$.days[0].items[0].destinationUrl").value("/destinations/" + DESTINATION_ID))
                .andExpect(jsonPath("$.days[0].items[0].name").value("경복궁"))
                .andExpect(jsonPath("$.days[0].items[0].imageNoDerivatives").value(true))
                .andExpect(jsonPath("$.days[0].items[1].name").value("직접 입력 장소"))
                .andExpect(jsonPath("$.days[0].items[1].googleMapsUrl").isString())
                .andExpect(jsonPath("$.days[0].items[1].imageNoDerivatives").value(false))
                .andExpect(jsonPath("$.days[1].items").isEmpty())
                .andReturn();
        JsonNode response = contractResponse(result, DETAIL_PATH);
        assertThat(response.path("representativeImageUrl").isNull()).isTrue();
        assertThat(response.path("days").get(0).path("items").get(1).path("imageUrl").isNull()).isTrue();
        assertThat(response.path("contentHtml").asText()).contains("/uploads/editor/photo.jpg", "https://example.test/place")
                .doesNotContain("/uploads/diary-pages", "/diaries/13");
        assertThat(json.readTree(mvc.perform(get(DETAIL_PATH, COURSE_ID).with(user("member")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray())).isEqualTo(response);
    }

    @Test
    void officialDetailUsesBrandAndSummaryOnly() throws Exception {
        var course = detail("OFFICIAL");
        course.setNickname("internal-admin");
        course.setSummary("공개 공식 요약");
        course.setContent("내부 표시 제외");
        course.setRepresentativeImageUrl("https://catalog.example.test/uploads/course/cover/example.jpg");
        when(courses.findPublicCourseDetail(COURSE_ID, SupportedLanguage.KOREAN)).thenReturn(Optional.of(course));
        var result = mvc.perform(get(DETAIL_PATH, COURSE_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorDisplayName").value("TripBora"))
                .andExpect(jsonPath("$.summary").value("공개 공식 요약"))
                .andExpect(jsonPath("$.representativeImageUrl").value(course.getRepresentativeImageUrl()))
                .andReturn();
        JsonNode value = contractResponse(result, DETAIL_PATH);
        assertThat(value.path("contentHtml").isNull()).isTrue();
        assertThat(value.path("translationUrl").isNull()).isTrue();
        assertThat(value.toString()).doesNotContain("internal-admin", "내부 표시 제외");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ko", "en", "ja", "zh-CN", "zh-TW"})
    void withdrawnLabelAndContentLanguageFollowTheExistingLanguageCookie(String tag) throws Exception {
        var course = detail("TRAVELER");
        course.setWriterWithdrawn(true);
        course.setNickname("internal-withdrawn");
        SupportedLanguage language = SupportedLanguage.fromLocale(Locale.forLanguageTag(tag)).orElseThrow();
        when(courses.findPublicCourseDetail(COURSE_ID, language)).thenReturn(Optional.of(course));
        mvc.perform(get(DETAIL_PATH, COURSE_ID).cookie(new Cookie(TripBoraLocaleResolver.COOKIE_NAME, tag))
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "ko"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_LANGUAGE, tag))
                .andExpect(jsonPath("$.authorDisplayName").value(messages.getMessage("member.withdrawn", null, language.getLocale())));
    }

    @Test
    void usesTheExistingLocalizedCountryAndActiveThemeOptionsInOrder() throws Exception {
        var a = new CountryCategory();
        a.setId(DESTINATION_ID);
        a.setRegionName("United States");
        var b = new CountryCategory();
        b.setId(44L);
        b.setRegionName("South Korea");
        when(courses.getCourseCountries(SupportedLanguage.ENGLISH)).thenReturn(List.of(a, b));
        when(courses.getCourseThemes()).thenReturn(List.of(theme()));
        var result = mvc.perform(get(FILTERS_PATH).header(HttpHeaders.ACCEPT_LANGUAGE, "en"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_LANGUAGE, "en"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.countries[0].id").value(Long.toString(DESTINATION_ID)))
                .andExpect(jsonPath("$.countries[0].name").value("United States"))
                .andExpect(jsonPath("$.countries[1].id").value("44"))
                .andExpect(jsonPath("$.themes[0].id").value(Long.toString(THEME_ID)))
                .andReturn();
        contractResponse(result, FILTERS_PATH);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "01", "+4", "-4", "foo", "9223372036854775808"})
    void rejectsInvalidPathIdsWithoutQueryingTheService(String id) throws Exception {
        var result = mvc.perform(get(DETAIL_PATH, id))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.violations[0].field").value("courseId"))
                .andExpect(jsonPath("$.violations[0].code").value("INVALID_VALUE"))
                .andReturn();
        contractResponse(result, DETAIL_PATH);
        verifyNoInteractions(courses);
    }

    @Test
    void refusesAddedQueryParametersOnBothNewPaths() throws Exception {
        var detail = mvc.perform(get(DETAIL_PATH, COURSE_ID).param("viewer", "admin"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.violations[0].code").value("UNKNOWN_PARAMETER"))
                .andReturn();
        var filters = mvc.perform(get(FILTERS_PATH).param("kind", "TRAVELER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.violations[0].code").value("UNKNOWN_PARAMETER"))
                .andReturn();
        contractResponse(detail, DETAIL_PATH);
        contractResponse(filters, FILTERS_PATH);
        verifyNoInteractions(courses);
    }

    @Test
    void nonVisibleDetailHasTheSame404ProblemForAnonymousAndAdmin() throws Exception {
        when(courses.findPublicCourseDetail(Long.MAX_VALUE, SupportedLanguage.KOREAN)).thenReturn(Optional.empty());
        var result = mvc.perform(get(DETAIL_PATH, Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andReturn();
        var admin = mvc.perform(get(DETAIL_PATH, Long.MAX_VALUE).with(user("admin").roles("ADMIN")))
                .andExpect(status().isNotFound()).andReturn();
        assertThat(contractResponse(result, DETAIL_PATH)).isEqualTo(contractResponse(admin, DETAIL_PATH));
    }

    @Test
    void failuresOnBothReadsReturnTheSanitized500Problem() throws Exception {
        when(courses.findPublicCourseDetail(COURSE_ID, SupportedLanguage.KOREAN))
                .thenThrow(new IllegalStateException("unpublished diagnostic metadata"));
        when(courses.getCourseCountries(SupportedLanguage.KOREAN))
                .thenThrow(new IllegalStateException("unpublished diagnostic metadata"));
        var detail = mvc.perform(get(DETAIL_PATH, COURSE_ID)).andExpect(status().isInternalServerError()).andReturn();
        var filters = mvc.perform(get(FILTERS_PATH)).andExpect(status().isInternalServerError()).andReturn();
        assertThat(contractResponse(detail, DETAIL_PATH)).isEqualTo(contractResponse(filters, FILTERS_PATH));
        assertThat(contractResponse(detail, DETAIL_PATH).toString()).doesNotContain("diagnostic", "IllegalStateException");
    }

    @Test
    void deniesOtherMethodsAndUnapprovedNestedRoutesBeforeTheService() throws Exception {
        mvc.perform(head(DETAIL_PATH, COURSE_ID).with(user("member"))).andExpect(status().isForbidden());
        mvc.perform(post(FILTERS_PATH).with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(get(DETAIL_PATH + "/edit", COURSE_ID).with(user("member"))).andExpect(status().isForbidden());
        verifyNoInteractions(courses);
    }

    private JsonNode contractResponse(MvcResult result, String path) throws Exception {
        JsonNode spec = json.readTree(Path.of("docs/refactoring/phase04-openapi.json").toFile());
        var response = result.getResponse();
        JsonNode operation = spec.path("paths").path(path).path("get");
        boolean success = response.getStatus() == 200;
        var mediaType = success ? MediaType.APPLICATION_JSON : MediaType.APPLICATION_PROBLEM_JSON;
        content().contentTypeCompatibleWith(mediaType).match(result);
        assertThat(operation.path("security").isEmpty()).isTrue();
        var contract = operation.path("responses").path(Integer.toString(response.getStatus()));
        assertThat(contract.path("headers").has("Cache-Control")).isTrue();
        assertThat(response.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        JsonNode body = json.readTree(response.getContentAsByteArray());
        assertContract(body, contract.path("content").path(mediaType.toString()).path("schema"), spec);
        if (!success) assertThat(body.path("status").intValue()).isEqualTo(response.getStatus());
        return body;
    }

    private static void assertContract(JsonNode value, JsonNode schema, JsonNode spec) {
        assertThat(schema.isMissingNode()).isFalse();
        if (schema.has("$ref")) {
            assertContract(value, spec.at(schema.get("$ref").asText().substring(1)), spec);
        } else if (schema.has("oneOf")) {
            assertContract(value, schema.get("oneOf").get(value.isNull() ? 1 : 0), spec);
        } else if (schema.has("properties")) {
            var names = new ArrayList<String>();
            value.fieldNames().forEachRemaining(names::add);
            schema.path("required").forEach(field -> assertThat(names).contains(field.asText()));
            for (String name : names) assertContract(value.get(name), schema.path("properties").path(name), spec);
        } else if (schema.has("items")) {
            assertThat(value.isArray()).isTrue();
            value.forEach(item -> assertContract(item, schema.get("items"), spec));
        } else {
            String type = schema.path("type").isArray()
                    ? schema.path("type").get(value.isNull() ? 1 : 0).asText() : schema.path("type").asText();
            switch (type) {
                case "string" -> assertThat(value.isTextual()).isTrue();
                case "integer" -> assertThat(value.isIntegralNumber()).isTrue();
                case "boolean" -> assertThat(value.isBoolean()).isTrue();
                case "null" -> assertThat(value.isNull()).isTrue();
                default -> throw new AssertionError("Unexpected schema type " + type);
            }
            if (schema.has("pattern")) assertThat(value.asText()).matches(schema.get("pattern").asText());
        }
    }

    private static CourseDetailDto detail(String kind) {
        var linked = new CourseStopDto();
        linked.setDestinationId(DESTINATION_ID);
        linked.setItemId(500L);
        linked.setCourseDayId(501L);
        linked.setName("경복궁");
        linked.setImageUrl("/uploads/destinations/place.jpg");
        linked.setImageNoDerivatives(true);
        linked.setVisitOrder(1);
        var direct = new CourseStopDto();
        direct.setName("직접 입력 장소");
        direct.setItemType("FOOD");
        direct.setVisitOrder(2);
        direct.setAddress("공개 일정 장소");
        direct.setImageUrl("/uploads/diary-pages/place.jpg");
        var first = new CourseDayDto();
        first.setDayNumber(1);
        first.setTitle("첫날");
        first.setItems(List.of(linked, direct));
        var empty = new CourseDayDto();
        empty.setDayNumber(2);
        var course = new CourseDetailDto();
        course.setId(COURSE_ID);
        course.setUserId(1234L);
        course.setTitle("원문 코스");
        course.setCourseKind(kind);
        course.setNickname("공개 닉네임");
        course.setCountryNames(List.of("대한민국"));
        course.setViews(12);
        course.setCreatedAt(Timestamp.from(Instant.parse("2026-12-14T00:01:02Z")));
        course.setDays(List.of(first, empty));
        course.setThemes(List.of(theme()));
        return course;
    }

    private static CourseThemeDto theme() {
        var theme = new CourseThemeDto();
        theme.setId(THEME_ID);
        theme.setCode("NATURE");
        theme.setName("자연");
        return theme;
    }
}
