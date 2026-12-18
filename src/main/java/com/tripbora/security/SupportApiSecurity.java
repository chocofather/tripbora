package com.tripbora.security;

import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** 고객지원의 공개 읽기, 내 문의, 관리자 요청 경계. */
public final class SupportApiSecurity {
    public static final String PUBLIC_PREFIX = "/api/v1/support";
    public static final String NOTICES = PUBLIC_PREFIX + "/notices";
    public static final String FAQS = PUBLIC_PREFIX + "/faqs";
    public static final String INQUIRIES = PUBLIC_PREFIX + "/inquiries";
    public static final String ADMIN_NOTICES = "/admin/api/v1/notices";
    public static final String ADMIN_FAQS = "/admin/api/v1/faqs";
    public static final String ADMIN_FAQ_CATEGORIES = "/admin/api/v1/faq-categories";
    public static final String ADMIN_INQUIRIES = "/admin/api/v1/inquiries";

    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();
    public static final RequestMatcher PUBLIC_READS = new OrRequestMatcher(
            PATHS.matcher(HttpMethod.GET, NOTICES), PATHS.matcher(HttpMethod.GET, NOTICES + "/{noticeId}"),
            PATHS.matcher(HttpMethod.GET, FAQS));
    public static final RequestMatcher MEMBER_ROUTES = PATHS.matcher(INQUIRIES + "/**");
    public static final RequestMatcher API_ROUTES = PATHS.matcher(PUBLIC_PREFIX + "/**");
    public static final RequestMatcher ADMIN_ROUTES = new OrRequestMatcher(
            PATHS.matcher(ADMIN_NOTICES + "/**"), PATHS.matcher(ADMIN_FAQS + "/**"),
            PATHS.matcher(ADMIN_FAQ_CATEGORIES + "/**"), PATHS.matcher(ADMIN_INQUIRIES + "/**"));
    public static final RequestMatcher ROUTES = new OrRequestMatcher(API_ROUTES, ADMIN_ROUTES);

    private SupportApiSecurity() {}
}
