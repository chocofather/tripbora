package com.tripbora.controller.admin.api;

import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.SecurityConfig;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.ContentModerationForm;
import com.tripbora.dto.CourseDayDto;
import com.tripbora.dto.CourseDetailDto;
import com.tripbora.dto.CourseEditDto;
import com.tripbora.dto.CourseStopDto;
import com.tripbora.dto.CourseThemeDto;
import com.tripbora.dto.ModeratedContentDto;
import com.tripbora.dto.OfficialCourseForm;
import com.tripbora.dto.OfficialCourseListDto;
import com.tripbora.model.CountryCategory;
import com.tripbora.model.ModerationTargetType;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.course.CourseService;
import com.tripbora.service.course.OfficialCourseAdminService;
import com.tripbora.service.moderation.ContentModerationService;
import com.tripbora.service.moderation.ModerationValidationException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.mock.web.MockPart;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Supplier;

import static com.tripbora.security.AdminCourseApiSecurity.COURSES;
import static com.tripbora.security.AdminCourseApiSecurity.MODERATIONS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({AdminOfficialCourseController.class, AdminCourseModerationController.class})
@Import(SecurityConfig.class)
class AdminCourseApiTest {
    private static final long ID = 9007199254740993L;
    private static final long ADMIN = 7L;
    private static final String DETAIL = COURSES + "/" + ID;
    private static final String TARGET = MODERATIONS + "/COURSE/" + ID;
    private static final String DRAFT = """
            {"title":"공식 코스","summary":"요약","themeIds":["11"],"days":[
              {"dayNumber":1,"items":[{"destinationId":"21","displayOrder":1}]}
            ]}
            """;

    @Autowired private MockMvc mvc;
    @MockitoBean private OfficialCourseAdminService official;
    @MockitoBean private CourseService courses;
    @MockitoBean private ContentModerationService moderation;
    @MockitoBean private CustomLoginSuccessHandler login;
    @MockitoBean private CustomLogoutSuccessHandler logout;
    @MockitoBean private UserMapper users;

    @Test
    void administrativeReadsRequireAdminAndNeverSaveLoginReturnPath() throws Exception {
        for (String path : List.of(COURSES, COURSES + "/options", DETAIL, DETAIL + "/preview", MODERATIONS)) {
            var result = mvc.perform(get(path).accept(MediaType.TEXT_HTML)).andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(header().string("Cache-Control", "no-store, private"))
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED")).andReturn();
            assertThat(result.getRequest().getSession(false)).isNull();
            mvc.perform(get(path).with(user(account(UserRole.USER)))).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
        verifyNoInteractions(official, courses, moderation);
    }

    @Test
    void bothWriteFamiliesRequireAdminAndCsrf() throws Exception {
        List<Supplier<MockHttpServletRequestBuilder>> writes = List.of(
                () -> course(HttpMethod.POST, COURSES, DRAFT),
                () -> course(HttpMethod.PUT, DETAIL, DRAFT),
                () -> post(TARGET + "/hide").contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"검토\"}"),
                () -> post(TARGET + "/restore").contentType(MediaType.APPLICATION_JSON).content("{}"));
        for (var write : writes) {
            mvc.perform(write.get()).andExpect(status().isUnauthorized());
            mvc.perform(write.get().with(csrf())).andExpect(status().isUnauthorized());
            mvc.perform(write.get().with(user(account(UserRole.USER))).with(csrf()))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
            mvc.perform(write.get().with(user(account(UserRole.ADMIN))))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
            mvc.perform(write.get().with(user(account(UserRole.ADMIN))).with(csrf().useInvalidToken()))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        }
        verifyNoInteractions(official, moderation);
    }

    @Test
    void listClampsPageAndProjectsOnlyPublicImagesAndStringIds() throws Exception {
        var row = new OfficialCourseListDto();
        row.setId(ID);
        row.setTitle("관리용 제목");
        row.setStatus("DRAFT");
        row.setRepresentativeImageUrl("/uploads/diaries/private.jpg");
        when(official.count("제목", "DRAFT")).thenReturn(21);
        when(official.list("제목", "DRAFT", 2)).thenReturn(List.of(row));

        mvc.perform(adminGet(COURSES).param("page", "30").param("keyword", " 제목 ").param("status", "DRAFT"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store, private"))
                .andExpect(jsonPath("$.paging.page").value(2)).andExpect(jsonPath("$.paging.pageSize").value(20))
                .andExpect(jsonPath("$.paging.totalPages").value(2)).andExpect(jsonPath("$.paging.totalItems").value(21))
                .andExpect(jsonPath("$.items[0].id").value(Long.toString(ID)))
                .andExpect(jsonPath("$.items[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.items[0].representativeImageUrl").value("/images/default.png"));
    }

    @Test
    void optionsDetailAndPreviewExposeOnlyTheRequiredFields() throws Exception {
        var theme = new CourseThemeDto();
        theme.setId(11L);
        theme.setCode("WALK");
        theme.setName("산책");
        var country = new CountryCategory();
        country.setId(22L);
        country.setRegionName("지역");
        when(courses.getCourseCountries(SupportedLanguage.KOREAN)).thenReturn(List.of(country));
        when(courses.getCourseThemes()).thenReturn(List.of(theme));
        var stop = new CourseStopDto();
        stop.setDestinationId(21L);
        stop.setVisitOrder(1);
        stop.setName("장소");
        var day = new CourseDayDto();
        day.setId(23L);
        day.setDayNumber(1);
        day.setItems(List.of(stop));
        var edit = new CourseEditDto();
        edit.setId(ID);
        edit.setTitle("공식 코스");
        edit.setSummary("요약");
        edit.setContent("<p>내부 원본</p>");
        edit.setStatus("HIDDEN");
        edit.setCountryNames(List.of("지역"));
        edit.setDays(List.of(day));
        edit.setThemeIds(List.of(11L));
        when(official.getForEdit(ID)).thenReturn(edit);
        var preview = new CourseDetailDto();
        preview.setId(ID);
        preview.setUserId(99L);
        preview.setCourseKind("OFFICIAL");
        preview.setTitle("공식 코스");
        preview.setSummary("요약");
        preview.setViews(6);
        preview.setCountryNames(List.of("지역"));
        preview.setDays(List.of(day));
        when(official.preview(ID, ADMIN)).thenReturn(preview);

        mvc.perform(adminGet(COURSES + "/options")).andExpect(status().isOk())
                .andExpect(jsonPath("$.countries[0].id").value("22")).andExpect(jsonPath("$.themes[0].id").value("11"));
        mvc.perform(adminGet(DETAIL)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("HIDDEN"))
                .andExpect(jsonPath("$.summary").value("요약")).andExpect(jsonPath("$.content").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.days[0].id").value("23")).andExpect(jsonPath("$.days[0].items[0].destinationId").value("21"));
        mvc.perform(adminGet(DETAIL + "/preview")).andExpect(status().isOk())
                .andExpect(header().string("X-Robots-Tag", "noindex, nofollow"))
                .andExpect(jsonPath("$.summary").value("요약")).andExpect(jsonPath("$.views").value(6))
                .andExpect(jsonPath("$.authorDisplayName").value("TripBora")).andExpect(jsonPath("$.userId").doesNotHaveJsonPath());
        verifyNoInteractions(moderation);
    }

    @Test
    void writesDelegateToExistingOfficialServiceAndDoNotOfferOfficialDelete() throws Exception {
        when(official.create(any(OfficialCourseForm.class), eq(ADMIN))).thenAnswer(call -> {
            OfficialCourseForm form = call.getArgument(0);
            assertThat(form.getStatus()).isEqualTo("DRAFT");
            assertThat(form.getDays().get(0).getItems().get(0).getDestinationId()).isEqualTo(21L);
            assertThat(form.getCoverImage().getOriginalFilename()).isEqualTo("cover.jpg");
            return ID;
        });
        var cover = new MockMultipartFile("coverImage", "cover.jpg", "image/jpeg", new byte[]{1});
        var coverPart = new MockPart("coverImage", "cover.jpg", new byte[]{1});
        mvc.perform(course(HttpMethod.POST, COURSES, DRAFT).file(cover).part(coverPart)
                        .with(user(account(UserRole.ADMIN))).with(csrf()))
                .andExpect(status().isCreated()).andExpect(header().string("Location", DETAIL))
                .andExpect(jsonPath("$.id").value(Long.toString(ID)));
        mvc.perform(course(HttpMethod.PUT, DETAIL, DRAFT.replace("{\"title\"", "{\"status\":\"PUBLISHED\",\"removeCoverImage\":true,\"title\""))
                        .with(user(account(UserRole.ADMIN))).with(csrf()))
                .andExpect(status().isNoContent()).andExpect(header().string("Cache-Control", "no-store, private"));
        var update = org.mockito.ArgumentCaptor.forClass(OfficialCourseForm.class);
        verify(official).update(eq(ID), update.capture(), eq(ADMIN));
        assertThat(update.getValue().getStatus()).isEqualTo("PUBLISHED");
        assertThat(update.getValue().isRemoveCoverImage()).isTrue();

        mvc.perform(delete(DETAIL).with(user(account(UserRole.ADMIN))).with(csrf())).andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(moderation);
    }

    @Test
    void invalidInputAndMissingOfficialTargetsAreMappedWithoutWrites() throws Exception {
        mvc.perform(adminGet(COURSES).param("page", "1", "2")).andExpect(status().isBadRequest());
        mvc.perform(adminGet(COURSES + "/01")).andExpect(status().isBadRequest());
        mvc.perform(course(HttpMethod.POST, COURSES, "{\"ownerId\":1}").with(user(account(UserRole.ADMIN))).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        mvc.perform(post(COURSES).contentType(MediaType.APPLICATION_JSON).content("{}")
                        .with(user(account(UserRole.ADMIN))).with(csrf()))
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
        when(official.getForEdit(ID)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
        mvc.perform(adminGet(DETAIL)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        verify(official, never()).create(any(), any());
        verify(official, never()).update(any(), any(), any());
    }

    @Test
    void moderateCourseAndCommentThroughExistingAuditedService() throws Exception {
        var row = new ModeratedContentDto();
        row.setModerationId(26L);
        row.setTargetType(ModerationTargetType.COURSE_COMMENT);
        row.setTargetId(ID);
        row.setParentId(10L);
        row.setReason("검토 사유");
        when(moderation.countModeratedContents(ModerationTargetType.COURSE_COMMENT, "검토")).thenReturn(1L);
        when(moderation.getModeratedContents(ModerationTargetType.COURSE_COMMENT, "검토", 0, 20)).thenReturn(List.of(row));
        mvc.perform(adminGet(MODERATIONS).param("targetType", "COURSE_COMMENT").param("keyword", " 검토 "))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].targetId").value(Long.toString(ID)))
                .andExpect(jsonPath("$.items[0].parentId").value("10"));
        mvc.perform(adminPost(TARGET + "/hide", "{\"reason\":\"검토\",\"adminNote\":\"메모\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(adminPost(MODERATIONS + "/COURSE_COMMENT/28/restore", "{}"))
                .andExpect(status().isNoContent());
        var form = org.mockito.ArgumentCaptor.forClass(ContentModerationForm.class);
        verify(moderation).hide(eq(ModerationTargetType.COURSE), eq(ID), form.capture(), eq(ADMIN));
        assertThat(form.getValue().getReason()).isEqualTo("검토");
        assertThat(form.getValue().getAdminNote()).isEqualTo("메모");
        verify(moderation).restore(eq(ModerationTargetType.COURSE_COMMENT), eq(28L), any(), eq(ADMIN));
        verifyNoInteractions(official);
    }

    @Test
    void moderationRejectsUnrelatedTargetsExtraFieldsAndRestoreWithoutAnActiveAction() throws Exception {
        mvc.perform(adminGet(MODERATIONS).param("targetType", "ALL")).andExpect(status().isBadRequest());
        mvc.perform(adminPost(MODERATIONS + "/POST/42/hide", "{\"reason\":\"검토\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(adminPost(TARGET + "/hide", "{\"reason\":\"처음\",\"reason\":\"나중\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(adminPost(TARGET + "/restore", "{\"redirect\":\"/\"}")).andExpect(status().isBadRequest());
        verifyNoInteractions(moderation);
        doThrow(new ModerationValidationException(null, "복구할 수 있는 관리자 조치가 없습니다."))
                .when(moderation).restore(eq(ModerationTargetType.COURSE), eq(ID), any(), eq(ADMIN));
        mvc.perform(adminPost(TARGET + "/restore", "{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    private static MockMultipartHttpServletRequestBuilder course(HttpMethod method, String path, String body) {
        var part = new MockPart("course", body.getBytes(StandardCharsets.UTF_8));
        part.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        return multipart(method, path).part(part);
    }

    private static MockHttpServletRequestBuilder adminGet(String path) {
        return get(path).with(user(account(UserRole.ADMIN)));
    }

    private static MockHttpServletRequestBuilder adminPost(String path, String body) {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(body).with(user(account(UserRole.ADMIN))).with(csrf());
    }

    private static CustomUserDetails account(UserRole role) {
        User account = new User();
        account.setId(role == UserRole.ADMIN ? ADMIN : 8L);
        account.setUserRole(role);
        return new CustomUserDetails(account);
    }
}
