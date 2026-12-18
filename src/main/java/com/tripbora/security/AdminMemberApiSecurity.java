package com.tripbora.security;

import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** 관리자 회원·이의제기 REST 경로. 기존 관리자 세션과 CSRF 규칙을 공유한다. */
public final class AdminMemberApiSecurity {
    public static final String USERS = "/admin/api/v1/users";
    public static final String APPEALS = "/admin/api/v1/appeals";
    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();
    public static final RequestMatcher ROUTES = new OrRequestMatcher(
            PATHS.matcher(USERS + "/**"), PATHS.matcher(APPEALS + "/**"));

    private AdminMemberApiSecurity() {}
}
