package com.tripbora.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** 관리자 코스 JSON 경계에도 기존 DB 기반 세션과 CSRF 정책을 적용한다. */
public final class AdminCourseApiSecurity {
    public static final String COURSES = "/admin/api/v1/courses";
    public static final String MODERATIONS = "/admin/api/v1/course-moderations";
    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();
    public static final RequestMatcher ROUTES = new OrRequestMatcher(
            PATHS.matcher(COURSES + "/**"), PATHS.matcher(MODERATIONS + "/**"));
    public static final RequestMatcher MULTIPART_ROUTES = new OrRequestMatcher(
            PATHS.matcher(HttpMethod.POST, COURSES), PATHS.matcher(HttpMethod.PUT, COURSES + "/{courseId}"));

    private AdminCourseApiSecurity() {}

    public static AuthorizationManager<RequestAuthorizationContext> adminSession() {
        return (authentication, context) -> {
            var session = authentication.get();
            return new AuthorizationDecision(CourseMemberApiSecurity.isMember(session)
                    && session.getAuthorities().stream().anyMatch(role -> "ROLE_ADMIN".equals(role.getAuthority())));
        };
    }

    public static CourseMemberApiSecurity.Rejection accessDenied(HttpServletRequest request, Exception error) {
        if (!ROUTES.matches(request)) return CourseMemberApiSecurity.accessDenied(request, error);
        var session = SecurityContextHolder.getContext().getAuthentication();
        if (!CourseMemberApiSecurity.isMember(session)) return CourseMemberApiSecurity.Rejection.UNAUTHENTICATED;
        return error instanceof CsrfException ? CourseMemberApiSecurity.Rejection.INVALID_CSRF
                : CourseMemberApiSecurity.Rejection.FORBIDDEN;
    }
}
