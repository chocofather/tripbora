package com.tripbora.security;

import com.tripbora.security.CourseMemberApiSecurity.Rejection;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** 로그인·이용 제한·탈퇴 유예 필터가 JSON 으로 거절하는 v1 API 의 범위를 확인한다. */
class ApiRejectionRoutesTest {

    @ParameterizedTest
    @CsvSource({
            // 회원 코스
            "GET, /api/v1/courses/7/edit", "GET, /api/v1/me/courses", "POST, /api/v1/courses",
            "DELETE, /api/v1/courses/7",
            // 관리자 코스
            "GET, /admin/api/v1/courses", "PUT, /admin/api/v1/course-moderations/7",
            // 여행계획. 로그인 없이 여는 초대 미리보기도 계정 상태 거절은 JSON 이다.
            "GET, /api/v1/travel-plans", "DELETE, /api/v1/travel-plans/7",
            "GET, /api/v1/travel-plans/invitations/abc_-1",
            // 관리자 여행지·지역·카테고리·편의시설
            "GET, /admin/api/v1/destinations/7", "GET, /admin/api/v1/region-categories",
            "GET, /admin/api/v1/categories", "GET, /admin/api/v1/amenities",
            // 관리자 여행정보
            "GET, /admin/api/v1/travel-info", "GET, /admin/api/v1/festivals", "GET, /admin/api/v1/events",
            "GET, /admin/api/v1/info-categories",
            // 커뮤니티
            "POST, /api/v1/posts", "GET, /api/v1/me/posts", "GET, /admin/api/v1/community-moderations",
            "GET, /admin/api/v1/review-images",
            // 여행일기
            "GET, /api/v1/diaries/7", "GET, /admin/api/v1/diaries/reports",
            // 계정. 공개 경로도 포함한다.
            "GET, /api/v1/auth/session", "GET, /api/v1/users/7", "GET, /api/v1/me/account",
            // 관리자 회원
            "GET, /admin/api/v1/users", "GET, /admin/api/v1/appeals/7",
            // 고객지원
            "GET, /api/v1/support/notices", "GET, /admin/api/v1/inquiries",
            // 홈·검색
            "GET, /api/v1/discovery/home",
            // 관리자 운영
            "GET, /admin/api/v1/dashboard", "POST, /admin/api/v1/maintenance/no-derivative-thumbnails/execute"
    })
    void apiRequestsAreRejectedAsJson(String method, String path) throws Exception {
        var response = new MockHttpServletResponse();

        assertThat(ApiRejectionRoutes.respondIfMatched(new MockHttpServletRequest(method, path), response,
                Rejection.ACCOUNT_RESTRICTED)).isTrue();

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentType()).isEqualTo("application/problem+json;charset=UTF-8");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store, private");
        assertThat(response.getContentAsString().strip()).isEqualTo(
                "{\"type\":\"about:blank\",\"title\":\"계정 이용이 제한되어 있습니다.\",\"status\":403,\"code\":\"ACCOUNT_RESTRICTED\"}");
    }

    @ParameterizedTest
    @CsvSource({
            "GET, /", "GET, /courses/7", "GET, /mypage", "GET, /admin/dashboard", "POST, /login",
            // 공개 조회와 v1 이전의 관리자 JSON 은 기존 화면·필터의 처리로 넘어간다.
            "GET, /api/v1/courses", "GET, /api/v1/posts", "GET, /api/v1/destinations",
            "GET, /admin/api/kto/tour/search", "PATCH, /api/v1/travel-plans/7"
    })
    void otherRequestsAreLeftUntouched(String method, String path) throws Exception {
        var response = new MockHttpServletResponse();

        assertThat(ApiRejectionRoutes.respondIfMatched(new MockHttpServletRequest(method, path), response,
                Rejection.ACCOUNT_RESTRICTED)).isFalse();

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeaderNames()).isEmpty();
        assertThat(response.getContentAsString()).isEmpty();
    }
}
