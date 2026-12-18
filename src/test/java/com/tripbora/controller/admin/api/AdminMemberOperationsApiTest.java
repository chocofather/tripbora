package com.tripbora.controller.admin.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.SecurityConfig;
import com.tripbora.dto.AdminAppealDto;
import com.tripbora.dto.AdminUserDetailDto;
import com.tripbora.dto.AdminUserListItemDto;
import com.tripbora.model.AppealStatus;
import com.tripbora.model.SanctionReleaseVia;
import com.tripbora.model.SanctionStatus;
import com.tripbora.model.SanctionType;
import com.tripbora.model.User;
import com.tripbora.model.UserAppeal;
import com.tripbora.model.UserRole;
import com.tripbora.model.UserSanction;
import com.tripbora.model.UserStatus;
import com.tripbora.repository.user.BlockedEmailMapper;
import com.tripbora.repository.user.UserAppealMapper;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.repository.user.UserSanctionMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.user.AdminAppealService;
import com.tripbora.service.user.AdminUserService;
import com.tripbora.service.user.EmailHasher;
import com.tripbora.service.user.UserSanctionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.savedrequest.SavedRequest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

import static com.tripbora.security.AdminMemberApiSecurity.APPEALS;
import static com.tripbora.security.AdminMemberApiSecurity.USERS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(AdminMemberOperationsApiController.class)
@Import({SecurityConfig.class, AdminUserService.class, UserSanctionService.class, AdminAppealService.class})
class AdminMemberOperationsApiTest {
    private static final long ADMIN = 7L;
    private static final long TARGET = 9007199254740993L;
    private static final long SANCTION = 29L;
    private static final long APPEAL = 31L;
    private static final String MEMBER = USERS + "/" + TARGET;
    private static final String CASE = APPEALS + "/" + APPEAL;
    private static final String RESTRICT = MEMBER + "/restrict";
    private static final String RELEASE = MEMBER + "/release";
    private static final String APPROVE = CASE + "/approve";
    private static final String REJECT = CASE + "/reject";
    private static final String PERMANENT = "{\"type\":\"PERMANENT\",\"reason\":\" policy \"}";
    private static final String REPLY = "{\"adminReply\":\" reviewed \"}";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RequestMappingHandlerMapping mappings;
    @MockitoBean CustomLoginSuccessHandler login;
    @MockitoBean CustomLogoutSuccessHandler logout;
    @MockitoBean UserMapper users;
    @MockitoBean UserSanctionMapper sanctions;
    @MockitoBean UserAppealMapper appeals;
    @MockitoBean BlockedEmailMapper blockedEmails;
    @MockitoBean EmailHasher emailHasher;

    @Test
    void allRoutesRequireAdminMemberPrincipal() throws Exception {
        var member = principal(TARGET, UserRole.USER);
        for (String path : List.of(USERS, MEMBER, APPEALS, CASE)) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            mvc.perform(get(path).with(user(member))).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
        for (String path : List.of(RESTRICT, RELEASE, APPROVE, REJECT)) {
            mvc.perform(jsonPost(path, "{}")).andExpect(status().isUnauthorized());
            mvc.perform(jsonPost(path, "{}").with(csrf().asHeader())).andExpect(status().isUnauthorized());
            mvc.perform(jsonPost(path, "{}").with(user(member)).with(csrf().asHeader()))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
        mvc.perform(get(USERS).with(user("unbound").roles("ADMIN"))).andExpect(status().isUnauthorized());
        verifyNoInteractions(users, appeals, sanctions, blockedEmails);
    }

    @Test
    void administratorSessionRequiresValidCsrfForEveryMutation() throws Exception {
        var session = adminSession();
        for (String path : List.of(RESTRICT, RELEASE, APPROVE, REJECT)) {
            mvc.perform(jsonPost(path, "{}").session(session)).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("INVALID_CSRF"));
            mvc.perform(jsonPost(path, "{}").session(session).with(csrf().asHeader().useInvalidToken()))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        }
        verifyNoInteractions(users, appeals, sanctions, blockedEmails);
        mvc.perform(get(USERS).session(session)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store, private"));
        session.invalidate();
        mvc.perform(get(USERS)).andExpect(status().isUnauthorized());
    }

    @Test
    void apiReadDoesNotReplaceTheExistingAdminPageLoginReturnPath() throws Exception {
        var browser = new MockHttpSession();
        String savedRequestKey = "SPRING_SECURITY_SAVED_REQUEST";
        mvc.perform(get("/admin/users").session(browser).accept(MediaType.TEXT_HTML))
                .andExpect(redirectedUrl("/login?redirect=/admin/users"));
        var savedPage = (SavedRequest) browser.getAttribute(savedRequestKey);
        assertThat(savedPage.getRedirectUrl()).contains("/admin/users");

        mvc.perform(get(USERS).session(browser).accept(MediaType.TEXT_HTML))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertThat(browser.getAttribute(savedRequestKey)).isSameAs(savedPage);
    }

    @Test
    void userQueriesPreservePagingAndLimitSensitiveDataToExistingScreenFields() throws Exception {
        var member = new AdminUserListItemDto();
        member.setId(TARGET);
        member.setUserRole(UserRole.USER);
        member.setStatus(UserStatus.RESTRICTED);
        member.setCreatedAt(Timestamp.from(Instant.parse("2025-01-02T03:04:05Z")));
        when(users.countAdminUsers("Traveler", UserStatus.RESTRICTED)).thenReturn(21L);
        when(users.findAdminUsers("Traveler", UserStatus.RESTRICTED, 20L, 20)).thenReturn(List.of(member));
        mvc.perform(get(USERS).session(adminSession()).param("keyword", " Traveler ")
                        .param("status", "RESTRICTED").param("page", "3"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.paging.page").value(2))
                .andExpect(jsonPath("$.items[0].id").value(Long.toString(TARGET)))
                .andExpect(jsonPath("$.items[0].createdAt").value("2025-01-02T03:04:05Z"))
                .andExpect(jsonPath("$.items[0].displayName").value("회원 #" + TARGET));
        var detail = new AdminUserDetailDto();
        detail.setId(TARGET);
        detail.setUserRole(UserRole.USER);
        detail.setStatus(UserStatus.RESTRICTED);
        detail.setUserPhone("01000000000");
        detail.setProfileImage("/uploads/private/fixture.png");
        var active = activeSanction(SANCTION);
        active.setAdminNote("internal fixture");
        active.setCreatedBy(ADMIN);
        active.setStartsAt(LocalDateTime.parse("2025-01-02T12:30:45"));
        when(users.findAdminUserById(TARGET)).thenReturn(detail);
        when(sanctions.findActiveByUserId(TARGET)).thenReturn(active);
        when(sanctions.findByUserId(TARGET)).thenReturn(List.of(active));
        mvc.perform(get(MEMBER).session(adminSession())).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store, private"))
                .andExpect(jsonPath("$.phone").value("01000000000"))
                .andExpect(jsonPath("$.profileImage").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.activeSanction.adminNote").value("internal fixture"))
                .andExpect(jsonPath("$.activeSanction.createdBy").value(Long.toString(ADMIN)))
                .andExpect(jsonPath("$.sanctionHistory[0].startsAt").value("2025-01-02T12:30:45"))
                .andExpect(jsonPath("$.sanctionHistory[0].adminNote").doesNotHaveJsonPath());
    }

    @Test
    void appealListUsesSubmittedFilterAndDetailOmitsInternalIdentifiers() throws Exception {
        var item = new AdminAppealDto();
        item.setId(APPEAL);
        item.setUserId(TARGET);
        item.setStatus(AppealStatus.PENDING);
        item.setUserEmail("member@example.test");
        item.setSanctionId(SANCTION);
        item.setSanctionType(SanctionType.PERMANENT);
        item.setContent("review requested");
        when(appeals.countAdminAppeals(AppealStatus.PENDING, null)).thenReturn(1L);
        when(appeals.findAdminAppeals(AppealStatus.PENDING, null, 0L, 20)).thenReturn(List.of(item));
        when(appeals.findAdminAppealById(APPEAL)).thenReturn(item);
        mvc.perform(get(APPEALS).session(adminSession()).param("status", "PENDING"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].content").value("review requested"))
                .andExpect(jsonPath("$.items[0].email").doesNotHaveJsonPath());
        mvc.perform(get(CASE).session(adminSession())).andExpect(status().isOk())
                .andExpect(jsonPath("$.appeal.userId").value(Long.toString(TARGET)))
                .andExpect(jsonPath("$.email").value("member@example.test"))
                .andExpect(jsonPath("$.sanctionId").value(Long.toString(SANCTION)))
                .andExpect(jsonPath("$.adminId").doesNotHaveJsonPath());
        mvc.perform(get(APPEALS).session(adminSession()).param("status", "DRAFT")).andExpect(status().isBadRequest());
        verify(appeals, never()).countAdminAppeals(eq(AppealStatus.DRAFT), any());
    }

    @Test
    void invalidRequestsAndMissingResourcesCannotWriteState() throws Exception {
        var session = adminSession();
        for (String body : List.of("null", "{\"type\":1}", "{\"adminId\":5}",
                "{\"type\":\"PERMANENT\",\"type\":\"TEMPORARY\"}", "{} {}", "{\"reason\":3}",
                "{\"type\":\"TEMPORARY\",\"expiresAt\":\"2099-01-02T01:00:00Z\"}")) {
            mvc.perform(jsonPost(RESTRICT, body).session(session).with(csrf()))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
        mvc.perform(jsonPost(RELEASE, "{}").queryParam("adminId", "5").session(session).with(csrf()))
                .andExpect(status().isBadRequest());
        mvc.perform(post(RELEASE).session(session).with(csrf()).contentType(MediaType.TEXT_PLAIN).content("{}"))
                .andExpect(status().isUnsupportedMediaType());
        mvc.perform(get(USERS + "/9223372036854775808").session(session)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.violations[0].field").value("userId"));
        mvc.perform(get(USERS).param("page", "0").session(session)).andExpect(status().isBadRequest());
        verify(users, atLeastOnce()).findProfileImageById(ADMIN);
        verifyNoMoreInteractions(users);
        verifyNoInteractions(appeals, sanctions, blockedEmails);
        mvc.perform(get(MEMBER).session(session)).andExpect(status().isNotFound());
        mvc.perform(get(CASE).session(session)).andExpect(status().isNotFound());
        mvc.perform(jsonPost(APPROVE, REPLY).session(session).with(csrf())).andExpect(status().isNotFound());
    }

    @Test
    void restrictRejectsIneligibleTargetsAndUnusableInputBeforeAnyWrite() throws Exception {
        var session = adminSession();
        for (User target : List.of(account(TARGET, UserRole.ADMIN, UserStatus.ACTIVE),
                account(TARGET, UserRole.USER, UserStatus.WITHDRAWAL_PENDING),
                account(TARGET, UserRole.USER, UserStatus.RESTRICTED))) {
            when(users.findByIdForUpdate(TARGET)).thenReturn(target);
            mvc.perform(jsonPost(RESTRICT, PERMANENT).session(session).with(csrf()))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SANCTION_STATE_CONFLICT"));
        }
        when(users.findByIdForUpdate(TARGET)).thenReturn(account(TARGET, UserRole.USER, UserStatus.ACTIVE));
        mvc.perform(jsonPost(RESTRICT, "{\"type\":\"TEMPORARY\",\"reason\":\"policy\"}").session(session).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.violations[0].field").value("expiresAt"));
        mvc.perform(jsonPost(RESTRICT, "{}").session(session).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.violations[0].field").value("reason"));
        when(sanctions.findActiveByUserIdForUpdate(TARGET)).thenReturn(activeSanction(SANCTION));
        mvc.perform(jsonPost(RESTRICT, PERMANENT).session(session).with(csrf())).andExpect(status().isConflict());
        verify(sanctions, never()).insert(any());
        verify(users, never()).updateStatusForAdmin(anyLong(), any(), any());
        verifyNoInteractions(blockedEmails);
    }

    @Test
    void adminTargetCannotBeReleasedAndLegacyDraftCannotBeHandled() throws Exception {
        var session = adminSession();
        when(users.findByIdForUpdate(TARGET)).thenReturn(account(TARGET, UserRole.ADMIN, UserStatus.ACTIVE));
        mvc.perform(jsonPost(RELEASE, "{}").session(session).with(csrf())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SANCTION_STATE_CONFLICT"));
        var detail = new AdminAppealDto();
        detail.setId(APPEAL);
        detail.setStatus(AppealStatus.DRAFT);
        when(appeals.findAdminAppealById(APPEAL)).thenReturn(detail);
        when(appeals.findByIdForUpdate(APPEAL)).thenReturn(appeal(AppealStatus.DRAFT));
        mvc.perform(get(CASE).session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.appeal.status").value("DRAFT"));
        mvc.perform(jsonPost(APPROVE, REPLY).session(session).with(csrf())).andExpect(status().isConflict());
        mvc.perform(jsonPost(REJECT, REPLY).session(session).with(csrf())).andExpect(status().isConflict());
        verify(appeals, never()).handle(anyLong(), any(), anyLong(), anyString(), any());
        verifyNoInteractions(sanctions, blockedEmails);
    }

    @Test
    void permanentRestrictionAndManualReleaseUseTheAuthenticatedAdministrator() throws Exception {
        var target = account(TARGET, UserRole.USER, UserStatus.SUSPENDED);
        target.setUserEmail("member@example.test");
        when(users.findByIdForUpdate(TARGET)).thenReturn(target);
        when(sanctions.insert(any())).thenAnswer(invocation -> {
            UserSanction newSanction = invocation.getArgument(0);
            newSanction.setId(SANCTION);
            assertThat(newSanction.getCreatedBy()).isEqualTo(ADMIN);
            assertThat(newSanction.getReason()).isEqualTo("policy");
            assertThat(newSanction.getExpiresAt()).isNull();
            return 1;
        });
        when(users.updateStatusForAdmin(TARGET, UserStatus.RESTRICTED, UserStatus.SUSPENDED)).thenReturn(1);
        mvc.perform(jsonPost(RESTRICT, PERMANENT).session(adminSession()).with(csrf().asHeader()))
                .andExpect(status().isNoContent()).andExpect(header().string("Cache-Control", "no-store, private"));
        verify(emailHasher).hash("member@example.test");
        verify(blockedEmails).insert(argThat(row -> row.getCreatedBy() == ADMIN && row.getSanctionId() == SANCTION));
        target.setStatus(UserStatus.RESTRICTED);
        when(sanctions.findActiveByUserIdForUpdate(TARGET)).thenReturn(activeSanction(SANCTION));
        stubRelease(SanctionReleaseVia.ADMIN, "reviewed");
        mvc.perform(jsonPost(RELEASE, "{\"releaseReason\":\" reviewed \"}").session(adminSession()).with(csrf()))
                .andExpect(status().isNoContent());
        verify(sanctions).release(eq(SANCTION), eq(SanctionStatus.LIFTED), any(), eq(ADMIN),
                eq(SanctionReleaseVia.ADMIN), eq("reviewed"));
        verify(users).updateStatusForAdmin(TARGET, UserStatus.SUSPENDED, UserStatus.RESTRICTED);
        verify(blockedEmails).releaseBySanctionId(eq(SANCTION), any(), eq(ADMIN));
    }

    @Test
    void approvingAppealRestoresAccountBeforeFinalizingAppeal() throws Exception {
        when(appeals.findByIdForUpdate(APPEAL)).thenReturn(appeal(AppealStatus.PENDING));
        when(users.findByIdForUpdate(TARGET)).thenReturn(account(TARGET, UserRole.USER, UserStatus.RESTRICTED));
        when(sanctions.findActiveByUserIdForUpdate(TARGET)).thenReturn(activeSanction(SANCTION));
        stubRelease(SanctionReleaseVia.APPEAL, "reviewed");
        when(appeals.handle(eq(APPEAL), eq(AppealStatus.APPROVED), eq(ADMIN), eq("reviewed"), any())).thenReturn(1);
        mvc.perform(jsonPost(APPROVE, REPLY).session(adminSession()).with(csrf()))
                .andExpect(status().isNoContent());
        var order = inOrder(appeals, sanctions, users, blockedEmails);
        order.verify(appeals).findByIdForUpdate(APPEAL);
        order.verify(sanctions).release(eq(SANCTION), eq(SanctionStatus.LIFTED), any(), eq(ADMIN),
                eq(SanctionReleaseVia.APPEAL), eq("reviewed"));
        order.verify(users).updateStatusForAdmin(TARGET, UserStatus.SUSPENDED, UserStatus.RESTRICTED);
        order.verify(blockedEmails).releaseBySanctionId(eq(SANCTION), any(), eq(ADMIN));
        order.verify(appeals).handle(eq(APPEAL), eq(AppealStatus.APPROVED), eq(ADMIN), eq("reviewed"), any());
    }

    @Test
    void mismatchedSanctionAndProcessedAppealFailWhileRejectKeepsSanction() throws Exception {
        var session = adminSession();
        var pending = appeal(AppealStatus.PENDING);
        when(appeals.findByIdForUpdate(APPEAL)).thenReturn(pending);
        when(users.findByIdForUpdate(TARGET)).thenReturn(account(TARGET, UserRole.USER, UserStatus.RESTRICTED));
        when(sanctions.findActiveByUserIdForUpdate(TARGET)).thenReturn(activeSanction(SANCTION + 1));
        mvc.perform(jsonPost(APPROVE, REPLY).session(session).with(csrf())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SANCTION_STATE_CONFLICT"));
        mvc.perform(jsonPost(REJECT, "{\"adminReply\":\" \"}").session(session).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.violations[0].field").value("adminReply"));
        when(appeals.handle(eq(APPEAL), eq(AppealStatus.REJECTED), eq(ADMIN), eq("reviewed"), any())).thenReturn(1);
        mvc.perform(jsonPost(REJECT, REPLY).session(session).with(csrf())).andExpect(status().isNoContent());
        pending.setStatus(AppealStatus.REJECTED);
        mvc.perform(jsonPost(APPROVE, REPLY).session(session).with(csrf())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPEAL_STATE_CONFLICT"));
        verify(appeals).handle(eq(APPEAL), eq(AppealStatus.REJECTED), eq(ADMIN), eq("reviewed"), any());
        verify(appeals, never()).handle(anyLong(), eq(AppealStatus.APPROVED), anyLong(), anyString(), any());
        verify(sanctions, never()).release(anyLong(), any(), any(), anyLong(), any(), anyString());
        verifyNoInteractions(blockedEmails);
    }

    @Test
    void openApiOperationsAndSessionSecurityMatchSpringMappings() throws Exception {
        var doc = json.readTree(Path.of("docs/refactoring/phase04-openapi.json").toFile());
        var declared = new HashSet<String>();
        var operationIds = new HashSet<String>();
        doc.path("paths").fields().forEachRemaining(path -> path.getValue().fields().forEachRemaining(method -> {
            String operationId = method.getValue().path("operationId").asText();
            if (!operationId.isEmpty()) assertThat(operationIds.add(operationId)).isTrue();
            if (!(path.getKey().equals(USERS) || path.getKey().startsWith(USERS + "/")
                    || path.getKey().equals(APPEALS) || path.getKey().startsWith(APPEALS + "/"))) return;
            boolean write = method.getKey().equals("post");
            declared.add(method.getKey().toUpperCase(Locale.ROOT) + " " + path.getKey());
            var security = method.getValue().path("security").get(0);
            assertThat(security.has("WebSession")).isTrue();
            assertThat(security.has("AdminMemberCsrf")).isEqualTo(write);
            assertThat(method.getValue().path("responses").has(write ? "204" : "200")).isTrue();
        }));
        var spring = new HashSet<String>();
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            if (handler.getBeanType() == AdminMemberOperationsApiController.class) {
                mapping.getMethodsCondition().getMethods().forEach(method ->
                        mapping.getPatternValues().forEach(path -> spring.add(method.name() + " " + path)));
            }
        });
        assertThat(spring).hasSize(8).isEqualTo(declared);
        assertThat(operationIds).hasSize(222);
    }

    private void stubRelease(SanctionReleaseVia via, String reason) {
        when(sanctions.release(eq(SANCTION), eq(SanctionStatus.LIFTED), any(), eq(ADMIN), eq(via), eq(reason)))
                .thenReturn(1);
        when(users.updateStatusForAdmin(TARGET, UserStatus.SUSPENDED, UserStatus.RESTRICTED)).thenReturn(1);
    }

    private static MockHttpServletRequestBuilder jsonPost(String path, String body) {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpSession adminSession() {
        var principal = principal(ADMIN, UserRole.ADMIN);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities()));
        var session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        return session;
    }

    private static CustomUserDetails principal(long id, UserRole role) {
        return new CustomUserDetails(account(id, role, UserStatus.ACTIVE));
    }

    private static User account(long id, UserRole role, UserStatus status) {
        var account = new User();
        account.setId(id);
        account.setUserRole(role);
        account.setStatus(status);
        return account;
    }

    private static UserSanction activeSanction(long id) {
        var sanction = new UserSanction();
        sanction.setId(id);
        sanction.setStatus(SanctionStatus.ACTIVE);
        sanction.setType(SanctionType.PERMANENT);
        sanction.setPreviousStatus(UserStatus.SUSPENDED);
        return sanction;
    }

    private static UserAppeal appeal(AppealStatus status) {
        var appeal = new UserAppeal();
        appeal.setId(APPEAL);
        appeal.setStatus(status);
        appeal.setUserId(TARGET);
        appeal.setSanctionId(SANCTION);
        return appeal;
    }
}
