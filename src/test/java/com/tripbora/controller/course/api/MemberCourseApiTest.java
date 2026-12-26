package com.tripbora.controller.course.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.MissingEmailAccountFilterConfig;
import com.tripbora.config.RestrictedAccountFilterConfig;
import com.tripbora.config.SecurityConfig;
import com.tripbora.config.WithdrawalPendingAccountFilterConfig;
import com.tripbora.config.i18n.I18nConfig;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.controller.community.MemberCourseActivityController;
import com.tripbora.dto.BoardListDto;
import com.tripbora.dto.CourseDayDto;
import com.tripbora.dto.CourseDetailDto;
import com.tripbora.dto.CourseEditDto;
import com.tripbora.dto.CourseStopDto;
import com.tripbora.dto.CourseThemeDto;
import com.tripbora.dto.MyPageBookmarkPageDto;
import com.tripbora.dto.MyPageCommentDto;
import com.tripbora.dto.MyPageCommentPageDto;
import com.tripbora.dto.MyPageCommunityBookmarkDto;
import com.tripbora.model.CountryCategory;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.model.UserStatus;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.board.BoardService;
import com.tripbora.service.bookmark.MyPageBookmarkService;
import com.tripbora.service.comment.MyPageCommentService;
import com.tripbora.service.course.CourseService;
import com.tripbora.service.user.CustomUserDetailsService;
import com.tripbora.service.user.MissingEmailRegistrationService;
import com.tripbora.service.user.UserSanctionService;
import com.tripbora.service.user.WithdrawalGraceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.tripbora.security.CourseMemberApiSecurity.EDIT;
import static com.tripbora.security.CourseMemberApiSecurity.MY_BOOKMARKS;
import static com.tripbora.security.CourseMemberApiSecurity.MY_COMMENTS;
import static com.tripbora.security.CourseMemberApiSecurity.MY_COURSES;
import static com.tripbora.security.CourseMemberApiSecurity.PLAN_PREVIEW;
import static com.tripbora.security.CourseMemberApiSecurity.VIEWER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 보안 필터를 사용하면서 코스와 계정 서비스는 고립시킨다. */
@WebMvcTest(controllers = {MemberCourseController.class, MemberCourseActivityController.class},
        properties = "seo.site-base-url=https://catalog.example.test")
@Import({SecurityConfig.class, I18nConfig.class, CustomUserDetailsService.class, RestrictedAccountFilterConfig.class,
        WithdrawalPendingAccountFilterConfig.class, MissingEmailAccountFilterConfig.class})
class MemberCourseApiTest {
    private static final long COURSE_ID = 9_007_199_254_740_993L;
    private static final SupportedLanguage KO = SupportedLanguage.KOREAN;
    private static final String CACHE = "no-store, private";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean CourseService courses;
    @MockitoBean BoardService board;
    @MockitoBean MyPageBookmarkService bookmarks;
    @MockitoBean MyPageCommentService comments;
    @MockitoBean CustomLoginSuccessHandler login;
    @MockitoBean CustomLogoutSuccessHandler logout;
    @MockitoBean UserMapper users;
    @MockitoBean UserSanctionService sanctions;
    @MockitoBean WithdrawalGraceService withdrawal;
    @MockitoBean MissingEmailRegistrationService email;

    @BeforeEach
    void accountDefaults() {
        when(users.findStatusById(anyLong())).thenReturn(UserStatus.ACTIVE);
        when(withdrawal.resolveAccess(anyLong(), isNull())).thenReturn(WithdrawalGraceService.Outcome.NOT_PENDING);
    }

    @ParameterizedTest
    @ValueSource(strings = {EDIT, VIEWER, PLAN_PREVIEW, MY_COURSES, MY_BOOKMARKS, MY_COMMENTS})
    void anonymousRequestsReceive401WithoutLoginRedirectOrSavedRequest(String endpoint) throws Exception {
        var result = mvc.perform(get(uri(endpoint)).accept(MediaType.TEXT_HTML))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist(HttpHeaders.LOCATION))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andReturn();
        assertThat(result.getRequest().getSession(false)).isNull();
        assertContract(result, endpoint);
        verifyNoInteractions(courses, board, bookmarks, comments);
    }

    @ParameterizedTest
    @ValueSource(strings = {EDIT, VIEWER, PLAN_PREVIEW, MY_COURSES, MY_BOOKMARKS, MY_COMMENTS})
    void rejectsClientSuppliedMemberIdBeforeDomainReads(String endpoint) throws Exception {
        var result = mvc.perform(get(uri(endpoint)).param("userId", "99").with(user(member(7L, UserRole.USER))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.violations[0].code").value("UNKNOWN_PARAMETER"))
                .andReturn();
        assertContract(result, endpoint);
        verifyNoInteractions(courses, board, bookmarks, comments);
    }

    @Test
    void editExposesTheOwnersFormFieldsWithStringIdsAndPrivateCaching() throws Exception {
        var edit = editDto();
        when(courses.getCourseForEdit(COURSE_ID, 7L, SupportedLanguage.ENGLISH)).thenReturn(edit);
        var country = new CountryCategory();
        country.setId(47L);
        country.setCode("GB");
        country.setRegionName("United Kingdom");
        when(courses.getCourseCountries(SupportedLanguage.ENGLISH)).thenReturn(List.of(country));

        var result = mvc.perform(get(uri(EDIT)).header(HttpHeaders.ACCEPT_LANGUAGE, "en").with(user(member(7L, UserRole.USER))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_LANGUAGE, "en"))
                .andExpect(jsonPath("$.id").value(Long.toString(COURSE_ID)))
                .andExpect(jsonPath("$.status").value("HIDDEN"))
                .andExpect(jsonPath("$.themeIds[0]").value("9007199254740995"))
                .andExpect(jsonPath("$.days[0].id").value("101"))
                .andExpect(jsonPath("$.days[0].items[0].id").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.countryOptions[0].name").value("United Kingdom"))
                .andReturn();
        JsonNode body = assertContract(result, EDIT);
        assertThat(body.path("coverImageUrl").isNull()).isTrue();
        assertThat(body.toString()).doesNotContain("diary-pages", "googlePlaceId", "userId", "courseDayId");
    }

    @Test
    void editPermissionDistinguishesNonOwnerAdminAndOfficialOrMissingCourse() throws Exception {
        when(courses.getCourseForEdit(COURSE_ID, 8L, KO))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "internal permission detail"));
        when(courses.getCourseForEdit(COURSE_ID, 99L, KO))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "internal permission detail"));
        when(courses.getCourseForEdit(COURSE_ID, 7L, KO))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "internal record detail"));
        for (var principal : List.of(member(8L, UserRole.USER), member(99L, UserRole.ADMIN))) {
            var result = mvc.perform(get(uri(EDIT)).with(user(principal)))
                    .andExpect(status().isForbidden()).andReturn();
            assertThat(assertContract(result, EDIT).path("code").asText()).isEqualTo("FORBIDDEN");
        }
        var missing = mvc.perform(get(uri(EDIT)).with(user(member(7L, UserRole.USER))))
                .andExpect(status().isNotFound()).andReturn();
        assertThat(assertContract(missing, EDIT).toString()).doesNotContain("internal");
    }

    @Test
    void viewerReturnsTheAuthenticatedMembersOwnFlagsAndProtectsNonPublicCourses() throws Exception {
        when(courses.findViewerState(COURSE_ID, 7L)).thenReturn(Optional.of(new CourseService.ViewerState(true, true)));
        when(courses.findViewerState(COURSE_ID, 8L)).thenReturn(Optional.of(new CourseService.ViewerState(false, false)));
        when(courses.findViewerState(COURSE_ID, 99L)).thenReturn(Optional.empty());
        var owner = mvc.perform(get(uri(VIEWER)).with(user(member(7L, UserRole.USER))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.owned").value(true))
                .andExpect(jsonPath("$.bookmarked").value(true)).andReturn();
        var other = mvc.perform(get(uri(VIEWER)).with(user(member(8L, UserRole.USER))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.owned").value(false))
                .andExpect(jsonPath("$.bookmarked").value(false)).andReturn();
        var missing = mvc.perform(get(uri(VIEWER)).with(user(member(99L, UserRole.ADMIN))))
                .andExpect(status().isNotFound()).andReturn();
        for (var result : List.of(owner, other, missing)) assertContract(result, VIEWER);
    }

    @Test
    void planPreviewDoesNotIssueSessionCreationToken() throws Exception {
        var course = new CourseDetailDto();
        course.setTitle("공개 코스");
        course.setCountryNames(List.of("대한민국"));
        when(courses.getCourseForPlan(COURSE_ID)).thenReturn(course);
        var session = new MockHttpSession();
        var request = get(uri(PLAN_PREVIEW)).session(session).with(user(member(7L, UserRole.USER)));
        var result = mvc.perform(request).andExpect(status().isOk())
                .andExpect(jsonPath("$.regionLabel").value("대한민국")).andReturn();
        assertThat(assertContract(result, PLAN_PREVIEW).has("creationToken")).isFalse();
        assertThat(java.util.Collections.list(session.getAttributeNames()))
                .noneMatch(name -> name.endsWith(".courseSubmissions"));
    }

    @Test
    void planPreviewUsesThePublicSource404() throws Exception {
        when(courses.getCourseForPlan(COURSE_ID)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
        var result = mvc.perform(get(uri(PLAN_PREVIEW)).with(user(member(7L, UserRole.USER))))
                .andExpect(status().isNotFound()).andReturn();
        assertThat(assertContract(result, PLAN_PREVIEW).path("code").asText()).isEqualTo("NOT_FOUND");
    }

    @Test
    void myCourseListUsesAuthenticatedAuthorAndKeepsEmptyPageAndOrdering() throws Exception {
        var first = new BoardListDto();
        first.setId(COURSE_ID);
        first.setUserId(7L);
        first.setTitle("내 코스");
        first.setNickname("internal identity");
        var second = new BoardListDto();
        second.setId(10L);
        second.setTitle("다음 코스");
        when(board.getMyPostsPage(7L, "course", 1)).thenReturn(new BoardService.MyPostsPage(List.of(first, second), 1, 1, 2));
        when(board.getMyPostsPage(99L, "course", 8)).thenReturn(new BoardService.MyPostsPage(List.of(), 8, 0, 0));
        var result = mvc.perform(get(MY_COURSES).with(user(member(7L, UserRole.USER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(Long.toString(COURSE_ID)))
                .andExpect(jsonPath("$.items[1].id").value("10")).andReturn();
        assertThat(assertContract(result, MY_COURSES).toString()).doesNotContain("internal identity", "userId");
        var empty = mvc.perform(get(MY_COURSES).param("page", "8").with(user(member(99L, UserRole.ADMIN))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.paging.page").value(8))
                .andExpect(jsonPath("$.paging.totalPages").value(0)).andReturn();
        assertContract(empty, MY_COURSES);
    }

    @Test
    void bookmarksUseExistingCourseFilterAndWithdrawnDisplayName() throws Exception {
        var item = new MyPageCommunityBookmarkDto();
        item.setTargetId(COURSE_ID);
        item.setTitle("북마크한 코스");
        item.setNickname("internal withdrawn");
        item.setWriterWithdrawn(true);
        item.setViews(3L);
        when(bookmarks.getBookmarks(7L, "community", "all", "course", 2))
                .thenReturn(new MyPageBookmarkPageDto(List.of(item), "community", "all", "course", 2, 2, 11));
        var result = mvc.perform(get(MY_BOOKMARKS).param("page", "2").header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                        .with(user(member(7L, UserRole.USER))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].authorDisplayName").value("Former member"))
                .andExpect(jsonPath("$.paging.page").value(2)).andReturn();
        assertThat(assertContract(result, MY_BOOKMARKS).toString()).doesNotContain("internal withdrawn", "bookmarkId");
    }

    @Test
    void commentsKeepPersonalActivityButMaskOtherNonPublicCourseMetadata() throws Exception {
        var visible = comment(31L, true, "공개 코스");
        var hidden = comment(32L, false, "internal hidden title");
        when(comments.getMyComments(7L, "course", 1))
                .thenReturn(new MyPageCommentPageDto(List.of(visible, hidden), "course", 1, 1, 2));
        var result = mvc.perform(get(MY_COMMENTS).with(user(member(7L, UserRole.USER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].courseUrl").value("/courses/" + COURSE_ID + "?commentId=31"))
                .andExpect(jsonPath("$.items[1].contentPreview").value("내 댓글"))
                .andReturn();
        JsonNode body = assertContract(result, MY_COMMENTS);
        var masked = body.path("items").get(1);
        assertThat(masked.path("courseId").isNull() && masked.path("courseTitle").isNull()
                && masked.path("courseUrl").isNull()).isTrue();
        assertThat(body.toString()).doesNotContain("internal hidden title");
    }

    @Test
    void badPageBadIdAndUnapprovedMethodAreRejected() throws Exception {
        var principal = user(member(7L, UserRole.USER));
        var bad = mvc.perform(get(MY_COURSES).param("page", "0").with(principal))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.violations[0].field").value("page")).andReturn();
        assertContract(bad, MY_COURSES);
        mvc.perform(get(MY_COURSES).param("page", "1", "1").with(principal))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.violations[0].code").value("DUPLICATE_PARAMETER"));
        mvc.perform(get(VIEWER, "9223372036854775808").with(principal))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.violations[0].field").value("courseId"));
        mvc.perform(post(uri(EDIT)).with(principal).with(csrf())).andExpect(status().isForbidden());
        verifyNoInteractions(courses, board, bookmarks, comments);
    }

    @Test
    void nonTripBoraPrincipalAndRestrictedAccountsCannotReachController() throws Exception {
        mvc.perform(get(MY_COURSES).with(user("outside"))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        when(users.findStatusById(7L)).thenReturn(UserStatus.RESTRICTED);
        assertBlocked("ACCOUNT_RESTRICTED");
        when(users.findStatusById(7L)).thenReturn(UserStatus.ACTIVE);
        when(email.requiresEmailRegistration(7L)).thenReturn(true);
        assertBlocked("EMAIL_VERIFICATION_REQUIRED");
        when(email.requiresEmailRegistration(7L)).thenReturn(false);
        when(users.findStatusById(7L)).thenReturn(UserStatus.WITHDRAWAL_PENDING);
        when(withdrawal.resolveAccess(7L, null)).thenReturn(WithdrawalGraceService.Outcome.IN_GRACE);
        assertBlocked("WITHDRAWAL_PENDING");
        when(withdrawal.resolveAccess(7L, null)).thenReturn(WithdrawalGraceService.Outcome.GRACE_ENDED);
        assertBlocked("WITHDRAWAL_EXPIRED");
        verifyNoInteractions(courses, board, bookmarks, comments);
    }

    @Test
    void unexpectedServiceFailureHasNoInternalDetailAndCannotBeCached() throws Exception {
        when(courses.findViewerState(COURSE_ID, 7L)).thenThrow(new IllegalStateException("internal record detail"));
        var result = mvc.perform(get(uri(VIEWER)).with(user(member(7L, UserRole.USER))))
                .andExpect(status().isInternalServerError()).andReturn();
        assertThat(assertContract(result, VIEWER).toString()).doesNotContain("internal record detail");
    }

    @Test
    void myCourseItemKeepsItsExactJson() throws Exception {
        var theme = new CourseThemeDto();
        theme.setId(3L);
        theme.setCode("FOOD");
        theme.setName("미식");
        var row = new BoardListDto();
        row.setId(COURSE_ID);
        row.setTitle("내 코스");
        row.setCreatedAt("2026-12-27");
        row.setViews(5);
        row.setCommentCount(2);
        row.setThemes(List.of(theme));
        when(board.getMyPostsPage(7L, "course", 1)).thenReturn(new BoardService.MyPostsPage(List.of(row), 1, 1, 1));
        mvc.perform(get(MY_COURSES).with(user(member(7L, UserRole.USER))))
                .andExpect(status().isOk())
                .andExpect(content().string("""
                        {"items":[{"id":"9007199254740993","title":"내 코스","createdAt":"2026-12-27","views":5,\
                        "commentCount":2,"themes":[{"id":"3","code":"FOOD","name":"미식"}],\
                        "detailUrl":"/courses/9007199254740993"}],\
                        "paging":{"page":1,"pageSize":%d,"totalItems":1,"totalPages":1}}"""
                        .formatted(BoardService.MY_POSTS_PAGE_SIZE)));
    }

    /** 활동 조회의 오류도 코스 조회와 같은 상태·본문·캐시 헤더로 나간다. */
    @ParameterizedTest
    @ValueSource(strings = {MY_COURSES, MY_BOOKMARKS, MY_COMMENTS})
    void activityFailuresKeepTheCourseProblemContract(String endpoint) throws Exception {
        assertActivityFailure(endpoint, new ResponseStatusException(HttpStatus.NOT_FOUND, "internal detail"),
                404, "여행 코스를 찾을 수 없습니다.", "NOT_FOUND");
        assertActivityFailure(endpoint, new ResponseStatusException(HttpStatus.FORBIDDEN, "internal detail"),
                403, "접근 권한이 없습니다.", "FORBIDDEN");
        assertActivityFailure(endpoint, new ResponseStatusException(HttpStatus.CONFLICT, "internal detail"),
                500, "서버 오류", "INTERNAL_ERROR");
        assertActivityFailure(endpoint, new IllegalStateException("internal detail"),
                500, "서버 오류", "INTERNAL_ERROR");
    }

    private void assertActivityFailure(String endpoint, RuntimeException failure, int status, String title, String code)
            throws Exception {
        doThrow(failure).when(board).getMyPostsPage(7L, "course", 1);
        doThrow(failure).when(bookmarks).getBookmarks(7L, "community", "all", "course", 1);
        doThrow(failure).when(comments).getMyComments(7L, "course", 1);
        mvc.perform(get(endpoint).with(user(member(7L, UserRole.USER))))
                .andExpect(status().is(status))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, CACHE))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json("""
                        {"type":"about:blank","title":"%s","status":%d,"code":"%s"}""".formatted(title, status, code), true));
    }

    private void assertBlocked(String code) throws Exception {
        var result = mvc.perform(get(MY_COURSES).with(user(member(7L, UserRole.USER))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(code)).andReturn();
        assertContract(result, MY_COURSES);
    }

    private JsonNode assertContract(MvcResult result, String endpoint) throws Exception {
        JsonNode spec = json.readTree(Path.of("docs/refactoring/phase04-openapi.json").toFile());
        var response = result.getResponse();
        var operation = spec.path("paths").path(endpoint).path("get");
        assertThat(operation.path("security").get(0).has("WebSession")).isTrue();
        boolean success = response.getStatus() == 200;
        var type = success ? MediaType.APPLICATION_JSON : MediaType.APPLICATION_PROBLEM_JSON;
        content().contentTypeCompatibleWith(type).match(result);
        assertThat(response.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo(CACHE);
        var contract = operation.path("responses").path(Integer.toString(response.getStatus()));
        if (contract.has("$ref")) contract = spec.at(contract.get("$ref").asText().substring(1));
        var headers = contract.path("headers");
        assertThat(headers.path("Cache-Control").path("$ref").asText()).isEqualTo("#/components/headers/PrivateNoStore");
        if (success) assertThat(headers.has("Content-Language")).isTrue();
        JsonNode body = json.readTree(response.getContentAsByteArray());
        assertShape(body, contract.path("content").path(type.toString()).path("schema"), spec);
        if (!success) assertThat(body.path("status").asInt()).isEqualTo(response.getStatus());
        return body;
    }

    private static void assertShape(JsonNode value, JsonNode schema, JsonNode spec) {
        assertThat(schema.isMissingNode()).isFalse();
        if (schema.has("$ref")) {
            assertShape(value, spec.at(schema.get("$ref").asText().substring(1)), spec);
        } else if (schema.has("oneOf")) {
            assertShape(value, schema.get("oneOf").get(value.isNull() ? 1 : 0), spec);
        } else if (schema.has("properties")) {
            var keys = new ArrayList<String>();
            value.fieldNames().forEachRemaining(keys::add);
            schema.path("required").forEach(required -> assertThat(keys).contains(required.asText()));
            keys.forEach(key -> assertShape(value.get(key), schema.get("properties").path(key), spec));
        } else if (schema.has("items")) {
            assertThat(value.isArray()).isTrue();
            value.forEach(item -> assertShape(item, schema.get("items"), spec));
        } else {
            var type = schema.get("type");
            String expected = type.isArray() ? type.get(value.isNull() ? 1 : 0).asText() : type.asText();
            boolean matches = switch (expected) {
                case "null" -> value.isNull();
                case "string" -> value.isTextual();
                case "integer" -> value.isIntegralNumber();
                case "number" -> value.isNumber();
                case "boolean" -> value.isBoolean();
                default -> false;
            };
            assertThat(matches).as("OpenAPI type %s", expected).isTrue();
            if (schema.has("pattern")) assertThat(value.asText()).matches(schema.get("pattern").asText());
        }
    }

    private static String uri(String endpoint) {
        return endpoint.replace("{courseId}", Long.toString(COURSE_ID));
    }

    private static CustomUserDetails member(Long id, UserRole role) {
        var user = new User();
        user.setId(id);
        user.setUserRole(role);
        return new CustomUserDetails(user);
    }

    private static CourseEditDto editDto() {
        var edit = new CourseEditDto();
        edit.setId(COURSE_ID);
        edit.setTitle("내 여행 코스");
        edit.setStatus("HIDDEN");
        edit.setContent("<p>정화된 소개</p>");
        edit.setCoverImageUrl("/uploads/diary-pages/example.jpg");
        edit.setThemeIds(List.of(9_007_199_254_740_995L));
        var item = new CourseStopDto();
        item.setItemId(103L);
        item.setCourseDayId(101L);
        item.setGooglePlaceId("storage-only");
        item.setImageUrl("/uploads/diary-pages/example.jpg");
        var day = new CourseDayDto();
        day.setId(101L);
        day.setDayNumber(1);
        day.setItems(List.of(item));
        edit.setDays(List.of(day));
        return edit;
    }

    private static MyPageCommentDto comment(long id, boolean published, String title) {
        var item = new MyPageCommentDto();
        item.setCommentId(id);
        item.setTargetId(COURSE_ID);
        item.setTargetPublished(published);
        item.setTargetTitle(title);
        item.setContentPreview("내 댓글");
        return item;
    }
}
