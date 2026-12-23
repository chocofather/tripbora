package com.tripbora.controller.admin;

import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.SecurityConfig;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.model.UserStatus;
import com.tripbora.repository.comment.DestinationCommentImageMapper;
import com.tripbora.repository.comment.ReviewPhotoAnalysisMapper;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.operations.application.AdminDashboardService;
import com.tripbora.service.comment.ReviewImageService;
import com.tripbora.service.comment.ReviewPhotoAdminService;
import com.tripbora.operations.application.DestinationThumbnailCacheCleanupService;
import com.tripbora.operations.application.DestinationThumbnailCacheCleanupService.CleanupPlan;
import com.tripbora.operations.application.DestinationThumbnailCacheCleanupService.CleanupResult;
import com.tripbora.operations.application.DestinationThumbnailCacheCleanupService.CleanupTarget;
import com.tripbora.operations.application.DestinationThumbnailCacheCleanupService.PlanChangedException;
import com.tripbora.service.user.AdminAppealService;
import com.tripbora.service.user.AdminUserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.savedrequest.SavedRequest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(AdminOperationsController.class)
@Import({SecurityConfig.class, AdminDashboardService.class, ReviewPhotoAdminService.class})
class AdminOperationsContractTest {
    private static final String DASHBOARD = "/admin/api/v1/dashboard";
    private static final String PREVIEW = "/admin/api/v1/maintenance/no-derivative-thumbnails";
    private static final String EXECUTE = PREVIEW + "/execute";
    private static final String RELATIVE_PATH = "thumbnail-cache/destinations/v1/480/a.jpg";
    private static final CleanupTarget FILE = new CleanupTarget("v1", 480, "a.jpg", RELATIVE_PATH.replace('/', '\\'), 123);
    private static final CleanupPlan PLAN = new CleanupPlan(1, List.of(FILE));
    private static final String COMMAND = """
            {"expectedFileCount":1,"expectedTotalBytes":"123","planFingerprint":"%s","confirm":"DELETE"}
            """.formatted(PLAN.fingerprint());

    @Autowired MockMvc mvc;
    @MockitoBean DestinationThumbnailCacheCleanupService cleanup;
    @MockitoBean AdminUserService users;
    @MockitoBean AdminAppealService appeals;
    @MockitoBean DestinationCommentImageMapper photos;
    @MockitoBean ReviewPhotoAnalysisMapper photoAnalysis;
    @MockitoBean ReviewImageService reviewImageService;
    @MockitoBean UserMapper members;
    @MockitoBean CustomLoginSuccessHandler login;
    @MockitoBean CustomLogoutSuccessHandler logout;

    @Test
    void allOperationsRequireAnAdminSessionAndTheCommandRequiresCsrf() throws Exception {
        for (String path : List.of(DASHBOARD, PREVIEW)) {
            mvc.perform(get(path).accept(MediaType.TEXT_HTML)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            mvc.perform(get(path).with(user(account(UserRole.USER)))).andExpect(status().isForbidden());
            mvc.perform(get(path).with(user("unmapped-admin").roles("ADMIN"))).andExpect(status().isUnauthorized());
        }
        mvc.perform(post(EXECUTE).with(csrf().asHeader())).andExpect(status().isUnauthorized());
        mvc.perform(post(EXECUTE).with(user(account(UserRole.USER))).with(csrf().asHeader())).andExpect(status().isForbidden());
        mvc.perform(post(EXECUTE).with(user(account(UserRole.ADMIN))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        mvc.perform(post(EXECUTE).with(user(account(UserRole.ADMIN))).with(csrf().asHeader().useInvalidToken()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        mvc.perform(get(EXECUTE).with(user(account(UserRole.ADMIN)))).andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(cleanup, users, appeals, photos);
    }

    @Test
    void dashboardUsesExistingCountsWithoutLoadingTheBrowserProfileImage() throws Exception {
        when(users.countUsers(null, null)).thenReturn(15L);
        when(users.countUsers(null, UserStatus.ACTIVE)).thenReturn(10L);
        when(users.countUsers(null, UserStatus.RESTRICTED)).thenReturn(2L);
        when(appeals.countPendingAppeals()).thenReturn(3L);
        when(photos.countPendingPhotos()).thenReturn(8L);
        mvc.perform(get(DASHBOARD).with(user(account(UserRole.ADMIN))))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store, private"))
                .andExpect(jsonPath("$.totalUserCount").value(15)).andExpect(jsonPath("$.activeUserCount").value(10))
                .andExpect(jsonPath("$.restrictedUserCount").value(2)).andExpect(jsonPath("$.pendingAppealCount").value(3))
                .andExpect(jsonPath("$.pendingReviewPhotoCount").value(8));
        verify(members, never()).findProfileImageById(42L);
        verifyNoInteractions(cleanup);
    }

    @Test
    void previewReturnsOnlyRelativePathsAndNeverRunsCleanup() throws Exception {
        when(cleanup.plan()).thenReturn(PLAN);
        mvc.perform(get(PREVIEW).with(user(account(UserRole.ADMIN))))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store, private"))
                .andExpect(jsonPath("$.noDerivativeOriginalCount").value(1)).andExpect(jsonPath("$.fileCount").value(1))
                .andExpect(jsonPath("$.totalBytes").value("123")).andExpect(jsonPath("$.planFingerprint").value(PLAN.fingerprint()))
                .andExpect(jsonPath("$.countsByVariant['v1/480']").value(1))
                .andExpect(jsonPath("$.targets[0].relativePath").value(RELATIVE_PATH))
                .andExpect(jsonPath("$.targets[0].bytes").value("123"))
                .andExpect(jsonPath("$.uploadRoot").doesNotExist());
        verify(cleanup).plan();
        verifyNoMoreInteractions(cleanup);
    }

    @Test
    void operationsReadsKeepTheOriginalBrowserLoginReturnPath() throws Exception {
        var session = new MockHttpSession();
        mvc.perform(get("/admin").session(session).accept(MediaType.TEXT_HTML)).andExpect(status().is3xxRedirection());
        var original = (SavedRequest) session.getAttribute("SPRING_SECURITY_SAVED_REQUEST");
        assertThat(original.getRedirectUrl()).contains("/admin");

        for (String path : List.of(DASHBOARD, PREVIEW)) {
            mvc.perform(get(path).session(session).accept(MediaType.TEXT_HTML)).andExpect(status().isUnauthorized());
            assertThat(session.getAttribute("SPRING_SECURITY_SAVED_REQUEST")).isSameAs(original);
        }
    }

    @Test
    void executionRequiresExplicitConfirmationAndSupportsTheExistingPartialResult() throws Exception {
        when(cleanup.executeConfirmed(1, 123, PLAN.fingerprint()))
                .thenReturn(new CleanupResult(PLAN, List.of(), List.of(FILE.relativePath()), false, true));
        mvc.perform(command(COMMAND.replace("DELETE", "delete"))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CONFIRMATION_REQUIRED"));
        verifyNoInteractions(cleanup);
        mvc.perform(command(COMMAND)).andExpect(status().isOk())
                .andExpect(jsonPath("$.plan.planFingerprint").value(PLAN.fingerprint()))
                .andExpect(jsonPath("$.deleted").isEmpty()).andExpect(jsonPath("$.deletedBytes").value("0"))
                .andExpect(jsonPath("$.failed[0]").value(RELATIVE_PATH))
                .andExpect(jsonPath("$.targetsGone").value(false)).andExpect(jsonPath("$.originalsKept").value(true));
        verify(cleanup).executeConfirmed(1, 123, PLAN.fingerprint());
    }

    @Test
    void aStalePlanReturnsConflictWithTheCurrentPreview() throws Exception {
        var changed = new CleanupPlan(0, List.of());
        when(cleanup.executeConfirmed(1, 123, PLAN.fingerprint())).thenThrow(new PlanChangedException(changed));
        mvc.perform(command(COMMAND)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLAN_CHANGED"))
                .andExpect(jsonPath("$.currentPlan.fileCount").value(0))
                .andExpect(jsonPath("$.currentPlan.planFingerprint").value(changed.fingerprint()));
    }

    @Test
    void malformedBodiesAndClientSuppliedPathsAreRejectedBeforeServiceCalls() throws Exception {
        for (String body : List.of("{}", "{", "null", COMMAND + "{}",
                COMMAND.replace("\"123\"", "123"), COMMAND.replace("\"123\"", "\"9223372036854775808\""),
                COMMAND.replace(":1,", ":1.0,"), COMMAND.replace(PLAN.fingerprint(), "invalid"),
                COMMAND.replace("\"confirm\":\"DELETE\"", "\"confirm\":\"DELETE\",\"path\":\"../fixture.jpg\""),
                COMMAND.replace("\"confirm\":\"DELETE\"", "\"confirm\":\"DELETE\",\"confirm\":\"DELETE\""))) {
            mvc.perform(command(body)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
        verifyNoInteractions(cleanup);
    }

    @Test
    void aFailedLicenseLookupDoesNotExposeTheServerPathOrExceptionText() throws Exception {
        when(cleanup.plan()).thenThrow(new IllegalStateException("private-fixture-path"));
        mvc.perform(get(PREVIEW).with(user(account(UserRole.ADMIN)))).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(not(containsString("private-fixture-path"))));
        verify(cleanup).plan();
        verifyNoMoreInteractions(cleanup);
    }

    private static MockHttpServletRequestBuilder command(String body) {
        return post(EXECUTE).with(user(account(UserRole.ADMIN))).with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static CustomUserDetails account(UserRole role) {
        var member = new User();
        member.setId(42L);
        member.setUserRole(role);
        member.setStatus(UserStatus.ACTIVE);
        return new CustomUserDetails(member);
    }
}
