package com.tripbora.controller.user.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.*;
import com.tripbora.config.i18n.I18nConfig;
import com.tripbora.dto.AccountDetailsDto;
import com.tripbora.dto.BoardListDto;
import com.tripbora.dto.MyPageBookmarkPageDto;
import com.tripbora.dto.MyPageDestinationBookmarkDto;
import com.tripbora.dto.PublicUserProfileDto;
import com.tripbora.identity.contract.AccountAbuseGuard;
import com.tripbora.identity.contract.TooManyAccountRequestsException;
import com.tripbora.model.SocialAccount;
import com.tripbora.model.SocialProvider;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.model.UserStatus;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.board.BoardService;
import com.tripbora.service.bookmark.MyPageBookmarkService;
import com.tripbora.service.policy.PolicyConsentEvaluation;
import com.tripbora.service.policy.PolicyConsentService;
import com.tripbora.service.policy.PolicyConsentStatus;
import com.tripbora.service.policy.SignupPolicyService;
import com.tripbora.service.user.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

import static com.tripbora.security.AccountApiSecurity.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({AccountAccessApiController.class, MemberProfileApiController.class, MemberAccountApiController.class})
@Import({SecurityConfig.class, I18nConfig.class, AccountApiInput.class, AccountReauthenticationService.class,
        CustomLoginSuccessHandler.class, CustomLogoutSuccessHandler.class, CustomUserDetailsService.class,
        RestrictedAccountFilterConfig.class,
        WithdrawalPendingAccountFilterConfig.class, MissingEmailAccountFilterConfig.class})
class AccountApiContractTest {
    private static final long MEMBER = 7L;
    private static final long PUBLIC_ID = 9007199254740993L;
    private static final String EMAIL = "member@example.test";
    private static final String FIXTURE = "FixtureOnly7!";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RequestMappingHandlerMapping mappings;
    @Autowired AccountReauthenticationService reauthentication;
    @Autowired PasswordEncoder passwordEncoder;
    @MockitoBean UserMapper statusMapper;
    @MockitoBean SignupPolicyService policies;
    @MockitoBean UserService users;
    @MockitoBean AccountAbuseGuard guard;
    @MockitoBean MyPageService myPage;
    @MockitoBean PublicProfileService publicProfiles;
    @MockitoBean BoardService board;
    @MockitoBean MyPageBookmarkService bookmarks;
    @MockitoBean MyPageAccountService accounts;
    @MockitoBean SocialAccountService socialAccounts;
    @MockitoBean PolicyConsentService consents;
    @MockitoBean UserSanctionService sanctions;
    @MockitoBean WithdrawalGraceService withdrawal;
    @MockitoBean MissingEmailRegistrationService missingEmail;
    @MockitoBean SocialLoginLinkService socialLoginLink;

    @BeforeEach
    void enabledMember() {
        when(statusMapper.findStatusById(MEMBER)).thenReturn(UserStatus.ACTIVE);
        when(withdrawal.resolveAccess(MEMBER, null)).thenReturn(WithdrawalGraceService.Outcome.NOT_PENDING);
    }

    @Test
    void oldLoginAndLogoutKeepRedirectsAndNewSessionStatusContainsOnlyPublicIdentifier() throws Exception {
        mvc.perform(get(SESSION)).andExpect(status().isOk()).andExpect(jsonPath("$.authenticated").value(false));
        mvc.perform(get(PROFILE)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        var loginAccount = memberAccount(passwordEncoder.encode(FIXTURE));
        when(statusMapper.findForAuthenticationByEmail(EMAIL)).thenReturn(loginAccount);
        MockHttpSession browser = (MockHttpSession) mvc.perform(post("/login").param("email", EMAIL)
                        .param("password", FIXTURE).param("redirect", "/mypage/account").with(csrf()))
                .andExpect(redirectedUrl("/mypage/account")).andReturn().getRequest().getSession(false);
        assertThat(browser).isNotNull();
        mvc.perform(get(SESSION).session(browser)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store, private"))
                .andExpect(jsonPath("$.authenticated").value(true)).andExpect(jsonPath("$.userId").value("7"))
                .andExpect(content().string(not(containsString(EMAIL))));
        mvc.perform(post("/logout").session(browser).with(csrf()).param("redirect", "/destinations"))
                .andExpect(redirectedUrl("/destinations")).andExpect(cookie().maxAge("JSESSIONID", 0));
        assertThat(browser.isInvalid()).isTrue();
        mvc.perform(get(SESSION)).andExpect(jsonPath("$.authenticated").value(false));
    }

    @Test
    void existingStatusFiltersBlockMembershipAndReturnStableErrors() throws Exception {
        when(statusMapper.findStatusById(MEMBER)).thenReturn(UserStatus.RESTRICTED);
        mvc.perform(get(PROFILE).with(user(member(null)))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_RESTRICTED"));
        when(statusMapper.findStatusById(MEMBER)).thenReturn(UserStatus.WITHDRAWAL_PENDING);
        when(withdrawal.resolveAccess(MEMBER, null)).thenReturn(WithdrawalGraceService.Outcome.IN_GRACE);
        mvc.perform(get(PROFILE).with(user(member(null)))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WITHDRAWAL_PENDING"));
        when(withdrawal.resolveAccess(MEMBER, null)).thenReturn(WithdrawalGraceService.Outcome.GRACE_ENDED);
        var expired = new MockHttpSession();
        mvc.perform(get(SESSION).session(expired).with(user(member(null)))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WITHDRAWAL_EXPIRED"));
        assertThat(expired.isInvalid()).isTrue();
        when(statusMapper.findStatusById(MEMBER)).thenReturn(UserStatus.ACTIVE);
        when(missingEmail.requiresEmailRegistration(MEMBER)).thenReturn(true);
        mvc.perform(get(PROFILE).with(user(member(null)))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMAIL_VERIFICATION_REQUIRED"));
        when(missingEmail.requiresEmailRegistration(MEMBER)).thenReturn(false);
        when(statusMapper.findStatusById(MEMBER)).thenReturn(UserStatus.DEACTIVATED);
        mvc.perform(get(SESSION).with(user(member(null)))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(myPage);
    }

    @Test
    void publicProfileUsesPublicOnlyServiceAndFiltersPrivateMedia() throws Exception {
        var profile = new PublicUserProfileDto();
        profile.setId(PUBLIC_ID);
        profile.setNickname("Traveler");
        profile.setProfileImage("/uploads/diary-pages/private.png");
        var post = new BoardListDto();
        post.setId(6L);
        post.setBoardType("course");
        post.setTitle("Route");
        when(publicProfiles.getPublicProfile(PUBLIC_ID)).thenReturn(profile);
        when(board.getPublicBoardListByUserId(PUBLIC_ID, "course", 1, 50)).thenReturn(List.of(post));
        when(publicProfiles.getPublicProfile(9L)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
        mvc.perform(get(PUBLIC_PROFILE, PUBLIC_ID).param("type", "COURSE").param("size", "500"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.profile.id").value(Long.toString(PUBLIC_ID)))
                .andExpect(jsonPath("$.profile.profileImage").value("/images/default.png"))
                .andExpect(jsonPath("$.profile.email").doesNotExist()).andExpect(jsonPath("$.contents[0].url").value("/courses/6"));
        mvc.perform(get(PUBLIC_PROFILE, 9)).andExpect(status().isNotFound());
        verify(board, never()).getPublicBoardListByUserId(eq(9L), anyString(), anyInt(), anyInt());
        verifyNoInteractions(myPage, accounts);
    }

    @Test
    void profileMultipartRequiresCsrfAndTakesMemberFromSession() throws Exception {
        var data = new MockMultipartFile("profile", "", "application/json", "{\"nickname\":\"Traveler\"}"
                .getBytes(StandardCharsets.UTF_8));
        var photo = new MockMultipartFile("profileImageFile", "fixture.jpg", "image/jpeg", new byte[]{1});
        mvc.perform(multipart(HttpMethod.PUT, PROFILE).file(data).file(photo).with(user(member(null))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        verifyNoInteractions(myPage);
        mvc.perform(multipart(HttpMethod.PUT, PROFILE).file(data).file(photo).param("userId", "9")
                .with(user(member(null))).with(csrf())).andExpect(status().isNoContent());
        verify(myPage).updateProfile(eq(MEMBER), argThat(form -> "Traveler".equals(form.getNickname())
                && photo.equals(form.getProfileImageFile())));
    }

    @Test
    void registrationReusesValidationThrottleAndPendingEmailSession() throws Exception {
        String signup = """
                {"userEmail":"%s","userPassword":"%s","passwordConfirm":"%s","birthDate":"1990-01-02",
                 "nickname":"Traveler","shownPolicyVersionIds":["11"],"agreedPolicyVersionIds":["11"]}
                """.formatted(EMAIL, FIXTURE, FIXTURE);
        mvc.perform(post(REGISTRATIONS).contentType(MediaType.APPLICATION_JSON).content(signup))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        mvc.perform(post(REGISTRATIONS).contentType(MediaType.APPLICATION_JSON).content("{}").with(csrf()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(users, guard);
        when(users.registerUser(any())).thenReturn(new RegistrationResult(EMAIL, true));
        var result = mvc.perform(post(REGISTRATIONS).contentType(MediaType.APPLICATION_JSON).content(signup).with(csrf()))
                .andExpect(status().isCreated()).andExpect(header().string("Location", "/users/register/verify-waiting"))
                .andExpect(content().string(not(containsString(EMAIL)))).andExpect(content().string(not(containsString(FIXTURE))))
                .andReturn();
        assertThat(result.getRequest().getSession(false).getAttribute("pendingVerificationEmail")).isEqualTo(EMAIL);
        verify(guard).checkRecoveryRequest(anyString());
        verify(users).registerUser(argThat(form -> List.of(11L).equals(form.getAgreedPolicyVersionIds())));
    }

    @Test
    void recoveryRespondsUniformlyAndExposesOnlyRetryDelayWhenThrottled() throws Exception {
        String payload = "{\"userEmail\":\"" + EMAIL + "\"}";
        mvc.perform(post(RESET_REQUESTS).contentType(MediaType.APPLICATION_JSON).content(payload).with(csrf()))
                .andExpect(status().isAccepted()).andExpect(content().string(""));
        doThrow(new IllegalStateException(EMAIL)).when(users).processResetPasswordRequest(EMAIL);
        mvc.perform(post(RESET_REQUESTS).contentType(MediaType.APPLICATION_JSON).content(payload).with(csrf()))
                .andExpect(status().isAccepted()).andExpect(content().string(""));
        doThrow(new TooManyAccountRequestsException(40)).when(guard).checkRecoveryRequest(anyString());
        mvc.perform(post(RESET_REQUESTS).contentType(MediaType.APPLICATION_JSON).content(payload).with(csrf()))
                .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "40"))
                .andExpect(content().string(not(containsString(EMAIL))));
        verify(users, times(2)).processResetPasswordRequest(EMAIL);
    }

    @Test
    void passwordChangeRequiresSameMemberFreshReauthenticationAndEndsSessionAfterCommit() throws Exception {
        when(accounts.hasLocalPassword(MEMBER)).thenReturn(true);
        when(accounts.verifyCurrentPassword(MEMBER, FIXTURE)).thenReturn(true);
        var browser = new MockHttpSession();
        reauthentication.markVerified(browser, 9L);
        String payload = "{\"newPassword\":\"" + FIXTURE + "\",\"newPasswordConfirm\":\"" + FIXTURE + "\"}";
        mvc.perform(put(ACCOUNT + "/password").session(browser).contentType(MediaType.APPLICATION_JSON)
                        .content(payload).with(user(member(null))).with(csrf()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_REAUTH_REQUIRED"));
        verify(accounts, never()).changePassword(anyLong(), any());
        mvc.perform(post(ACCOUNT + "/password-verification").session(browser).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + FIXTURE + "\"}").with(user(member(null))).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(put(ACCOUNT + "/password").session(browser).contentType(MediaType.APPLICATION_JSON)
                        .content(payload).with(user(member(null))).with(csrf()))
                .andExpect(status().isNoContent()).andExpect(cookie().maxAge("JSESSIONID", 0));
        verify(accounts).changePassword(eq(MEMBER), any());
        assertThat(browser.isInvalid()).isTrue();
    }

    @Test
    void localWithdrawalKeepsExistingConfirmationAndSocialReauthenticationBoundary() throws Exception {
        String request = "{\"confirmationPhrase\":\"탈퇴를 신청합니다\"}";
        var socialSession = new MockHttpSession();
        reauthentication.markVerified(socialSession, MEMBER);
        mvc.perform(post(ACCOUNT + "/withdrawal").session(socialSession).with(user(member(null))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("SOCIAL_REAUTH_REQUIRED"));
        verify(accounts, never()).withdraw(anyLong(), any());
        assertThat(socialSession.isInvalid()).isFalse();

        var localSession = new MockHttpSession();
        when(accounts.hasLocalPassword(MEMBER)).thenReturn(true);
        reauthentication.markVerified(localSession, MEMBER);
        mvc.perform(post(ACCOUNT + "/withdrawal").session(localSession).with(user(member(null))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isNoContent()).andExpect(cookie().maxAge("JSESSIONID", 0));
        verify(accounts).withdraw(MEMBER, "탈퇴를 신청합니다");
        assertThat(localSession.isInvalid()).isTrue();
    }

    @Test
    void accountAndConsentViewsProjectOwnDataWithoutProviderIdentifiers() throws Exception {
        var details = new AccountDetailsDto();
        details.setUserEmail(EMAIL);
        var provider = new SocialAccount();
        provider.setProvider(SocialProvider.GOOGLE);
        provider.setProviderUserId("hidden-provider-id");
        when(accounts.getAccountDetails(MEMBER)).thenReturn(details);
        when(socialAccounts.findAllByUserId(MEMBER)).thenReturn(List.of(provider));
        when(consents.evaluateCurrent(eq(MEMBER), any())).thenReturn(new PolicyConsentEvaluation(
                PolicyConsentStatus.CURRENT_AGREED, PUBLIC_ID, 2L, true, false, null, null, null));
        mvc.perform(get(ACCOUNT).param("userId", "11").with(user(member(null))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(EMAIL))
                .andExpect(jsonPath("$.providers[0].connected").value(true))
                .andExpect(content().string(not(containsString("hidden-provider-id"))));
        mvc.perform(get(CONSENTS).with(user(member(null)))).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].currentVersionId").value(Long.toString(PUBLIC_ID)))
                .andExpect(jsonPath("$[0].currentDecision").doesNotExist());
    }

    @Test
    void bookmarksAndLocaleKeepExistingSectionAndCookieSemantics() throws Exception {
        var row = new MyPageDestinationBookmarkDto();
        row.setTargetId(PUBLIC_ID);
        row.setName("Island");
        row.setImageNoDerivatives(true);
        when(bookmarks.getBookmarks(MEMBER, "destination", "all", "all", 1)).thenReturn(
                new MyPageBookmarkPageDto(List.of(row), "destination", "all", "all", 1, 1, 1));
        mvc.perform(get(BOOKMARKS).with(user(member(null)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(Long.toString(PUBLIC_ID)))
                .andExpect(jsonPath("$.items[0].imageNoDerivatives").value(true));
        var locale = mvc.perform(put(LANGUAGE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"languageTag\":\"ja\"}").with(csrf()))
                .andExpect(status().isNoContent()).andExpect(cookie().value("TRIPBORA_LOCALE", "ja")).andReturn().getResponse();
        mvc.perform(get(LANGUAGE).cookie(locale.getCookie("TRIPBORA_LOCALE")))
                .andExpect(header().string("Content-Language", "ja")).andExpect(jsonPath("$.current").value("ja"));
    }

    @Test
    void openApiCoversAllNewMethodPathAndSecurityPairs() throws Exception {
        var live = new HashSet<String>();
        var controllers = List.of(AccountAccessApiController.class, MemberProfileApiController.class, MemberAccountApiController.class);
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            if (controllers.contains(handler.getBeanType())) {
                mapping.getMethodsCondition().getMethods().forEach(method -> mapping.getPatternValues().forEach(path ->
                        live.add(method.name().toLowerCase(Locale.ROOT) + " " + path)));
            }
        });
        var documented = new HashSet<String>();
        var paths = json.readTree(Path.of("docs/refactoring/phase04-openapi.json").toFile()).path("paths");
        paths.properties().forEach(path -> path.getValue().properties().forEach(op -> {
            if (!op.getValue().path("tags").toString().contains("\"Accounts\"")) return;
            documented.add(op.getKey() + " " + path.getKey());
            if (!"get".equals(op.getKey())) {
                assertThat(op.getValue().path("security").get(0).has("AccountCsrf")).isTrue();
            }
        }));
        assertThat(live).hasSize(15).containsExactlyInAnyOrderElementsOf(documented);
    }

    private static CustomUserDetails member(String encodedPassword) {
        return new CustomUserDetails(memberAccount(encodedPassword));
    }

    private static User memberAccount(String encodedPassword) {
        var user = new User();
        user.setId(MEMBER);
        user.setUserRole(UserRole.USER);
        user.setStatus(UserStatus.ACTIVE);
        user.setUserPassword(encodedPassword);
        return user;
    }
}
