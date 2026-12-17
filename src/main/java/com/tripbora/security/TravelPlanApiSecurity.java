package com.tripbora.security;

import org.springframework.http.HttpMethod;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.Arrays;

/** 새 여행계획 JSON 계약의 진입점만 열고 방·멤버 권한 판정은 기존 Service에 둔다. */
public final class TravelPlanApiSecurity {
    public static final String PLANS = "/api/v1/travel-plans";
    public static final String PLAN = "/{planId}";
    public static final String DAY = PLAN + "/days/{dayId}";
    public static final String ITEM = DAY + "/items/{itemId}";
    public static final String ALTERNATIVE = ITEM + "/alternatives/{alternativeId}";
    public static final String MEMBER = PLAN + "/members/{memberId}";
    public static final String INVITATION = PLAN + "/invitation";
    public static final String INVITE = "/invitations/{token:[A-Za-z0-9_-]+}";

    public static final RequestMatcher PUBLIC_PREVIEW = paths(HttpMethod.GET, INVITE);
    private static final RequestMatcher READS = paths(HttpMethod.GET, "", PLAN, PLAN + "/final", DAY,
            PLAN + "/members", INVITATION);
    private static final RequestMatcher WRITES = new OrRequestMatcher(
            paths(HttpMethod.POST, "", DAY + "/items", ITEM + "/alternatives", ITEM + "/move",
                    ITEM + "/move-up", ITEM + "/move-down", MEMBER + "/allow-rejoin",
                    MEMBER + "/transfer-owner", INVITATION, INVITATION + "/regenerate", INVITE + "/join"),
            paths(HttpMethod.PUT, DAY + "/title", ITEM, ALTERNATIVE),
            paths(HttpMethod.DELETE, PLAN, PLAN + "/final", ITEM, ITEM + "/group", ALTERNATIVE,
                    PLAN + "/members/me", MEMBER, INVITATION));
    public static final RequestMatcher MEMBERS = new OrRequestMatcher(READS, WRITES);
    public static final RequestMatcher ROUTES = new OrRequestMatcher(PUBLIC_PREVIEW, MEMBERS);

    private TravelPlanApiSecurity() {}

    public static CourseMemberApiSecurity.Rejection accessDenied(Exception error) {
        if (!CourseMemberApiSecurity.isMember(SecurityContextHolder.getContext().getAuthentication())) {
            return CourseMemberApiSecurity.Rejection.UNAUTHENTICATED;
        }
        return error instanceof CsrfException ? CourseMemberApiSecurity.Rejection.INVALID_CSRF
                : CourseMemberApiSecurity.Rejection.FORBIDDEN;
    }

    private static RequestMatcher paths(HttpMethod method, String... suffixes) {
        var builder = PathPatternRequestMatcher.withDefaults();
        return new OrRequestMatcher(Arrays.stream(suffixes)
                .<RequestMatcher>map(suffix -> builder.matcher(method, PLANS + suffix)).toList());
    }
}
