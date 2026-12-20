package com.tripbora.controller.course.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.SecurityConfig;
import com.tripbora.config.i18n.I18nConfig;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.config.i18n.TripBoraLocaleResolver;
import com.tripbora.controller.recommend.RandomRecommendController;
import com.tripbora.course.api.PublicCourseCatalogController;
import com.tripbora.course.application.CourseCatalogService;
import com.tripbora.dto.CourseCardDto;
import com.tripbora.dto.CourseCatalogPage;
import com.tripbora.dto.CourseThemeDto;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.service.course.CourseService;
import com.tripbora.service.recommend.RandomRecommendService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.tripbora.course.api.PublicCourseCatalogController.PATH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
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

/** DB를 사용하지 않는 웹 슬라이스에서 실제 Security Filter Chain과 응답 계약을 확인한다. */
@WebMvcTest(controllers = {PublicCourseCatalogController.class, RandomRecommendController.class},
        properties = "seo.site-base-url=https://catalog.example.test")
@Import({SecurityConfig.class, I18nConfig.class})
class PublicCourseCatalogApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean CourseCatalogService catalog;
    @MockitoBean CourseService courses;
    @MockitoBean RandomRecommendService recommendations;
    @MockitoBean CustomLoginSuccessHandler login;
    @MockitoBean CustomLogoutSuccessHandler logout;
    @MockitoBean UserMapper users;

    @Test
    void anonymousGetKeepsOpenApiShapeAndOnlySerializesPublicDisplayFields() throws Exception {
        CourseThemeDto theme = new CourseThemeDto();
        theme.setId(Long.MAX_VALUE);
        theme.setCode("nature");
        theme.setName("자연");
        theme.setCourseId(123L);
        theme.setDisplayOrder(3);
        CourseCardDto official = card(9007199254740993L, "OFFICIAL", "내부 운영자", false,
                "/uploads/course/cover/example.jpg");
        official.setThemes(List.of(theme));
        CourseCardDto traveler = card(2L, "TRAVELER", "공개 별명", false,
                "https://catalog.example.test/uploads/destinations/photo.jpg");
        CourseCardDto withdrawn = card(3L, "TRAVELER", "탈퇴 전 내부 값", true,
                "/uploads/diary-pages/private.jpg");
        when(catalog.browse("OFFICIAL", null, null, "latest", 1)).thenReturn(
                page(List.of(official, traveler, withdrawn), 3, 1, 1, "OFFICIAL", null, null, "latest"));

        var request = mvc.perform(get(PATH).header(HttpHeaders.ACCEPT_LANGUAGE, "ko"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().string(HttpHeaders.CONTENT_LANGUAGE, "ko"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.items[0].id").value("9007199254740993"))
                .andExpect(jsonPath("$.items[0].detailUrl").value("/courses/9007199254740993"))
                .andExpect(jsonPath("$.items[0].themes[0].id").value(Long.toString(Long.MAX_VALUE)))
                .andExpect(jsonPath("$.items[0].authorDisplayName").value("TripBora"))
                .andExpect(jsonPath("$.items[0].representativeImageUrl").value("/uploads/course/cover/example.jpg"))
                .andExpect(jsonPath("$.items[0].imageNoDerivatives").value(true))
                .andExpect(jsonPath("$.items[1].authorDisplayName").value("공개 별명"))
                .andExpect(jsonPath("$.items[1].representativeImageUrl").value(traveler.getRepresentativeImageUrl()))
                .andExpect(jsonPath("$.items[2].authorDisplayName").value("탈퇴한 회원"))
                .andExpect(jsonPath("$.items[2].representativeImageUrl").value("/images/default.png"))
                .andExpect(jsonPath("$.items[2].imageNoDerivatives").value(false))
                .andReturn();

        String body = request.getResponse().getContentAsString();
        assertThat(body).doesNotContain("내부 운영자", "탈퇴 전 내부 값", "private.jpg");
        JsonNode response = json.readTree(body);
        JsonNode schemas = json.readTree(Path.of("docs/refactoring/phase04-openapi.json").toFile())
                .path("components").path("schemas");
        assertFields(response, schemas.path("CoursePage"));
        assertFields(response.path("paging"), schemas.path("CoursePaging"));
        assertFields(response.path("filters"), schemas.path("CourseFilters"));
        assertThat(response.path("filters").path("countryId").isNull()).isTrue();
        assertThat(response.path("filters").path("themeId").isNull()).isTrue();
        response.path("items").forEach(item -> assertFields(item, schemas.path("CourseSummary")));
        assertFields(response.path("items").get(0).path("themes").get(0), schemas.path("ThemeSummary"));
        verify(catalog).browse("OFFICIAL", null, null, "latest", 1);
    }

    @Test
    void bothLargeFilterIdsAndViewsReachTheServiceAndPreserveItsOrderAndPageCorrection() throws Exception {
        long country = 9007199254740993L;
        long theme = Long.MAX_VALUE;
        when(catalog.browse("TRAVELER", country, theme, "views", Integer.MAX_VALUE)).thenReturn(page(
                List.of(card(5L, "TRAVELER", "첫째", false, null), card(4L, "TRAVELER", "둘째", false, null)),
                26, 3, 3, "TRAVELER", country, theme, "views"));

        mvc.perform(get(PATH).param("kind", "TRAVELER").param("countryId", Long.toString(country))
                        .param("themeId", Long.toString(theme)).param("sort", "views")
                        .param("page", Integer.toString(Integer.MAX_VALUE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value("5"))
                .andExpect(jsonPath("$.items[1].id").value("4"))
                .andExpect(jsonPath("$.filters.countryId").value(Long.toString(country)))
                .andExpect(jsonPath("$.filters.themeId").value(Long.toString(theme)))
                .andExpect(jsonPath("$.filters.sort").value("views"))
                .andExpect(jsonPath("$.paging.requestedPage").value(Integer.MAX_VALUE))
                .andExpect(jsonPath("$.paging.page").value(3))
                .andExpect(jsonPath("$.paging.pageSize").value(12))
                .andExpect(jsonPath("$.paging.totalItems").value(26))
                .andExpect(jsonPath("$.paging.totalPages").value(3));
        verify(catalog).browse("TRAVELER", country, theme, "views", Integer.MAX_VALUE);
    }

    @Test
    void validUnknownCountryYieldsEmptyPageAndKeepsTheRequestedPage() throws Exception {
        when(catalog.browse("OFFICIAL", 29L, null, "latest", 3)).thenReturn(
                page(List.of(), 0, 1, 1, "OFFICIAL", 29L, null, "latest"));

        mvc.perform(get(PATH).param("countryId", "29").param("page", "3").with(user("member")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.paging.requestedPage").value(3))
                .andExpect(jsonPath("$.paging.page").value(1))
                .andExpect(jsonPath("$.paging.totalItems").value(0))
                .andExpect(jsonPath("$.paging.totalPages").value(1))
                .andExpect(jsonPath("$.filters.countryId").value("29"));
        verify(catalog).browse("OFFICIAL", 29L, null, "latest", 3);
    }

    @Test
    void selectedLanguageCookieTakesPrecedenceAndUsesTheExistingWithdrawnLabel() throws Exception {
        var withdrawn = card(9L, "TRAVELER", "private nickname", true, null);
        when(catalog.browse("TRAVELER", null, null, "latest", 1)).thenReturn(
                page(List.of(withdrawn), 1, 1, 1, "TRAVELER", null, null, "latest"));

        mvc.perform(get(PATH).param("kind", "TRAVELER").header(HttpHeaders.ACCEPT_LANGUAGE, "ja")
                        .cookie(new Cookie(TripBoraLocaleResolver.COOKIE_NAME, "en")))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_LANGUAGE, "en"))
                .andExpect(jsonPath("$.items[0].authorDisplayName").value("Former member"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=0", "page=-1", "page=2147483648", "page=1.5", "page=",
            "countryId=01", "countryId=-1", "themeId=9223372036854775808", "countryId=%2B1",
            "themeId=%201", "themeId=", "sort=VIEWS", "kind=official", "kind=", "page=1&page=1",
            "countryId=1&countryId=2", "pageSize=12", "unknown=secret-value"})
    void rejectsInvalidParametersWithoutCallingTheService(String query) throws Exception {
        var result = mvc.perform(get(URI.create(PATH + "?" + query)).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.violations[0].field").isString())
                .andExpect(jsonPath("$.violations[0].code").isString())
                .andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain("secret-value", "unknown");
        verifyNoInteractions(catalog);
    }

    @Test
    void unexpectedFailureIsASanitizedProblem() throws Exception {
        when(catalog.browse("OFFICIAL", null, null, "latest", 1))
                .thenThrow(new IllegalStateException("internal SQL and credentials"));

        var result = mvc.perform(get(PATH))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.violations").doesNotExist())
                .andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain("internal SQL", "credentials", "Exception");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://external.example.test/images/example.jpg", "//catalog.example.test/images/example.jpg",
            "https://catalog.example.test:444/images/example.jpg", "/uploads/course/cover/../../diary-pages/example.jpg",
            "/uploads/course/cover/%2E%2E/example.jpg", "/images/example.jpg?token=secret-value"})
    void onlyApprovedPublicImageUrlsAreReturned(String url) throws Exception {
        when(catalog.browse("OFFICIAL", null, null, "latest", 1)).thenReturn(page(
                List.of(card(1L, "OFFICIAL", "public", false, url)), 1, 1, 1, "OFFICIAL", null, null, "latest"));

        mvc.perform(get(PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].representativeImageUrl").value("/images/default.png"))
                .andExpect(jsonPath("$.items[0].imageNoDerivatives").value(false));
    }

    @Test
    void theV1RuleDoesNotOpenOtherMethodsOrChangeTheLegacyPublicRecommendation() throws Exception {
        mvc.perform(post(PATH).with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(head(PATH).with(user("member"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/unknown").with(user("member"))).andExpect(status().isForbidden());
        verifyNoInteractions(catalog);

        when(recommendations.getRandomTravelByScope("domestic", null, SupportedLanguage.KOREAN))
                .thenReturn(Optional.empty());
        mvc.perform(get("/api/random-recommend").param("scope", "domestic"))
                .andExpect(status().isNoContent());
    }

    private static void assertFields(JsonNode value, JsonNode schema) {
        List<String> actual = new ArrayList<>();
        value.fieldNames().forEachRemaining(actual::add);
        List<String> allowed = new ArrayList<>();
        schema.path("properties").fieldNames().forEachRemaining(allowed::add);
        assertThat(actual).containsExactlyInAnyOrderElementsOf(allowed);
    }

    private static CourseCardDto card(long id, String kind, String nickname, boolean withdrawn, String image) {
        var card = new CourseCardDto();
        card.setId(id);
        card.setTitle("공개 코스");
        card.setCourseKind(kind);
        card.setUserId(307L);
        card.setNickname(nickname);
        card.setWriterWithdrawn(withdrawn);
        card.setRepresentativeImageUrl(image);
        card.setImageNoDerivatives(true);
        return card;
    }

    private static CourseCatalogPage page(List<CourseCardDto> cards, int total, int current, int pages,
                                          String kind, Long country, Long theme, String sort) {
        return new CourseCatalogPage(cards, total, current, pages, kind, country, theme, sort);
    }
}
