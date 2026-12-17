package com.tripbora.security;

import org.springframework.http.HttpMethod;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** 기존 DB 기반 세션·계정 상태·CSRF 정책을 커뮤니티 v1에 연결한다. */
public final class CommunityApiSecurity {
    public static final String POSTS = "/api/v1/posts";
    public static final String POST = POSTS + "/{id}";
    public static final String EDIT = POST + "/edit";
    public static final String MY_POSTS = "/api/v1/me/posts";
    public static final String MY_COMMENTS = "/api/v1/me/comments";
    public static final String MY_BOOKMARKS = "/api/v1/me/community-bookmarks";
    public static final String MY_REVIEW_IMAGES = "/api/v1/me/review-images";
    public static final String MODERATIONS = "/admin/api/v1/community-moderations";
    public static final String REVIEW_IMAGES = "/admin/api/v1/review-images";

    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();
    public static final RequestMatcher MULTIPART = PATHS.matcher(HttpMethod.POST, POSTS);
    public static final RequestMatcher PUBLIC_ROUTES = new OrRequestMatcher(
            PATHS.matcher(HttpMethod.GET, POSTS), PATHS.matcher(HttpMethod.GET, POST));
    public static final RequestMatcher MEMBER_ROUTES = new OrRequestMatcher(MULTIPART,
            PATHS.matcher(HttpMethod.PUT, POST), PATHS.matcher(HttpMethod.DELETE, POST),
            PATHS.matcher(HttpMethod.GET, EDIT), PATHS.matcher(HttpMethod.GET, MY_POSTS),
            PATHS.matcher(HttpMethod.GET, MY_COMMENTS), PATHS.matcher(HttpMethod.GET, MY_BOOKMARKS),
            PATHS.matcher(HttpMethod.GET, MY_REVIEW_IMAGES));
    public static final RequestMatcher ADMIN_ROUTES = new OrRequestMatcher(
            PATHS.matcher(MODERATIONS + "/**"), PATHS.matcher(REVIEW_IMAGES + "/**"));
    public static final RequestMatcher PROTECTED_ROUTES = new OrRequestMatcher(MEMBER_ROUTES, ADMIN_ROUTES);

    private CommunityApiSecurity() {}

    public static CourseMemberApiSecurity.Rejection accessDenied(Exception error) {
        if (!CourseMemberApiSecurity.isMember(SecurityContextHolder.getContext().getAuthentication())) {
            return CourseMemberApiSecurity.Rejection.UNAUTHENTICATED;
        }
        return error instanceof CsrfException ? CourseMemberApiSecurity.Rejection.INVALID_CSRF
                : CourseMemberApiSecurity.Rejection.FORBIDDEN;
    }
}
