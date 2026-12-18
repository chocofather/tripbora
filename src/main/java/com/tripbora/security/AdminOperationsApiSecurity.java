package com.tripbora.security;

import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** 대시보드와 변형금지 썸네일 정리의 관리자 REST 경로. */
public final class AdminOperationsApiSecurity {
    public static final String DASHBOARD = "/admin/api/v1/dashboard";
    public static final String THUMBNAILS = "/admin/api/v1/maintenance/no-derivative-thumbnails";
    public static final String EXECUTE = THUMBNAILS + "/execute";

    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();
    public static final RequestMatcher ROUTES = new OrRequestMatcher(
            PATHS.matcher(DASHBOARD), PATHS.matcher(THUMBNAILS), PATHS.matcher(EXECUTE));

    private AdminOperationsApiSecurity() {}
}
