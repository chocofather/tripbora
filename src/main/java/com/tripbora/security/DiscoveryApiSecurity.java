package com.tripbora.security;

import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** 공개 홈·검색 API도 기존 계정 격리 필터를 통과한다. */
public final class DiscoveryApiSecurity {
    public static final String PREFIX = "/api/v1/discovery";
    public static final String HOME = PREFIX + "/home";
    public static final String SEARCH = PREFIX + "/search";
    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();
    public static final RequestMatcher READS = new OrRequestMatcher(
            PATHS.matcher(HttpMethod.GET, HOME), PATHS.matcher(HttpMethod.GET, SEARCH));
    public static final RequestMatcher ROUTES = PATHS.matcher(PREFIX + "/**");

    private DiscoveryApiSecurity() {}
}
