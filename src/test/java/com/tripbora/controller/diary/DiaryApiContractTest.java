package com.tripbora.controller.diary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.SecurityConfig;
import com.tripbora.controller.admin.api.AdminDiaryApiController;
import com.tripbora.controller.diary.api.DiaryApiController;
import com.tripbora.controller.diary.api.DiaryApiInput;
import com.tripbora.controller.diary.api.DiaryCoverDesignApiController;
import com.tripbora.controller.diary.api.DiaryCoverLibraryApiController;
import com.tripbora.dto.DiaryCoverLibraryRegistrationRequest;
import com.tripbora.model.Diary;
import com.tripbora.model.DiaryCoverLibraryItem;
import com.tripbora.model.DiaryCoverLibraryPhotoShareMode;
import com.tripbora.model.DiaryElement;
import com.tripbora.model.DiaryPage;
import com.tripbora.model.DiaryPhotoUrls;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.diary.*;
import com.tripbora.service.holiday.HolidayService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.math.BigDecimal;
import java.nio.file.Path;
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

@WebMvcTest({DiaryApiController.class, DiaryCoverDesignApiController.class,
        DiaryCoverLibraryApiController.class, AdminDiaryApiController.class})
@Import({SecurityConfig.class, DiaryApiInput.class})
class DiaryApiContractTest {
    private static final String DIARIES = "/api/v1/diaries";
    private static final String LIBRARY = DIARIES + "/cover-library";
    private static final long ID = 9007199254740993L;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RequestMappingHandlerMapping mappings;
    @MockitoBean DiaryService diaries;
    @MockitoBean DiaryPageService pages;
    @MockitoBean DiaryElementService elements;
    @MockitoBean DiaryCoverService covers;
    @MockitoBean DiaryWriteService writes;
    @MockitoBean DiaryPinSession pins;
    @MockitoBean DiaryStickerCatalog stickers;
    @MockitoBean DiaryNoteCatalog notes;
    @MockitoBean DiaryLabelFontCatalog fonts;
    @MockitoBean HolidayService holidays;
    @MockitoBean DiaryCoverDesignService designs;
    @MockitoBean DiaryCoverDesignElementService designElements;
    @MockitoBean DiaryCoverLibraryQueryService library;
    @MockitoBean DiaryCoverLibraryRegistrationService registration;
    @MockitoBean DiaryCoverLibraryDownloadService downloads;
    @MockitoBean DiaryCoverLibraryManagementService management;
    @MockitoBean DiaryCoverLibraryReportService reports;
    @MockitoBean DiaryCoverLibraryModerationService moderation;
    @MockitoBean DiaryStickerAdminService adminStickers;
    @MockitoBean CustomLoginSuccessHandler login;
    @MockitoBean CustomLogoutSuccessHandler logout;
    @MockitoBean UserMapper users;

    @Test
    void diaryDetailRequiresSessionAndPreservesOwnershipAndPinDenials() throws Exception {
        when(diaries.getMyDiary(12L, 7L)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
        when(diaries.getMyDiary(13L, 7L)).thenThrow(new DiaryPinLockedException(13L));
        mvc.perform(get(DIARIES + "/12")).andExpect(status().isUnauthorized());
        mvc.perform(get(DIARIES + "/12").with(user(account(UserRole.USER))))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(get(DIARIES + "/13").with(user(account(UserRole.USER))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("DIARY_PIN_LOCKED"))
                .andExpect(header().string("Cache-Control", "no-store, private"));
        verifyNoInteractions(covers, pages, elements);
    }

    @Test
    void pagePreservesGeometryTextAndLayerOrderAndHidesPrivateStorageKey() throws Exception {
        var page = new DiaryPage();
        page.setId(ID);
        page.setPageOrder(3);
        page.setContent("<p>여행일기</p>");
        page.setPaperColor("#FFF1CC");
        page.setPageHeader("Day 2");
        page.setPageHeaderBold(true);
        var note = new DiaryElement();
        note.setId(8L);
        note.setElementType("NOTE");
        note.setTextContent("메모");
        note.setZIndex(2);
        var photo = new DiaryElement();
        photo.setId(9L);
        photo.setElementType("PHOTO");
        photo.setImageUrl("/uploads/diary-pages/private.jpg");
        photo.setViewUrl(DiaryPhotoUrls.pageElementPhoto(12L, ID, 9L));
        photo.setPositionX(new BigDecimal("0.21531"));
        photo.setPositionY(new BigDecimal("0.38531"));
        photo.setWidth(new BigDecimal("0.31"));
        photo.setHeight(new BigDecimal("0.29"));
        photo.setRotation(new BigDecimal("-15.50"));
        photo.setZIndex(7);
        when(pages.getPage(12L, ID, 7L)).thenReturn(page);
        when(elements.getElements(12L, ID, 7L)).thenReturn(List.of(note, photo));
        mvc.perform(get(DIARIES + "/12/pages/" + ID).with(user(account(UserRole.USER))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.page.id").value(Long.toString(ID)))
                .andExpect(jsonPath("$.page.order").value(3)).andExpect(jsonPath("$.page.headerBold").value(true))
                .andExpect(jsonPath("$.page.paperColor").value("#FFF1CC"))
                .andExpect(jsonPath("$.page.content").value("<p>여행일기</p>"))
                .andExpect(jsonPath("$.elements[0].type").value("NOTE"))
                .andExpect(jsonPath("$.elements[0].text").value("메모"))
                .andExpect(jsonPath("$.elements[1].url").value(DiaryPhotoUrls.pageElementPhoto(12L, ID, 9L)))
                .andExpect(jsonPath("$.elements[1].x").value(0.21531))
                .andExpect(jsonPath("$.elements[1].y").value(0.38531))
                .andExpect(jsonPath("$.elements[1].width").value(0.31))
                .andExpect(jsonPath("$.elements[1].height").value(0.29))
                .andExpect(jsonPath("$.elements[1].rotation").value(-15.50))
                .andExpect(jsonPath("$.elements[1].zIndex").value(7))
                .andExpect(content().string(not(containsString("private.jpg"))));
    }

    @Test
    void editorResourcesUseSavedPresetMaterialAndNotebookCodes() throws Exception {
        mvc.perform(get(DIARIES + "/editor-resources").with(user(account(UserRole.USER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coverStyles.length()").value(8))
                .andExpect(jsonPath("$.coverMaterials[1].code").value("LEATHER_BLACK"))
                .andExpect(jsonPath("$.notebookTypes[1].code").value("SPIRAL"))
                .andExpect(jsonPath("$.photoStyles[0].code").value("FULL"));
    }

    @Test
    void ownerComesFromSessionAndWritesKeepCsrf() throws Exception {
        String request = """
                {"title":"Trip","startDate":"2026-12-16","endDate":"2026-12-18","notebookType":"SPIRAL"}
                """;
        mvc.perform(post(DIARIES).contentType(MediaType.APPLICATION_JSON).content(request).with(user(account(UserRole.USER))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        mvc.perform(post(DIARIES).contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"9\"}")
                .with(user(account(UserRole.USER))).with(csrf())).andExpect(status().isBadRequest());
        verifyNoInteractions(writes);
        var row = new Diary();
        row.setId(ID);
        when(writes.create(eq(7L), argThat(diary -> diary.getUserId() == null
                && "SPIRAL".equals(diary.getNotebookType())), isNull(), isNull(), isNull())).thenReturn(row);
        mvc.perform(post(DIARIES).contentType(MediaType.APPLICATION_JSON).content(request)
                        .with(user(account(UserRole.USER))).with(csrf()))
                .andExpect(status().isCreated()).andExpect(header().string("Location", DIARIES + "/" + ID));
    }

    @Test
    void uploadChecksPageBeforeStorageAndReportsCommittedPhotos() throws Exception {
        var file = new MockMultipartFile("image", "photo.jpg", "image/jpeg", new byte[]{1});
        when(pages.getPage(12L, 3L, 7L)).thenThrow(new DiaryPinLockedException(12L));
        mvc.perform(multipart(DIARIES + "/12/pages/3/photos").file(file).with(user(account(UserRole.USER))).with(csrf()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(writes);

        var photo = new DiaryElement();
        photo.setId(9L);
        photo.setElementType("PHOTO");
        when(writes.addPhotos(eq(12L), eq(4L), eq(7L), anyList(), isNull())).thenReturn(
                new DiaryWriteService.PhotoUpload(List.of(photo), new ResponseStatusException(HttpStatus.BAD_REQUEST)));
        mvc.perform(multipart(DIARIES + "/12/pages/4/photos").file(file).with(user(account(UserRole.USER))).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].url").value("/diaries/12/pages/4/elements/9/photo"))
                .andExpect(jsonPath("$.failureStatus").value(400));
    }

    @Test
    void sharePassesPerPhotoConsentToExistingSnapshotService() throws Exception {
        var item = new DiaryCoverLibraryItem();
        item.setId(30L);
        when(registration.register(eq(7L), any())).thenReturn(item);
        mvc.perform(post(LIBRARY).contentType(MediaType.APPLICATION_JSON).content("""
                {"designId":"6","title":"Trip","photos":[{"elementId":"8","mode":"INCLUDED","rightsConfirmed":true},
                {"elementId":"9","mode":"INCLUDED","rightsConfirmed":false}]}
                """).with(user(account(UserRole.USER))).with(csrf())).andExpect(status().isCreated());
        verify(registration).register(eq(7L), argThat((DiaryCoverLibraryRegistrationRequest request) ->
                request.sourceCoverDesignId() == 6L && request.photoSelections().get(8L).rightsConfirmed()
                        && !request.photoSelections().get(9L).rightsConfirmed()
                        && request.photoSelections().get(8L).mode() == DiaryCoverLibraryPhotoShareMode.INCLUDED));
    }

    @Test
    void moderationRequiresAdminSessionAndCsrf() throws Exception {
        String path = "/admin/api/v1/diaries/cover-library/items/4/restore";
        String request = "{\"reason\":\"검토 완료\"}";
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(request).with(csrf()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(request).with(csrf())
                .with(user(account(UserRole.USER)))).andExpect(status().isForbidden());
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(request)
                .with(user(account(UserRole.ADMIN)))).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        verifyNoInteractions(moderation);
        when(moderation.restoreItem(eq(7L), eq(4L), any())).thenReturn(ID);
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(request).with(csrf())
                .with(user(account(UserRole.ADMIN)))).andExpect(status().isOk()).andExpect(jsonPath("$.reportId").value(Long.toString(ID)));
    }

    @Test
    void openApiCoversEveryNewDiaryMethodAndPath() throws Exception {
        var live = new HashSet<String>();
        var controllers = List.of(DiaryApiController.class, DiaryCoverDesignApiController.class,
                DiaryCoverLibraryApiController.class, AdminDiaryApiController.class);
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            if (controllers.contains(handler.getBeanType())) {
                mapping.getMethodsCondition().getMethods().forEach(method -> mapping.getPatternValues().forEach(path ->
                        live.add(method.name().toLowerCase(Locale.ROOT) + " " + path)));
            }
        });
        var documented = new HashSet<String>();
        json.readTree(Path.of("docs/refactoring/phase04-openapi.json").toFile()).path("paths").properties()
                .forEach(path -> path.getValue().properties().forEach(operation -> operation.getValue().path("tags").forEach(tag -> {
                    if (List.of("Diaries", "AdminDiaries").contains(tag.asText())) {
                        documented.add(operation.getKey() + " " + path.getKey());
                    }
                })));
        assertThat(live).hasSize(39).containsExactlyInAnyOrderElementsOf(documented);
    }

    private static CustomUserDetails account(UserRole role) {
        var user = new User();
        user.setId(7L);
        user.setUserRole(role);
        return new CustomUserDetails(user);
    }
}
