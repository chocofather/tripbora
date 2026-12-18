package com.tripbora.controller.user.api;

import com.tripbora.dto.PasswordChangeForm;
import com.tripbora.model.PolicyType;
import com.tripbora.model.SocialAccount;
import com.tripbora.model.SocialProvider;
import com.tripbora.security.AccountSessionTermination;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.policy.PolicyConsentService;
import com.tripbora.service.policy.PolicyConsentStatus;
import com.tripbora.service.user.AccountReauthenticationService;
import com.tripbora.service.user.MyPageAccountService;
import com.tripbora.service.user.SocialAccountService;
import com.tripbora.service.user.WithdrawalConfirmationPolicy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import static com.tripbora.controller.user.api.AccountApiView.*;
import static com.tripbora.security.AccountApiSecurity.ACCOUNT;
import static com.tripbora.security.AccountApiSecurity.CONSENTS;

/** 본인 계정만 읽고, 로컬 비밀번호 변경·탈퇴에는 기존 세션 재인증을 요구한다. */
@RestController
@RequiredArgsConstructor
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
public class MemberAccountApiController {
    private final MyPageAccountService accounts;
    private final AccountReauthenticationService reauthentication;
    private final SocialAccountService socialAccounts;
    private final PolicyConsentService consents;
    private final MessageSource messages;
    private final AccountApiInput input;

    record Provider(SocialProvider provider, boolean connected) {}
    record Account(String email, String fullName, String phone, LocalDate birthDate, boolean localPassword,
                   boolean recentlyVerified, List<Provider> providers, String withdrawalConfirmationPhrase) {}
    record Consent(PolicyType type, String currentVersionId, PolicyConsentStatus status) {}
    record Verify(String currentPassword) {}
    record Password(String newPassword, String newPasswordConfirm) {}
    record Withdrawal(String confirmationPhrase) {}

    @GetMapping(ACCOUNT)
    public ResponseEntity<Account> account(@AuthenticationPrincipal CustomUserDetails member,
            HttpServletRequest request, Locale locale) {
        Long userId = member.getId();
        var row = accounts.getAccountDetails(userId);
        var connected = socialAccounts.findAllByUserId(userId).stream()
                .map(SocialAccount::getProvider).collect(Collectors.toSet());
        var providers = Arrays.stream(SocialProvider.values()).map(provider -> new Provider(provider, connected.contains(provider))).toList();
        boolean localPassword = accounts.hasLocalPassword(userId);
        var session = request.getSession(false);
        boolean verified = localPassword && session != null && reauthentication.isVerified(session, userId);
        String confirmation = localPassword && verified
                ? messages.getMessage(WithdrawalConfirmationPolicy.PHRASE_MESSAGE_CODE, null, locale) : null;
        return ok(new Account(row.getUserEmail(), row.getFullName(), row.getUserPhone(), row.getUserBirth(),
                localPassword, verified, providers, confirmation), locale);
    }

    @GetMapping(CONSENTS)
    public ResponseEntity<List<Consent>> consents(@AuthenticationPrincipal CustomUserDetails member, Locale locale) {
        return ok(Arrays.stream(PolicyType.values()).map(type -> {
            var decision = consents.evaluateCurrent(member.getId(), type);
            return new Consent(type, key(decision.currentVersionId()), decision.status());
        }).toList(), locale);
    }

    @PostMapping(path = ACCOUNT + "/password-verification", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> verify(@RequestBody byte[] body, @AuthenticationPrincipal CustomUserDetails member,
            HttpServletRequest request) {
        requireLocalPassword(member.getId());
        String password = input.read(body, Verify.class).currentPassword();
        if (password == null || password.isEmpty()) throw new IllegalArgumentException();
        if (!accounts.verifyCurrentPassword(member.getId(), password)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        reauthentication.markVerified(request.getSession(), member.getId());
        return done();
    }

    @PutMapping(path = ACCOUNT + "/password", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> changePassword(@RequestBody byte[] body, @AuthenticationPrincipal CustomUserDetails member,
            Authentication auth, HttpServletRequest request, HttpServletResponse response) {
        var session = verifiedSession(member.getId(), request);
        var command = input.read(body, Password.class);
        var form = new PasswordChangeForm();
        form.setNewPassword(command.newPassword());
        form.setNewPasswordConfirm(command.newPasswordConfirm());
        accounts.changePassword(member.getId(), form);
        reauthentication.clear(session);
        AccountSessionTermination.end(request, response, auth);
        return done();
    }

    @PostMapping(path = ACCOUNT + "/withdrawal", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> withdraw(@RequestBody byte[] body, @AuthenticationPrincipal CustomUserDetails member,
            Authentication auth, HttpServletRequest request, HttpServletResponse response) {
        var session = verifiedSession(member.getId(), request);
        accounts.withdraw(member.getId(), input.read(body, Withdrawal.class).confirmationPhrase());
        reauthentication.clear(session);
        AccountSessionTermination.end(request, response, auth);
        return done();
    }

    private void requireLocalPassword(Long userId) {
        if (!accounts.hasLocalPassword(userId)) throw new AccountApiErrors.ReauthenticationRequired("SOCIAL_REAUTH_REQUIRED");
    }

    private HttpSession verifiedSession(Long userId, HttpServletRequest request) {
        requireLocalPassword(userId);
        var session = request.getSession(false);
        if (session == null || !reauthentication.isVerified(session, userId)) {
            throw new AccountApiErrors.ReauthenticationRequired("ACCOUNT_REAUTH_REQUIRED");
        }
        return session;
    }
}
