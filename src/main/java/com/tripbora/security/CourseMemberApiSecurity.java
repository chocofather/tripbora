package com.tripbora.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;

/** 회원용 코스 GET만 기존 세션과 JSON 오류 응답에 연결한다. */
public final class CourseMemberApiSecurity {
    private static final String COURSE_PATH = "/api/v1/courses/{courseId}";
    public static final String EDIT = COURSE_PATH + "/edit";
    public static final String VIEWER = COURSE_PATH + "/viewer";
    public static final String PLAN_PREVIEW = COURSE_PATH + "/plan-preview";
    public static final String MY_COURSES = "/api/v1/me/courses";
    public static final String MY_BOOKMARKS = MY_COURSES + "/bookmarks";
    public static final String MY_COMMENTS = MY_COURSES + "/comments";
    public static final CacheControl CACHE_CONTROL = CacheControl.noStore().cachePrivate();

    public static final RequestMatcher GET_ROUTES = new OrRequestMatcher(
            Stream.of(EDIT, VIEWER, PLAN_PREVIEW, MY_COURSES, MY_BOOKMARKS, MY_COMMENTS)
                    .<RequestMatcher>map(path -> PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, path))
                    .toList());

    private CourseMemberApiSecurity() {}

    public static AuthorizationManager<RequestAuthorizationContext> memberSession() {
        return (authentication, context) -> {
            var session = authentication.get();
            return new AuthorizationDecision(session != null && session.isAuthenticated()
                    && session.getPrincipal() instanceof CustomUserDetails member && member.getId() != null);
        };
    }

    public static boolean respondIfMatched(HttpServletRequest request, HttpServletResponse response,
                                           Rejection rejection) throws IOException {
        if (!GET_ROUTES.matches(request)) {
            return false;
        }
        respond(response, rejection);
        return true;
    }

    public static void respond(HttpServletResponse response, Rejection rejection) throws IOException {
        response.setStatus(rejection.status.value());
        response.setHeader(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL.getHeaderValue());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        // 모든 값은 enum에 정의된 상수다. 사용자 입력과 예외 본문은 응답에 쓰지 않는다.
        response.getWriter().write("""
                {"type":"about:blank","title":"%s","status":%d,"code":"%s"}
                """.formatted(rejection.title, rejection.status.value(), rejection.name()));
    }

    public enum Rejection {
        UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."),
        FORBIDDEN(HttpStatus.FORBIDDEN, "접근 권한이 없습니다."),
        ACCOUNT_RESTRICTED(HttpStatus.FORBIDDEN, "계정 이용이 제한되어 있습니다."),
        EMAIL_VERIFICATION_REQUIRED(HttpStatus.FORBIDDEN, "이메일 인증이 필요합니다."),
        WITHDRAWAL_PENDING(HttpStatus.FORBIDDEN, "탈퇴 유예 중입니다."),
        WITHDRAWAL_EXPIRED(HttpStatus.FORBIDDEN, "탈퇴 유예 기간이 종료되었습니다.");

        private final HttpStatus status;
        private final String title;

        Rejection(HttpStatus status, String title) {
            this.status = status;
            this.title = title;
        }
    }
}
