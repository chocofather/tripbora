package com.tripbora.controller.user.api;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.RegistrationForm;
import com.tripbora.identity.contract.AccountAbuseGuard;
import com.tripbora.model.PolicyType;
import com.tripbora.security.ClientIpResolver;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.policy.SignupPolicyService;
import com.tripbora.service.user.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.LocaleResolver;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

import static com.tripbora.controller.user.EmailVerificationController.PENDING_EMAIL_SESSION_ATTRIBUTE;
import static com.tripbora.controller.user.api.AccountApiView.*;
import static com.tripbora.security.AccountApiSecurity.*;
import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

/** 기존 Spring 인증 흐름이 사용할 세션 상태와 가입 입력을 제공한다. */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
public class AccountAccessApiController {
    private final SignupPolicyService policies;
    private final UserService users;
    private final AccountAbuseGuard abuseGuard;
    private final AccountApiInput input;
    private final Validator validator;
    private final LocaleResolver localeResolver;

    record Session(boolean authenticated, String userId) {}
    record Policy(String id, PolicyType type, String version, boolean requiresConsent, boolean required,
                  String title, String content, String contentLocale, LocalDateTime effectiveAt) {}
    record Registration(String userEmail, String userPassword, String passwordConfirm, String birthDate, String nickname,
                        List<String> shownPolicyVersionIds, List<String> agreedPolicyVersionIds) {
        RegistrationForm toForm() {
            var form = new RegistrationForm();
            form.setUserEmail(userEmail);
            form.setUserPassword(userPassword);
            form.setPasswordConfirm(passwordConfirm);
            form.setBirthDate(birthDate);
            form.setNickname(nickname);
            form.setShownPolicyVersionIds(versions(shownPolicyVersionIds));
            form.setAgreedPolicyVersionIds(versions(agreedPolicyVersionIds));
            return form;
        }

        private static List<Long> versions(List<String> values) {
            return values == null ? List.of() : values.stream().map(AccountApiInput::id).toList();
        }
    }
    record Registered(boolean verificationEmailRequested, String verificationUrl) {}
    record Recovery(String userEmail) {}
    record LanguageOption(String tag, String label) {}
    record LanguagePreferences(String current, List<LanguageOption> supported) {}
    record LanguageChange(String languageTag) {}

    @GetMapping(SESSION)
    public ResponseEntity<Session> session(@AuthenticationPrincipal CustomUserDetails member, Locale locale) {
        return ok(new Session(member != null, member == null ? null : key(member.getId())), locale);
    }

    @GetMapping(SIGNUP_POLICIES)
    public ResponseEntity<List<Policy>> signupPolicies(Locale locale) {
        return ok(policies.loadSignupPolicies().policies().stream().map(row -> new Policy(key(row.policyVersionId()),
                row.type(), row.version(), row.requiresConsent(), row.required(), row.title(), row.content(),
                row.contentLocale(), row.effectiveAt())).toList(), locale);
    }

    @PostMapping(path = REGISTRATIONS, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Registered> register(@RequestBody byte[] body, Authentication authentication,
            HttpServletRequest request) {
        if (authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        var form = input.read(body, Registration.class).toForm();
        try {
            var violations = validator.validate(form);
            if (!violations.isEmpty()) throw new AccountApiErrors.FormInvalid(violations.stream()
                    .map(violation -> violation.getPropertyPath().toString()).distinct().sorted().toList());
            abuseGuard.checkRecoveryRequest(ClientIpResolver.of(request));
            var result = users.registerUser(form);
            request.getSession().setAttribute(PENDING_EMAIL_SESSION_ATTRIBUTE, result.email());
            String next = "/users/register/verify-waiting";
            return ResponseEntity.created(URI.create(next)).cacheControl(CACHE_CONTROL)
                    .body(new Registered(result.verificationEmailRequested(), next));
        } finally {
            form.setUserPassword(null);
            form.setPasswordConfirm(null);
        }
    }

    /** 계정 존재·메일 발송 여부와 관계없이 같은 응답을 사용한다. */
    @PostMapping(path = RESET_REQUESTS, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> requestPasswordReset(@RequestBody byte[] body, HttpServletRequest request) {
        var command = input.read(body, Recovery.class);
        abuseGuard.checkRecoveryRequest(ClientIpResolver.of(request));
        try {
            users.processResetPasswordRequest(command.userEmail());
        } catch (RuntimeException error) {
            log.info("비밀번호 재설정 요청 처리 결과: {}", error.getClass().getSimpleName());
        }
        return ResponseEntity.accepted().cacheControl(CACHE_CONTROL).build();
    }

    @GetMapping(LANGUAGE)
    public ResponseEntity<LanguagePreferences> languagePreferences(Locale locale) {
        return ok(new LanguagePreferences(language(locale).getLanguageTag(), SupportedLanguage.all().stream()
                .map(language -> new LanguageOption(language.getLanguageTag(), language.getDisplayName())).toList()), locale);
    }

    @PutMapping(path = LANGUAGE, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> changeLanguage(@RequestBody byte[] body, HttpServletRequest request,
            HttpServletResponse response) {
        var command = input.read(body, LanguageChange.class);
        var language = SupportedLanguage.fromLanguageTag(command.languageTag()).orElse(SupportedLanguage.KOREAN);
        localeResolver.setLocale(request, response, language.getLocale());
        return done();
    }
}
