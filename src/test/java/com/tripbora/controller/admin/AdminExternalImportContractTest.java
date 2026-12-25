package com.tripbora.controller.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.SecurityConfig;
import com.tripbora.dto.DestinationForm;
import com.tripbora.dto.FestivalCreateForm;
import com.tripbora.dto.kto.KtoSelectedPhotoRequest;
import com.tripbora.model.Destination;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.destination.DestinationDuplicateCheck;
import com.tripbora.service.destination.DestinationDuplicateReason;
import com.tripbora.service.destination.DestinationDuplicateStatus;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.destination.DuplicateDestinationException;
import com.tripbora.service.destination.DuplicateDestinationImageException;
import com.tripbora.service.destinationimport.DestinationSaveOrchestrationService;
import com.tripbora.service.kto.DestinationKtoImageManagementService;
import com.tripbora.service.kto.KtoPhotoItemFailureException;
import com.tripbora.service.kto.KtoSelectedPhotoRequestParser;
import com.tripbora.service.kto.KtoTourApiException;
import com.tripbora.service.kto.PhotoDownloadRateLimitedException;
import com.tripbora.service.pixabay.DestinationPixabayImageManagementService;
import com.tripbora.service.pixabay.PixabayApiException;
import com.tripbora.service.pixabay.PixabayPhotoException;
import com.tripbora.service.travelinfo.FestivalRegistrationResult;
import com.tripbora.service.travelinfo.FestivalRegistrationService;
import com.tripbora.service.wikidata.CommonsPhotoSelectionException;
import com.tripbora.service.wikidata.CommonsRateLimitException;
import com.tripbora.service.wikidata.DestinationCommonsImageManagementService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.web.savedrequest.SavedRequest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(AdminExternalImportController.class)
@Import({SecurityConfig.class, AdminExternalImportInput.class, AdminTravelInfoInput.class, KtoSelectedPhotoRequestParser.class})
class AdminExternalImportContractTest {
    private static final String DESTINATIONS = "/admin/api/v1/destinations";
    private static final String FESTIVALS = "/admin/api/v1/festivals";
    private static final String IMPORT_DESTINATION = DESTINATIONS + "/external-import";
    private static final String IMPORT_FESTIVAL = FESTIVALS + "/external-import";
    private static final String IMAGES = DESTINATIONS + "/7/images";
    private static final String OPTIONS = IMAGES + "/import-options";
    private static final String KTO_SELECTION = """
            {"photos":[{"externalContentId":"126508","imageUrl":"https://example.test/photo.jpg",
              "title":"전경","photographer":"Archive","isMain":true}]}
            """;
    private static final KtoSelectedPhotoRequest KTO_PHOTO = new KtoSelectedPhotoRequest(
            "126508", "https://example.test/photo.jpg", "전경", "Archive", true);
    private static final String COMMONS_SEARCH = """
            {"source":"SEARCH","photos":[{"fileName":"Example.jpg","main":true}]}
            """;
    private static final String CATALOG = """
            {"regionId":"11","type":"ATTRACTION","season":"SPRING","categoryIds":["19"],"mainCategoryId":"19",
             "translations":[{"languageCode":"ko","name":"여행지"},{"languageCode":"en","name":"Attraction"}]}
            """;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean DestinationSaveOrchestrationService registration;
    @MockitoBean DestinationService destinations;
    @MockitoBean DestinationImageService images;
    @MockitoBean DestinationKtoImageManagementService kto;
    @MockitoBean DestinationCommonsImageManagementService commons;
    @MockitoBean DestinationPixabayImageManagementService pixabay;
    @MockitoBean FestivalRegistrationService festivals;
    @MockitoBean CustomLoginSuccessHandler login;
    @MockitoBean CustomLogoutSuccessHandler logout;
    @MockitoBean UserMapper members;

    @Test
    void allIngestionCommandsRequireAdminAndCsrfBeforeServiceInvocation() throws Exception {
        for (String route : List.of(IMPORT_DESTINATION, IMPORT_FESTIVAL, IMAGES + "/kto", IMAGES + "/commons", IMAGES + "/pixabay")) {
            mvc.perform(post(route).with(csrf())).andExpect(status().isUnauthorized());
            mvc.perform(post(route).with(user(account(UserRole.USER))).with(csrf())).andExpect(status().isForbidden());
            mvc.perform(post(route).with(user(account(UserRole.ADMIN))))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        }
        mvc.perform(get(OPTIONS).accept(MediaType.TEXT_HTML)).andExpect(status().isUnauthorized());
        mvc.perform(get(OPTIONS).with(user(account(UserRole.USER)))).andExpect(status().isForbidden());
        verifyNoInteractions(registration, destinations, images, kto, commons, pixabay, festivals);
    }

    @Test
    void imageOptionsReadDoesNotReplaceTheLoginReturnPage() throws Exception {
        var session = new MockHttpSession();
        mvc.perform(get("/admin/destinations").session(session).accept(MediaType.TEXT_HTML))
                .andExpect(status().is3xxRedirection());
        var original = (SavedRequest) session.getAttribute("SPRING_SECURITY_SAVED_REQUEST");
        assertThat(original.getRedirectUrl()).contains("/admin/destinations");

        mvc.perform(get(OPTIONS).session(session).accept(MediaType.TEXT_HTML)).andExpect(status().isUnauthorized());
        assertThat(session.getAttribute("SPRING_SECURITY_SAVED_REQUEST")).isSameAs(original);
    }

    @Test
    void importsDestinationWithOriginalProviderSelectionsAndEditorTranslations() throws Exception {
        long id = 9007199254740993L;
        when(registration.registerDestination(any(), eq(42L), anyList())).thenReturn(id);
        String request = """
                {"destination":%s,"ktoContentId":"126508","allowPossibleDuplicate":true,"ktoPhotos":%s}
                """.formatted(CATALOG, json.readTree(KTO_SELECTION).get("photos"));

        mvc.perform(jsonCommand(IMPORT_DESTINATION, request)).andExpect(status().isCreated())
                .andExpect(header().string("Location", DESTINATIONS + "/" + id))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.id").value(Long.toString(id))).andExpect(jsonPath("$.imageWarning").hasJsonPath());

        var form = ArgumentCaptor.forClass(DestinationForm.class);
        verify(registration).registerDestination(form.capture(), eq(42L), eq(List.of(KTO_PHOTO)));
        assertThat(form.getValue().getKtoContentId()).isEqualTo("126508");
        assertThat(form.getValue().isAllowPossibleDuplicate()).isTrue();
        assertThat(form.getValue().getTranslations()).extracting(t -> t.getName()).containsExactly("여행지", "Attraction");
    }

    @Test
    void multipartPassesWikimediaRevisionIdsAndUploadedImagesInOneCommand() throws Exception {
        String request = """
                {"destination":%s,"wikidataQid":"Q243","wikipediaRevisionIds":["9007199254740993",null,null,null,null],
                 "commonsSelection":{"qid":"Q243","photos":[{"fileName":"Example.jpg","main":true}]}}
                """.formatted(CATALOG);
        var data = new MockMultipartFile("import", "", "application/json", request.getBytes(StandardCharsets.UTF_8));
        var image = new MockMultipartFile("images", "photo.jpg", "image/jpeg", new byte[]{1, 2, 3});
        when(registration.registerDestination(any(), eq(42L), eq(List.of()))).thenReturn(7L);

        mvc.perform(multipart(IMPORT_DESTINATION).file(data).file(image).with(user(account(UserRole.ADMIN))).with(csrf()))
                .andExpect(status().isCreated()).andExpect(header().string("Location", DESTINATIONS + "/7"));

        var form = ArgumentCaptor.forClass(DestinationForm.class);
        verify(registration).registerDestination(form.capture(), eq(42L), eq(List.of()));
        assertThat(form.getValue().getImages()).containsExactly(image);
        assertThat(form.getValue().getWikidataQid()).isEqualTo("Q243");
        assertThat(form.getValue().getWikipediaRevisionIds()).containsExactly(9007199254740993L, null, null, null, null);
        assertThat(json.readTree(form.getValue().getCommonsSelectedPhotosJson()).path("photos").get(0).path("fileName").asText())
                .isEqualTo("Example.jpg");
    }

    @Test
    void importsFestivalThroughExistingRegistrationAndPreservesOptionalPhotoWarning() throws Exception {
        when(festivals.create(any(), eq(42L))).thenReturn(new FestivalRegistrationResult(7L, "일부 사진을 저장하지 못했습니다."));
        mvc.perform(jsonCommand(IMPORT_FESTIVAL, """
                {"title":"축제","categoryId":"2","startDate":"2026-12-19","ktoFestivalContentId":"425",
                 "translations":[{"languageCode":"en","title":"Festival"}]}
                """)).andExpect(status().isCreated()).andExpect(header().string("Location", FESTIVALS + "/7"))
                .andExpect(jsonPath("$.imageWarning").value("일부 사진을 저장하지 못했습니다."));

        var form = ArgumentCaptor.forClass(FestivalCreateForm.class);
        verify(festivals).create(form.capture(), eq(42L));
        assertThat(form.getValue().getCategoryId()).isEqualTo(2L);
        assertThat(form.getValue().getKtoFestivalContentId()).isEqualTo("425");
        assertThat(form.getValue().getTranslations().get(0).getTitle()).isEqualTo("Festival");
    }

    @Test
    void readsExistingOptionsWithoutReturningCredentialsAndDelegatesEachProviderSelection() throws Exception {
        when(destinations.findById(7L)).thenReturn(new Destination());
        when(commons.isOverseasDestination(7L)).thenReturn(true);
        when(commons.defaultSearchQuery(7L)).thenReturn("Lyon, France");
        when(commons.findWikidataQid(7L)).thenReturn("Q456");
        when(commons.registeredCommonsFileNames(anyList())).thenReturn(List.of("Existing.jpg"));
        when(pixabay.isConfigured()).thenReturn(true);
        when(pixabay.defaultSearchQuery(7L)).thenReturn("Lyon");
        when(commons.addPhotos(eq(7L), any())).thenReturn(1);
        when(pixabay.addPhotos(7L, List.of(9L, 12L))).thenReturn(2);

        mvc.perform(get(OPTIONS).with(user(account(UserRole.ADMIN)))).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("private")))
                .andExpect(jsonPath("$.overseasDestination").value(true))
                .andExpect(jsonPath("$.commonsSearchQuery").value("Lyon, France"))
                .andExpect(jsonPath("$.wikidataQid").value("Q456"))
                .andExpect(jsonPath("$.registeredCommonsFiles[0]").value("Existing.jpg"))
                .andExpect(jsonPath("$.pixabayConfigured").value(true))
                .andExpect(jsonPath("$.pixabaySearchQuery").value("Lyon"))
                .andExpect(jsonPath("$.pixabaySelectionLimit").value(DestinationPixabayImageManagementService.MAX_SELECTION))
                .andExpect(jsonPath("$.apiKey").doesNotExist());
        mvc.perform(jsonCommand(IMAGES + "/kto", KTO_SELECTION)).andExpect(status().isNoContent());
        mvc.perform(jsonCommand(IMAGES + "/commons", COMMONS_SEARCH)).andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(1));
        mvc.perform(jsonCommand(IMAGES + "/pixabay", "{\"photoIds\":[\"9\",\"12\"]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.added").value(2));
        verify(kto).addPhotos(7L, List.of(KTO_PHOTO));
        verify(commons).addPhotos(7L, json.readTree(COMMONS_SEARCH).toString());
        verify(pixabay).addPhotos(7L, List.of(9L, 12L));
    }

    @Test
    void invalidSelectionsAndMissingDestinationCannotReachProviders() throws Exception {
        mvc.perform(jsonCommand(IMPORT_DESTINATION, "{\"destination\":" + CATALOG + "}")).andExpect(status().isBadRequest());
        mvc.perform(jsonCommand(IMPORT_FESTIVAL, "{\"title\":\"축제\",\"categoryId\":\"2\"}")).andExpect(status().isBadRequest());
        mvc.perform(jsonCommand(IMPORT_FESTIVAL, "{\"title\":\"축제\",\"categoryId\":\"2\",\"ktoFestivalContentId\":425}"))
                .andExpect(status().isBadRequest());
        mvc.perform(jsonCommand(IMAGES + "/kto", KTO_SELECTION.replace("\"isMain\"", "\"licenseType\"")))
                .andExpect(status().isBadRequest());
        mvc.perform(jsonCommand(IMAGES + "/commons", COMMONS_SEARCH.replace("\"main\"", "\"licenseType\"")))
                .andExpect(status().isBadRequest());
        mvc.perform(jsonCommand(IMAGES + "/pixabay", "{\"photoIds\":[9]}")).andExpect(status().isBadRequest());
        mvc.perform(jsonCommand(IMAGES + "/pixabay", "{\"photoIds\":[\"9\"],\"photoIds\":[\"12\"]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(jsonCommand(IMAGES + "/kto", KTO_SELECTION)).andExpect(status().isNotFound());
        mvc.perform(get(OPTIONS).with(user(account(UserRole.ADMIN)))).andExpect(status().isNotFound());
        verifyNoInteractions(registration, images, kto, commons, pixabay, festivals);
    }

    @Test
    void reportsDuplicateRateLimitsAndTimeoutWithoutEchoingProviderDetails() throws Exception {
        when(registration.registerDestination(any(), eq(42L), anyList())).thenThrow(new DuplicateDestinationException(
                new DestinationDuplicateCheck(DestinationDuplicateStatus.POSSIBLE_DUPLICATE,
                        DestinationDuplicateReason.NAME_AND_NEARBY, 8L, "internal-provider-data", 90, "internal-provider-data")));
        when(destinations.findById(7L)).thenReturn(new Destination());
        doThrow(new KtoPhotoItemFailureException(1, "126508", "internal-provider-data", "PRIVATE",
                KtoPhotoItemFailureException.Stage.DOWNLOAD, "internal-provider-data",
                new PhotoDownloadRateLimitedException("20")))
                .doThrow(new KtoPhotoItemFailureException(1, "126508", "internal-provider-data", "PRIVATE",
                        KtoPhotoItemFailureException.Stage.LICENSE, "internal-provider-data", KtoTourApiException.missingApiKey()))
                .when(kto).addPhotos(7L, List.of(KTO_PHOTO));
        when(commons.addPhotos(eq(7L), any())).thenThrow(new CommonsRateLimitException(Duration.ofSeconds(8)));
        when(pixabay.addPhotos(7L, List.of(9L)))
                .thenThrow(new PixabayApiException(PixabayApiException.Reason.TIMEOUT, "internal-provider-data"));

        mvc.perform(jsonCommand(IMPORT_DESTINATION, "{\"destination\":" + CATALOG + ",\"ktoContentId\":\"126508\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DUPLICATE_CONFIRMATION_REQUIRED"))
                .andExpect(jsonPath("$.duplicate.destinationId").value("8")).andExpect(jsonPath("$.duplicate.distanceMeters").value(90))
                .andExpect(content().string(not(containsString("internal-provider-data"))));
        mvc.perform(jsonCommand(IMAGES + "/kto", KTO_SELECTION)).andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "20")).andExpect(jsonPath("$.item.position").value(1))
                .andExpect(jsonPath("$.item.stage").value("download"))
                .andExpect(content().string(not(containsString("internal-provider-data"))));
        mvc.perform(jsonCommand(IMAGES + "/kto", KTO_SELECTION)).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PROVIDER_UNAVAILABLE")).andExpect(jsonPath("$.item.stage").value("license"))
                .andExpect(content().string(not(containsString("internal-provider-data"))));
        mvc.perform(jsonCommand(IMAGES + "/commons", COMMONS_SEARCH)).andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "8"));
        mvc.perform(jsonCommand(IMAGES + "/pixabay", "{\"photoIds\":[\"9\"]}")).andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.code").value("UPSTREAM_TIMEOUT"))
                .andExpect(content().string(not(containsString("internal-provider-data"))));
    }

    /** 제한을 기록한 뒤 응답할 때까지 시계가 조금 흘러도 헤더는 공급자가 알린 20초를 초 단위로 올림해 유지한다. */
    @Test
    void retryAfterStaysTwentySecondsWhenPartOfTheFirstSecondHasPassed() throws Exception {
        when(destinations.findById(7L)).thenReturn(new Destination());
        for (Duration remaining : List.of(Duration.ofSeconds(20), Duration.ofNanos(19_999_002_300L),
                Duration.ofNanos(19_997_272_500L), Duration.ofNanos(19_000_000_001L))) {
            doThrow(new CommonsRateLimitException(remaining)).when(commons).addPhotos(eq(7L), any());

            mvc.perform(jsonCommand(IMAGES + "/commons", COMMONS_SEARCH)).andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.code").value("UPSTREAM_RATE_LIMITED"))
                    .andExpect(header().string("Retry-After", "20"));
        }
    }

    /** 이미 등록된 사진은 내려받기 전에 막히든 저장 직전에 막히든 같은 입력 오류로 응답한다. */
    @Test
    void alreadyRegisteredCommonsPhotoIsAnInputErrorWithoutEchoingTheFileName() throws Exception {
        when(destinations.findById(7L)).thenReturn(new Destination());
        String message = "이미 이 여행지에 등록된 Commons 사진입니다: internal-provider-data";
        for (RuntimeException duplicate : List.of(new CommonsPhotoSelectionException(message),
                new DuplicateDestinationImageException(message))) {
            doThrow(duplicate).when(commons).addPhotos(eq(7L), any());

            mvc.perform(jsonCommand(IMAGES + "/commons", COMMONS_SEARCH)).andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(content().json("""
                            {"type":"about:blank","title":"가져오기 입력 또는 사진 선택을 확인해 주세요.",
                             "status":400,"code":"INVALID_INPUT"}""", JsonCompareMode.STRICT));
        }
    }

    @Test
    void alreadyRegisteredPixabayPhotoIsAnInputErrorWithoutEchoingTheMessage() throws Exception {
        when(destinations.findById(7L)).thenReturn(new Destination());
        String message = "이미 이 여행지에 등록된 Pixabay 사진입니다: internal-provider-data";
        for (RuntimeException duplicate : List.of(new PixabayPhotoException(message),
                new DuplicateDestinationImageException(message))) {
            doThrow(duplicate).when(pixabay).addPhotos(7L, List.of(9L));

            mvc.perform(jsonCommand(IMAGES + "/pixabay", "{\"photoIds\":[\"9\"]}")).andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(content().json("""
                            {"type":"about:blank","title":"가져오기 입력 또는 사진 선택을 확인해 주세요.",
                             "status":400,"code":"INVALID_INPUT"}""", JsonCompareMode.STRICT));
        }
    }

    private static MockHttpServletRequestBuilder jsonCommand(String path, String body) {
        return post(path).with(user(account(UserRole.ADMIN))).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static CustomUserDetails account(UserRole role) {
        var user = new User();
        user.setId(42L);
        user.setUserRole(role);
        return new CustomUserDetails(user);
    }
}
