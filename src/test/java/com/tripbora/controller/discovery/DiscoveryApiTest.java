package com.tripbora.controller.discovery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.MissingEmailAccountFilterConfig;
import com.tripbora.config.RestrictedAccountFilterConfig;
import com.tripbora.config.SecurityConfig;
import com.tripbora.config.WithdrawalPendingAccountFilterConfig;
import com.tripbora.config.i18n.I18nConfig;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.GlobalSearchResultDto;
import com.tripbora.dto.HomeFestivalDto;
import com.tripbora.dto.RecommendDestinationDto;
import com.tripbora.dto.SeasonDestinationDto;
import com.tripbora.dto.TravelInfoListItemDto;
import com.tripbora.model.DestinationTranslation;
import com.tripbora.model.Event;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.model.UserStatus;
import com.tripbora.repository.search.GlobalSearchMapper;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationLocalizationService;
import com.tripbora.service.destination.DestinationViewClock;
import com.tripbora.service.discovery.HomeDiscoveryService;
import com.tripbora.service.event.EventLocalizationService;
import com.tripbora.service.event.EventService;
import com.tripbora.service.file.DestinationCardThumbnailService;
import com.tripbora.service.recommend.DestinationRecommendService;
import com.tripbora.service.recommend.PopularRecommendService;
import com.tripbora.service.search.GlobalSearchServiceImpl;
import com.tripbora.service.travelinfo.FestivalDetailService;
import com.tripbora.service.travelinfo.TravelInfoService;
import com.tripbora.service.user.CustomUserDetailsService;
import com.tripbora.service.user.MissingEmailRegistrationService;
import com.tripbora.service.user.UserSanctionService;
import com.tripbora.service.user.WithdrawalGraceService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.LongStream;

import static com.tripbora.security.DiscoveryApiSecurity.HOME;
import static com.tripbora.security.DiscoveryApiSecurity.SEARCH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(DiscoveryApiController.class)
@Import({SecurityConfig.class, I18nConfig.class, HomeDiscoveryService.class, GlobalSearchServiceImpl.class,
        CustomUserDetailsService.class, RestrictedAccountFilterConfig.class, WithdrawalPendingAccountFilterConfig.class,
        MissingEmailAccountFilterConfig.class})
class DiscoveryApiTest {
    private static final long MEMBER = 7L;
    private static final long ID = 9007199254740993L;
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 19);
    private static final String PUBLIC_PHOTO = "/uploads/destinations/sample.jpg";
    private static final String PRIVATE_PHOTO = "/uploads/diary-pages/private.png";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RequestMappingHandlerMapping mappings;
    @MockitoBean CustomLoginSuccessHandler login;
    @MockitoBean CustomLogoutSuccessHandler logout;
    @MockitoBean UserMapper users;
    @MockitoBean UserSanctionService sanctions;
    @MockitoBean WithdrawalGraceService withdrawal;
    @MockitoBean MissingEmailRegistrationService missingEmail;
    @MockitoBean GlobalSearchMapper search;
    @MockitoBean DestinationLocalizationService destinationLocalization;
    @MockitoBean DestinationImageService images;
    @MockitoBean DestinationRecommendService recommendations;
    @MockitoBean PopularRecommendService popular;
    @MockitoBean DestinationViewClock clock;
    @MockitoBean DestinationCardThumbnailService thumbnails;
    @MockitoBean FestivalDetailService festivals;
    @MockitoBean TravelInfoService travelInfo;
    @MockitoBean EventService events;
    @MockitoBean EventLocalizationService eventLocalization;

    @BeforeEach
    void fixtures() {
        when(clock.today()).thenReturn(TODAY);
        when(users.findStatusById(MEMBER)).thenReturn(UserStatus.ACTIVE);
        when(withdrawal.resolveAccess(MEMBER, null)).thenReturn(WithdrawalGraceService.Outcome.NOT_PENDING);
    }

    @Test
    void searchUsesExistingLiteralQueryAndTranslatedPageWithPublicFields() throws Exception {
        var result = result("destination", PRIVATE_PHOTO);
        var translation = new DestinationTranslation();
        translation.setName("Translated destination");
        translation.setShortDescription("<p>Translated summary</p>");
        when(search.count("Lake!_!%", "destination", "en")).thenReturn(11L);
        when(search.search("Lake!_!%", "destination", "en", 10L, 10)).thenReturn(List.of(result));
        when(destinationLocalization.resolveLocalizedContentByDestinationIds(List.of(ID), SupportedLanguage.ENGLISH))
                .thenReturn(Map.of(ID, translation));

        mvc.perform(get(SEARCH).cookie(new Cookie("TRIPBORA_LOCALE", "en"))
                        .header("Accept-Language", "ko").param("q", " Lake_% ").param("type", " DESTINATION ")
                        .param("page", "8"))
                .andExpect(status().isOk()).andExpect(header().string("Content-Language", "en"))
                .andExpect(header().string("Cache-Control", "no-store, private"))
                .andExpect(jsonPath("$.query").value("Lake_%")).andExpect(jsonPath("$.type").value("destination"))
                .andExpect(jsonPath("$.currentPage").value(2)).andExpect(jsonPath("$.pageSize").value(10))
                .andExpect(jsonPath("$.pageStart").value(1)).andExpect(jsonPath("$.pageEnd").value(2))
                .andExpect(jsonPath("$.results[0].id").value(Long.toString(ID)))
                .andExpect(jsonPath("$.results[0].title").value("Translated destination"))
                .andExpect(jsonPath("$.results[0].summary").value("Translated summary"))
                .andExpect(jsonPath("$.results[0].createdAt").value("2026-01-02T03:04:05Z"))
                .andExpect(content().string(not(containsString(PRIVATE_PHOTO))));
        verify(search).count("Lake!_!%", "destination", "en");
        verify(search).search("Lake!_!%", "destination", "en", 10L, 10);
        verifyNoInteractions(users);
    }

    @Test
    void emptySearchReadsNothingAndInvalidTypeAndPageRetainExistingFallback() throws Exception {
        mvc.perform(get(SEARCH).param("q", " ").param("type", "notice"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.results").isEmpty())
                .andExpect(jsonPath("$.type").value("notice")).andExpect(jsonPath("$.totalPages").value(0));
        verifyNoInteractions(search);

        var event = result("event", "/uploads/events/public.jpg");
        event.setStartDate(TODAY);
        event.setEndDate(TODAY.plusDays(1));
        event.setDetailUrl("/events/" + ID);
        when(search.count("festival", "all", "ko")).thenReturn(1L);
        when(search.search("festival", "all", "ko", 0L, 10)).thenReturn(List.of(event));
        mvc.perform(get(SEARCH).param("q", "festival").param("type", "other").param("page", "2147483648"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.type").value("all"))
                .andExpect(jsonPath("$.currentPage").value(1))
                .andExpect(jsonPath("$.results[0].detailUrl").value("/events/" + ID))
                .andExpect(jsonPath("$.results[0].startDate").value("2026-12-19"))
                .andExpect(jsonPath("$.results[0].thumbnailUrl").value("/uploads/events/public.jpg"));
        verifyNoInteractions(destinationLocalization);
    }

    @Test
    void homeReusesPublicSectionsAndQueriesOnlyDisplayedImageLicensesOnce() throws Exception {
        var hero = new TravelInfoListItemDto();
        hero.setId(ID);
        hero.setTitle("Guide");
        hero.setBookmarked(true);
        hero.setThumbnailUrl(PRIVATE_PHOTO);
        when(travelInfo.getHomeHeroItems(5, SupportedLanguage.ENGLISH)).thenReturn(List.of(hero));
        var event = new Event();
        event.setId(2L);
        event.setUserId(MEMBER);
        event.setTitle("Promotion");
        event.setDescription("<p>Plain promotion</p>");
        event.setEventImg("/uploads/events/banner.jpg");
        when(events.getHomePromotionEvents(TODAY, 5)).thenReturn(List.of(event));
        when(eventLocalization.localizeAll(List.of(event), SupportedLanguage.ENGLISH)).thenReturn(List.of(event));
        var festival = new HomeFestivalDto();
        festival.setId(3L);
        festival.setTitle("Festival");
        festival.setEventStatus("upcoming");
        festival.setStartDate(TODAY.plusDays(2));
        festival.setEndDate(TODAY.plusDays(3));
        when(festivals.getHomeFestivals(TODAY, SupportedLanguage.ENGLISH)).thenReturn(List.of(festival));
        var landmark = card(4L, PUBLIC_PHOTO);
        landmark.setCardPositionX(20);
        landmark.setCardImageUrl("/thumbnails/destinations/v1/480/sample.jpg");
        landmark.setCardImageSrcset(landmark.getCardImageUrl() + " 480w");
        when(recommendations.findHomeLandmarks(SupportedLanguage.ENGLISH)).thenReturn(List.of(landmark));
        when(recommendations.findTrendingDestinations(TODAY, 5, SupportedLanguage.ENGLISH))
                .thenReturn(List.of(card(5L, "/uploads/destinations/not-shown.jpg")));
        var fallback = new RecommendDestinationDto();
        fallback.setId(6L);
        fallback.setName("Popular");
        fallback.setImageUrl(PUBLIC_PHOTO);
        when(popular.findDomesticPopular(5, SupportedLanguage.ENGLISH)).thenReturn(List.of(fallback));
        when(images.noDerivativeImageUrls(List.of(PUBLIC_PHOTO))).thenReturn(Set.of(PUBLIC_PHOTO));

        mvc.perform(get(HOME).cookie(new Cookie("TRIPBORA_LOCALE", "en")))
                .andExpect(status().isOk()).andExpect(header().string("Content-Language", "en"))
                .andExpect(jsonPath("$.hero[0].detailUrl").value("/travel-info/" + ID))
                .andExpect(jsonPath("$.hero[0].bookmarked").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.promotions[0].description").value("Plain promotion"))
                .andExpect(jsonPath("$.promotions[0].userId").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.festivals[0].eventStatus").value("upcoming"))
                .andExpect(jsonPath("$.festivals[0].startDate").value("2026-12-21"))
                .andExpect(jsonPath("$.landmarks[0].cardPositionX").value(20))
                .andExpect(jsonPath("$.landmarks[0].imageNoDerivatives").value(true))
                .andExpect(jsonPath("$.landmarks[0].cardImageUrl").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.popularTrending").value(false))
                .andExpect(jsonPath("$.popular[0].id").value("6"))
                .andExpect(content().string(not(containsString(PRIVATE_PHOTO))));
        verify(clock).today();
        verify(events).getHomePromotionEvents(TODAY, 5);
        verify(festivals).getHomeFestivals(TODAY, SupportedLanguage.ENGLISH);
        verify(images).noDerivativeImageUrls(List.of(PUBLIC_PHOTO));
        verifyNoMoreInteractions(images);
    }

    @Test
    void fiveTrendingDestinationsNeverLoadTheDomesticFallback() throws Exception {
        var cards = LongStream.rangeClosed(1, 5).mapToObj(id -> card(id, PUBLIC_PHOTO)).toList();
        when(recommendations.findTrendingDestinations(TODAY, 5, SupportedLanguage.KOREAN)).thenReturn(cards);
        mvc.perform(get(HOME)).andExpect(status().isOk()).andExpect(jsonPath("$.popularTrending").value(true))
                .andExpect(jsonPath("$.popular.length()").value(5)).andExpect(jsonPath("$.popular[4].id").value("5"));
        verifyNoInteractions(popular);
        verify(images).noDerivativeImageUrls(List.of(PUBLIC_PHOTO));
    }

    @Test
    void contentIsPublicWithoutProfileReadsButExistingAccountIsolationStillApplies() throws Exception {
        var guest = mvc.perform(get(HOME)).andExpect(status().isOk()).andReturn().getResponse();
        mvc.perform(get(HOME).with(user(member()))).andExpect(status().isOk())
                .andExpect(content().json(guest.getContentAsString()))
                .andExpect(jsonPath("$.isLoggedIn").doesNotHaveJsonPath());
        verify(users, never()).findProfileImageById(anyLong());

        when(users.findStatusById(MEMBER)).thenReturn(UserStatus.RESTRICTED);
        mvc.perform(get(SEARCH).with(user(member())).param("q", "test")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_RESTRICTED"));
        when(users.findStatusById(MEMBER)).thenReturn(UserStatus.WITHDRAWAL_PENDING);
        when(withdrawal.resolveAccess(MEMBER, null)).thenReturn(WithdrawalGraceService.Outcome.IN_GRACE);
        mvc.perform(get(HOME).with(user(member()))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WITHDRAWAL_PENDING"));
        when(users.findStatusById(MEMBER)).thenReturn(UserStatus.ACTIVE);
        when(missingEmail.requiresEmailRegistration(MEMBER)).thenReturn(true);
        mvc.perform(get(SEARCH).with(user(member()))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMAIL_VERIFICATION_REQUIRED"));
        verifyNoInteractions(search);
    }

    @Test
    void rejectsUndefinedQueriesAndMethodsBeforeInvokingServicesAndDoesNotSaveNavigation() throws Exception {
        mvc.perform(get(HOME).param("userId", "7")).andExpect(status().isBadRequest());
        mvc.perform(get(SEARCH).param("q", "one", "two")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        mvc.perform(post(HOME).with(user(member())).with(csrf())).andExpect(status().isForbidden());
        var session = new MockHttpSession();
        mvc.perform(get("/mypage").session(session).accept(MediaType.TEXT_HTML)).andExpect(status().is3xxRedirection());
        String key = "SPRING_SECURITY_SAVED_REQUEST";
        Object saved = session.getAttribute(key);
        assertThat(saved).isNotNull();
        mvc.perform(get("/api/v1/discovery/unknown").session(session).accept(MediaType.TEXT_HTML))
                .andExpect(status().isUnauthorized());
        assertThat(session.getAttribute(key)).isSameAs(saved);
        verifyNoInteractions(search, travelInfo, festivals, recommendations);
    }

    @Test
    void errorsDoNotReturnStoredSearchTextOrUnexpectedExceptionMessages() throws Exception {
        when(search.count("private input", "all", "ko")).thenThrow(new IllegalStateException("fixture database detail"));
        mvc.perform(get(SEARCH).param("q", "private input")).andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().string(not(containsString("private input"))))
                .andExpect(content().string(not(containsString("fixture database detail"))))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
    }

    @Test
    void discoveryOpenApiDocumentsActualPublicGetMethods() throws Exception {
        var spec = json.readTree(Path.of("docs/refactoring/phase04-openapi.json").toFile());
        var paths = mappings.getHandlerMethods().entrySet().stream()
                .filter(entry -> entry.getValue().getBeanType() == DiscoveryApiController.class)
                .flatMap(entry -> entry.getKey().getMethodsCondition().getMethods().stream()
                        .flatMap(method -> entry.getKey().getPatternValues().stream().map(path -> {
                            var operation = spec.path("paths").path(path).path(method.asHttpMethod().name().toLowerCase(java.util.Locale.ROOT));
                            assertThat(operation.path("security").isArray()).isTrue();
                            assertThat(operation.path("security").isEmpty()).isTrue();
                            assertThat(operation.path("responses").has("200")).isTrue();
                            return method.name() + " " + path;
                        })))
                .toList();
        assertThat(paths).containsExactlyInAnyOrder("GET " + HOME, "GET " + SEARCH);
    }

    private static GlobalSearchResultDto result(String type, String photo) {
        var result = new GlobalSearchResultDto();
        result.setId(ID);
        result.setType(type);
        result.setTitle("Title");
        result.setSummary("Summary");
        result.setThumbnailUrl(photo);
        result.setDetailUrl("/destinations/" + ID);
        result.setCreatedAt(Timestamp.from(Instant.parse("2026-01-02T03:04:05Z")));
        return result;
    }

    private static SeasonDestinationDto card(long id, String photo) {
        var result = new SeasonDestinationDto();
        result.setId(id);
        result.setName("Destination");
        result.setImageUrl(photo);
        return result;
    }

    private static CustomUserDetails member() {
        var account = new User();
        account.setId(MEMBER);
        account.setUserRole(UserRole.USER);
        return new CustomUserDetails(account);
    }
}
