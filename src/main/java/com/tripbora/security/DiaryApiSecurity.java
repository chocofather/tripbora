package com.tripbora.security;

import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** 여행일기 v1의 웹 세션과 기존 파일 접근 경계를 연결한다. */
public final class DiaryApiSecurity {
    public static final String DIARIES = "/api/v1/diaries";
    public static final String DESIGNS = DIARIES + "/cover-designs";
    public static final String LIBRARY = DIARIES + "/cover-library";
    public static final String ADMIN = "/admin/api/v1/diaries";

    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();
    public static final RequestMatcher MEMBER_ROUTES = PATHS.matcher(DIARIES + "/**");
    public static final RequestMatcher ADMIN_ROUTES = PATHS.matcher(ADMIN + "/**");
    public static final RequestMatcher ROUTES = new OrRequestMatcher(MEMBER_ROUTES, ADMIN_ROUTES);

    private DiaryApiSecurity() {}
}
