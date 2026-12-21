package com.tripbora.controller.destination;

import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.SecurityConfig;
import com.tripbora.config.i18n.I18nConfig;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.DestinationDetailDto;
import com.tripbora.dto.DestinationGalleryImage;
import com.tripbora.dto.DestinationGalleryPage;
import com.tripbora.model.CountryCategory;
import com.tripbora.model.AttractionInfo;
import com.tripbora.dto.AmenityDto;
import com.tripbora.model.Destination;
import com.tripbora.model.DestinationImage;
import com.tripbora.model.DestinationTranslation;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.repository.bookmark.BookmarkMapper;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.category.ReferenceNameLocalizationService;
import com.tripbora.service.comment.DestinationCommentService;
import com.tripbora.service.destination.DestinationBookmarkService;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationLocalizationService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.file.DestinationCardThumbnailService;
import com.tripbora.web.destination.DestinationCardQuery;
import com.tripbora.web.destination.DestinationGalleryService;
import com.tripbora.web.destination.PublicDestinationCatalogController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(PublicDestinationCatalogController.class)
@Import({ SecurityConfig.class, I18nConfig.class, DestinationCardQuery.class, DestinationBookmarkService.class })
class DestinationCatalogApiTest {
    private static final String BASE = "/api/v1/destinations";
    private static final long ID = 9007199254740993L;

    @Autowired MockMvc mvc;
    @MockitoBean DestinationService destinations;
    @MockitoBean DestinationLocalizationService localization;
    @MockitoBean BookmarkMapper bookmarks;
    @MockitoBean CountryCategoryService regions;
    @MockitoBean ReferenceNameLocalizationService names;
    @MockitoBean DestinationGalleryService gallery;
    @MockitoBean DestinationImageService images;
    @MockitoBean DestinationCardThumbnailService thumbnails;
    @MockitoBean DestinationCommentService comments;
    @MockitoBean CustomLoginSuccessHandler login;
    @MockitoBean CustomLogoutSuccessHandler logout;
    @MockitoBean UserMapper members;

    @Test
    void listSharesCategoryAndPageNormalizationAndPreservesLongIds() throws Exception {
        var region = new CountryCategory();
        region.setId(3L);
        var row = new Destination();
        row.setId(ID);
        row.setRegionId(3L);
        row.setRegionName("Museum district");
        row.setThumbnailPath("/uploads/destinations/%2E%2E/diary-pages/private.jpg");
        var translation = new DestinationTranslation();
        translation.setName("Museum");
        when(regions.getById(3L)).thenReturn(region);
        when(regions.getAllRegionIdsUnder(3L)).thenReturn(List.of(3L, 4L));
        when(destinations.getCategoryFilterCounts(List.of(3L, 4L), List.of(5L))).thenReturn(Map.of(5L, 13));
        when(names.localizeCategories(List.of(5L), SupportedLanguage.ENGLISH)).thenReturn(Map.of(5L, "Culture"));
        when(destinations.countDestinationsByRegionIds(List.of(3L, 4L), List.of(5L))).thenReturn(13);
        when(destinations.getDestinationsByRegionIdsPaged(List.of(3L, 4L), List.of(5L), 12, 12, "views"))
                .thenReturn(List.of(row));
        when(localization.resolveLocalizedContentByDestinationIds(List.of(ID), SupportedLanguage.ENGLISH))
                .thenReturn(Map.of(ID, translation));
        when(comments.countCommentsByDestinationIds(List.of(ID))).thenReturn(Map.of(ID, 4));

        mvc.perform(get(BASE).param("type", "overseas").param("region", "3").param("category", "5")
                        .param("sort", "views").param("page", "99").header(HttpHeaders.ACCEPT_LANGUAGE, "en"))
                .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CONTENT_LANGUAGE, "en"))
                .andExpect(jsonPath("$.page").value(2)).andExpect(jsonPath("$.categoryId").value("5"))
                .andExpect(jsonPath("$.items[0].id").value(Long.toString(ID)))
                .andExpect(jsonPath("$.items[0].name").value("Museum"))
                .andExpect(jsonPath("$.items[0].bookmarked").value(false))
                .andExpect(jsonPath("$.items[0].commentCount").value(4))
                .andExpect(jsonPath("$.items[0].imageUrl").doesNotExist());
        verifyNoInteractions(bookmarks);

        var member = new User();
        member.setId(9L);
        member.setUserRole(UserRole.USER);
        when(bookmarks.findBookmarkedTargetIds(9L, "DESTINATION", List.of(ID))).thenReturn(Set.of(ID));
        mvc.perform(get(BASE).param("type", "overseas").param("region", "3").param("category", "5")
                        .param("sort", "views").param("page", "99").header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                        .with(user(new CustomUserDetails(member))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].bookmarked").value(true))
                .andExpect(jsonPath("$.items[0].commentCount").value(4))
                .andExpect(jsonPath("$.items[0].imageUrl").doesNotExist());
        verify(bookmarks).findBookmarkedTargetIds(9L, "DESTINATION", List.of(ID));
        verifyNoMoreInteractions(bookmarks);
    }

    @Test
    void emptyRegionScopeDoesNotReachThePagedMapper() throws Exception {
        mvc.perform(get(BASE)).andExpect(status().isOk()).andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.totalCount").value(0)).andExpect(jsonPath("$.items").isEmpty());
        verify(destinations, never()).countDestinationsByRegionIds(any(), any());
        verify(destinations, never()).getDestinationsByRegionIdsPaged(any(), any(), anyInt(), anyInt(), any());
    }

    @Test
    void regionNavigationDoesNotPublishHiddenChildren() throws Exception {
        var parent = new CountryCategory();
        parent.setId(3L);
        var visible = new CountryCategory();
        visible.setId(4L);
        visible.setRegionName("Visible");
        var hidden = new CountryCategory();
        hidden.setId(5L);
        hidden.setIsVisible(0);
        when(regions.getById(3L)).thenReturn(parent);
        when(regions.getAllRegionIdsUnder(3L)).thenReturn(List.of(3L, 4L, 5L));
        when(regions.getRegionsByParentId(3L)).thenReturn(List.of(visible, hidden));

        mvc.perform(get(BASE + "/filters").param("region", "3")).andExpect(status().isOk())
                .andExpect(jsonPath("$.regions.length()").value(1))
                .andExpect(jsonPath("$.regions[0].id").value("4"));
    }

    @Test
    void hiddenDetailDoesNotLeakToPublicApiEvenForAdministrator() throws Exception {
        var row = new Destination();
        row.setPublicVisible(false);
        var detail = new DestinationDetailDto();
        detail.setDestination(row);
        when(destinations.getPublicDestinationDetailWithInfo(7L, SupportedLanguage.KOREAN)).thenReturn(detail);
        mvc.perform(get(BASE + "/7").with(user("admin").roles("ADMIN")))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        verify(destinations, never()).recordDetailView(any(), any());
        verifyNoInteractions(gallery, comments);
    }

    @Test
    void detailProjectsLocalizedTypeInfoAmenitiesMapsAndPublicRelatedLinks() throws Exception {
        var row = new Destination();
        row.setId(ID);
        row.setUserID(111L);
        row.setExternalContentId("internal");
        row.setName("Museum");
        row.setGooglePlaceId("originalPlace");
        row.setLatitude(new java.math.BigDecimal("48.9"));
        row.setLongitude(new java.math.BigDecimal("2.3"));
        row.setRegionId(3L);
        var france = new CountryCategory();
        france.setId(3L);
        france.setDepth(2);
        france.setCode("FR");
        var attraction = new AttractionInfo();
        attraction.setDestinationId(ID);
        attraction.setOpeningHours("09:00–17:00");
        var facility = new AmenityDto();
        facility.setId(17);
        facility.setName("Elevator");
        var detail = new DestinationDetailDto();
        detail.setDestination(row);
        detail.setAttractionInfo(attraction);
        detail.setAttractionAmenities(List.of(facility));
        when(destinations.getPublicDestinationDetailWithInfo(ID, SupportedLanguage.ENGLISH)).thenReturn(detail);
        when(regions.getRegionPath(3L)).thenReturn(List.of(france));
        when(names.localizeCountryCategories(List.of(france), SupportedLanguage.ENGLISH)).thenReturn(Map.of(3L, "France"));

        mvc.perform(get(BASE + "/" + ID).header(HttpHeaders.ACCEPT_LANGUAGE, "en"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.typeDetails.attraction.openingHours").value("09:00–17:00"))
                .andExpect(jsonPath("$.typeDetails.attraction.amenities[0].id").value("17"))
                .andExpect(jsonPath("$.typeDetails.attraction.destinationId").doesNotExist())
                .andExpect(jsonPath("$.regionPath[0].name").value("France"))
                .andExpect(jsonPath("$.map.googleMapsUrl").value(org.hamcrest.Matchers.containsString("originalPlace")))
                .andExpect(jsonPath("$.galleryUrl").value(BASE + "/" + ID + "/gallery"))
                .andExpect(jsonPath("$.userID").doesNotExist())
                .andExpect(jsonPath("$.externalContentId").doesNotExist());
        verify(destinations).recordDetailView(eq(ID), any());
    }

    @Test
    void galleryReusesCursorAndKeepsLicenseAndStringIds() throws Exception {
        var image = new DestinationImage();
        image.setId(ID);
        image.setImageUrl("/uploads/destinations/photo.jpg");
        image.setLicenseType("KOGL_TYPE_3");
        var item = DestinationGalleryImage.administrator(image);
        when(gallery.page(7L, "ADMIN", "cursor")).thenReturn(new DestinationGalleryPage(List.of(item), "next", "prev"));

        mvc.perform(get(BASE + "/7/gallery").param("filter", "ADMIN").param("cursor", "cursor"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nextCursor").value("next"))
                .andExpect(jsonPath("$.items[0].id").value(Long.toString(ID)))
                .andExpect(jsonPath("$.items[0].licenseType").value("KOGL_TYPE_3"))
                .andExpect(jsonPath("$.items[0].noDerivatives").value(true));
    }

    @Test
    void newPublicPrefixDoesNotOpenWritesOrUnapprovedReads() throws Exception {
        mvc.perform(post(BASE).with(user("member")).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/7/unknown").with(user("member"))).andExpect(status().isForbidden());
        verifyNoInteractions(destinations, gallery);
    }
}
