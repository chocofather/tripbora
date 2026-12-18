package com.tripbora.security;

import org.springframework.http.HttpMethod;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** 새 회원 API의 경로를 기존 웹 세션과 CSRF 정책에 연결한다. */
public final class AccountApiSecurity {
    public static final String AUTH = "/api/v1/auth";
    public static final String SESSION = AUTH + "/session";
    public static final String REGISTRATIONS = AUTH + "/registrations";
    public static final String RESET_REQUESTS = AUTH + "/password-reset-requests";
    public static final String SIGNUP_POLICIES = AUTH + "/signup-policies";
    public static final String LANGUAGE = "/api/v1/preferences/language";
    public static final String PUBLIC_PROFILE = "/api/v1/users/{userId}";
    public static final String PROFILE = "/api/v1/me/profile";
    public static final String ACCOUNT = "/api/v1/me/account";
    public static final String BOOKMARKS = "/api/v1/me/bookmarks";
    public static final String CONSENTS = "/api/v1/me/consents";

    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();
    public static final RequestMatcher PROFILE_UPDATE = PATHS.matcher(HttpMethod.PUT, PROFILE);
    public static final RequestMatcher PUBLIC_ROUTES = new OrRequestMatcher(
            PATHS.matcher(HttpMethod.GET, SESSION), PATHS.matcher(HttpMethod.POST, REGISTRATIONS),
            PATHS.matcher(HttpMethod.POST, RESET_REQUESTS),
            PATHS.matcher(HttpMethod.GET, SIGNUP_POLICIES), PATHS.matcher(HttpMethod.GET, LANGUAGE),
            PATHS.matcher(HttpMethod.PUT, LANGUAGE), PATHS.matcher(HttpMethod.GET, PUBLIC_PROFILE));
    public static final RequestMatcher MEMBER_ROUTES = new OrRequestMatcher(
            PATHS.matcher(HttpMethod.GET, PROFILE), PROFILE_UPDATE,
            PATHS.matcher(HttpMethod.GET, ACCOUNT), PATHS.matcher(HttpMethod.POST, ACCOUNT + "/password-verification"),
            PATHS.matcher(HttpMethod.PUT, ACCOUNT + "/password"), PATHS.matcher(HttpMethod.POST, ACCOUNT + "/withdrawal"),
            PATHS.matcher(HttpMethod.GET, BOOKMARKS), PATHS.matcher(HttpMethod.GET, CONSENTS));
    public static final RequestMatcher ROUTES = new OrRequestMatcher(PUBLIC_ROUTES, MEMBER_ROUTES);

    private AccountApiSecurity() {}

    public static CourseMemberApiSecurity.Rejection accessDenied(HttpServletRequest request, Exception error) {
        if (MEMBER_ROUTES.matches(request)
                && !CourseMemberApiSecurity.isMember(SecurityContextHolder.getContext().getAuthentication())) {
            return CourseMemberApiSecurity.Rejection.UNAUTHENTICATED;
        }
        return error instanceof CsrfException ? CourseMemberApiSecurity.Rejection.INVALID_CSRF
                : CourseMemberApiSecurity.Rejection.FORBIDDEN;
    }
}
