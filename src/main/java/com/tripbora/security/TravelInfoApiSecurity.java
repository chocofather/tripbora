package com.tripbora.security;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** 관리자 여행정보 경로를 기존 세션·ADMIN·CSRF 정책에 연결한다. */
public final class TravelInfoApiSecurity {
    public static final String INFO = "/admin/api/v1/travel-info";
    public static final String FESTIVALS = "/admin/api/v1/festivals";
    public static final String EVENTS = "/admin/api/v1/events";
    public static final String CATEGORIES = "/admin/api/v1/info-categories";

    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();
    public static final RequestMatcher ADMIN_ROUTES = new OrRequestMatcher(
            PATHS.matcher(INFO + "/**"), PATHS.matcher(FESTIVALS + "/**"),
            PATHS.matcher(EVENTS + "/**"), PATHS.matcher(CATEGORIES + "/**"));

    private TravelInfoApiSecurity() {}

    public static CourseMemberApiSecurity.Rejection accessDenied(Exception error) {
        if (!CourseMemberApiSecurity.isMember(SecurityContextHolder.getContext().getAuthentication())) {
            return CourseMemberApiSecurity.Rejection.UNAUTHENTICATED;
        }
        return error instanceof CsrfException ? CourseMemberApiSecurity.Rejection.INVALID_CSRF
                : CourseMemberApiSecurity.Rejection.FORBIDDEN;
    }
}
