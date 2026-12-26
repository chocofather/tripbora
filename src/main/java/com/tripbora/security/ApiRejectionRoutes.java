package com.tripbora.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.io.IOException;

/**
 * 거절을 JSON 으로 받는 v1 API 경로를 한곳에 모은다.
 *
 * <p>모든 업무의 경로를 아는 것은 웹 계층의 일이다. 응답 형식({@link CourseMemberApiSecurity#respond})은
 * 여러 업무가 함께 쓰므로 업무별 경로를 알지 못하게 여기서 나눈다.
 */
public final class ApiRejectionRoutes {
    private static final RequestMatcher ROUTES = new OrRequestMatcher(
            CourseMemberApiSecurity.MEMBER_ROUTES, AdminCourseApiSecurity.ROUTES,
            // 권한 거부와 달리 로그인 없이 여는 초대 미리보기도 포함한다.
            TravelPlanApiSecurity.ROUTES,
            DestinationCatalogApiSecurity.ADMIN_ROUTES, TravelInfoApiSecurity.ADMIN_ROUTES,
            CommunityApiSecurity.PROTECTED_ROUTES, DiaryApiSecurity.ROUTES, AccountApiSecurity.ROUTES,
            AdminMemberApiSecurity.ROUTES, SupportApiSecurity.ROUTES, DiscoveryApiSecurity.ROUTES,
            AdminOperationsApiSecurity.ROUTES);

    private ApiRejectionRoutes() {}

    /** v1 API 요청이면 거절 응답을 쓰고 true 를 돌려준다. 그 밖의 요청은 건드리지 않는다. */
    public static boolean respondIfMatched(HttpServletRequest request, HttpServletResponse response,
                                           CourseMemberApiSecurity.Rejection rejection) throws IOException {
        if (!ROUTES.matches(request)) {
            return false;
        }
        CourseMemberApiSecurity.respond(response, rejection);
        return true;
    }
}
