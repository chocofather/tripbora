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
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;

/** 승인된 회원용 코스 경로를 기존 세션 및 JSON 오류에 연결한다. */
public final class CourseMemberApiSecurity {
    public static final String COURSE_COLLECTION = "/api/v1/courses";
    public static final String COURSE_RESOURCE = COURSE_COLLECTION + "/{courseId}";
    public static final String EDIT = COURSE_RESOURCE + "/edit";
    public static final String VIEWER = COURSE_RESOURCE + "/viewer";
    public static final String PLAN_PREVIEW = COURSE_RESOURCE + "/plan-preview";
    public static final String COURSE_TRAVEL_PLANS = COURSE_RESOURCE + "/travel-plans";
    public static final String MY_COURSES = "/api/v1/me/courses";
    public static final String MY_BOOKMARKS = MY_COURSES + "/bookmarks";
    public static final String MY_COMMENTS = MY_COURSES + "/comments";
    public static final CacheControl CACHE_CONTROL = CacheControl.noStore().cachePrivate();

    public static final RequestMatcher GET_ROUTES = new OrRequestMatcher(
            Stream.of(EDIT, VIEWER, PLAN_PREVIEW, MY_COURSES, MY_BOOKMARKS, MY_COMMENTS)
                    .<RequestMatcher>map(path -> PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, path))
                    .toList());

    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();
    public static final RequestMatcher WRITE_ROUTES = new OrRequestMatcher(
            PATHS.matcher(HttpMethod.POST, COURSE_COLLECTION),
            PATHS.matcher(HttpMethod.POST, COURSE_TRAVEL_PLANS),
            PATHS.matcher(HttpMethod.PUT, COURSE_RESOURCE),
            PATHS.matcher(HttpMethod.DELETE, COURSE_RESOURCE));
    public static final RequestMatcher MEMBER_ROUTES = new OrRequestMatcher(GET_ROUTES, WRITE_ROUTES);

    private CourseMemberApiSecurity() {}

    public static AuthorizationManager<RequestAuthorizationContext> memberSession() {
        return (authentication, context) -> new AuthorizationDecision(isMember(authentication.get()));
    }

    public static Rejection accessDenied(HttpServletRequest request, Exception error) {
        // 기본 CSRF 핸들러도 이 함수를 호출할 수 있으므로 쓰기 경로를 여기서 다시 제한한다.
        if (WRITE_ROUTES.matches(request) && error instanceof CsrfException) {
            if (isMember(SecurityContextHolder.getContext().getAuthentication())) {
                return Rejection.INVALID_CSRF;
            }
            return Rejection.UNAUTHENTICATED;
        }
        return Rejection.FORBIDDEN;
    }

    static boolean isMember(Authentication session) {
        return session != null && session.isAuthenticated()
                && session.getPrincipal() instanceof CustomUserDetails member && member.getId() != null;
    }

    public static boolean respondIfMatched(HttpServletRequest request, HttpServletResponse response,
                                           Rejection rejection) throws IOException {
        if (!MEMBER_ROUTES.matches(request) && !AdminCourseApiSecurity.ROUTES.matches(request)
                && !TravelPlanApiSecurity.ROUTES.matches(request)
                && !DestinationCatalogApiSecurity.ADMIN_ROUTES.matches(request)
                && !TravelInfoApiSecurity.ADMIN_ROUTES.matches(request)
                && !CommunityApiSecurity.PROTECTED_ROUTES.matches(request)
                && !DiaryApiSecurity.ROUTES.matches(request)
                && !AccountApiSecurity.ROUTES.matches(request)
                && !AdminMemberApiSecurity.ROUTES.matches(request)
                && !SupportApiSecurity.ROUTES.matches(request)
                && !DiscoveryApiSecurity.ROUTES.matches(request)
                && !AdminOperationsApiSecurity.ROUTES.matches(request)) {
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
        INVALID_CSRF(HttpStatus.FORBIDDEN, "CSRF 토큰이 유효하지 않습니다."),
        PAYLOAD_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "업로드 용량을 초과했습니다."),
        INVALID_INPUT(HttpStatus.BAD_REQUEST, "multipart 요청을 읽을 수 없습니다."),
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
