package com.tripbora.security;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** 여행지 관리자 v1 경로에 기존 관리자 세션, 계정 상태 및 CSRF 오류 계약을 적용한다. */
public final class DestinationCatalogApiSecurity {
    public static final String DESTINATIONS = "/admin/api/v1/destinations";
    public static final String REGIONS = "/admin/api/v1/region-categories";
    public static final String CATEGORIES = "/admin/api/v1/categories";
    public static final String AMENITIES = "/admin/api/v1/amenities";
    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();
    public static final RequestMatcher ADMIN_ROUTES = new OrRequestMatcher(
            PATHS.matcher(DESTINATIONS + "/**"), PATHS.matcher(REGIONS + "/**"),
            PATHS.matcher(CATEGORIES + "/**"), PATHS.matcher(AMENITIES + "/**"));

    private DestinationCatalogApiSecurity() {}

    public static CourseMemberApiSecurity.Rejection accessDenied(Exception error) {
        if (!CourseMemberApiSecurity.isMember(SecurityContextHolder.getContext().getAuthentication())) {
            return CourseMemberApiSecurity.Rejection.UNAUTHENTICATED;
        }
        return error instanceof CsrfException ? CourseMemberApiSecurity.Rejection.INVALID_CSRF
                : CourseMemberApiSecurity.Rejection.FORBIDDEN;
    }
}
