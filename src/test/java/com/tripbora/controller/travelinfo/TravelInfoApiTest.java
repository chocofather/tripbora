package com.tripbora.controller.travelinfo;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.SecurityConfig;
import com.tripbora.config.i18n.I18nConfig;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.controller.admin.AdminEventApiController;
import com.tripbora.controller.admin.AdminTravelInfoApiController;
import com.tripbora.controller.admin.AdminTravelInfoInput;
import com.tripbora.controller.event.PublicEventApiController;
import com.tripbora.dto.*;
import com.tripbora.model.*;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.category.InfoCategoryInUseException;
import com.tripbora.service.category.InfoCategoryService;
import com.tripbora.service.category.ReferenceNameLocalizationService;
import com.tripbora.service.event.EventLocalizationService;
import com.tripbora.service.event.EventService;
import com.tripbora.service.post.PostContentSanitizer;
import com.tripbora.service.travelinfo.*;
import com.tripbora.service.travelinfo.structured.StructuredBlock;
import com.tripbora.service.travelinfo.structured.StructuredContent;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({PublicTravelInfoApiController.class, PublicEventApiController.class,
        AdminTravelInfoApiController.class, AdminEventApiController.class})
@Import({SecurityConfig.class, I18nConfig.class, AdminTravelInfoInput.class, PostContentSanitizer.class})
class TravelInfoApiTest {
    private static final long ID = 9007199254740993L;
    private static final String PUBLIC = "/api/v1/travel-info";
    private static final String ADMIN = "/admin/api/v1/travel-info";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RequestMappingHandlerMapping mappings;
    @MockitoBean TravelInfoService articles;
    @MockitoBean FestivalDetailService festivals;
    @MockitoBean FestivalRegistrationService registration;
    @MockitoBean FestivalAdminService festivalAdmin;
    @MockitoBean InfoCategoryService categories;
    @MockitoBean ReferenceNameLocalizationService names;
    @MockitoBean EventService events;
    @MockitoBean EventLocalizationService eventLanguages;
    @MockitoBean CustomLoginSuccessHandler login;
    @MockitoBean CustomLogoutSuccessHandler logout;
    @MockitoBean UserMapper members;

    @Test
    void festivalListKeepsScopeStatusPageAndStringIds() throws Exception {
        var row = new TravelInfoListItemDto();
        row.setId(ID);
        row.setTitle("Festival");
        row.setContentType(TravelInfoContentType.FESTIVAL);
        row.setCategoryId(9L);
        when(articles.getPublicList(TravelInfoScope.INTERNATIONAL, TravelInfoContentType.FESTIVAL,
                List.of(9L), "spring", "upcoming", "event", 48L, 48)).thenReturn(List.of(row));
        when(articles.countPublicList(TravelInfoScope.INTERNATIONAL, TravelInfoContentType.FESTIVAL,
                List.of(9L), "spring", "upcoming")).thenReturn(52L);

        mvc.perform(get("/api/v1/festivals").param("scope", "international").param("categoryId", "9", "9")
                        .param("eventStatus", "upcoming").param("keyword", " spring ")
                        .param("page", "2").param("size", "100").header("Accept-Language", "en"))
                .andExpect(status().isOk()).andExpect(header().string("Content-Language", "en"))
                .andExpect(jsonPath("$.size").value(48)).andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items[0].id").value(Long.toString(ID)))
                .andExpect(jsonPath("$.items[0].url").value("/festivals/" + ID));
        verify(articles).localizePublicList(List.of(row), SupportedLanguage.ENGLISH);
    }

    @Test
    void structuredDetailUsesValidatedBlocksAndSuppressesPrivateMedia() throws Exception {
        var article = article(TravelInfoContentType.GUIDE);
        article.setContentFormat(TravelInfoContentFormat.STRUCTURED);
        article.setStructuredContentJson("internal");
        article.setStructuredContent(new StructuredContent(1, List.of(new StructuredBlock.SectionTitle("intro", "Guide"))));
        article.setContent("<img src='/uploads/travel-info/%2e%2e/diary-pages/private.jpg'><p>Guide</p>");
        when(articles.getPublicDetail(ID)).thenReturn(article);

        mvc.perform(get(PUBLIC + "/" + ID)).andExpect(status().isOk())
                .andExpect(jsonPath("$.structuredContent.blocks[0].type").value("SECTION_TITLE"))
                .andExpect(jsonPath("$.structuredContentJson").doesNotExist())
                .andExpect(jsonPath("$.html").value(not(containsString("private.jpg"))));
    }

    @Test
    void festivalRedirectDoesNotIncrementViewsAndDetailExposesLicense() throws Exception {
        when(festivals.isPublicFestival(ID)).thenReturn(true);
        mvc.perform(get(PUBLIC + "/" + ID)).andExpect(status().isTemporaryRedirect())
                .andExpect(header().string("Location", "/api/v1/festivals/" + ID));
        verifyNoInteractions(articles);
        var image = new InfoImage();
        image.setImageUrl("/uploads/travel-info/festival.jpg");
        image.setLicenseType("KOGL_TYPE_3");
        image.setSourceType("KTO_TOURAPI");
        image.setSourceName("KTO");
        var article = article(TravelInfoContentType.FESTIVAL);
        article.setPeriods(List.of(new TravelInfoPeriodDto(LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 31))));
        when(festivals.getPublicDetail(ID)).thenReturn(new FestivalDetailDto(article, new FestivalInfo(), image));

        mvc.perform(get("/api/v1/festivals/" + ID)).andExpect(status().isOk())
                .andExpect(jsonPath("$.article.periods[0].startDate").value("2026-12-20"))
                .andExpect(jsonPath("$.gallery[0].licenseCode").value("KOGL_TYPE_3"))
                .andExpect(jsonPath("$.gallery[0].noDerivatives").value(true));
    }

    @Test
    void eventDetailSanitizesLegacyHtmlAndDoesNotExposeAuthor() throws Exception {
        var event = new Event();
        event.setId(ID);
        event.setUserId(42L);
        event.setTitle("Event");
        event.setEventType(EventType.STANDARD);
        event.setDescription("<p onclick='bad()'>Event</p><script>bad()</script>");
        when(events.getEventDetail(ID)).thenReturn(event);
        when(eventLanguages.localize(event, SupportedLanguage.KOREAN)).thenReturn(event);
        mvc.perform(get("/api/v1/events/" + ID)).andExpect(status().isOk())
                .andExpect(jsonPath("$.event.eventType").value("STANDARD"))
                .andExpect(jsonPath("$.event.userId").doesNotExist())
                .andExpect(jsonPath("$.html").value("<p>Event</p>"));
    }

    @Test
    void adminRoutesRequireDatabaseSessionRoleAndCsrf() throws Exception {
        String resource = ADMIN + "/7";
        mvc.perform(delete(resource).with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(delete(resource).with(user(account(UserRole.USER))).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(delete(resource).with(user(account(UserRole.ADMIN))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        mvc.perform(post(PUBLIC).with(user(account(UserRole.ADMIN))).with(csrf())).andExpect(status().isForbidden());
        verifyNoInteractions(articles, events);
    }

    @Test
    void articleMultipartDispatchesStructuredFieldsAndFileAndRejectsRoundedId() throws Exception {
        var payload = new MockMultipartFile("article", "", "application/json", """
                {"title":"Guide","contentFormat":"STRUCTURED","contentType":"GUIDE","categoryId":"9",
                 "structuredContent":"{}"}
                """.getBytes(StandardCharsets.UTF_8));
        var file = new MockMultipartFile("thumbnail", "image.jpg", "image/jpeg", new byte[] {1});
        when(articles.create(any(), eq(42L))).thenReturn(ID);
        mvc.perform(multipart(ADMIN).file(payload).file(file).with(user(account(UserRole.ADMIN))).with(csrf()))
                .andExpect(status().isCreated()).andExpect(header().string("Location", ADMIN + "/" + ID));
        verify(articles).create(argThat(form -> form.getCategoryId().equals(9L) && form.getThumbnailFile() == file
                && form.getContentFormat() == TravelInfoContentFormat.STRUCTURED), eq(42L));
        mvc.perform(put(ADMIN + "/7").with(user(account(UserRole.ADMIN))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"categoryId\":9.7}"))
                .andExpect(status().isBadRequest());
        verify(articles, never()).update(anyLong(), any());
    }

    @Test
    void festivalWriteRejectsProviderImportAndKeepsThumbnailOwnershipValidation() throws Exception {
        mvc.perform(post("/admin/api/v1/festivals").with(user(account(UserRole.ADMIN))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ktoFestivalContentId\":\"155\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(registration);
        doThrow(new FestivalValidationException("thumbnailImageId", "invalid"))
                .when(festivalAdmin).update(eq(7L), any());
        mvc.perform(put("/admin/api/v1/festivals/7").with(user(account(UserRole.ADMIN))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"thumbnailImageId\":\"55\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.violations[0].field").value("thumbnailImageId"));
        verify(festivalAdmin).update(eq(7L), argThat(form -> form.getThumbnailImageId().equals(55L)));
    }

    @Test
    void eventMultipartAttachesLanguageSpecificPosterAndCategoryDeletionReportsConflict() throws Exception {
        var form = new MockMultipartFile("event", "", "application/json",
                "{\"title\":\"Event\",\"translations\":[{\"languageCode\":\"en\",\"title\":\"Event\"}]}"
                        .getBytes(StandardCharsets.UTF_8));
        var poster = new MockMultipartFile("posterEn", "poster.jpg", "image/jpeg", new byte[] {7});
        when(events.create(any(), eq(42L))).thenReturn(8L);
        mvc.perform(multipart("/admin/api/v1/events").file(form).file(poster)
                        .with(user(account(UserRole.ADMIN))).with(csrf()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value("8"));
        verify(events).create(argThat(value -> value.getTranslations().get(0).getPosterFile() == poster), eq(42L));

        doThrow(new InfoCategoryInUseException()).when(categories).delete(9L);
        mvc.perform(delete("/admin/api/v1/info-categories/9").with(user(account(UserRole.ADMIN))).with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    void allNewMappingsAreDocumentedAndAdminWritesDeclareCsrf() throws Exception {
        var spec = json.readTree(Path.of("docs/refactoring/phase04-openapi.json").toFile());
        var expected = new HashSet<String>();
        spec.path("paths").properties().forEach(path -> path.getValue().properties().forEach(operation -> {
            String tag = operation.getValue().path("tags").path(0).asText();
            if (!List.of("TravelInformation", "AdminTravelInformation").contains(tag)) return;
            expected.add(operation.getKey().toUpperCase(Locale.ROOT) + " " + path.getKey());
            if (tag.equals("AdminTravelInformation") && !operation.getKey().equals("get")) {
                assertThat(operation.getValue().path("security").path(0).has("DestinationCatalogCsrf")).isTrue();
            }
        }));
        var actual = new HashSet<String>();
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            if (!List.of(PublicTravelInfoApiController.class, PublicEventApiController.class,
                    AdminTravelInfoApiController.class, AdminEventApiController.class).contains(handler.getBeanType())) return;
            mapping.getPatternValues().forEach(path -> mapping.getMethodsCondition().getMethods()
                    .forEach(method -> actual.add(method.name() + " " + path)));
        });
        assertThat(actual).hasSize(27).containsExactlyInAnyOrderElementsOf(expected);
    }

    private static TravelInfoDetailDto article(TravelInfoContentType type) {
        var article = new TravelInfoDetailDto();
        article.setId(ID);
        article.setTitle("Article");
        article.setContentType(type);
        return article;
    }

    private static CustomUserDetails account(UserRole role) {
        var user = new User();
        user.setId(42L);
        user.setUserRole(role);
        return new CustomUserDetails(user);
    }
}
